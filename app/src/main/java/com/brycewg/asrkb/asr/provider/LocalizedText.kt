// Localized display text used by provider descriptors and declarative config fields.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import androidx.annotation.StringRes
import java.util.Locale

internal data class LocalizedText(
    val default: String = "",
    val translations: Map<String, String> = emptyMap(),
    @param:StringRes val stringResId: Int? = null,
    val translationResIds: Map<String, Int> = emptyMap()
) {
    val hasContent: Boolean
        get() = stringResId != null || default.isNotBlank() || translations.isNotEmpty() || translationResIds.isNotEmpty()

    companion object {
        fun fromStringRes(@StringRes resId: Int): LocalizedText = LocalizedText(stringResId = resId)
    }
}

internal fun LocalizedText.resolveText(context: Context): String {
    val locales = context.resources.configuration.locales
    val locale = if (locales.isEmpty) Locale.getDefault() else locales[0]
    val candidates = localizedLocaleCandidates(locale)
    for (candidate in candidates) {
        val resourceEntry = translationResIds.entries.firstOrNull { (key, _) ->
            normalizeLocaleKey(key) == candidate
        }
        if (resourceEntry != null) return context.getString(resourceEntry.value)
    }
    for (candidate in candidates) {
        val translationEntry = translations.entries.firstOrNull { (key, _) ->
            normalizeLocaleKey(key) == candidate
        }
        if (translationEntry != null && translationEntry.value.isNotBlank()) {
            return translationEntry.value
        }
    }
    stringResId?.let { return context.getString(it) }
    return default
}

private fun localizedLocaleCandidates(locale: Locale): List<String> {
    val candidates = LinkedHashSet<String>()
    candidates += normalizeLocaleKey(locale.toLanguageTag())
    if (locale.script.isNotBlank()) {
        candidates += normalizeLocaleKey("${locale.language}-${locale.script}")
        if (locale.country.isNotBlank()) {
            candidates += normalizeLocaleKey("${locale.language}-${locale.script}-${locale.country}")
        }
    }
    if (locale.country.isNotBlank()) {
        candidates += normalizeLocaleKey("${locale.language}-${locale.country}")
    }
    candidates += normalizeLocaleKey(locale.language)
    return candidates.toList()
}

private fun normalizeLocaleKey(raw: String): String = raw.trim().lowercase().replace('_', '-')
