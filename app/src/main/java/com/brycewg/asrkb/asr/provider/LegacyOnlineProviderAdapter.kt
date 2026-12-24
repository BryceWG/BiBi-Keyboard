// Legacy online provider adapter preserving existing Kotlin construction and readiness.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import com.brycewg.asrkb.asr.AsrDirectMicrophoneEngineFactory
import com.brycewg.asrkb.asr.AsrDirectMicrophoneEngineRequest
import com.brycewg.asrkb.asr.AsrEngineConstructionSource
import com.brycewg.asrkb.asr.AsrEngineInvocationMode
import com.brycewg.asrkb.asr.AsrEngineModePreferences
import com.brycewg.asrkb.asr.AsrFileRecognizerRequest
import com.brycewg.asrkb.asr.AsrPushPcmEngineFactory
import com.brycewg.asrkb.asr.AsrPushPcmEngineRequest
import com.brycewg.asrkb.asr.AsrRequestModelOverride
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorCapability
import com.brycewg.asrkb.asr.AsrVendorDescriptor
import com.brycewg.asrkb.asr.AsrVendorDisplayTag
import com.brycewg.asrkb.asr.AsrVendorRegistry
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.RealAsrFileRecognizerConstructorTable
import com.brycewg.asrkb.asr.SiliconFlowServiceMode
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.asrEngineModePreferencesSnapshot
import com.brycewg.asrkb.asr.checkAsrVendorAvailability
import com.brycewg.asrkb.asr.isSiliconFlowServiceModeConfigured
import com.brycewg.asrkb.asr.siliconFlowServiceModeForProvider
import com.brycewg.asrkb.store.Prefs

internal const val LEGACY_PROVIDER_VERSION = "1.0.0"
internal const val SILICONFLOW_FREE_PICKER_ORDER = -1
internal const val SILICONFLOW_FREE_SCREEN_KEY = "native_siliconflow_free"

internal class LegacyOnlineProviderAdapter(
    override val descriptor: ProviderDescriptor,
    private val vendor: AsrVendor
) : AsrProvider {
    private val delegate = LegacyProviderDelegate(descriptor, vendor)

    override fun isAvailable(request: ProviderAvailabilityRequest): Boolean = delegate.isAvailable(request)

    override fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? = delegate.createBatchRecognizer(request)

    override fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine? = delegate.createStreamingEngine(request)

    companion object {
        fun fromLegacyDescriptor(legacy: AsrVendorDescriptor): LegacyOnlineProviderAdapter {
            val descriptor = legacy.toProviderDescriptor(
                source = ProviderSource.LEGACY_ONLINE,
                configUi = ProviderConfigUi.NativeScreen(screenKey = "native_${legacy.id}")
            )
            return LegacyOnlineProviderAdapter(descriptor, legacy.vendor)
        }
    }
}

/**
 * Shared M0 bridge to the existing Kotlin engines. Explicit SiliconFlow provider IDs pin
 * their free/paid service mode and validate readiness for that mode instead of the legacy
 * shared switch.
 */
internal class LegacyProviderDelegate(
    private val descriptor: ProviderDescriptor,
    private val vendor: AsrVendor
) {
    private val siliconFlowServiceMode: SiliconFlowServiceMode? =
        siliconFlowServiceModeForProvider(descriptor.id)

    fun isAvailable(request: ProviderAvailabilityRequest): Boolean {
        if (request.providerId != descriptor.id) return false
        return isAvailableWithPrefs(request.context, Prefs(request.context))
    }

    fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? {
        if (request.providerId != descriptor.id) return null
        val prefs = Prefs(request.context)
        if (!isAvailableWithPrefs(request.context, prefs)) return null
        if (AsrVendorCapability.FileRecognition !in AsrVendorRegistry.descriptorFor(vendor).capabilities) {
            return null
        }
        val source = request.source.toConstructionSource()
        val filePreferences = prefs.asrEngineModePreferencesSnapshot().asFileOnlyPreferences()
        val plan = AsrDirectMicrophoneEngineFactory().resolvePlan(
            vendor = vendor,
            preferences = filePreferences,
            source = source
        )
        val key = plan.fileRecognizerKey ?: return null
        val fileRequest = AsrFileRecognizerRequest(
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            onRequestDuration = request.onRequestDuration,
            modelOverride = request.modelOverride.toAsrRequestModelOverride(vendor),
            nativeVoiceEditSourceText = request.nativeVoiceEditSourceText,
            siliconFlowServiceModeOverride = siliconFlowServiceMode
        )
        return RealAsrFileRecognizerConstructorTable.create(key, fileRequest)
    }

    fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine? {
        if (request.providerId != descriptor.id) return null
        val prefs = Prefs(request.context)
        if (!isAvailableWithPrefs(request.context, prefs)) return null
        val source = request.source.toConstructionSource()
        val preferences = prefs.asrEngineModePreferencesSnapshot()
        val modelOverride = request.modelOverride.toAsrRequestModelOverride(vendor)
        return if (request.externalPcm) {
            AsrPushPcmEngineFactory().create(
                AsrPushPcmEngineRequest(
                    context = request.context,
                    scope = request.scope,
                    prefs = prefs,
                    listener = request.listener,
                    vendor = vendor,
                    invocationMode = AsrEngineInvocationMode.PushPcm,
                    preferences = preferences,
                    source = source,
                    onRequestDuration = request.onRequestDuration,
                    applyAudioPreprocess = request.applyAudioPreprocess,
                    modelOverride = modelOverride,
                    siliconFlowServiceModeOverride = siliconFlowServiceMode,
                    nativeVoiceEditSourceText = request.nativeVoiceEditSourceText
                )
            )
        } else {
            AsrDirectMicrophoneEngineFactory().create(
                AsrDirectMicrophoneEngineRequest(
                    context = request.context,
                    scope = request.scope,
                    prefs = prefs,
                    listener = request.listener,
                    vendor = vendor,
                    preferences = preferences,
                    source = source,
                    onRequestDuration = request.onRequestDuration,
                    modelOverride = modelOverride,
                    nativeVoiceEditSourceText = request.nativeVoiceEditSourceText,
                    siliconFlowServiceModeOverride = siliconFlowServiceMode
                )
            )
        }
    }

    private fun isAvailableWithPrefs(context: Context, prefs: Prefs): Boolean {
        val serviceMode = siliconFlowServiceMode
        if (serviceMode != null) {
            return isSiliconFlowServiceModeConfigured(prefs, serviceMode)
        }
        return checkAsrVendorAvailability(context, prefs, vendor).isUsable
    }
}

