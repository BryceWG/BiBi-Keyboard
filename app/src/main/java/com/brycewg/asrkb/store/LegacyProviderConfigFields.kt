// Shared field keys, value types, and defaults for legacy ASR provider config migration.
package com.brycewg.asrkb.store

import com.brycewg.asrkb.asr.GeminiAsrMode
import com.brycewg.asrkb.asr.TencentAsrModelCatalog
import com.brycewg.asrkb.asr.VolcAsrModelCatalog
import com.brycewg.asrkb.asr.provider.ConfigValue

internal enum class LegacyFieldType {
    STRING,
    FLOAT,
    INT,
    BOOLEAN,
    STRING_LIST
}

internal data class LegacyFieldSpec(
    val key: String,
    val type: LegacyFieldType,
    val legacyKey: String,
    val defaultValue: ConfigValue,
    val profileDefaultValue: ConfigValue = defaultValue,
    val trim: Boolean = false,
    val migrationOnly: Boolean = false,
    val stringListDecoder: ((String) -> List<String>)? = null,
    val intRange: IntRange? = null
)

internal object LegacyProviderConfigFields {
    object OpenAi {
        const val ENDPOINT = "endpoint"
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val STREAMING_ENABLED = "streamingEnabled"
        const val USE_COMPLETIONS = "useCompletions"
        const val USE_PROMPT = "usePrompt"
        const val PROMPT = "prompt"
        const val LANGUAGE = "language"
        const val AUTO_LANGUAGE = "auto"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OA_ASR_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_OA_ASR_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OA_ASR_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OA_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_OA_ASR_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = STREAMING_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_OA_ASR_STREAMING_ENABLED,
                defaultValue = ConfigValue.BooleanValue(true),
                profileDefaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = USE_COMPLETIONS,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_OA_ASR_USE_COMPLETIONS,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = USE_PROMPT,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_OA_ASR_USE_PROMPT,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OA_ASR_PROMPT,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OA_ASR_LANGUAGE,
                defaultValue = ConfigValue.StringValue(AUTO_LANGUAGE),
                trim = true
            )
        )
    }

    object StepAudio {
        const val API_KEY_PAYGO = "apiKeyPaygo"
        const val API_KEY_CODING_PLAN = "apiKeyCodingPlan"
        const val API_KEY_CUSTOM = "apiKeyCustom"

        // Previous migrated profile fields, read only by the one-time config upgrade.
        const val LEGACY_CONFIG_API_KEY = "apiKey"
        const val LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON = "legacyApiKeysByPresetJson"
        const val ENDPOINT_PRESET = "endpointPreset"
        const val ENDPOINT = "endpoint"
        const val STREAM_ENDPOINT = "streamEndpoint"
        const val MODEL = "model"
        const val LANGUAGE = "language"
        const val AUTO_LANGUAGE = "auto"
        const val USE_ITN = "useItn"

        val apiKeyFieldByPreset: Map<String, String> = linkedMapOf(
            Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO to API_KEY_PAYGO,
            Prefs.STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN to API_KEY_CODING_PLAN,
            Prefs.STEPAUDIO_ENDPOINT_PRESET_CUSTOM to API_KEY_CUSTOM
        )

        val apiKeyFieldKeys: List<String> = apiKeyFieldByPreset.values.toList()

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = ENDPOINT_PRESET,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_STEPAUDIO_ENDPOINT_PRESET,
                defaultValue = ConfigValue.StringValue(Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO),
                trim = true
            ),
            LegacyFieldSpec(
                key = ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_STEPAUDIO_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_STEPAUDIO_ASR_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = STREAM_ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_STEPAUDIO_STREAM_ENDPOINT,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_STEPAUDIO_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_STEPAUDIO_ASR_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_STEPAUDIO_LANGUAGE,
                defaultValue = ConfigValue.StringValue("zh"),
                trim = true
            ),
            LegacyFieldSpec(
                key = USE_ITN,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_STEPAUDIO_USE_ITN,
                defaultValue = ConfigValue.BooleanValue(true)
            )
        )
    }

    object Gemini {
        const val MODE = "asrMode"
        const val ENDPOINT = "endpoint"
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val GEMINI_MODEL = "geminiModel"
        const val PROMPT = "prompt"
        const val DISABLE_THINKING = "disableThinking"
        const val TRANSCRIBE_ENDPOINT = "transcribeEndpoint"
        const val TRANSCRIBE_API_KEY = "transcribeApiKey"
        const val TRANSCRIBE_MODEL = "transcribeModel"
        const val TRANSCRIBE_LIVE_ENABLED = "transcribeLiveEnabled"
        const val TRANSCRIBE_LANGUAGES = "transcribeLanguages"
        const val TRANSCRIBE_SMART_ENABLED = "transcribeSmartEnabled"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = MODE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEMINI_ASR_MODE,
                defaultValue = ConfigValue.StringValue(GeminiAsrMode.Gemini.id),
                trim = true
            ),
            LegacyFieldSpec(
                key = ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_GEM_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING_LIST,
                legacyKey = KEY_GEM_API_KEY,
                defaultValue = ConfigValue.StringListValue(emptyList()),
                stringListDecoder = { raw -> decodeGeminiApiKeys(raw) }
            ),
            LegacyFieldSpec(
                key = GEMINI_MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_GEM_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_PROMPT,
                defaultValue = ConfigValue.StringValue("")
            ),
            LegacyFieldSpec(
                key = DISABLE_THINKING,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_GEMINI_DISABLE_THINKING,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_TRANSCRIBE_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_TRANSCRIBE_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_GEM_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_GEM_TRANSCRIBE_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_GEM_TRANSCRIBE_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_LIVE_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_GEM_TRANSCRIBE_LIVE_ENABLED,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_LANGUAGES,
                type = LegacyFieldType.STRING_LIST,
                legacyKey = KEY_GEM_TRANSCRIBE_LANGUAGE,
                defaultValue = ConfigValue.StringListValue(emptyList()),
                stringListDecoder = { raw -> GeminiTranscribeLanguages.decode(raw).codes }
            ),
            LegacyFieldSpec(
                key = TRANSCRIBE_SMART_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_GEM_TRANSCRIBE_SMART_ENABLED,
                defaultValue = ConfigValue.BooleanValue(false)
            )
        )
    }

    object SiliconFlow {
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val USE_OMNI = "useOmni"
        const val OMNI_PROMPT = "omniPrompt"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_SF_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_SF_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_SF_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = USE_OMNI,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_SF_USE_OMNI,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = OMNI_PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_SF_OMNI_PROMPT,
                defaultValue = ConfigValue.StringValue("")
            )
        )
    }

    object Soniox {
        const val API_KEY = "apiKey"
        const val STREAMING_ENABLED = "streamingEnabled"
        const val ENDPOINT_SENSITIVITY_LEVEL = "endpointSensitivityLevel"
        const val LANGUAGES = "languages"
        const val LANGUAGE_HINTS_STRICT = "languageHintsStrict"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_SONIOX_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = STREAMING_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_SONIOX_STREAMING_ENABLED,
                defaultValue = ConfigValue.BooleanValue(true)
            ),
            LegacyFieldSpec(
                key = ENDPOINT_SENSITIVITY_LEVEL,
                type = LegacyFieldType.INT,
                legacyKey = KEY_SONIOX_ENDPOINT_SENSITIVITY_LEVEL,
                defaultValue = ConfigValue.IntValue(Prefs.DEFAULT_SONIOX_ENDPOINT_SENSITIVITY_LEVEL),
                intRange = IntRange(
                    Prefs.SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MIN,
                    Prefs.SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MAX
                )
            ),
            LegacyFieldSpec(
                key = LANGUAGES,
                type = LegacyFieldType.STRING_LIST,
                legacyKey = KEY_SONIOX_LANGUAGES,
                defaultValue = ConfigValue.StringListValue(emptyList()),
                stringListDecoder = { raw -> SonioxLanguagesStore.decode(raw, "") }
            ),
            LegacyFieldSpec(
                key = LANGUAGE_HINTS_STRICT,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_SONIOX_LANGUAGE_HINTS_STRICT,
                defaultValue = ConfigValue.BooleanValue(false)
            )
        )
    }

    object ElevenLabs {
        const val API_KEY = "apiKey"
        const val LANGUAGE = "language"
        const val STREAMING_ENABLED = "streamingEnabled"
        const val AUTO_LANGUAGE = "auto"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_ELEVEN_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_ELEVEN_LANGUAGE_CODE,
                defaultValue = ConfigValue.StringValue(AUTO_LANGUAGE),
                trim = true
            ),
            LegacyFieldSpec(
                key = STREAMING_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_ELEVEN_STREAMING_ENABLED,
                defaultValue = ConfigValue.BooleanValue(true)
            )
        )
    }

    object OpenRouter {
        const val ENDPOINT = "endpoint"
        const val API_KEY = "apiKey"
        const val MODEL = "model"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OPENROUTER_ASR_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_OPENROUTER_ASR_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OPENROUTER_ASR_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_OPENROUTER_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_OPENROUTER_ASR_MODEL),
                trim = true
            )
        )
    }

    object Cohere {
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val LANGUAGE = "language"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_COHERE_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_COHERE_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_COHERE_ASR_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_COHERE_ASR_LANGUAGE,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_COHERE_ASR_LANGUAGE),
                trim = true
            )
        )
    }

    object DeepSeek {
        const val API_KEY = "apiKey"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DEEPSEEK_ASR_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            )
        )
    }

    object Tencent {
        const val APP_ID = "appId"
        const val SECRET_ID = "secretId"
        const val SECRET_KEY = "secretKey"
        const val ENGINE_CATEGORY = "engineCategory"
        const val ENGINE_TYPE = "engineType"
        const val VAD_ENABLED = "vadEnabled"

        val credentialKeys: List<String> = listOf(APP_ID, SECRET_ID, SECRET_KEY)

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = APP_ID,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_TENCENT_APP_ID,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = SECRET_ID,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_TENCENT_SECRET_ID,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = SECRET_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_TENCENT_SECRET_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = ENGINE_CATEGORY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_TENCENT_ENGINE_CATEGORY,
                defaultValue = ConfigValue.StringValue(TencentAsrModelCatalog.DEFAULT_CATEGORY.id),
                trim = true
            ),
            LegacyFieldSpec(
                key = ENGINE_TYPE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_TENCENT_ENGINE_TYPE,
                defaultValue = ConfigValue.StringValue(TencentAsrModelCatalog.DEFAULT_MODEL_ID),
                trim = true
            ),
            LegacyFieldSpec(
                key = VAD_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_TENCENT_VAD_ENABLED,
                defaultValue = ConfigValue.BooleanValue(false)
            )
        )
    }

    object DashScope {
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val LANGUAGE = "language"
        const val KEEP_DIALECT = "keepDialect"
        const val AUTO_POLISH = "autoPolish"
        const val REGION = "region"
        const val CUSTOM_ENDPOINT = "customEndpoint"
        const val PROMPT = "prompt"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DASH_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DASH_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_DASH_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING_LIST,
                legacyKey = KEY_DASH_LANGUAGE,
                defaultValue = ConfigValue.StringListValue(emptyList()),
                stringListDecoder = { raw -> DashScopePrefsCompat.parseDashLanguages(raw) }
            ),
            LegacyFieldSpec(
                key = KEEP_DIALECT,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_DASH_KEEP_DIALECT,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = AUTO_POLISH,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_DASH_AUTO_POLISH,
                defaultValue = ConfigValue.BooleanValue(true)
            ),
            LegacyFieldSpec(
                key = REGION,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DASH_REGION,
                defaultValue = ConfigValue.StringValue(DashScopePrefsCompat.DASH_REGION_CN),
                trim = true
            ),
            LegacyFieldSpec(
                key = CUSTOM_ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DASH_CUSTOM_ENDPOINT,
                defaultValue = ConfigValue.StringValue("")
            ),
            LegacyFieldSpec(
                key = PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_DASH_PROMPT,
                defaultValue = ConfigValue.StringValue("")
            )
        )
    }

    object Volc {
        const val USE_NEW_AUTH = "useNewAuth"
        const val API_KEY = "apiKey"
        const val APP_KEY = "appKey"
        const val ACCESS_KEY = "accessKey"
        const val MODEL = "model"
        const val LANGUAGE = "language"
        const val DDC_ENABLED = "ddcEnabled"
        const val VAD_ENABLED = "vadEnabled"
        const val NONSTREAM_ENABLED = "nonstreamEnabled"
        const val AUTO_LANGUAGE = "auto"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = USE_NEW_AUTH,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_VOLC_USE_NEW_AUTH,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_VOLC_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = APP_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_APP_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = ACCESS_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_ACCESS_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_VOLC_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(VolcAsrModelCatalog.DEFAULT_ID),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_VOLC_LANGUAGE,
                defaultValue = ConfigValue.StringValue(AUTO_LANGUAGE),
                trim = true
            ),
            LegacyFieldSpec(
                key = DDC_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_VOLC_DDC_ENABLED,
                defaultValue = ConfigValue.BooleanValue(true)
            ),
            LegacyFieldSpec(
                key = VAD_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_VOLC_VAD_ENABLED,
                defaultValue = ConfigValue.BooleanValue(false)
            ),
            LegacyFieldSpec(
                key = NONSTREAM_ENABLED,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_VOLC_NONSTREAM_ENABLED,
                defaultValue = ConfigValue.BooleanValue(true)
            )
        )
    }

    object MiMo {
        const val API_KEY_CN = "apiKeyCn"
        const val API_KEY_SGP = "apiKeySgp"
        const val API_KEY_AMS = "apiKeyAms"
        const val API_KEY_PAYGO = "apiKeyPaygo"
        const val API_KEY_CUSTOM = "apiKeyCustom"

        // Previous migrated profile fields, read only by the one-time config upgrade.
        const val LEGACY_CONFIG_API_KEY = "apiKey"
        const val LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON = "legacyApiKeysByPresetJson"
        const val ENDPOINT_PRESET = "endpointPreset"
        const val ENDPOINT = "endpoint"
        const val MODEL = "model"
        const val LANGUAGE = "language"
        const val PROMPT = "prompt"
        const val DISABLE_THINKING = "disableThinking"

        const val DEFAULT_MODEL = "mimo-v2.5-asr"
        const val DEFAULT_PROMPT = "请将以下音频准确转写为文字"

        val apiKeyFieldByPreset: Map<String, String> = linkedMapOf(
            Prefs.MIMO_ENDPOINT_PRESET_CN to API_KEY_CN,
            Prefs.MIMO_ENDPOINT_PRESET_SGP to API_KEY_SGP,
            Prefs.MIMO_ENDPOINT_PRESET_AMS to API_KEY_AMS,
            Prefs.MIMO_ENDPOINT_PRESET_PAYGO to API_KEY_PAYGO,
            Prefs.MIMO_ENDPOINT_PRESET_CUSTOM to API_KEY_CUSTOM
        )

        val apiKeyFieldKeys: List<String> = apiKeyFieldByPreset.values.toList()

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = ENDPOINT_PRESET,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_MIMO_ASR_ENDPOINT_PRESET,
                defaultValue = ConfigValue.StringValue(Prefs.MIMO_ENDPOINT_PRESET_PAYGO),
                trim = true
            ),
            LegacyFieldSpec(
                key = ENDPOINT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_MIMO_ASR_ENDPOINT,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_MIMO_ASR_ENDPOINT),
                trim = true
            ),
            LegacyFieldSpec(
                key = MODEL,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_MIMO_ASR_MODEL,
                defaultValue = ConfigValue.StringValue(DEFAULT_MODEL),
                trim = true
            ),
            LegacyFieldSpec(
                key = LANGUAGE,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_MIMO_ASR_LANGUAGE,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_MIMO_ASR_LANGUAGE),
                trim = true
            ),
            LegacyFieldSpec(
                key = PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_MIMO_ASR_PROMPT,
                defaultValue = ConfigValue.StringValue(DEFAULT_PROMPT)
            ),
            LegacyFieldSpec(
                key = DISABLE_THINKING,
                type = LegacyFieldType.BOOLEAN,
                legacyKey = KEY_MIMO_ASR_DISABLE_THINKING,
                defaultValue = ConfigValue.BooleanValue(false)
            )
        )
    }

    object Zhipu {
        const val API_KEY = "apiKey"
        const val MODEL = "model"
        const val TEMPERATURE = "temperature"
        const val PROMPT = "prompt"

        val fields: List<LegacyFieldSpec> = listOf(
            LegacyFieldSpec(
                key = API_KEY,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_ZHIPU_API_KEY,
                defaultValue = ConfigValue.StringValue(""),
                trim = true
            ),
            LegacyFieldSpec(
                key = TEMPERATURE,
                type = LegacyFieldType.FLOAT,
                legacyKey = KEY_ZHIPU_TEMPERATURE,
                defaultValue = ConfigValue.StringValue(Prefs.DEFAULT_ZHIPU_TEMPERATURE.toString())
            ),
            LegacyFieldSpec(
                key = PROMPT,
                type = LegacyFieldType.STRING,
                legacyKey = KEY_ZHIPU_PROMPT,
                defaultValue = ConfigValue.StringValue("")
            )
        )
    }

    val migrationOnlyFieldKeys: Set<String> by lazy {
        buildSet {
            listOf(
                OpenAi.fields,
                StepAudio.fields,
                Gemini.fields,
                SiliconFlow.fields,
                Soniox.fields,
                ElevenLabs.fields,
                OpenRouter.fields,
                Cohere.fields,
                DeepSeek.fields,
                DashScope.fields,
                Volc.fields,
                MiMo.fields,
                Zhipu.fields,
                Tencent.fields
            ).forEach { specs ->
                specs.filter { it.migrationOnly }.forEach { add(it.key) }
            }
        }
    }

    fun isMigrationOnlyField(key: String): Boolean = key in migrationOnlyFieldKeys
}

internal fun decodeGeminiApiKeys(raw: String): List<String> = raw.split('\n')
    .map { it.trim() }
    .filter { it.isNotEmpty() }

internal fun encodeGeminiApiKeys(keys: List<String>): String = keys
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .joinToString("\n")
