// Declarative native voice-edit capability metadata carried by provider descriptors.
package com.brycewg.asrkb.asr.provider

internal const val DEFAULT_NATIVE_VOICE_EDIT_MAX_SOURCE_BYTES = 64 * 1024

internal data class NativeVoiceEditSpec(
    val whenConditions: List<VisibilityCondition> = emptyList(),
    val maxSourceBytes: Int = DEFAULT_NATIVE_VOICE_EDIT_MAX_SOURCE_BYTES
)
