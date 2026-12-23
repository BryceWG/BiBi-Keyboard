// Builds Push PCM-compatible ASR engines from the shared mode resolver.
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrProvider
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CoroutineScope

internal data class AsrPushPcmEngineRequest(
    val context: Context,
    val scope: CoroutineScope,
    val prefs: Prefs,
    val listener: StreamingAsrEngine.Listener,
    val vendor: AsrVendor,
    val invocationMode: AsrEngineInvocationMode,
    val preferences: AsrEngineModePreferences,
    val source: AsrEngineConstructionSource = AsrEngineConstructionSource.ExternalIntegration,
    val onRequestDuration: ((Long) -> Unit)? = null,
    val applyAudioPreprocess: Boolean = true,
    val modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
    val siliconFlowServiceModeOverride: SiliconFlowServiceMode? = null,
    val nativeVoiceEditSourceText: String? = null
)

internal data class AsrPushPcmEnginePlan(
    val resolution: AsrEngineModeResolution,
    val constructorKey: AsrPushPcmEngineConstructorKey,
    val wrappedFileRecognizerKey: AsrFileRecognizerKey? = null
) {
    val vendor: AsrVendor
        get() = resolution.vendor

    val engineClassName: String
        get() = constructorKey.engineClassName

    val wrappedRecognizerClassName: String?
        get() = wrappedFileRecognizerKey?.engineClassName

    val family: AsrPushPcmEngineFamily
        get() = constructorKey.family

    val externalPcmMode: Boolean
        get() = family == AsrPushPcmEngineFamily.NativeStream ||
            family == AsrPushPcmEngineFamily.LocalStream

    val progressiveChunkingEnabled: Boolean
        get() = wrappedFileRecognizerKey?.progressiveChunkingEnabled == true
}

internal enum class AsrPushPcmEngineFamily {
    FileAdapter,
    NativeStream,
    LocalStream,
    PseudoStream
}

internal enum class AsrPushPcmEngineConstructorKey(
    val engineClassName: String,
    val family: AsrPushPcmEngineFamily
) {
    GenericFileAdapter("GenericPushFileAsrAdapter", AsrPushPcmEngineFamily.FileAdapter),
    XAsrStream("XAsrStreamAsrEngine", AsrPushPcmEngineFamily.LocalStream)
}

