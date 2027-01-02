// Metadata-first plugin provider registration, startup loading, and post-mutation refresh seam.
package com.brycewg.asrkb.asr.plugin.provider

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.plugin.AsrPluginRuntime
import com.brycewg.asrkb.asr.plugin.PluginScriptMetadataLayers
import com.brycewg.asrkb.asr.plugin.PluginScriptRegistrationMetadata
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.plugin.local.LocalSherpaAsrProvider
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "JsPluginProviderRegistrar"
private const val DEFAULT_CATALOG_WAIT_MS = 3_000L

/**
 * Single registration lifecycle for repository-backed JS providers.
 *
 * Startup and management mutations only read cached metadata here; exact script bodies and hashes
 * are verified later when a new recognition session pins its snapshot. Registry entries always
 * carry immutable metadata/loader pairs so in-flight sessions keep their original script/config
 * while subsequent recognitions see newly installed, restored, or deleted versions.
 */
internal object JsPluginProviderRegistrar {
    private enum class StartupLoadResult {
        COMPLETED,
        PREPARATION_FAILED
    }

    private val defaultEnvironment: JsPluginProviderEnvironment by lazy { JsPluginProviderEnvironment() }
    private val syncMutex = Mutex()
    private val loadingLock = Any()
    private var runningLoads = 0
    private var preparationFailed = false
    private var inFlightDeferred: CompletableDeferred<Boolean>? = null
    private var inFlightLatch: CountDownLatch? = null

    fun register(snapshot: PluginScriptSnapshot): JsBatchProvider = register(snapshot, defaultEnvironment)

    internal fun register(
        snapshot: PluginScriptSnapshot,
        environment: JsPluginProviderEnvironment,
        profileLoader: suspend (Context, ProviderId) -> JsProviderActiveProfile = ::loadActiveProviderProfile
    ): JsBatchProvider {
        val provider = JsBatchProvider(snapshot, environment, profileLoader)
        AsrProviderRegistry.register(provider)
        return provider
    }

    /**
     * Production App startup entry: marks the plugin catalog initializing synchronously, then loads
     * cached baseline metadata first and user versions second on the supplied background scope.
     * Early entry requests can distinguish the `INITIALIZING` unavailable reason from a genuinely
     * missing provider. When [beforeMetadataLoad] is supplied, it runs under the same sync lock as
     * the metadata load before any provider is registered. A preparation failure is logged and
     * skips repository registration (leaving the catalog `INITIALIZING`) so a migrated plugin can
     * never become selectable with an empty config profile or crash-loop startup. Never reads
     * script bodies, starts QuickJS, or uses network.
     */
    fun startStartupRegistration(
        context: Context,
        scope: CoroutineScope,
        beforeMetadataLoad: (suspend () -> Unit)? = null
    ): Job {
        val appContext = context.applicationContext ?: context
        val retainInitializing = AtomicBoolean(false)
        beginLoad()
        try {
            val job = scope.launch {
                if (loadStartupMetadata(appContext, beforeMetadataLoad) == StartupLoadResult.PREPARATION_FAILED) {
                    retainInitializing.set(true)
                }
            }
            job.invokeOnCompletion {
                endLoad(
                    markPreparationFailed = retainInitializing.get(),
                    clearPreparationFailure = !retainInitializing.get()
                )
            }
            return job
        } catch (t: Throwable) {
            endLoad(markPreparationFailed = false, clearPreparationFailure = false)
            throw t
        }
    }

    /**
     * Suspends until any currently in-flight startup or refresh registration finishes, up to
     * [timeoutMs]. Returns immediately when no registration job is running (including when startup
     * migration permanently failed).
     */
    suspend fun awaitInFlightRegistration(timeoutMs: Long = DEFAULT_CATALOG_WAIT_MS): Boolean {
        val deferred = synchronized(loadingLock) { inFlightDeferred }
            ?: return !AsrProviderRegistry.isPluginCatalogInitializing()
        if (timeoutMs <= 0L) return !AsrProviderRegistry.isPluginCatalogInitializing()
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: !AsrProviderRegistry.isPluginCatalogInitializing()
    }

    /**
     * Blocking counterpart of [awaitInFlightRegistration] for non-main threads (e.g., AIDL Binder
     * worker threads). Never blocks when no registration job is currently executing.
     */
    fun awaitInFlightRegistrationBlocking(timeoutMs: Long = DEFAULT_CATALOG_WAIT_MS): Boolean {
        val latch = synchronized(loadingLock) { inFlightLatch }
            ?: return !AsrProviderRegistry.isPluginCatalogInitializing()
        if (timeoutMs <= 0L) return !AsrProviderRegistry.isPluginCatalogInitializing()
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return !AsrProviderRegistry.isPluginCatalogInitializing()
    }

    /**
     * Short seam for install/restore/delete callers. Call after the repository mutation commits;
     * this reloads cached metadata on IO and reconciles the registry without touching script
     * bodies or starting QuickJS. New recognitions see the new version; existing sessions keep
     * their pinned snapshot/config.
     */
    suspend fun refreshFromRepository(context: Context) {
        val appContext = context.applicationContext ?: context
        beginLoad()
        try {
            reloadFromRepository(appContext)
        } finally {
            endLoad(markPreparationFailed = false, clearPreparationFailure = false)
        }
    }

