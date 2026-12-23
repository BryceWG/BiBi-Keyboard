// Single QuickJS execution session for SDK v1 ASR plugins (host install, one module load, hooks).
package com.brycewg.asrkb.asr.plugin

import android.util.Log
import com.brycewg.asrkb.asr.ApiLogRecorder
import com.brycewg.asrkb.asr.plugin.bridge.PluginHostLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpBridge
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginJsHostBridge
import com.brycewg.asrkb.asr.plugin.bridge.PluginStreamCallbacks
import com.brycewg.asrkb.asr.plugin.bridge.defaultPluginHttpClient
import com.brycewg.asrkb.asr.provider.AudioEncodingSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.PluginCacheScope
import com.brycewg.asrkb.plugin.core.PluginSecretsScope
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import com.brycewg.asrkb.plugin.core.QuickJsRuntimeManager
import com.brycewg.asrkb.plugin.core.QuickJsSession
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

private const val TAG = "JsPluginExecution"
private const val PLUGIN_MEMORY_LIMIT_BYTES = 64L * 1024L * 1024L
private const val PLUGIN_EVALUATION_TIMEOUT_MILLIS = 500L
private val STRICT_JSON = Json { isLenient = false }

internal data class JsPluginHostEnvironment(
    val cacheScope: PluginCacheScope,
    val secretsScope: PluginSecretsScope,
    val profileId: String = ProviderConfigStore.DEFAULT_PROFILE_ID,
    val connectionTracker: PluginSessionConnectionTracker = PluginSessionConnectionTracker(),
    val baseClient: OkHttpClient = defaultPluginHttpClient(),
    val logSource: String = "",
    val httpLogSink: PluginHttpLogSink = PluginHttpLogSink.PRODUCTION,
    val hostLogSink: PluginHostLogSink = PluginHostLogSink.NONE,
    val maxResponseBytes: Int = PluginHttpBridge.DEFAULT_MAX_RESPONSE_BYTES
)

internal sealed interface JsPluginModeResolution {
    /** Plugin did not export `resolveMode` and declares both modes; the host chooses statically. */
    data object Undeclared : JsPluginModeResolution

    data object Batch : JsPluginModeResolution

    data object Streaming : JsPluginModeResolution
}

internal sealed interface JsPluginBatchPathResolution {
    data class Batch(
        val audioSpec: AudioEncodingSpec,
        val effectiveBatchFormat: ProviderAudioFormat
    ) : JsPluginBatchPathResolution

    /** The plugin explicitly resolved to streaming; the caller must not silently use batch. */
    data object Streaming : JsPluginBatchPathResolution
}

internal sealed interface JsPluginBatchResult {
    data class Success(val text: String) : JsPluginBatchResult

    data class Failure(
        val safeCode: String?,
        val retryable: Boolean?,
        val emptyResult: Boolean = false
    ) : JsPluginBatchResult
}

internal sealed interface JsPluginStreamRunResult {
    data object Finished : JsPluginStreamRunResult

    data object Canceled : JsPluginStreamRunResult

    data class Failed(val code: String) : JsPluginStreamRunResult
}

internal class JsPluginExecutionException(
    val code: String,
    description: String
) : Exception("$code: $description")

internal class JsPluginStreamingRequiredException : Exception("streaming_required")

/**
 * One plugin execution session.
 *
 * QuickJS creation, isolation, sandbox setup, serialized evaluation, interrupt, and native close are
 * delegated to [QuickJsRuntimeManager]/[QuickJsSession]. The SDK `host` facade is installed with
 * side-effecting APIs gated until the verified snapshot script finishes loading as a single-file
 * module (CommonJS or `export default`, no external imports). `resolveMode`, `resolveAudioSpec`,
 * `prepare`, and `recognize` all run against that same loaded plugin instance.
 *
 * Each active JS dispatcher turn is bounded by the runtime's 500ms interrupt budget, and any fatal
 * runtime failure (interrupt, cancellation, QuickJS error) terminally closes this recognizable
 * session so a closed network tracker or stale mode cache can never be reused.
 */
