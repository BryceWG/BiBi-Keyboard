/**
 * OpenAI ASR 渠道配置列表的序列化与旧字段迁移。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import android.util.Log
import com.brycewg.asrkb.R
import kotlinx.serialization.json.Json

internal object PrefsOpenAiAsrProviderStore {
    private const val TAG = "Prefs"

    fun getOpenAiAsrProviders(prefs: Prefs, json: Json): List<Prefs.OpenAiAsrProvider> {
        var raw = prefs.getPrefString(KEY_OA_ASR_PROVIDERS, "")
        if (raw.isBlank()) {
            val migrated = buildLegacyOpenAiAsrProvider(prefs)
            setOpenAiAsrProviders(prefs, json, listOf(migrated))
            raw = prefs.getPrefString(KEY_OA_ASR_PROVIDERS, "")
        }
        return try {
            json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse OpenAI ASR providers JSON", e)
            emptyList()
        }
    }

    fun setOpenAiAsrProviders(prefs: Prefs, json: Json, list: List<Prefs.OpenAiAsrProvider>) {
        try {
            prefs.setPrefString(KEY_OA_ASR_PROVIDERS, json.encodeToString(list))
            if (list.none { it.id == prefs.getPrefString(KEY_OA_ASR_ACTIVE_ID, "") }) {
                prefs.setPrefString(KEY_OA_ASR_ACTIVE_ID, list.firstOrNull()?.id ?: "")
            }
            syncLegacyFields(prefs, getActiveOpenAiAsrProvider(prefs, json))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize OpenAI ASR providers", e)
        }
    }

    fun getActiveOpenAiAsrProvider(prefs: Prefs, json: Json): Prefs.OpenAiAsrProvider? {
        val id = prefs.getPrefString(KEY_OA_ASR_ACTIVE_ID, "")
        val list = getOpenAiAsrProviders(prefs, json)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun updateActiveOpenAiAsrProvider(
        prefs: Prefs,
        json: Json,
        mutator: (Prefs.OpenAiAsrProvider) -> Prefs.OpenAiAsrProvider
    ) {
        val list = getOpenAiAsrProviders(prefs, json).toMutableList()
        val activeId = prefs.getPrefString(KEY_OA_ASR_ACTIVE_ID, "")
        val idx = list.indexOfFirst { it.id == activeId }
        if (idx >= 0) {
            list[idx] = normalizeOpenAiAsrProvider(mutator(list[idx]))
        } else if (list.isNotEmpty()) {
            list[0] = normalizeOpenAiAsrProvider(mutator(list[0]))
            prefs.setPrefString(KEY_OA_ASR_ACTIVE_ID, list[0].id)
        } else {
            val created = normalizeOpenAiAsrProvider(mutator(buildLegacyOpenAiAsrProvider(prefs)))
            list.add(created)
            prefs.setPrefString(KEY_OA_ASR_ACTIVE_ID, created.id)
        }
        setOpenAiAsrProviders(prefs, json, list)
    }

    fun syncLegacyFields(prefs: Prefs, provider: Prefs.OpenAiAsrProvider?) {
        if (provider == null) return
        val normalized = normalizeOpenAiAsrProvider(provider)
        prefs.setPrefString(KEY_OA_ASR_ENDPOINT, normalized.endpoint)
        prefs.setPrefString(KEY_OA_ASR_API_KEY, normalized.apiKey)
        prefs.setPrefString(KEY_OA_ASR_MODEL, normalized.model)
        prefs.setPrefBoolean(KEY_OA_ASR_STREAMING_ENABLED, normalized.streamingEnabled)
        prefs.setPrefBoolean(KEY_OA_ASR_USE_COMPLETIONS, normalized.useCompletions)
        prefs.setPrefBoolean(KEY_OA_ASR_USE_PROMPT, normalized.usePrompt)
        prefs.setPrefString(KEY_OA_ASR_PROMPT, normalized.prompt)
        prefs.setPrefString(KEY_OA_ASR_LANGUAGE, normalized.language)
    }

    private fun buildLegacyOpenAiAsrProvider(prefs: Prefs): Prefs.OpenAiAsrProvider = normalizeOpenAiAsrProvider(
        Prefs.OpenAiAsrProvider(
            id = "default",
            name = prefs.getLocalizedString(R.string.openai_profile_default_name, 1),
            endpoint = prefs.getPrefString(KEY_OA_ASR_ENDPOINT, Prefs.DEFAULT_OA_ASR_ENDPOINT),
            apiKey = prefs.getPrefString(KEY_OA_ASR_API_KEY, ""),
            model = prefs.getPrefString(KEY_OA_ASR_MODEL, Prefs.DEFAULT_OA_ASR_MODEL),
            streamingEnabled = prefs.getPrefBoolean(KEY_OA_ASR_STREAMING_ENABLED, true),
            useCompletions = prefs.getPrefBoolean(KEY_OA_ASR_USE_COMPLETIONS, false),
            usePrompt = prefs.getPrefBoolean(KEY_OA_ASR_USE_PROMPT, false),
            prompt = prefs.getPrefString(KEY_OA_ASR_PROMPT, ""),
            language = prefs.getPrefString(KEY_OA_ASR_LANGUAGE, "")
        )
    )

    private fun normalizeOpenAiAsrProvider(provider: Prefs.OpenAiAsrProvider): Prefs.OpenAiAsrProvider = provider.copy(
        name = provider.name.trim(),
        endpoint = provider.endpoint.trim(),
        apiKey = provider.apiKey.trim(),
        model = provider.model.trim(),
        prompt = provider.prompt.trim(),
        language = provider.language.trim()
    )
}
