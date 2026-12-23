/**
 * Gemini 旧配置迁移与备份兼容仍需要的调用模式枚举。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

internal enum class GeminiAsrMode(val id: String) {
    Gemini("gemini"),
    Transcribe("transcribe");

    companion object {
        fun fromId(id: String?): GeminiAsrMode = entries.firstOrNull { it.id == id } ?: Gemini
    }
}
