// Declarative recorded-audio replay routing metadata carried by provider descriptors.
package com.brycewg.asrkb.asr.provider

internal enum class RecordedAudioReplayMode(val wireName: String) {
    DIRECT_FILE("direct_file"),
    REPLAY_STREAM("replay_stream"),
    MAPPED_FALLBACK("mapped_fallback"),
    UNSUPPORTED("unsupported")
}

internal data class RecordedAudioReplayRule(
    val mode: RecordedAudioReplayMode,
    val whenConditions: List<VisibilityCondition> = emptyList(),
    val fallbackModel: String? = null,
    val fallbackModelLabel: LocalizedText? = null,
    val notice: LocalizedText? = null
)

internal data class RecordedAudioReplaySpec(
    val rules: List<RecordedAudioReplayRule> = emptyList(),
    val defaultMode: RecordedAudioReplayMode? = null,
    val defaultNotice: LocalizedText? = null
)