internal class AsrPushPcmEngineFactory(
    private val constructors: AsrPushPcmEngineConstructorTable =
        RealAsrPushPcmEngineConstructorTable
) {
    fun create(request: AsrPushPcmEngineRequest): StreamingAsrEngine = constructors.create(
        resolvePlan(
            vendor = request.vendor,
            invocationMode = request.invocationMode,
            preferences = request.preferences,
            source = request.source
        ),
        request
    )

    fun createOrNull(request: AsrPushPcmEngineRequest): StreamingAsrEngine? {
        if (!isRequestAvailable(request)) return null
        return create(request)
    }

    fun create(request: ProviderEngineRequest): StreamingAsrEngine {
        val provider = AsrProviderRegistry.findById(request.providerId)
            ?: error("Unknown ASR provider: ${request.providerId}")
        return create(request, provider)
    }

    fun create(request: ProviderEngineRequest, provider: AsrProvider): StreamingAsrEngine {
        if (provider.descriptor.id != request.providerId) {
            error("Provider '${provider.descriptor.id}' does not match request '${request.providerId}'")
        }
        return provider.createStreamingEngine(request.copy(externalPcm = true))
            ?: error("Provider '${request.providerId}' has no Push PCM engine")
    }

    fun createOrNull(request: ProviderEngineRequest): StreamingAsrEngine? {
        val provider = AsrProviderRegistry.findById(request.providerId) ?: return null
        return createOrNull(request, provider)
    }

    fun createOrNull(request: ProviderEngineRequest, provider: AsrProvider): StreamingAsrEngine? {
        if (provider.descriptor.id != request.providerId) return null
        if (!checkAsrProviderAvailability(provider, request.context, request.config).isUsable) {
            return null
        }
        return provider.createStreamingEngine(request.copy(externalPcm = true))
    }

    fun create(
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        vendor: AsrVendor = prefs.asrVendor,
        invocationMode: AsrEngineInvocationMode = AsrEngineInvocationMode.PushPcm,
        preferences: AsrEngineModePreferences = prefs.asrEngineModePreferencesSnapshot(),
        source: AsrEngineConstructionSource = AsrEngineConstructionSource.ExternalIntegration,
        onRequestDuration: ((Long) -> Unit)? = null,
        applyAudioPreprocess: Boolean = true,
        modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
        siliconFlowServiceModeOverride: SiliconFlowServiceMode? = null
    ): StreamingAsrEngine = create(
        AsrPushPcmEngineRequest(
            context = context,
            scope = scope,
            prefs = prefs,
            listener = listener,
            vendor = vendor,
            invocationMode = invocationMode,
            preferences = preferences,
            source = source,
            onRequestDuration = onRequestDuration,
            applyAudioPreprocess = applyAudioPreprocess,
            modelOverride = modelOverride,
            siliconFlowServiceModeOverride = siliconFlowServiceModeOverride
        )
    )

    fun createOrNull(
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        vendor: AsrVendor = prefs.asrVendor,
        invocationMode: AsrEngineInvocationMode = AsrEngineInvocationMode.PushPcm,
        preferences: AsrEngineModePreferences = prefs.asrEngineModePreferencesSnapshot(),
        source: AsrEngineConstructionSource = AsrEngineConstructionSource.ExternalIntegration,
        onRequestDuration: ((Long) -> Unit)? = null,
        applyAudioPreprocess: Boolean = true,
        modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
        siliconFlowServiceModeOverride: SiliconFlowServiceMode? = null
    ): StreamingAsrEngine? = createOrNull(
        AsrPushPcmEngineRequest(
            context = context,
            scope = scope,
            prefs = prefs,
            listener = listener,
            vendor = vendor,
            invocationMode = invocationMode,
            preferences = preferences,
            source = source,
            onRequestDuration = onRequestDuration,
            applyAudioPreprocess = applyAudioPreprocess,
            modelOverride = modelOverride,
            siliconFlowServiceModeOverride = siliconFlowServiceModeOverride
        )
    )

    fun resolvePlan(
        vendor: AsrVendor,
        invocationMode: AsrEngineInvocationMode,
        preferences: AsrEngineModePreferences,
        source: AsrEngineConstructionSource = AsrEngineConstructionSource.ExternalIntegration
    ): AsrPushPcmEnginePlan {
        require(invocationMode.consumesPushedPcm) {
            "$invocationMode is outside Push PCM factory scope"
        }

        val resolution = AsrEngineModeResolver.resolve(
            vendor = vendor,
            invocationMode = invocationMode,
            preferences = preferences,
            source = source
        )
        return AsrPushPcmEnginePlan(
            resolution = resolution,
            constructorKey = constructorKeyFor(resolution),
            wrappedFileRecognizerKey = wrappedFileRecognizerKeyFor(resolution)
        )
    }

    fun resolvePlan(
        providerId: ProviderId,
        invocationMode: AsrEngineInvocationMode,
        preferences: AsrEngineModePreferences,
        source: AsrEngineConstructionSource = AsrEngineConstructionSource.ExternalIntegration
    ): AsrPushPcmEnginePlan? {
        require(invocationMode.consumesPushedPcm) {
            "$invocationMode is outside Push PCM factory scope"
        }
        val provider = AsrProviderRegistry.findById(providerId) ?: return null
        val vendor = when (provider.descriptor.source) {
            ProviderSource.NATIVE_BUILTIN,
            ProviderSource.LEGACY_ONLINE -> LegacyVendorIdMapper.legacyVendorFor(providerId)
            ProviderSource.JS_BUILTIN,
            ProviderSource.JS_USER -> null
        } ?: return null
        return resolvePlan(vendor, invocationMode, preferences, source)
    }

    private fun constructorKeyFor(
        resolution: AsrEngineModeResolution
    ): AsrPushPcmEngineConstructorKey = when (resolution.mode) {
        AsrResolvedEngineMode.PushPcmFileAdapter ->
            AsrPushPcmEngineConstructorKey.GenericFileAdapter
        AsrResolvedEngineMode.PushPcmNativeStream,
        AsrResolvedEngineMode.PushPcmLocalStream ->
            streamConstructorKeyFor(resolution.vendor)
        AsrResolvedEngineMode.PushPcmPseudoStream ->
            pseudoStreamConstructorKeyFor(resolution.vendor)
        AsrResolvedEngineMode.DirectFile,
        AsrResolvedEngineMode.DirectLocalFile,
        AsrResolvedEngineMode.DirectStream,
        AsrResolvedEngineMode.DirectLocalStream,
        AsrResolvedEngineMode.DirectLocalPseudoStream ->
            error("Direct mode ${resolution.mode} is outside Push PCM factory scope")
    }

    private fun wrappedFileRecognizerKeyFor(
        resolution: AsrEngineModeResolution
    ): AsrFileRecognizerKey? = when (resolution.mode) {
        AsrResolvedEngineMode.PushPcmFileAdapter -> fileRecognizerKeyFor(resolution)
        AsrResolvedEngineMode.PushPcmNativeStream,
        AsrResolvedEngineMode.PushPcmLocalStream,
        AsrResolvedEngineMode.PushPcmPseudoStream -> null
        AsrResolvedEngineMode.DirectFile,
        AsrResolvedEngineMode.DirectLocalFile,
        AsrResolvedEngineMode.DirectStream,
        AsrResolvedEngineMode.DirectLocalStream,
        AsrResolvedEngineMode.DirectLocalPseudoStream ->
            error("Direct mode ${resolution.mode} is outside Push PCM factory scope")
    }

    private fun streamConstructorKeyFor(
        vendor: AsrVendor
    ): AsrPushPcmEngineConstructorKey = when (vendor) {
        AsrVendor.XAsr -> AsrPushPcmEngineConstructorKey.XAsrStream
        else -> error("$vendor has no Push PCM native stream engine")
    }

    private fun pseudoStreamConstructorKeyFor(
        vendor: AsrVendor
    ): AsrPushPcmEngineConstructorKey = error("$vendor has no Push PCM pseudo stream engine")

    private fun isRequestAvailable(request: AsrPushPcmEngineRequest): Boolean = isPushPcmFactoryVendorAvailable(
        vendor = request.vendor,
        invocationMode = request.invocationMode,
        checkers = AsrVendorAvailabilityCheckers(
            onlineConfiguration = { checkedVendor ->
                val siliconFlowMode = request.siliconFlowServiceModeOverride
                if (checkedVendor == AsrVendor.SiliconFlow && siliconFlowMode != null) {
                    isSiliconFlowServiceModeConfigured(request.prefs, siliconFlowMode)
                } else {
                    isOnlineAsrVendorConfigured(
                        checkedVendor,
                        AsrOnlineConfigurationChecks(
                            hasSfKeys = { request.prefs.hasSfKeys() },
                            hasVendorKeys = { request.prefs.hasVendorKeys(it) }
                        )
                    )
                }
            },
            localModelReadiness = { checkedVendor ->
                AsrLocalVendorLifecycles.isModelReady(
                    request.context,
                    request.prefs,
                    checkedVendor
                )
            }
        )
    )
}