internal fun AsrVendorDescriptor.toProviderDescriptor(
    source: ProviderSource,
    configUi: ProviderConfigUi,
    displayName: LocalizedText? = null,
    icon: PluginIconSpec? = null,
    pickerOrder: Int? = null,
    id: ProviderId? = null,
    legacyIds: Set<String>? = null
): ProviderDescriptor {
    val resolvedId = id ?: LegacyVendorIdMapper.providerIdFor(vendor)
    return ProviderDescriptor(
        id = resolvedId,
        legacyIds = legacyIds ?: this.legacyIds,
        displayName = displayName ?: LocalizedText.fromStringRes(displayNameResId),
        releaseNotes = null,
        icon = icon,
        version = LEGACY_PROVIDER_VERSION,
        source = source,
        hasBuiltinBaseline = false,
        pickerOrder = pickerOrder ?: this.pickerOrder,
        tags = tags.mapTo(linkedSetOf()) { it.toProviderDisplayTag() },
        capabilities = capabilities.mapNotNullTo(linkedSetOf()) { it.toProviderCapability() },
        configUi = configUi,
        nativeVoiceEdit = null,
        recordedAudioReplay = null,
        hotwordSync = null
    )
}

private fun AsrVendorDisplayTag.toProviderDisplayTag(): ProviderDisplayTag = when (this) {
    AsrVendorDisplayTag.Online -> ProviderDisplayTag.ONLINE
    AsrVendorDisplayTag.Local -> ProviderDisplayTag.LOCAL
    AsrVendorDisplayTag.Recommended -> ProviderDisplayTag.RECOMMENDED
    AsrVendorDisplayTag.Streaming -> ProviderDisplayTag.STREAMING
    AsrVendorDisplayTag.NonStreaming -> ProviderDisplayTag.NON_STREAMING
    AsrVendorDisplayTag.PseudoStreaming -> ProviderDisplayTag.PSEUDO_STREAMING
    AsrVendorDisplayTag.Custom -> ProviderDisplayTag.CUSTOM
    AsrVendorDisplayTag.ChineseDialect -> ProviderDisplayTag.CHINESE_DIALECT
    AsrVendorDisplayTag.Russian -> ProviderDisplayTag.RUSSIAN
    AsrVendorDisplayTag.Accurate -> ProviderDisplayTag.ACCURATE
}

private fun AsrVendorCapability.toProviderCapability(): ProviderCapability? = when (this) {
    AsrVendorCapability.FileRecognition -> ProviderCapability.BATCH
    AsrVendorCapability.StreamingRecognition -> ProviderCapability.STREAMING
    AsrVendorCapability.PseudoStreamingRecognition -> ProviderCapability.PSEUDO_STREAMING
    AsrVendorCapability.LocalRecognition -> ProviderCapability.LOCAL
    AsrVendorCapability.BackupCandidate -> ProviderCapability.BACKUP_CANDIDATE
    AsrVendorCapability.CustomEndpoint -> ProviderCapability.CUSTOM_ENDPOINT
    AsrVendorCapability.NativePushPcmInput,
    AsrVendorCapability.PushPcmFileAdapter -> null
}

private fun ProviderRequestSource.toConstructionSource(): AsrEngineConstructionSource = when (this) {
    ProviderRequestSource.APP -> AsrEngineConstructionSource.App
    ProviderRequestSource.SPEECH_RECOGNIZER -> AsrEngineConstructionSource.SpeechRecognizer
    ProviderRequestSource.EXTERNAL_INTEGRATION -> AsrEngineConstructionSource.ExternalIntegration
}

private fun AsrEngineModePreferences.asFileOnlyPreferences(): AsrEngineModePreferences = copy(
    volcStreamingEnabled = false,
    elevenStreamingEnabled = false,
    openAiStreamingEnabled = false,
    dashScopeStreamingEnabled = false,
    sonioxStreamingEnabled = false,
    stepAudioStreamingEnabled = false,
    tencentStreamingEnabled = false,
    senseVoicePseudoStreamEnabled = false,
    fireRedPseudoStreamEnabled = false,
    geminiStreamingEnabled = false
)

private fun String?.toAsrRequestModelOverride(vendor: AsrVendor): AsrRequestModelOverride = when (vendor) {
    AsrVendor.Volc -> AsrRequestModelOverride(volcAsrModel = this)
    AsrVendor.DashScope -> AsrRequestModelOverride(dashAsrModel = this)
    else -> AsrRequestModelOverride()
}
