// Stores Gemini Transcribe language selections and resolves the language hints sent to Google.
package com.brycewg.asrkb.store

internal data class GeminiTranscribeLanguages(
    val presets: Set<String>,
    val custom: String?
) {
    val codes: List<String>
        get() = (presets + parseCodes(custom.orEmpty())).distinctBy { it.lowercase() }

    fun encode(): String {
        val selected = presets.joinToString(",")
        return if (custom == null) selected else "$selected|$custom"
    }

    companion object {
        private val presetCodes = setOf("cmn-Hans-CN", "yue-Hant-HK", "en-US", "ja-JP", "ko-KR")

        fun decode(value: String): GeminiTranscribeLanguages {
            if ('|' in value) {
                return GeminiTranscribeLanguages(
                    presets = parseCodes(value.substringBefore('|')).toSet(),
                    custom = value.substringAfter('|')
                )
            }
            val (presets, custom) = parseCodes(value).partition { it in presetCodes }
            return GeminiTranscribeLanguages(
                presets = presets.toSet(),
                custom = custom.takeIf { it.isNotEmpty() }?.joinToString(", ")
            )
        }

        fun normalizeCodes(rawCodes: Iterable<String>): List<String> = rawCodes
            .flatMap { decode(it).codes }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

        fun encodeCodes(codes: Iterable<String>): String {
            val normalized = normalizeCodes(codes)
            val presets = normalized.filter { it in presetCodes }
            val custom = normalized.filterNot { it in presetCodes }
            return GeminiTranscribeLanguages(
                presets = presets.toCollection(LinkedHashSet()),
                custom = custom.takeIf { it.isNotEmpty() }?.joinToString(", ")
            ).encode()
        }

        private fun parseCodes(value: String): List<String> = value.split(',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
}