internal fun isPushPcmFactoryVendorAvailable(
    vendor: AsrVendor,
    invocationMode: AsrEngineInvocationMode = AsrEngineInvocationMode.PushPcm,
    checkers: AsrVendorAvailabilityCheckers
): Boolean {
    require(invocationMode.consumesPushedPcm) {
        "$invocationMode is outside Push PCM factory scope"
    }
    if (!invocationMode.requiresConfigurationValidation) return true
    return try {
        checkAsrVendorAvailability(vendor, checkers).isUsable
    } catch (_: Throwable) {
        false
    }
}

internal fun interface AsrPushPcmEngineConstructorTable {
    fun create(
        plan: AsrPushPcmEnginePlan,
        request: AsrPushPcmEngineRequest
    ): StreamingAsrEngine
}

internal object RealAsrPushPcmEngineConstructorTable : AsrPushPcmEngineConstructorTable {
    override fun create(
        plan: AsrPushPcmEnginePlan,
        request: AsrPushPcmEngineRequest
    ): StreamingAsrEngine = when (plan.constructorKey) {
        AsrPushPcmEngineConstructorKey.GenericFileAdapter ->
            createFileAdapter(plan, request)
        AsrPushPcmEngineConstructorKey.XAsrStream ->
            XAsrStreamAsrEngine(request.context, request.scope, request.prefs, request.listener, externalPcmMode = true)
    }

    private fun createFileRecognizer(
        key: AsrFileRecognizerKey?,
        request: AsrPushPcmEngineRequest,
        listener: StreamingAsrEngine.Listener,
        onRequestDuration: ((Long) -> Unit)?
    ): PcmBatchRecognizer = RealAsrFileRecognizerConstructorTable.create(
        key ?: error("Push PCM file adapter requires a wrapped file recognizer"),
        request.toFileRecognizerRequest().copy(
            listener = listener,
            onRequestDuration = onRequestDuration
        )
    )

    private fun createFileAdapter(
        plan: AsrPushPcmEnginePlan,
        request: AsrPushPcmEngineRequest
    ): GenericPushFileAsrAdapter {
        val progressiveResults = plan.wrappedFileRecognizerKey
            ?.takeIf(AsrFileRecognizerKey::progressiveChunkingEnabled)
            ?.let {
                createNonStreamingChunkResultCollector(
                    context = request.context,
                    listener = request.listener,
                    onRequestDuration = request.onRequestDuration
                )
            }
        return GenericPushFileAsrAdapter(
            context = request.context,
            scope = request.scope,
            prefs = request.prefs,
            listener = request.listener,
            recognizer = createFileRecognizer(
                plan.wrappedFileRecognizerKey,
                request,
                progressiveResults ?: request.listener,
                if (progressiveResults == null) request.onRequestDuration else null
            ),
            applyAudioPreprocess = request.applyAudioPreprocess,
            progressiveResults = progressiveResults
        )
    }
}
