/**
 * Gemini 文件识别的调用模式。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

import com.brycewg.asrkb.store.Prefs

internal enum class GeminiAsrMode(val id: String) {
    Gemini("gemini"),
    Transcribe("transcribe");

    companion object {
        fun fromId(id: String?): GeminiAsrMode = entries.firstOrNull { it.id == id } ?: Gemini
    }
}

internal fun Prefs.usesGeminiNativeVoiceEdit(): Boolean = aiEditNativeEnabled &&
    asrVendor == AsrVendor.Gemini &&
    geminiAsrMode == GeminiAsrMode.Transcribe

private const val GEMINI_VOICE_EDIT_SOURCE_MAX_BYTES = 64 * 1024

internal fun String.fitsGeminiVoiceEditSource(): Boolean = toByteArray(Charsets.UTF_8).size <= GEMINI_VOICE_EDIT_SOURCE_MAX_BYTES
