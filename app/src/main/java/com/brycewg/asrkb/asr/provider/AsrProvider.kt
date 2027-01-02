// Provider-scoped availability and batch/streaming construction contract.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import kotlinx.coroutines.CoroutineScope

internal enum class ProviderRequestSource {
    APP,
    SPEECH_RECOGNIZER,
    EXTERNAL_INTEGRATION
}

internal data class ProviderHotword(
    val word: String,
    val weight: Int? = null
)

internal enum class AsrContextSegmentKind(val wireName: String) {
    SELECTED("selected"),
    BEFORE_CURSOR("before_cursor"),
    AFTER_CURSOR("after_cursor"),
    GLOBAL_PROMPT("global_prompt")
}

internal data class AsrContextSegment(
    val kind: AsrContextSegmentKind,
    val text: String
)

internal data class ProviderSessionContext(
    val sessionId: String = "",
    val isBackup: Boolean = false,
    val language: String? = null,
    val hotwords: List<ProviderHotword> = emptyList(),
    val precompiledHotwordId: String? = null,
    val contextPrompt: String? = null,
    val contextSegments: List<AsrContextSegment> = emptyList(),
    val appLocale: String = "default"
)

internal data class ProviderAvailabilityRequest(
    val providerId: ProviderId,
    val context: Context,
    val config: Map<String, ConfigValue> = emptyMap()
)

internal data class ProviderEngineRequest(
    val providerId: ProviderId,
    val context: Context,
    val scope: CoroutineScope,
    val listener: StreamingAsrEngine.Listener,
    val config: Map<String, ConfigValue> = emptyMap(),
    val onRequestDuration: ((Long) -> Unit)? = null,
    val modelOverride: String? = null,
    val nativeVoiceEditSourceText: String? = null,
    val session: ProviderSessionContext = ProviderSessionContext(),
    val source: ProviderRequestSource = ProviderRequestSource.APP,
    val externalPcm: Boolean = false,
    val applyAudioPreprocess: Boolean = true,
    /** History/file re-recognition forces batch when the resolved replay mode requires file input. */
    val forceBatch: Boolean = false,
    /** Optional async session resolver for entry points whose input context arrives shortly after start. */
    val deferredSessionResolver: (suspend () -> ProviderSessionContext)? = null
) {
    suspend fun resolveSession(): ProviderSessionContext = deferredSessionResolver?.invoke() ?: session
}

internal interface AsrProvider {
    val descriptor: ProviderDescriptor

    fun isAvailable(request: ProviderAvailabilityRequest): Boolean

    fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer?

    fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine?
}
