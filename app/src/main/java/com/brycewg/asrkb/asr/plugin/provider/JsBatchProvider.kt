// Wraps a validated JS plugin snapshot as an AsrProvider and exposes the explicit registration seam.
package com.brycewg.asrkb.asr.plugin.provider

import android.content.Context
import com.brycewg.asrkb.asr.GenericPushFileAsrAdapter
import com.brycewg.asrkb.asr.NonStreamingChunkResultCollector
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.createNonStreamingChunkResultCollector
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.JsPluginHostEnvironment
import com.brycewg.asrkb.asr.plugin.PluginScriptRegistrationMetadata
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.plugin.bridge.PluginHostLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpBridge
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpLogSink
import com.brycewg.asrkb.asr.plugin.bridge.defaultPluginHttpClient
import com.brycewg.asrkb.asr.provider.AsrProvider
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderAvailabilityRequest
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.supportsJsExecution
import com.brycewg.asrkb.plugin.core.PluginCacheScope
import com.brycewg.asrkb.plugin.core.PluginSecretsScope
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

internal data class JsProviderActiveProfile(
    val profileId: String,
    val rawValues: Map<String, ConfigValue>
)

/** Reads the active persisted profile off the main thread and keeps raw values for host auth. */
internal suspend fun loadActiveProviderProfile(
    context: Context,
    providerId: ProviderId
): JsProviderActiveProfile = withContext(Dispatchers.IO) {
    val store = ProviderConfigStore(context)
    val active = store.read(providerId)?.activeProfile
    JsProviderActiveProfile(
        profileId = active?.id ?: ProviderConfigStore.DEFAULT_PROFILE_ID,
        rawValues = active?.values?.toMap() ?: emptyMap()
    )
}

/**
 * Process-shared plugin scopes plus per-recording bridge wiring.
 *
 * Cache and secrets rotation state live for the process lifetime; every recording session gets a
 * fresh [PluginSessionConnectionTracker] so one cancellation never poisons later recordings.
 */
internal data class JsPluginProviderEnvironment(
    val cacheScope: PluginCacheScope = PluginCacheScope(),
    val secretsScope: PluginSecretsScope = PluginSecretsScope(),
    val baseClient: OkHttpClient = defaultPluginHttpClient(),
    val maxResponseBytes: Int = PluginHttpBridge.DEFAULT_MAX_RESPONSE_BYTES,
    val logSource: String = "",
    val httpLogSink: PluginHttpLogSink = PluginHttpLogSink.PRODUCTION,
    val hostLogSink: PluginHostLogSink = PluginHostLogSink.NONE
) {
    fun newSessionEnvironment(profileId: String): JsPluginHostEnvironment = JsPluginHostEnvironment(
        cacheScope = cacheScope,
        secretsScope = secretsScope,
        profileId = profileId,
        connectionTracker = PluginSessionConnectionTracker(),
        baseClient = baseClient,
        logSource = logSource,
        httpLogSink = httpLogSink,
        hostLogSink = hostLogSink,
        maxResponseBytes = maxResponseBytes
    )
}

