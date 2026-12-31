package com.brycewg.asrkb.store

import android.content.SharedPreferences
import java.net.URI
import java.util.Locale

/**
 * DashScope 偏好项的兼容/推导逻辑（从 [Prefs] / [PrefsBackup] 中拆出）。
 */
internal object DashScopePrefsCompat {
    private const val DASH_LEGACY_QWEN3_REALTIME_VERSIONED_MODEL = "qwen3-asr-flash-realtime-2026-02-10"
    const val MAX_QWEN_AUDIO_LANGUAGE_HINTS = 4

    const val DASH_REGION_CN = "cn"
    const val DASH_REGION_INTL = "intl"
    const val DASH_REGION_CUSTOM = "custom"

    /** 中国大陆主机，不含路径。 */
    const val DASH_HTTP_ORIGIN_CN = "https://maas.qianwenaiapi.com"
    const val DASH_HTTP_ORIGIN_INTL = "https://maas.qwencloudapi.com"

    private const val HTTP_API_V1_PATH = "/api/v1"
    private val STREAMING_ASR_MODELS = setOf(
        Prefs.DASH_MODEL_FUN_ASR_REALTIME,
        Prefs.DASH_MODEL_QWEN_AUDIO_4_REALTIME,
        Prefs.DASH_MODEL_QWEN_AUDIO_31_MESSAGE,
        Prefs.DASH_MODEL_QWEN_AUDIO_31_REALTIME,
        Prefs.DASH_MODEL_QWEN_AUDIO_REALTIME,
        Prefs.DASH_MODEL_QWEN3_REALTIME
    )

    fun getDashHttpBaseUrl(dashRegion: String, customEndpoint: String = ""): String = resolveDashHttpOrigin(dashRegion, customEndpoint) + HTTP_API_V1_PATH

    fun resolveDashHttpOrigin(dashRegion: String, customEndpoint: String = ""): String = when {
        dashRegion.equals(DASH_REGION_INTL, ignoreCase = true) -> DASH_HTTP_ORIGIN_INTL
        dashRegion.equals(DASH_REGION_CUSTOM, ignoreCase = true) ->
            normalizeDashCustomHttpOrigin(customEndpoint) ?: customEndpoint
        else -> DASH_HTTP_ORIGIN_CN
    }

    /**
     * 收成「协议 + 主机」：去掉路径、query、fragment 和末尾斜杠。
     * 空串或无法解析出 http(s) 主机时返回 null，调用方原样使用用户输入。
     */
    fun normalizeDashCustomHttpOrigin(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        val hostPart = if (':' in host) "[$host]" else host
        val portSuffix = if (uri.port >= 0) ":${uri.port}" else ""
        return "$scheme://$hostPart$portSuffix"
    }

    fun normalizeDashAsrModel(model: String): String {
        val trimmed = model.trim()
        return when {
            trimmed.isBlank() -> Prefs.DEFAULT_DASH_MODEL
            trimmed.equals(DASH_LEGACY_QWEN3_REALTIME_VERSIONED_MODEL, ignoreCase = true) ->
                Prefs.DASH_MODEL_QWEN3_REALTIME
            else -> trimmed
        }
    }

    fun normalizeDashRegion(region: String): String {
        val trimmed = region.trim()
        return when {
            trimmed.equals(DASH_REGION_INTL, ignoreCase = true) -> DASH_REGION_INTL
            trimmed.equals(DASH_REGION_CUSTOM, ignoreCase = true) -> DASH_REGION_CUSTOM
            else -> DASH_REGION_CN
        }
    }

    fun isStreamingModel(model: String): Boolean {
        val normalized = normalizeDashAsrModel(model)
        return STREAMING_ASR_MODELS.any { it.equals(normalized, ignoreCase = true) }
    }

    fun parseDashLanguages(value: String): List<String> = normalizeDashLanguages(listOf(value))

    fun serializeDashLanguages(values: Iterable<String>): String = normalizeDashLanguages(values).joinToString(",")

    private fun normalizeDashLanguages(values: Iterable<String>): List<String> = values
        .asSequence()
        .flatMap { it.splitToSequence(',') }
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .take(MAX_QWEN_AUDIO_LANGUAGE_HINTS)
        .toList()

    fun deriveDashAsrModelFromLegacyFlags(sp: SharedPreferences): String = deriveDashAsrModelFromLegacyFlags(
        streaming = sp.getBoolean(KEY_DASH_STREAMING_ENABLED, false),
        funAsr = sp.getBoolean(KEY_DASH_FUNASR_ENABLED, false)
    )

    fun deriveDashAsrModelFromLegacyFlags(streaming: Boolean, funAsr: Boolean): String {
        if (!streaming) return Prefs.DEFAULT_DASH_MODEL
        return if (funAsr) Prefs.DASH_MODEL_FUN_ASR_REALTIME else Prefs.DASH_MODEL_QWEN_AUDIO_REALTIME
    }
}
