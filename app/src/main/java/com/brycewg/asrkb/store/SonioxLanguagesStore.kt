package com.brycewg.asrkb.store

import android.util.Log
import kotlinx.serialization.json.Json

/**
 * Soniox language hints 的兼容与序列化（从 [Prefs] 中拆出）。
 */
internal object SonioxLanguagesStore {
    private const val TAG = "Prefs"
    private val decodeJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun decode(rawJson: String, fallbackSingle: String): List<String> = decode(decodeJson, rawJson, fallbackSingle)

    fun decode(json: Json, rawJson: String, fallbackSingle: String): List<String> {
        val raw = rawJson.trim()
        if (raw.isBlank()) {
            val single = fallbackSingle.trim()
            return if (single.isNotEmpty()) listOf(single) else emptyList()
        }
        return try {
            json.decodeFromString<List<String>>(raw).filter { it.isNotBlank() }.distinct()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse Soniox languages JSON, falling back to single value", e)
            // 回退到旧的单一字段
            val single = fallbackSingle.trim()
            if (single.isNotEmpty()) listOf(single) else emptyList()
        }
    }
}
