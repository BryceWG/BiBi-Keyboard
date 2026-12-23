package com.brycewg.asrkb.store

import org.junit.Assert.assertEquals
import org.junit.Test

class DashScopePrefsCompatTest {
    @Test
    fun normalizeDashAsrModelKeepsQwen3FlashIds() {
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_FLASH,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash")
        )
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_REALTIME,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash-realtime")
        )
    }

    @Test
    fun normalizeDashAsrModelMapsVersionedQwen3RealtimeId() {
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_REALTIME,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash-realtime-2026-02-10")
        )
    }

    @Test
    fun normalizeDashAsrModelKeepsFunAsrFlashVersionedId() {
        assertEquals(
            "fun-asr-flash-2026-06-15",
            DashScopePrefsCompat.normalizeDashAsrModel(Prefs.DASH_MODEL_FUN_ASR_FLASH)
        )
    }

    @Test
    fun dashLanguagesKeepAtMostFourDistinctHints() {
        assertEquals(
            listOf("zh", "en", "ja", "de"),
            DashScopePrefsCompat.parseDashLanguages(" zh, en,zh, ja, de, fr ")
        )
        assertEquals(
            "zh,en,ja,de",
            DashScopePrefsCompat.serializeDashLanguages(listOf(" zh ", "en,ja", "zh", "de", "fr"))
        )
    }
}
