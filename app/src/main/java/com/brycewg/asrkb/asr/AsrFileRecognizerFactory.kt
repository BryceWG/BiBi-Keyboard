// Builds shared file-recognition engines for direct capture and Push PCM adapters.
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CoroutineScope

internal data class AsrFileRecognizerRequest(
    val context: Context,
    val scope: CoroutineScope,
    val prefs: Prefs,
    val listener: StreamingAsrEngine.Listener,
    val onRequestDuration: ((Long) -> Unit)? = null,
    val modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
    val nativeVoiceEditSourceText: String? = null,
    val siliconFlowServiceModeOverride: SiliconFlowServiceMode? = null
)

internal enum class AsrFileRecognizerFamily {
    File,
    LocalFile
}

internal fun AsrFileRecognizerFamily.progressiveChunkWindow(): NonStreamingChunkWindow = NonStreamingChunkWindow.forLocalFile(this == AsrFileRecognizerFamily.LocalFile)

internal enum class AsrFileRecognizerKey(
    val engineClassName: String,
    val family: AsrFileRecognizerFamily,
    val progressiveChunkingEnabled: Boolean = true
) {
    SiliconFlowFile("SiliconFlowFileAsrEngine", AsrFileRecognizerFamily.File)
}

internal fun fileRecognizerKeyFor(
    resolution: AsrEngineModeResolution
): AsrFileRecognizerKey = when (resolution.vendor) {
    AsrVendor.SiliconFlow -> AsrFileRecognizerKey.SiliconFlowFile
    AsrVendor.XAsr -> error("X-ASR has no file recognizer")
    else -> error("${resolution.vendor} has no legacy file recognizer")
}

internal fun createProviderFileRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? {
    val provider = AsrProviderRegistry.findById(request.providerId) ?: return null
    if (!checkAsrProviderAvailability(request.context, request.providerId, request.config).isUsable) {
        return null
    }
    return provider.createBatchRecognizer(request)
}

internal fun interface AsrFileRecognizerConstructorTable {
    fun create(
        key: AsrFileRecognizerKey,
        request: AsrFileRecognizerRequest
    ): PcmBatchRecognizer
}

internal object RealAsrFileRecognizerConstructorTable : AsrFileRecognizerConstructorTable {
    override fun create(
        key: AsrFileRecognizerKey,
        request: AsrFileRecognizerRequest
    ): PcmBatchRecognizer = when (key) {
        AsrFileRecognizerKey.SiliconFlowFile ->
            SiliconFlowFileAsrEngine(
                context = request.context,
                scope = request.scope,
                prefs = request.prefs,
                listener = request.listener,
                onRequestDuration = request.onRequestDuration,
                httpClient = null,
                serviceModeOverride = request.siliconFlowServiceModeOverride
            )
    }
}

internal fun AsrFileRecognizerConstructorTable.createStreamingEngine(
    key: AsrFileRecognizerKey,
    request: AsrFileRecognizerRequest
): StreamingAsrEngine = create(key, request) as? StreamingAsrEngine
    ?: error("${key.engineClassName} must implement StreamingAsrEngine for direct microphone construction")

internal fun AsrDirectMicrophoneEngineRequest.toFileRecognizerRequest(): AsrFileRecognizerRequest = AsrFileRecognizerRequest(
    context = context,
    scope = scope,
    prefs = prefs,
    listener = listener,
    onRequestDuration = onRequestDuration,
    modelOverride = modelOverride,
    nativeVoiceEditSourceText = nativeVoiceEditSourceText,
    siliconFlowServiceModeOverride = siliconFlowServiceModeOverride
)

internal fun AsrPushPcmEngineRequest.toFileRecognizerRequest(): AsrFileRecognizerRequest = AsrFileRecognizerRequest(
    context = context,
    scope = scope,
    prefs = prefs,
    listener = listener,
    onRequestDuration = onRequestDuration,
    modelOverride = modelOverride,
    nativeVoiceEditSourceText = nativeVoiceEditSourceText,
    siliconFlowServiceModeOverride = siliconFlowServiceModeOverride
)