    /** Test/probe seam backed by a caller-constructed repository; performs the same reconciliation. */
    internal suspend fun syncFromRepository(repository: PluginScriptRepository): Boolean = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            syncRepositoryLocked(repository, logContext = null)
        }
    }

    private suspend fun loadStartupMetadata(
        appContext: Context,
        beforeMetadataLoad: (suspend () -> Unit)?
    ): StartupLoadResult = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            if (beforeMetadataLoad != null) {
                try {
                    beforeMetadataLoad()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    try {
                        Log.e(TAG, "Failed to prepare plugin provider startup metadata", t)
                    } catch (_: Throwable) {
                        // Logging must not replace the migration failure handling below.
                    }
                    logErrorSafe(appContext, "js_plugin_startup_migration_failed", t)
                    return@withContext StartupLoadResult.PREPARATION_FAILED
                }
            }
            val repository = PluginScriptRepository(appContext)
            syncRepositoryLocked(repository, logContext = appContext)
            StartupLoadResult.COMPLETED
        }
    }

    private suspend fun reloadFromRepository(appContext: Context) {
        syncMutex.withLock {
            withContext(Dispatchers.IO) {
                val repository = PluginScriptRepository(appContext)
                syncRepositoryLocked(repository, logContext = appContext)
            }
        }
    }

    private fun syncRepositoryLocked(
        repository: PluginScriptRepository,
        logContext: Context?
    ): Boolean = try {
        val prunedOfficialUpdates = try {
            repository.pruneSupersededOfficialUpdates()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to prune superseded official plugin updates", t)
            0
        }
        val layers = repository.listRegistrationMetadata()
        applyLayers(repository, layers)
        if (logContext != null) {
            logBaseSafe(
                context = logContext,
                event = "js_plugin_registry_loaded",
                data = buildMap {
                    put("baselines", layers.builtinBaselines.size)
                    put("userVersions", layers.userVersions.size)
                    if (prunedOfficialUpdates > 0) {
                        put("prunedOfficialUpdates", prunedOfficialUpdates)
                    }
                }
            )
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to load JS plugin metadata from repository", t)
        if (logContext != null) {
            try {
                DebugLogManager.logWarning(logContext, "asr", "js_plugin_registry_load_failed", t)
            } catch (_: Throwable) {
                // Diagnostics must never break native/legacy entry paths.
            }
        }
        false
    }

    private fun applyLayers(
        repository: PluginScriptRepository,
        layers: PluginScriptMetadataLayers
    ) {
        val builtins = layers.builtinBaselines
        val users = layers.userVersions
        val effectiveIds = buildSet {
            builtins.forEach { add(it.providerId) }
            users.forEach { add(it.providerId) }
        }

        // Remove deleted user-only plugins before new providers validate alias ownership.
        AsrProviderRegistry.all
            .map { it.descriptor }
            .filter { descriptor ->
                descriptor.source == ProviderSource.JS_USER && descriptor.id !in effectiveIds
            }
            .forEach { descriptor ->
                AsrProviderRegistry.unregisterUserProvider(descriptor.id)
            }

        // Always register APK baselines first, then restore any baseline that lost its user override.
        builtins.forEach { metadata -> registerMetadataProvider(repository, metadata) }
        val userIds = users.mapTo(linkedSetOf()) { it.providerId }
        builtins.forEach { metadata ->
            if (metadata.providerId !in userIds) {
                AsrProviderRegistry.restoreBuiltinBaseline(metadata.providerId)
            }
        }

        // Apply installed user versions after their baselines.
        users.forEach { metadata -> registerMetadataProvider(repository, metadata) }
    }

    private fun registerMetadataProvider(
        repository: PluginScriptRepository,
        metadata: PluginScriptRegistrationMetadata
    ) {
        val provider = when (metadata.manifest.runtime) {
            AsrPluginRuntime.LOCAL_SHERPA -> LocalSherpaAsrProvider(
                metadata = metadata,
                snapshotLoader = { repository.readSnapshot(metadata) }
            )
            AsrPluginRuntime.JS -> JsBatchProvider(
                metadata = metadata,
                snapshotLoader = { repository.readSnapshot(metadata) }
            )
        }
        AsrProviderRegistry.register(provider)
    }

    private fun beginLoad() {
        synchronized(loadingLock) {
            runningLoads += 1
            if (inFlightDeferred == null) {
                inFlightDeferred = CompletableDeferred()
            }
            if (inFlightLatch == null) {
                inFlightLatch = CountDownLatch(1)
            }
            AsrProviderRegistry.setPluginCatalogInitializing(true)
        }
    }

    private fun endLoad(
        markPreparationFailed: Boolean,
        clearPreparationFailure: Boolean
    ) {
        val deferredToComplete: CompletableDeferred<Boolean>?
        val latchToRelease: CountDownLatch?
        val ready: Boolean
        synchronized(loadingLock) {
            if (markPreparationFailed) {
                preparationFailed = true
            } else if (clearPreparationFailure) {
                preparationFailed = false
            }
            runningLoads = (runningLoads - 1).coerceAtLeast(0)
            if (runningLoads == 0) {
                AsrProviderRegistry.setPluginCatalogInitializing(preparationFailed)
                deferredToComplete = inFlightDeferred
                latchToRelease = inFlightLatch
                inFlightDeferred = null
                inFlightLatch = null
                ready = !preparationFailed
            } else {
                deferredToComplete = null
                latchToRelease = null
                ready = false
            }
        }
        latchToRelease?.countDown()
        deferredToComplete?.complete(ready)
    }

    private fun logBaseSafe(context: Context, event: String, data: Map<String, Any?>) {
        try {
            DebugLogManager.logBase(context, "asr", event, data = data)
        } catch (_: Throwable) {
            // Diagnostics must never break native/legacy entry paths.
        }
    }

    private fun logErrorSafe(context: Context, event: String, throwable: Throwable) {
        try {
            DebugLogManager.logError(context, "asr", event, throwable)
        } catch (_: Throwable) {
            // Diagnostics must never turn a startup migration failure into a crash.
        }
    }
}

internal fun registerJsBatchProvider(snapshot: PluginScriptSnapshot): JsBatchProvider = JsPluginProviderRegistrar.register(snapshot)