internal class JsBatchProvider internal constructor(
    val metadata: PluginScriptRegistrationMetadata,
    private val snapshotLoader: suspend () -> PluginScriptSnapshot,
    environment: JsPluginProviderEnvironment? = null,
    private val profileLoader: suspend (Context, ProviderId) -> JsProviderActiveProfile = ::loadActiveProviderProfile
) : AsrProvider {
    constructor(
        snapshot: PluginScriptSnapshot,
        environment: JsPluginProviderEnvironment? = null,
        profileLoader: suspend (Context, ProviderId) -> JsProviderActiveProfile = ::loadActiveProviderProfile
    ) : this(
        metadata = registrationMetadataFromSnapshot(snapshot),
        snapshotLoader = { snapshot },
        environment = environment,
        profileLoader = profileLoader
    )

    // Metadata-only registration must not build the OkHttp client or touch any startup runtime state.
    private val resolvedEnvironment: JsPluginProviderEnvironment by lazy {
        environment ?: JsPluginProviderEnvironment()
    }

    init {
        require(metadata.providerId == metadata.manifest.id) {
            "Plugin metadata provider id does not match its manifest"
        }
    }

    override val descriptor: ProviderDescriptor = metadata.manifest.toJsProviderDescriptor(
        source = metadata.source,
        hasBuiltinBaseline = metadata.hasBuiltinBaseline
    )

    private val supportsExecution: Boolean = descriptor.supportsJsExecution
    private val supportsBatch: Boolean = ProviderCapability.BATCH in metadata.manifest.capabilities
    private val supportsStreaming: Boolean = ProviderCapability.STREAMING in metadata.manifest.capabilities

    override fun isAvailable(request: ProviderAvailabilityRequest): Boolean = request.providerId == descriptor.id && supportsExecution

    override fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? {
        if (!canCreateEngine(request) || !supportsBatch) return null
        val prefs = Prefs(request.context)
        return newRecognizer(
            request = request,
            listener = request.listener,
            onRequestDuration = request.onRequestDuration,
            uploadAudioCompressionEnabled = prefs.uploadAudioCompressionEnabled
        )
    }

    override fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine? {
        if (!canCreateEngine(request)) return null
        val prefs = Prefs(request.context)
        if (!supportsStreaming) {
            val collector = createNonStreamingChunkResultCollector(
                context = request.context,
                listener = request.listener,
                onRequestDuration = request.onRequestDuration
            )
            val adapter = createAdapter(request, prefs, collector)
            return if (request.externalPcm) {
                adapter
            } else {
                JsBatchDirectMicrophoneEngine(
                    context = request.context,
                    scope = request.scope,
                    prefs = prefs,
                    adapter = adapter,
                    progressiveResults = collector
                )
            }
        }
        return JsStreamingAsrEngine(
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            providerId = descriptor.id,
            manifest = metadata.manifest,
            snapshotLoader = { resolveSnapshot() },
            profileLoader = profileLoader,
            environment = resolvedEnvironment,
            request = request,
            externalPcmMode = request.externalPcm,
            uploadAudioCompressionEnabled = prefs.uploadAudioCompressionEnabled,
            applyAudioPreprocess = request.applyAudioPreprocess,
            forceBatch = request.forceBatch,
            onRequestDuration = request.onRequestDuration
        )
    }

    private fun canCreateEngine(request: ProviderEngineRequest): Boolean = request.providerId == descriptor.id && supportsExecution

    private fun createAdapter(
        request: ProviderEngineRequest,
        prefs: Prefs,
        collector: NonStreamingChunkResultCollector
    ): GenericPushFileAsrAdapter {
        val recognizer = newRecognizer(
            request = request,
            listener = collector,
            onRequestDuration = null,
            uploadAudioCompressionEnabled = prefs.uploadAudioCompressionEnabled
        )
        return GenericPushFileAsrAdapter(
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            recognizer = recognizer,
            applyAudioPreprocess = request.applyAudioPreprocess,
            progressiveResults = collector
        )
    }

    private fun newRecognizer(
        request: ProviderEngineRequest,
        listener: StreamingAsrEngine.Listener,
        onRequestDuration: ((Long) -> Unit)?,
        uploadAudioCompressionEnabled: Boolean
    ): JsBatchProviderRecognizer = JsBatchProviderRecognizer(
        context = request.context,
        providerId = descriptor.id,
        manifest = metadata.manifest,
        snapshotLoader = { resolveSnapshot() },
        request = request,
        listener = listener,
        onRequestDuration = onRequestDuration,
        environment = resolvedEnvironment,
        profileLoader = profileLoader,
        uploadAudioCompressionEnabled = uploadAudioCompressionEnabled
    )

    private suspend fun resolveSnapshot(): PluginScriptSnapshot {
        val loaded = snapshotLoader()
        require(loaded.providerId == descriptor.id) {
            "Plugin snapshot provider id does not match its provider"
        }
        require(
            loaded.source == metadata.source &&
                loaded.version == metadata.version &&
                loaded.scriptRef == metadata.scriptRef &&
                loaded.scriptSha256 == metadata.scriptSha256 &&
                loaded.manifest == metadata.manifest
        ) {
            "Plugin snapshot does not match the registered metadata"
        }
        return loaded
    }
}

private fun registrationMetadataFromSnapshot(snapshot: PluginScriptSnapshot): PluginScriptRegistrationMetadata {
    require(snapshot.providerId == snapshot.manifest.id) {
        "Plugin snapshot provider id does not match its manifest"
    }
    return PluginScriptRegistrationMetadata(
        providerId = snapshot.providerId,
        source = snapshot.source,
        version = snapshot.version,
        manifest = snapshot.manifest,
        hasBuiltinBaseline = snapshot.source == ProviderSource.JS_BUILTIN ||
            AsrProviderRegistry.hasBuiltinBaseline(snapshot.providerId),
        scriptRef = snapshot.scriptRef,
        scriptSha256 = snapshot.scriptSha256
    )
}

internal fun AsrPluginManifest.toJsProviderDescriptor(
    source: ProviderSource,
    hasBuiltinBaseline: Boolean = source == ProviderSource.JS_BUILTIN
): ProviderDescriptor = ProviderDescriptor(
    id = id,
    legacyIds = legacyIds.mapTo(linkedSetOf()) { it.value },
    displayName = name,
    description = description,
    releaseNotes = releaseNotes,
    icon = icon,
    version = version,
    source = source,
    hasBuiltinBaseline = hasBuiltinBaseline,
    tags = tags,
    capabilities = capabilities,
    allowedDomains = allowedDomains,
    allowUserConfiguredEndpointHost = allowUserConfiguredEndpointHost,
    minApiVersion = minApiVersion,
    configUi = ProviderConfigUi.Schema(configSchema),
    audioPreference = audioEncodingSpec,
    nativeVoiceEdit = nativeVoiceEdit,
    recordedAudioReplay = recordedAudioReplay,
    hotwordSync = hotwordSync,
    hotwords = hotwords,
    contextInput = contextInput
)
