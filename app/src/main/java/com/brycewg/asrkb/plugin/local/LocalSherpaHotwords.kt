// Session hotword normalization for local_sherpa family bindings; mirrors the legacy Pro contract.
package com.brycewg.asrkb.plugin.local

import com.brycewg.asrkb.asr.provider.ProviderHotword

internal object LocalSherpaHotwords {
    private const val MAX_HOTWORDS = 100
    private const val MAX_HOTWORD_LENGTH = 120
    private val WHITESPACE = Regex("\\s+")

    fun format(hotwords: List<ProviderHotword>): String {
        if (hotwords.isEmpty()) return ""
        val seen = HashSet<String>()
        val normalized = ArrayList<String>(minOf(hotwords.size, MAX_HOTWORDS))
        for (hotword in hotwords) {
            val text = hotword.word
                .replace('\n', ' ')
                .replace('\r', ' ')
                .trim()
                .replace(WHITESPACE, " ")
            if (text.isEmpty() || text.length > MAX_HOTWORD_LENGTH) continue
            if (seen.add(text.lowercase())) normalized.add(text)
            if (normalized.size >= MAX_HOTWORDS) break
        }
        return normalized.joinToString("\n")
    }
}