internal class JsPluginExecutionSession(
    private val snapshot: PluginScriptSnapshot,
    val sessionContext: AsrSessionContext,
    private val savedConfigValues: Map<String, ConfigValue>,
    val audioSession: AsrPluginAudioSession,
    private val environment: JsPluginHostEnvironment
) {
    init {
        require(sessionContext.providerId == snapshot.manifest.id.value) {
            "Session context providerId must match plugin manifest"
        }
        require(environment.profileId.isNotBlank()) { "profileId must not be blank" }
    }

    private val operationMutex = Mutex()
    private val runtimeLock = Any()
    private val closed = AtomicBoolean(false)
    private val contextJson = sessionContext.toPluginJsJson()

    @Volatile
    private var activeRuntime: ActiveRuntime? = null

    @Volatile
    private var pendingRuntime: PendingRuntime? = null

    @Volatile
    private var resolvedMode: JsPluginModeResolution? = null

    @Volatile
    private var resolvedAudioSpec: AudioEncodingSpec? = null

    val isClosed: Boolean
        get() = closed.get()

    suspend fun resolveMode(): JsPluginModeResolution {
        ensureOpen()
        resolvedMode?.let { return it }
        return runWithRuntime { runtime ->
            resolvedMode ?: run {
                val rawMode = if (runtime.hooks.hasResolveMode) {
                    invokeResolveMode(runtime)
                } else {
                    defaultModeFromCapabilities()
                }
                val compatible = validateModeCompatibility(rawMode)
                resolvedMode = compatible
                compatible
            }
        }
    }

    suspend fun resolveAudioSpec(): AudioEncodingSpec {
        ensureOpen()
        resolvedAudioSpec?.let { return it }
        return runWithRuntime { runtime ->
            resolvedAudioSpec ?: run {
                val spec = if (runtime.hooks.hasResolveAudioSpec) {
                    invokeResolveAudioSpec(runtime)
                } else {
                    snapshot.manifest.audioEncodingSpec
                }
                resolvedAudioSpec = spec
                spec
            }
        }
    }

    suspend fun resolveBatchPath(
        uploadAudioCompressionEnabled: Boolean,
        forceBatch: Boolean = false
    ): JsPluginBatchPathResolution {
        if (forceBatch) {
            if (!supportsBatchMode()) {
                throw JsPluginStreamingRequiredException()
            }
            return resolveBatchAudioPath(uploadAudioCompressionEnabled)
        }
        return when (resolveMode()) {
            JsPluginModeResolution.Streaming -> JsPluginBatchPathResolution.Streaming
            JsPluginModeResolution.Batch -> resolveBatchAudioPath(uploadAudioCompressionEnabled)
            JsPluginModeResolution.Undeclared -> {
                if (!supportsBatchMode()) {
                    throw JsPluginExecutionException(
                        "MODE_NOT_SUPPORTED",
                        "Plugin resolved mode is not supported by its manifest"
                    )
                }
                resolveBatchAudioPath(uploadAudioCompressionEnabled)
            }
        }
    }

    /**
     * Runs the single long-lived QuickJS stream evaluation for this session.
     *
     * The JS runner pumps WS/command events inside one root evaluation while the plugin's
     * callbacks stay active. Host-side cancel/finish commands are injected through
     * [requestStreamFinish]/[requestStreamCancel] and surface here as a normal result envelope
     * without competing for the session evaluation mutex.
     */
    suspend fun runStreaming(callbacks: PluginStreamCallbacks): JsPluginStreamRunResult {
        ensureOpen()
        return runWithRuntime { runtime ->
            runtime.hostBridge.setStreamCallbacks(callbacks)
            try {
                val raw = evaluatePluginScript(runtime, buildStreamSessionScript())
                parseStreamRunEnvelope(raw)
            } finally {
                runtime.hostBridge.clearStreamCallbacks()
            }
        }
    }

    internal fun activeHostBridgeOrNull(): PluginJsHostBridge? = currentActiveRuntime()?.hostBridge

    internal fun requestStreamFinish(): Boolean {
        val bridge = currentActiveRuntime()?.hostBridge ?: return false
        bridge.offerStreamCommand("finish")
        return true
    }

    internal fun requestStreamCancel() {
        val bridge = currentActiveRuntime()?.hostBridge ?: return
        bridge.offerStreamCommand("cancel")
        bridge.cancelNetwork()
    }

    internal fun noteStreamTerminalOutcome(success: Boolean, code: Int = 0, error: String = "") {
        currentActiveRuntime()?.hostBridge?.noteWsTerminalOutcome(success, code, error)
    }

    internal fun activeStreamSampleRate(): Int = resolvedAudioSpec?.streamSampleRate
        ?: snapshot.manifest.streamSampleRate

    suspend fun prepare() {
        ensureOpen()
        runWithRuntime { runtime ->
            if (runtime.prepared) return@runWithRuntime
            if (runtime.hooks.hasPrepare) {
                invokePrepare(runtime)
            }
            runtime.prepared = true
        }
    }

    suspend fun recognize(
        audioHandle: AudioHandle
    ): JsPluginBatchResult {
        ensureOpen()
        return runWithRuntime { runtime ->
            if (!runtime.hooks.hasRecognize) {
                throw JsPluginExecutionException("UNSUPPORTED_CAPABILITY", "Plugin does not implement recognize")
            }
            if (!runtime.prepared) {
                if (runtime.hooks.hasPrepare) {
                    invokePrepare(runtime)
                }
                runtime.prepared = true
            }
            invokeRecognize(runtime, audioHandle)
        }
    }

    /**
     * Terminally aborts and closes this recognizable session.
     *
     * Cancels in-flight host network/runtime work immediately before closing native QuickJS, so an
     * external close does not wait for a suspended HTTP hook to release its operation lock first.
     */
    suspend fun abort() {
        closeSession()
    }

    /**
     * Terminally closes this recognizable session and its QuickJS/host resources. Safe to call more
     * than once. Never blocks the caller thread; callers invoke it from a suspend/cleanup path.
     */
    suspend fun closeSession() {
        closed.set(true)
        resolvedMode = null
        resolvedAudioSpec = null
        withContext(NonCancellable) {
            val (runtime, pending) = synchronized(runtimeLock) {
                val active = activeRuntime?.also { activeRuntime = null }
                active to pendingRuntime
            }
            val pendingTarget = pending?.requestCancel()
            if (runtime != null) {
                closeRuntimeResources(runtime)
            }
            if (pending != null) {
                val pendingSession = pendingTarget?.second
                if (pendingSession != null) {
                    try {
                        pendingSession.close()
                    } catch (t: Throwable) {
                        logCleanupFailure("close pending QuickJS session", t)
                    }
                }
                try {
                    pending.done.await()
                } catch (t: Throwable) {
                    logCleanupFailure("await pending runtime", t)
                }
            }
        }
    }

    private suspend fun resolveBatchAudioPath(
        uploadAudioCompressionEnabled: Boolean
    ): JsPluginBatchPathResolution.Batch {
        val audioSpec = resolveAudioSpec()
        return JsPluginBatchPathResolution.Batch(
            audioSpec = audioSpec,
            effectiveBatchFormat = audioSpec.effectivePluginBatchFormat(uploadAudioCompressionEnabled)
        )
    }

    private fun supportsBatchMode(): Boolean = ProviderCapability.BATCH in snapshot.manifest.capabilities

    private fun supportsStreamingMode(): Boolean = ProviderCapability.STREAMING in snapshot.manifest.capabilities

    private fun defaultModeFromCapabilities(): JsPluginModeResolution {
        val batch = supportsBatchMode()
        val streaming = supportsStreamingMode()
        return when {
            batch && !streaming -> JsPluginModeResolution.Batch
            streaming && !batch -> JsPluginModeResolution.Streaming
            batch && streaming -> JsPluginModeResolution.Undeclared
            else -> throw JsPluginExecutionException("MODE_NOT_SUPPORTED", "Plugin manifest declares no execution mode")
        }
    }

    private fun validateModeCompatibility(mode: JsPluginModeResolution): JsPluginModeResolution {
        val compatible = when (mode) {
            JsPluginModeResolution.Batch -> supportsBatchMode()
            JsPluginModeResolution.Streaming -> supportsStreamingMode()
            JsPluginModeResolution.Undeclared -> true
        }
        if (!compatible) {
            throw JsPluginExecutionException(
                "MODE_NOT_SUPPORTED",
                "Plugin resolved mode is not supported by its manifest"
            )
        }
        return mode
    }

    private suspend fun <T> runWithRuntime(
        block: suspend (ActiveRuntime) -> T
    ): T {
        ensureOpen()
        return operationMutex.withLock {
            ensureOpen()
            val runtime = try {
                currentActiveRuntime() ?: createRuntimeLocked()
            } catch (t: Throwable) {
                markSessionTerminated(null)
                throw t
            }
            try {
                val result = block(runtime)
                if (closed.get()) {
                    throw JsPluginExecutionException("PLUGIN_CLOSED", "Plugin session is closed")
                }
                result
            } catch (e: CancellationException) {
                terminateRuntime(runtime)
                throw e
            } catch (e: QuickJsInterruptedException) {
                terminateRuntime(runtime)
                throw JsPluginExecutionException("PLUGIN_TIMEOUT", "Plugin operation timed out")
            } catch (e: QuickJsException) {
                terminateRuntime(runtime)
                throw JsPluginExecutionException("PLUGIN_EXECUTION_FAILED", "Plugin execution failed")
            } catch (e: JsPluginExecutionException) {
                if (runtime.quickJsSession.isClosed) {
                    terminateRuntime(runtime)
                }
                throw e
            } catch (e: Throwable) {
                terminateRuntime(runtime)
                throw JsPluginExecutionException("PLUGIN_EXECUTION_FAILED", "Plugin execution failed")
            }
        }
    }

    private suspend fun createRuntimeLocked(): ActiveRuntime {
        val pending = PendingRuntime()
        val registered = synchronized(runtimeLock) {
            if (closed.get()) {
                false
            } else {
                pendingRuntime = pending
                true
            }
        }
        if (!registered) throw closedException()
        var bridge: PluginJsHostBridge? = null
        var quickJsSession: QuickJsSession? = null
        try {
            if (pending.isCanceled()) throw closedException()
            val createdBridge = PluginJsHostBridge(
                manifest = snapshot.manifest,
                savedConfigValues = savedConfigValues,
                audioHandles = audioSession,
                cacheScope = environment.cacheScope,
                secretsScope = environment.secretsScope,
                profileId = environment.profileId,
                connectionTracker = environment.connectionTracker,
                maxResponseBytes = environment.maxResponseBytes,
                baseClient = environment.baseClient,
                logSource = environment.logSource,
                httpLogSink = environment.httpLogSink,
                hostLogSink = environment.hostLogSink,
                initiallyActive = false,
                streamSampleRateProvider = {
                    activeStreamSampleRate()
                }
            )
            bridge = createdBridge
            pending.attachBridge(createdBridge)
            val manager = QuickJsRuntimeManager(
                evaluationTimeoutMillis = PLUGIN_EVALUATION_TIMEOUT_MILLIS,
                memoryLimitBytes = PLUGIN_MEMORY_LIMIT_BYTES,
                configureSandbox = { quickJs -> createdBridge.install(quickJs) },
                createModuleLoader = { asrPluginModuleLoader(snapshot.scriptSource) }
            )
            if (pending.isCanceled()) throw closedException()
            val session = try {
                manager.borrow(
                    providerId = snapshot.manifest.id.value,
                    pluginVersion = snapshot.version,
                    onCancel = { createdBridge.cancelAll() }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: QuickJsInterruptedException) {
                throw JsPluginExecutionException("PLUGIN_LOAD_TIMEOUT", "Plugin load timed out")
            } catch (e: QuickJsException) {
                throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")
            } catch (e: JsPluginExecutionException) {
                throw e
            } catch (_: Throwable) {
                throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")
            }
            quickJsSession = session
            if (pending.attachQuickJsSession(session)) {
                throw closedException()
            }
            if (pending.isCanceled()) throw closedException()
            val envelopeJson = try {
                session.evaluate<String>(
                    code = LOAD_PLUGIN_SCRIPT,
                    filename = ASR_PLUGIN_LOAD_FILENAME,
                    asModule = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: QuickJsInterruptedException) {
                throw JsPluginExecutionException("PLUGIN_LOAD_TIMEOUT", "Plugin load timed out")
            } catch (e: QuickJsException) {
                throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")
            } catch (e: JsPluginExecutionException) {
                throw e
            } catch (_: Throwable) {
                throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")
            }
            val hooks = parseLoadEnvelope(envelopeJson)
            validateLoadedCapabilities(hooks)
            if (pending.isCanceled() || closed.get()) throw closedException()
            createdBridge.activate()
            val runtime = ActiveRuntime(
                quickJsSession = session,
                hostBridge = createdBridge,
                hooks = hooks
            )
            val published = synchronized(runtimeLock) {
                if (pendingRuntime === pending) pendingRuntime = null
                if (closed.get() || pending.isCanceled()) {
                    false
                } else {
                    activeRuntime = runtime
                    true
                }
            }
            if (!published) {
                closeRuntimeResources(runtime)
                throw closedException()
            }
            return runtime
        } catch (t: Throwable) {
            val session = quickJsSession
            if (session != null) {
                try {
                    session.close()
                } catch (closeError: Throwable) {
                    logCleanupFailure("close session", closeError)
                }
            }
            try {
                bridge?.cancelAll()
            } catch (cancelError: Throwable) {
                logCleanupFailure("cancel host", cancelError)
            }
            if (t !is CancellationException && (pending.isCanceled() || closed.get())) {
                throw closedException()
            }
            throw t
        } finally {
            synchronized(runtimeLock) {
                if (pendingRuntime === pending) pendingRuntime = null
            }
            pending.clear()
            pending.done.complete(Unit)
        }
    }

    private fun closedException(): JsPluginExecutionException = JsPluginExecutionException(
        "PLUGIN_CLOSED",
        "Plugin session is closed"
    )

    private fun currentActiveRuntime(): ActiveRuntime? = synchronized(runtimeLock) { activeRuntime }

    private fun markSessionTerminated(runtime: ActiveRuntime?) {
        closed.set(true)
        resolvedMode = null
        resolvedAudioSpec = null
        synchronized(runtimeLock) {
            if (runtime == null || activeRuntime === runtime) activeRuntime = null
        }
    }

    private suspend fun terminateRuntime(runtime: ActiveRuntime) {
        markSessionTerminated(runtime)
        withContext(NonCancellable) {
            closeRuntimeResources(runtime)
        }
    }

    private suspend fun closeRuntimeResources(runtime: ActiveRuntime) {
        try {
            runtime.quickJsSession.close()
        } catch (t: Throwable) {
            logCleanupFailure("close QuickJS session", t)
        } finally {
            try {
                runtime.hostBridge.cancelAll()
            } catch (t: Throwable) {
                logCleanupFailure("cancel plugin host", t)
            }
        }
    }

    private fun validateLoadedCapabilities(hooks: PluginHooks) {
        val capabilities = snapshot.manifest.capabilities
        val declaresBatch = ProviderCapability.BATCH in capabilities
        val declaresStreaming = ProviderCapability.STREAMING in capabilities
        if (
            declaresBatch != hooks.hasRecognize ||
            declaresStreaming != hooks.hasCreateStreamSession ||
            (snapshot.manifest.hotwordSync != null && !hooks.hasSyncHotwords) ||
            (!hooks.hasRecognize && !hooks.hasCreateStreamSession)
        ) {
            throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin export does not match manifest")
        }
    }

    private suspend fun invokeResolveMode(runtime: ActiveRuntime): JsPluginModeResolution {
        val raw = evaluatePluginScript(runtime, buildResolveModeScript())
        val envelope = parseEnvelope(raw, "INVALID_RESPONSE")
        if (!envelope.requireOk()) {
            throwHookFailure(
                code = envelope.envelopeCode(),
                defaultCode = "PLUGIN_EXECUTION_FAILED",
                defaultDescription = "Plugin mode resolution failed"
            )
        }
        val value = envelope.requireString("value")
        return when (value) {
            "batch" -> JsPluginModeResolution.Batch
            "streaming" -> JsPluginModeResolution.Streaming
            else -> throw JsPluginExecutionException("INVALID_MODE", "Plugin returned an invalid mode")
        }
    }

    private suspend fun invokeResolveAudioSpec(runtime: ActiveRuntime): AudioEncodingSpec {
        val raw = evaluatePluginScript(runtime, buildResolveAudioSpecScript())
        val envelope = parseEnvelope(raw, "INVALID_AUDIO_SPEC")
        if (!envelope.requireOk()) {
            throwHookFailure(
                code = envelope.envelopeCode(),
                defaultCode = "INVALID_AUDIO_SPEC",
                defaultDescription = "Plugin returned an invalid audio spec"
            )
        }
        val spec = envelope["spec"] as? JsonObject
            ?: throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        val base = snapshot.manifest.audioEncodingSpec
        val batchFormat = spec.optionalAudioString("batchFormat")?.let(::parseAudioFormat)
            ?: base.batchFormat
        val compressedBatchFormat = spec.optionalAudioString("compressedBatchFormat")?.let(::parseAudioFormat)
        val streamSampleRate = spec.optionalAudioInt("streamSampleRate")?.let { rate ->
            if (rate != 16_000 && rate != 24_000) {
                throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an unsupported stream sample rate")
            }
            rate
        } ?: base.streamSampleRate
        return AudioEncodingSpec(
            batchFormat = batchFormat,
            compressedBatchFormat = compressedBatchFormat,
            streamSampleRate = streamSampleRate,
            streamFrameMs = base.streamFrameMs
        )
    }

    private fun parseAudioFormat(raw: String): ProviderAudioFormat = ProviderAudioFormat.entries.firstOrNull { it.wireName == raw }
        ?: throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an unsupported audio format")

    private suspend fun invokePrepare(runtime: ActiveRuntime) {
        val raw = evaluatePluginScript(runtime, buildPrepareScript())
        val envelope = parseEnvelope(raw, "INVALID_RESPONSE")
        if (!envelope.requireOk()) {
            throwHookFailure(
                code = envelope.envelopeCode(),
                defaultCode = "PREPARE_FAILED",
                defaultDescription = "Plugin prepare failed"
            )
        }
    }

    private suspend fun invokeRecognize(runtime: ActiveRuntime, audioHandle: AudioHandle): JsPluginBatchResult {
        val raw = evaluatePluginScript(runtime, buildRecognizeScript(audioHandle))
        val envelope = parseEnvelope(raw, "INVALID_RESPONSE")
        if (!envelope.requireOk()) {
            throwHookFailure(
                code = envelope.envelopeCode(),
                defaultCode = "PLUGIN_EXECUTION_FAILED",
                defaultDescription = "Plugin execution failed"
            )
        }
        val result = envelope["result"] as? JsonObject
            ?: throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        val text = result.optionalResultString("text")
        val errorObject = result["error"] as? JsonObject
        if (errorObject != null) {
            val rawCode = errorObject["code"]?.let(::decodeBusinessCode)
            val retryable = errorObject.optionalResultBoolean("retryable")
            return JsPluginBatchResult.Failure(
                safeCode = ApiLogRecorder.sanitizePluginBusinessCode(
                    code = rawCode,
                    redactErrorBody = snapshot.manifest.logRedaction.redactErrorBody
                ),
                retryable = retryable
            )
        }
        if (text != null) {
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) return JsPluginBatchResult.Success(trimmed)
            if (sessionContext.voiceEditSourceText != null) return JsPluginBatchResult.Success("")
        }
        return JsPluginBatchResult.Failure(safeCode = null, retryable = null, emptyResult = true)
    }

    private suspend fun evaluatePluginScript(runtime: ActiveRuntime, script: String): String = runtime.quickJsSession.evaluate(
        code = script,
        filename = "plugin_hook_eval.js",
        asModule = false
    )

    private fun decodeBusinessCode(element: JsonElement): Any? = when (element) {
        is JsonPrimitive -> if (element.isString) {
            element.content
        } else {
            element.content.toLongOrNull() ?: element.content.toDoubleOrNull()
        }
        else -> null
    }

    private fun throwHookFailure(code: String?, defaultCode: String, defaultDescription: String): Nothing {
        if (code == "INVALID_MODE") {
            throw JsPluginExecutionException("INVALID_MODE", "Plugin returned an invalid mode")
        }
        if (code == "INVALID_AUDIO_SPEC") {
            throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        }
        if (code == "MODE_NOT_SUPPORTED") {
            throw JsPluginExecutionException(
                "MODE_NOT_SUPPORTED",
                "Plugin resolved mode is not supported by its manifest"
            )
        }
        if (code == "INVALID_RESPONSE") {
            throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        }
        val knownDescription = code?.let(KNOWN_HOST_ERROR_DESCRIPTIONS::get)
        if (code != null && knownDescription != null) {
            throw JsPluginExecutionException(code, knownDescription)
        }
        throw JsPluginExecutionException(defaultCode, defaultDescription)
    }

    private fun parseLoadEnvelope(raw: String): PluginHooks {
        val envelope = parseEnvelope(raw, "PLUGIN_LOAD_FAILED", "Plugin failed to load")
        if (!envelope.requireOk("PLUGIN_LOAD_FAILED", "Plugin failed to load")) {
            throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")
        }
        return PluginHooks(
            hasRecognize = envelope.requireLoadBoolean("hasRecognize"),
            hasCreateStreamSession = envelope.requireLoadBoolean("hasCreateStreamSession"),
            hasPrepare = envelope.requireLoadBoolean("hasPrepare"),
            hasResolveMode = envelope.requireLoadBoolean("hasResolveMode"),
            hasResolveAudioSpec = envelope.requireLoadBoolean("hasResolveAudioSpec"),
            hasSyncHotwords = envelope.requireLoadBoolean("hasSyncHotwords")
        )
    }

    private fun parseEnvelope(
        raw: String,
        invalidCode: String,
        invalidDescription: String = "Invalid plugin response"
    ): JsonObject {
        val parsed = try {
            STRICT_JSON.parseToJsonElement(raw)
        } catch (_: Exception) {
            throw JsPluginExecutionException(invalidCode, invalidDescription)
        }
        return parsed as? JsonObject ?: throw JsPluginExecutionException(invalidCode, invalidDescription)
    }

    private fun parseStreamRunEnvelope(raw: String): JsPluginStreamRunResult {
        val envelope = parseEnvelope(raw, "INVALID_RESPONSE", "Invalid plugin stream response")
        if (!envelope.requireOk("INVALID_RESPONSE", "Invalid plugin stream response")) {
            val code = (envelope["code"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.takeIf { it.isNotBlank() }
                ?.take(64)
                ?: "PLUGIN_EXECUTION_FAILED"
            return JsPluginStreamRunResult.Failed(code)
        }
        val canceled = (envelope["canceled"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.content == "true"
        return if (canceled) {
            JsPluginStreamRunResult.Canceled
        } else {
            JsPluginStreamRunResult.Finished
        }
    }

    private fun JsonObject.requireOk(
        invalidCode: String = "INVALID_RESPONSE",
        invalidDescription: String = "Invalid plugin response"
    ): Boolean {
        val value = this["ok"] as? JsonPrimitive
        if (value == null || value.isString) {
            throw JsPluginExecutionException(invalidCode, invalidDescription)
        }
        return when (value.content) {
            "true" -> true
            "false" -> false
            else -> throw JsPluginExecutionException(invalidCode, invalidDescription)
        }
    }

    private fun JsonObject.envelopeCode(): String? {
        val value = this["code"] as? JsonPrimitive ?: return null
        if (!value.isString) return null
        return value.content
    }

    private fun JsonObject.requireString(key: String): String {
        val value = this[key] as? JsonPrimitive
        if (value == null || !value.isString) {
            throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        }
        return value.content
    }

    private fun JsonObject.optionalAudioString(key: String): String? {
        if (!containsKey(key)) return null
        val value = this[key]
        if (value === JsonNull) return null
        val primitive = value as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        }
        return primitive.content
    }

    private fun JsonObject.optionalAudioInt(key: String): Int? {
        if (!containsKey(key)) return null
        val primitive = this[key] as? JsonPrimitive
        if (primitive == null || primitive.isString) {
            throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        }
        val value = primitive.content.toLongOrNull()
            ?: throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) {
            throw JsPluginExecutionException("INVALID_AUDIO_SPEC", "Plugin returned an invalid audio spec")
        }
        return value.toInt()
    }

    private fun JsonObject.optionalResultString(key: String): String? {
        if (!containsKey(key)) return null
        val primitive = this[key] as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        }
        return primitive.content
    }

    private fun JsonObject.optionalResultBoolean(key: String): Boolean? {
        if (!containsKey(key)) return null
        val primitive = this[key] as? JsonPrimitive
        if (primitive == null || primitive.isString) {
            throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        }
        return when (primitive.content) {
            "true" -> true
            "false" -> false
            else -> throw JsPluginExecutionException("INVALID_RESPONSE", "Invalid plugin response")
        }
    }

    private fun JsonObject.requireLoadBoolean(key: String): Boolean = optionalResultBoolean(key)
        ?: throw JsPluginExecutionException("PLUGIN_LOAD_FAILED", "Plugin failed to load")

    private fun ensureOpen() {
        if (closed.get()) throw JsPluginExecutionException("PLUGIN_CLOSED", "Plugin session is closed")
    }

    private fun logCleanupFailure(stage: String, t: Throwable) {
        Log.w(TAG, "Plugin runtime $stage failed: ${t.javaClass.simpleName}")
    }

    private fun buildStreamSessionScript(): String = buildString {
        appendLine("await (async () => {")
        appendLine("  const __runner = globalThis.__bibi_plugin_stream_runner__;")
        appendLine("  if (__runner === null || typeof __runner !== \"object\" || typeof __runner.run !== \"function\") {")
        appendLine("    return JSON.stringify({ ok: false, code: \"HOST_ERROR\" });")
        appendLine("  }")
        appendLine("  return await __runner.run(" + JsJsonString.of(contextJson) + ");")
        appendLine("})()")
    }.trimEnd()

    private fun buildResolveModeScript(): String = buildString {
        appendLine("await (async () => {")
        appendWrapperPrelude()
        appendLine("  let __result;")
        appendLine("  try {")
        appendLine("    __result = await __exported.resolveMode.call(__exported, __ctx);")
        appendLine("  } catch (__e) {")
        appendLine("    return __jsonStringify({ ok: false, code: __safeCode(__e) });")
        appendLine("  }")
        appendLine("  if (__result !== \"batch\" && __result !== \"streaming\") {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_MODE\" });")
        appendLine("  }")
        appendLine("  return __jsonStringify({ ok: true, value: __result });")
        appendLine("})()")
    }.trimEnd()

    private fun buildResolveAudioSpecScript(): String = buildString {
        appendLine("await (async () => {")
        appendWrapperPrelude()
        appendLine("  let __result;")
        appendLine("  try {")
        appendLine("    __result = await __exported.resolveAudioSpec.call(__exported, __ctx);")
        appendLine("  } catch (__e) {")
        appendLine("    return __jsonStringify({ ok: false, code: __safeCode(__e) });")
        appendLine("  }")
        appendLine("  if (__result === null || typeof __result !== \"object\" || Array.isArray(__result)) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_AUDIO_SPEC\" });")
        appendLine("  }")
        appendLine("  const __hasOwn = Object.prototype.hasOwnProperty;")
        appendLine("  const __spec = {};")
        appendLine("  try {")
        appendLine("    if (__hasOwn.call(__result, \"batchFormat\") && __result.batchFormat !== undefined) {")
        appendLine("      if (typeof __result.batchFormat !== \"string\") {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_AUDIO_SPEC\" });")
        appendLine("      }")
        appendLine("      __spec.batchFormat = __result.batchFormat;")
        appendLine("    }")
        appendLine("    if (__hasOwn.call(__result, \"compressedBatchFormat\") && __result.compressedBatchFormat !== undefined) {")
        appendLine("      if (typeof __result.compressedBatchFormat !== \"string\") {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_AUDIO_SPEC\" });")
        appendLine("      }")
        appendLine("      __spec.compressedBatchFormat = __result.compressedBatchFormat;")
        appendLine("    }")
        appendLine("    if (__hasOwn.call(__result, \"streamSampleRate\") && __result.streamSampleRate !== undefined) {")
        appendLine("      const __rate = __result.streamSampleRate;")
        appendLine("      if (typeof __rate !== \"number\" || !Number.isInteger(__rate)) {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_AUDIO_SPEC\" });")
        appendLine("      }")
        appendLine("      __spec.streamSampleRate = __rate;")
        appendLine("    }")
        appendLine("  } catch (_) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_AUDIO_SPEC\" });")
        appendLine("  }")
        appendLine("  return __jsonStringify({ ok: true, spec: __spec });")
        appendLine("})()")
    }.trimEnd()

    private fun buildPrepareScript(): String = buildString {
        appendLine("await (async () => {")
        appendWrapperPrelude()
        appendLine("  try {")
        appendLine("    await __exported.prepare.call(__exported, __ctx);")
        appendLine("  } catch (__e) {")
        appendLine("    return __jsonStringify({ ok: false, code: __safeCode(__e) });")
        appendLine("  }")
        appendLine("  return __jsonStringify({ ok: true });")
        appendLine("})()")
    }.trimEnd()

    private fun buildRecognizeScript(audioHandle: AudioHandle): String = buildString {
        appendLine("await (async () => {")
        appendWrapperPrelude()
        appendLine("  const __audio = JSON.parse(${JsJsonString.of(audioHandle.toPluginJsJson())});")
        appendLine("  __deepFreeze(__audio);")
        appendLine("  let __result;")
        appendLine("  try {")
        appendLine("    __result = await __exported.recognize.call(__exported, __audio, __ctx);")
        appendLine("  } catch (__e) {")
        appendLine("    return __jsonStringify({ ok: false, code: __safeCode(__e) });")
        appendLine("  }")
        appendLine("  if (__result === null || typeof __result !== \"object\" || Array.isArray(__result)) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("  }")
        appendLine("  const __hasOwn = Object.prototype.hasOwnProperty;")
        appendLine("  const __out = {};")
        appendLine("  try {")
        appendLine("    if (__hasOwn.call(__result, \"text\")) {")
        appendLine("      if (typeof __result.text !== \"string\") {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("      }")
        appendLine("      __out.text = __result.text;")
        appendLine("    }")
        appendLine("    if (__hasOwn.call(__result, \"error\") && __result.error !== undefined && __result.error !== null) {")
        appendLine("      const __error = __result.error;")
        appendLine("      if (typeof __error !== \"object\" || Array.isArray(__error)) {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("      }")
        appendLine("      if (typeof __error.message !== \"string\") {")
        appendLine("        return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("      }")
        appendLine("      const __errorOut = {};")
        appendLine("      if (__error.code !== undefined && __error.code !== null) {")
        appendLine("        if (typeof __error.code !== \"string\" && typeof __error.code !== \"number\") {")
        appendLine("          return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("        }")
        appendLine("        if (typeof __error.code === \"number\" && !Number.isFinite(__error.code)) {")
        appendLine("          return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("        }")
        appendLine("        __errorOut.code = __error.code;")
        appendLine("      }")
        appendLine("      if (__hasOwn.call(__error, \"retryable\") && __error.retryable !== undefined) {")
        appendLine("        if (typeof __error.retryable !== \"boolean\") {")
        appendLine("          return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("        }")
        appendLine("        __errorOut.retryable = __error.retryable;")
        appendLine("      }")
        appendLine("      __out.error = __errorOut;")
        appendLine("    }")
        appendLine("  } catch (_) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("  }")
        appendLine("  return __jsonStringify({ ok: true, result: __out });")
        appendLine("})()")
    }.trimEnd()

    private fun StringBuilder.appendWrapperPrelude() {
        appendLine("  \"use strict\";")
        appendLine("  const __exported = globalThis.__bibi_asr_plugin_export__;")
        appendLine("  const __jsonStringify = JSON.stringify;")
        appendLine("  const __ctx = JSON.parse(${JsJsonString.of(contextJson)});")
        appendLine("  const __objectFreeze = Object.freeze;")
        appendLine("  const __objectKeys = Object.keys;")
        appendLine("  function __deepFreeze(__value) {")
        appendLine("    if (__value === null || typeof __value !== \"object\") return __value;")
        appendLine("    __objectFreeze(__value);")
        appendLine("    const __keys = __objectKeys(__value);")
        appendLine("    for (let __index = 0; __index < __keys.length; __index++) {")
        appendLine("      __deepFreeze(__value[__keys[__index]]);")
        appendLine("    }")
        appendLine("    return __value;")
        appendLine("  }")
        appendLine("  __deepFreeze(__ctx);")
        appendLine("  function __safeCode(__error) {")
        appendLine("    try {")
        appendLine("      if (!__error || typeof __error !== \"object\") return null;")
        appendLine("      const __code = __error.code;")
        appendLine("      if (typeof __code === \"string\") return __code.slice(0, 64);")
        appendLine("      if (typeof __code === \"number\" && Number.isFinite(__code)) return String(__code);")
        appendLine("    } catch (_) {")
        appendLine("    }")
        appendLine("    return null;")
        appendLine("  }")
    }

    private class ActiveRuntime(
        val quickJsSession: QuickJsSession,
        val hostBridge: PluginJsHostBridge,
        val hooks: PluginHooks
    ) {
        var prepared: Boolean = false
    }

    /** 首次加载尚未 publish 时的可取消占位，保证 closeSession 不会提前返回。 */
    private class PendingRuntime {
        private val lock = Any()
        private var canceled = false
        private var bridge: PluginJsHostBridge? = null
        private var quickJsSession: QuickJsSession? = null
        val done = CompletableDeferred<Unit>()

        fun isCanceled(): Boolean = synchronized(lock) { canceled }

        fun attachBridge(value: PluginJsHostBridge) {
            val cancelNow = synchronized(lock) {
                bridge = value
                canceled
            }
            if (cancelNow) value.cancelAll()
        }

        fun attachQuickJsSession(value: QuickJsSession): Boolean = synchronized(lock) {
            quickJsSession = value
            canceled
        }

        fun requestCancel(): Pair<PluginJsHostBridge?, QuickJsSession?> {
            val target = synchronized(lock) {
                canceled = true
                bridge to quickJsSession
            }
            target.first?.cancelAll()
            return target
        }

        fun clear() = synchronized(lock) {
            bridge = null
            quickJsSession = null
        }
    }

    private data class PluginHooks(
        val hasRecognize: Boolean,
        val hasCreateStreamSession: Boolean,
        val hasPrepare: Boolean,
        val hasResolveMode: Boolean,
        val hasResolveAudioSpec: Boolean,
        val hasSyncHotwords: Boolean
    )

    private companion object {
        val KNOWN_HOST_ERROR_DESCRIPTIONS = mapOf(
            "DOMAIN_NOT_ALLOWED" to "Request host is not allowed by plugin manifest",
            "INVALID_URL" to "Invalid HTTP(S) URL",
            "INVALID_REQUEST" to "Invalid HTTP request options",
            "RESPONSE_TOO_LARGE" to "Response body exceeds the maximum allowed size",
            "CANCELED" to "HTTP request canceled",
            "INVALID_AUDIO_HANDLE" to "AudioHandle is not valid for this session",
            "SECRET_FIELD_NOT_ALLOWED" to "Secret field is not available in this session",
            "SECRET_KEY_NOT_ALLOWED" to "Secret key is not allowed",
            "NO_AVAILABLE_SECRET_KEY" to "No available API key",
            "GZIP_LIMIT_EXCEEDED" to "Gzip decompressed output exceeds the host limit",
            "CODEC_ERROR" to "Invalid compressed data",
            "TIMEOUT" to "Network request timed out",
            "NETWORK_ERROR" to "Network request failed",
            "INVALID_ARGUMENT" to "Invalid argument",
            "INVALID_JSON" to "Response body is not valid JSON",
            "HOST_ERROR" to "Plugin host operation failed"
        )
    }
}

private fun AudioHandle.toPluginJsJson(): String = buildJsonObject {
    put("handleId", handleId)
    put("byteLength", byteLength)
    put("durationMs", durationMs)
    put("format", format.wireName)
    put("mimeType", mimeType)
    put("fileName", fileName)
}.toString()

private object JsJsonString {
    fun of(json: String): String = JsonPrimitive(json).toString()
}

private val LOAD_PLUGIN_SCRIPT: String = """
await (async () => {
    $ASR_PLUGIN_EXPORT_LOAD_SNIPPET
    const __jsonStringify = JSON.stringify;
    const __exported = __bibiExported;
    if (__exported === null || (typeof __exported !== "object" && typeof __exported !== "function")) {
        return __jsonStringify({ ok: false, code: "INVALID_EXPORT" });
    }
    const __hookNames = ["recognize", "createStreamSession", "prepare", "resolveMode", "resolveAudioSpec", "syncHotwords"];
    const __hookStates = {};
    for (let __i = 0; __i < __hookNames.length; __i++) {
        const __name = __hookNames[__i];
        let __value;
        try {
            __value = __exported[__name];
        } catch (_) {
            return __jsonStringify({ ok: false, code: "INVALID_HOOK" });
        }
        if (__value === undefined) {
            __hookStates[__name] = false;
        } else if (typeof __value === "function") {
            __hookStates[__name] = true;
        } else {
            return __jsonStringify({ ok: false, code: "INVALID_HOOK" });
        }
    }
    try {
        Object.defineProperty(globalThis, "__bibi_asr_plugin_export__", {
            value: __exported,
            writable: false,
            enumerable: false,
            configurable: false
        });
    } catch (_) {
        return __jsonStringify({ ok: false, code: "LOAD_FAILED" });
    }
    return __jsonStringify({
        ok: true,
        hasRecognize: __hookStates.recognize,
        hasCreateStreamSession: __hookStates.createStreamSession,
        hasPrepare: __hookStates.prepare,
        hasResolveMode: __hookStates.resolveMode,
        hasResolveAudioSpec: __hookStates.resolveAudioSpec,
        hasSyncHotwords: __hookStates.syncHotwords
    });
})()
""".trimIndent()
