/**
 * Gemini Transcribe 模型目录、选择映射与 Live API 路由判定。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

internal object GeminiTranscribeModelCatalog {
    data class Preset(
        val id: String,
        val live: Boolean
    )

    const val DEFAULT_ID = "gemini-3.5-transcribe"

    private val presets = listOf(
        Preset("gemini-transcribe-1", live = false),
        Preset("gemini-transcribe-live-1", live = true),
        Preset(DEFAULT_ID, live = false),
        Preset("gemini-3.5-transcribe-live", live = true)
    )

    fun all(): List<Preset> = presets

    fun find(id: String?): Preset? {
        val normalized = id?.trim().orEmpty()
        return presets.firstOrNull { it.id == normalized }
    }

    fun isPreset(id: String?): Boolean = find(id) != null

    fun isLegacyCustomModel(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        return trimmed.isNotEmpty() && !isPreset(trimmed)
    }

    fun isCustomSelection(storedModel: String?, customSelected: Boolean): Boolean = customSelected || isLegacyCustomModel(storedModel)

    fun resolveStoredModel(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed.isEmpty()) DEFAULT_ID else trimmed
    }

    fun usesLiveApi(storedModel: String?, customSelected: Boolean, liveEnabled: Boolean): Boolean {
        val trimmed = storedModel?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (isCustomSelection(trimmed, customSelected)) return liveEnabled
        return find(trimmed)?.live == true
    }
}
