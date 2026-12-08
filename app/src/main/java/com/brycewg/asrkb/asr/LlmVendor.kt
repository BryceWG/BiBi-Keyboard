package com.brycewg.asrkb.asr

import com.brycewg.asrkb.R

/**
 * Reasoning mode control methods for different LLM vendors.
 */
enum class ReasoningMode {
    /** No reasoning control support */
    NONE,

    /** Control via model selection */
    MODEL_SELECTION,

    /** SiliconFlow: enable_thinking parameter */
    ENABLE_THINKING,

    /** Gemini/Groq/Cerebras/OhMyGPT: reasoning_effort parameter */
    REASONING_EFFORT,

    /** Volcengine/Zhipu: thinking.type parameter */
    THINKING_TYPE
}

/**
 * LLM (Large Language Model) vendor enumeration for AI post-processing.
 * Defines built-in providers with their endpoints, models, and configuration URLs.
 */
enum class LlmVendor(
    val id: String,
    val displayNameResId: Int,
    val endpoint: String,
    val defaultModel: String,
    val models: List<String>,
    val registerUrl: String,
    val guideUrl: String,
    /** Minimum temperature value supported by this vendor */
    val temperatureMin: Float = 0f,
    /** Maximum temperature value supported by this vendor */
    val temperatureMax: Float = 2f,
    /** How this vendor controls reasoning/thinking mode */
    val reasoningMode: ReasoningMode = ReasoningMode.NONE,
    /** Models that support reasoning control (empty = all models) */
    val reasoningModels: Set<String> = emptySet(),
    legacyPresetModels: List<String> = emptyList()
) {
    /** SiliconFlow - supports free tier and paid API */
    SF_FREE(
        id = "sf_free",
        displayNameResId = R.string.llm_vendor_sf_free,
        endpoint = "https://api.siliconflow.cn/v1",
        defaultModel = "Qwen/Qwen3-8B",
        models = listOf(
            "Qwen/Qwen3.8-27B",
            "deepseek-ai/DeepSeek-V4.1-Flash",
            "Qwen/Qwen3-8B",
            "Qwen/Qwen3-14B",
            "Qwen/Qwen3-32B",
            "Qwen/Qwen3-30B-A3B-Instruct-2507",
            "Qwen/Qwen3-235B-A22B-Thinking-2507",
            "Qwen/Qwen3-Next-80B-A3B-Instruct",
            "Qwen/Qwen3-Next-80B-A3B-Thinking",
            "deepseek-ai/DeepSeek-V3.1-Terminus",
            "deepseek-ai/DeepSeek-V3.2"
        ),
        registerUrl = "https://cloud.siliconflow.cn/i/g8thUcWa",
        guideUrl = "https://docs.siliconflow.cn/cn/api-reference/chat-completions/chat-completions",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.ENABLE_THINKING,
        reasoningModels = setOf(
            "Qwen/Qwen3.8-27B",
            "Qwen/Qwen3-8B",
            "Qwen/Qwen3-14B",
            "Qwen/Qwen3-32B",
            "Qwen/Qwen3-30B-A3B-Instruct-2507",
            "Qwen/Qwen3-30B-A3B-Thinking-2507",
            "Qwen/Qwen3-235B-A22B-Instruct-2507",
            "Qwen/Qwen3-235B-A22B-Thinking-2507",
            "deepseek-ai/DeepSeek-V3.1-Terminus",
            "deepseek-ai/DeepSeek-V3.2",
            "zai-org/GLM-4.6"
        ),
        legacyPresetModels = listOf(
            "Qwen/Qwen3-30B-A3B-Thinking-2507",
            "Qwen/Qwen3-235B-A22B-Instruct-2507",
            "zai-org/GLM-4.6"
        )
    ),

    /** OpenAI - GPT models */
    OPENAI(
        id = "openai",
        displayNameResId = R.string.llm_vendor_openai,
        endpoint = "https://api.openai.com/v1",
        defaultModel = "gpt-6-luna",
        models = listOf(
            "gpt-6-luna",
            "gpt-6.1-terra",
            "gpt-6.2-sol",
            "gpt-6.2-astra",
            "gpt-4o-mini",
            "gpt-4o",
            "gpt-4.1-mini",
            "gpt-4.1"
        ),
        registerUrl = "https://platform.openai.com/signup",
        guideUrl = "https://platform.openai.com/docs/quickstart",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf("gpt-6-luna", "gpt-6.1-terra", "gpt-6.2-sol", "gpt-6.2-astra")
    ),

    /** Google Gemini */
    GEMINI(
        id = "gemini",
        displayNameResId = R.string.llm_vendor_gemini,
        endpoint = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-3.5-flash-lite",
        models = listOf(
            "gemini-3.5-flash-lite",
            "gemini-4-hydrogen",
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-3.8-flash"
        ),
        registerUrl = "https://aistudio.google.com/apikey",
        guideUrl = "https://ai.google.dev/gemini-api/docs/openai?hl=zh-cn",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf(
            "gemini-4-hydrogen",
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-3-flash-preview",
            "gemini-3-pro-preview"
        ),
        legacyPresetModels = listOf(
            "gemini-2.0-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-3-flash-preview",
            "gemini-3-pro-preview"
        )
    ),

    /** DeepSeek */
    DEEPSEEK(
        id = "deepseek",
        displayNameResId = R.string.llm_vendor_deepseek,
        endpoint = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-flash",
        models = listOf("deepseek-flash", "deepseek-v4-pro"),
        registerUrl = "https://platform.deepseek.com/",
        guideUrl = "https://api-docs.deepseek.com/",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.THINKING_TYPE,
        reasoningModels = setOf(
            "deepseek-flash",
            "deepseek-v4-flash",
            "deepseek-v4-flash-vision-exp",
            "deepseek-v4-pro"
        ),
        legacyPresetModels = listOf(
            "deepseek-chat",
            "deepseek-reasoner"
        )
    ),

    /** Moonshot (Kimi) */
    MOONSHOT(
        id = "moonshot",
        displayNameResId = R.string.llm_vendor_moonshot,
        endpoint = "https://api.moonshot.cn/v1",
        defaultModel = "kimi-k3",
        models = listOf(
            "kimi-k3",
            "kimi-k3.1-pro",
            "kimi-k3.1-pro-highspeed"
        ),
        registerUrl = "https://platform.kimi.com/console/api-keys",
        guideUrl = "https://platform.kimi.com/docs/models",
        temperatureMin = 0f,
        temperatureMax = 1f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf("kimi-k3", "kimi-k3.1-pro", "kimi-k3.1-pro-highspeed"),
        legacyPresetModels = listOf(
            "kimi-k2-0905-preview",
            "kimi-k2-thinking"
        )
    ),

    /** Zhipu GLM */
    ZHIPU(
        id = "zhipu",
        displayNameResId = R.string.llm_vendor_zhipu,
        endpoint = "https://open.bigmodel.cn/api/paas/v4",
        defaultModel = "glm-5.3-flash",
        models = listOf(
            "glm-5.3-flash",
            "glm-5.4",
            "glm-5.3",
            "glm-5.2",
            "glm-4.7",
            "glm-4.6",
            "glm-4.5",
            "glm-4.5-air",
            "glm-4.5-flash",
            "glm-4-plus",
            "glm-4-flashx"
        ),
        registerUrl = "https://bigmodel.cn/usercenter/proj-mgmt/apikeys",
        guideUrl = "https://docs.bigmodel.cn/api-reference",
        temperatureMin = 0f,
        temperatureMax = 1f,
        reasoningMode = ReasoningMode.THINKING_TYPE,
        reasoningModels = setOf(
            "glm-5.4",
            "glm-5.3",
            "glm-5.3-flash",
            "glm-5.2",
            "glm-4.7",
            "glm-4.6",
            "glm-4.5",
            "glm-4.5-air",
            "glm-4.5-flash"
        )
    ),

    /** Volcengine (火山引擎) */
    VOLCENGINE(
        id = "volcengine",
        displayNameResId = R.string.llm_vendor_volcengine,
        endpoint = "https://ark.cn-beijing.volces.com/api/v3",
        defaultModel = "doubao-seed-2-1-lite-260915",
        models = listOf(
            "doubao-seed-2-1-lite-260915",
            "doubao-seed-2-1-pro-260915",
            "doubao-seed-2-1-turbo-260628",
            "doubao-seed-2-0-mini-260428"
        ),
        registerUrl = "https://console.volcengine.com/ark",
        guideUrl = "https://www.volcengine.com/docs/82379/1399328",
        temperatureMin = 0f,
        temperatureMax = 1f,
        reasoningMode = ReasoningMode.THINKING_TYPE,
        reasoningModels = setOf(
            "doubao-seed-2-1-lite-260915",
            "doubao-seed-2-1-pro-260915",
            "doubao-seed-2-1-turbo-260628",
            "doubao-seed-2-0-mini-260428",
            "doubao-seed-1-6-lite-251015",
            "doubao-seed-1-6-251015",
            "doubao-seed-1-6-flash-250828",
            "deepseek-v3-1-terminus",
            "deepseek-v3-2-251201"
        ),
        legacyPresetModels = listOf(
            "doubao-seed-1-6-lite-251015",
            "doubao-seed-1-6-251015",
            "doubao-seed-1-6-flash-250828",
            "deepseek-v3-1-terminus",
            "deepseek-v3-2-251201"
        )
    ),

    /** Groq - fast inference */
    GROQ(
        id = "groq",
        displayNameResId = R.string.llm_vendor_groq,
        endpoint = "https://api.groq.com/openai/v1",
        defaultModel = "openai/gpt-oss-20b",
        models = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b"
        ),
        registerUrl = "https://console.groq.com/keys",
        guideUrl = "https://console.groq.com/docs/api-reference#chat-create",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf(
            "qwen/qwen3-32b",
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b"
        ),
        legacyPresetModels = listOf(
            "moonshotai/kimi-k2-instruct-0905",
            "qwen/qwen3-32b",
            "llama-3.3-70b-versatile",
            "meta-llama/llama-4-maverick-17b-128e-instruct"
        )
    ),

    /** Cerebras - fast inference */
    CEREBRAS(
        id = "cerebras",
        displayNameResId = R.string.llm_vendor_cerebras,
        endpoint = "https://api.cerebras.ai/v1",
        defaultModel = "gpt-oss-120b",
        models = listOf("gpt-oss-120b", "qwen-3.8-27b"),
        registerUrl = "https://cloud.cerebras.ai/platform",
        guideUrl = "https://inference-docs.cerebras.ai/api-reference/chat-completions",
        temperatureMin = 0f,
        temperatureMax = 1.5f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf("gpt-oss-120b", "qwen-3.8-27b"),
        legacyPresetModels = listOf(
            "llama3.1-8b",
            "llama-3.3-70b",
            "qwen-3-32b",
            "qwen-3-235b-a22b-instruct-2507",
            "zai-glm-4.6"
        )
    ),

    /** OhMyGPT - multi-provider relay */
    OHMYGPT(
        id = "ohmygpt",
        displayNameResId = R.string.llm_vendor_ohmygpt,
        endpoint = "https://cn2us02.opapi.win/v1",
        defaultModel = "openai/gpt-4o-mini",
        models = listOf(
            "openai/gpt-4o-mini",
            "openai/gpt-4.1-mini",
            "openai/gpt-6.2-sol",
            "openai/gpt-6.2-astra",
            "google/gemini-4-hydrogen",
            "google/gemini-4-neon",
            "google/gemini-4-carbon",
            "anthropic/claude-haiku-5-5",
            "anthropic/claude-sonnet-5-5"
        ),
        registerUrl = "https://x.dogenet.win/i/CXuHm49s",
        guideUrl = "https://docs.ohmygpt.com/zh",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf(
            "openai/gpt-6.2-sol",
            "openai/gpt-6.2-astra",
            "google/gemini-4-hydrogen",
            "google/gemini-4-neon",
            "google/gemini-4-carbon",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "claude-haiku-4-5",
            "claude-sonnet-4-5",
            "gpt-5-mini",
            "gpt-5-nano"
        ),
        legacyPresetModels = listOf(
            "gpt-4o-mini",
            "gpt-4o",
            "gpt-4.1-mini",
            "gpt-4.1-nano",
            "gpt-4.1",
            "gpt-5-mini",
            "gpt-5-nano",
            "gemini-2.0-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "claude-haiku-4-5",
            "claude-sonnet-4-5"
        )
    ),

    /** Requesty - multi-provider router */
    REQUESTY(
        id = "requesty",
        displayNameResId = R.string.llm_vendor_requesty,
        endpoint = "https://router.requesty.ai/v1",
        defaultModel = "gpt-5.4-mini",
        models = listOf(
            "gpt-5.4-mini",
            "gpt-5.4-nano",
            "gpt-5.4",
            "claude-haiku-4-5",
            "claude-sonnet-4-6",
            "gemini-3.5-flash-lite",
            "gemini-3.5-flash",
            "deepseek-v4-flash",
            "qwen3.8-flash",
            "kimi-k2.6",
            "glm-5.3-flash"
        ),
        registerUrl = "https://app.requesty.ai/api-keys",
        guideUrl = "https://docs.requesty.ai",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf(
            "gpt-5.4-mini",
            "gpt-5.4-nano",
            "gpt-5.4",
            "claude-haiku-4-5",
            "claude-sonnet-4-6",
            "gemini-3.5-flash-lite",
            "gemini-3.5-flash",
            "deepseek-v4-flash",
            "qwen3.8-flash",
            "kimi-k2.6",
            "glm-5.3-flash"
        )
    ),

    /** Fireworks AI - fast inference with multiple models */
    FIREWORKS(
        id = "fireworks",
        displayNameResId = R.string.llm_vendor_fireworks,
        endpoint = "https://api.fireworks.ai/inference/v1",
        defaultModel = "accounts/fireworks/models/deepseek-v4p1-flash",
        models = listOf(
            "accounts/fireworks/models/deepseek-v4p1-flash",
            "accounts/fireworks/models/deepseek-v4p1-flash-1017",
            "accounts/fireworks/models/kimi-k3",
            "accounts/fireworks/models/kimi-k3p1-pro",
            "accounts/fireworks/models/glm-5p3",
            "accounts/fireworks/models/glm-5p3-flash",
            // DeepSeek models
            "accounts/fireworks/models/deepseek-v3p2",
            "accounts/fireworks/models/deepseek-v3p1-terminus",
            // Kimi models
            "accounts/fireworks/models/kimi-k2-instruct-0905",
            "accounts/fireworks/models/kimi-k2-thinking",
            // GPT-OSS models (Harmony)
            "accounts/fireworks/models/gpt-oss-120b",
            "accounts/fireworks/models/gpt-oss-20b",
            // GLM models
            "accounts/fireworks/models/glm-4p6",
            "accounts/fireworks/models/glm-4p7"
        ),
        registerUrl = "https://fireworks.ai/login",
        guideUrl = "https://docs.fireworks.ai/",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.REASONING_EFFORT,
        reasoningModels = setOf(
            "accounts/fireworks/models/deepseek-v4p1-flash",
            "accounts/fireworks/models/deepseek-v4p1-flash-1017",
            // DeepSeek V3.1/V3.2: binary on/off, default off
            "accounts/fireworks/models/deepseek-v3p1-terminus",
            "accounts/fireworks/models/deepseek-v3p2",
            // GLM 4.5/4.6: binary on/off, default on
            "accounts/fireworks/models/glm-4p6",
            "accounts/fireworks/models/glm-4p7",
            // GPT-OSS: only low/medium/high, no 'none' support
            "accounts/fireworks/models/gpt-oss-120b",
            "accounts/fireworks/models/gpt-oss-20b"
        )
    ),

    /** 阿里千问（原 DashScope / 百炼 compatible-mode） */
    DASHSCOPE(
        id = "dashscope",
        displayNameResId = R.string.llm_vendor_dashscope,
        endpoint = "https://maas.qianwenaiapi.com/compatible-mode/v1",
        defaultModel = "qwen3.7-plus",
        models = listOf(
            "qwen3.7-plus",
            "qwen3.8-flash",
            "qwen3.8-max",
            "qwen4-max",
            "qwen3.5-plus",
            "qwen3.5-397b-a17b",
            "qwen3-max"
        ),
        registerUrl = "https://platform.qianwenai.com",
        guideUrl = "https://platform.qianwenai.com/docs/developer-guides/getting-started/first-api-call",
        temperatureMin = 0f,
        temperatureMax = 2f,
        reasoningMode = ReasoningMode.ENABLE_THINKING,
        reasoningModels = setOf(
            "qwen3.7-plus",
            "qwen3.8-flash",
            "qwen3.8-max",
            "qwen4-max",
            "qwen3.5-plus",
            "qwen3.5-397b-a17b",
            "qwen3-max"
        )
    ),

    /** Decision models for automatic prompt selection. Keep the persisted vendor ID for existing settings. */
    TYPESAFE(
        id = "typesafe",
        displayNameResId = R.string.llm_vendor_decision_models,
        endpoint = "",
        defaultModel = "jev-latest",
        models = listOf("jev-latest"),
        registerUrl = "https://typesafe.ai/",
        guideUrl = "https://typesafe.ai/",
        temperatureMin = 0f,
        temperatureMax = 0f
    ),

    /** Custom - user-defined OpenAI-compatible API */
    CUSTOM(
        id = "custom",
        displayNameResId = R.string.llm_vendor_custom,
        endpoint = "",
        defaultModel = "",
        models = emptyList(),
        registerUrl = "",
        guideUrl = ""
    );

    /** Whether this vendor requires an API key */
    val requiresApiKey: Boolean
        get() = this != SF_FREE

    /** Whether this vendor uses built-in endpoint (not user-configurable) */
    val hasBuiltinEndpoint: Boolean
        get() = this != CUSTOM && endpoint.isNotBlank()

    val classifierOnly: Boolean
        get() = this == TYPESAFE

    // 已移出选择器的预设仍使用内置参数，避免套用为其他模型保存的自定义 JSON。
    internal val modelsWithLegacyPresets: List<String> = models + legacyPresetModels

    internal fun supportsTemperature(model: String): Boolean = when (this) {
        OPENAI, MOONSHOT -> model !in reasoningModels
        OHMYGPT -> !model.startsWith("openai/gpt-6.2-") &&
            model != "anthropic/claude-haiku-5-5" &&
            model != "anthropic/claude-sonnet-5-5"
        else -> true
    }

    internal fun alwaysUsesReasoning(model: String): Boolean = when (this) {
        OPENAI -> model == "gpt-6.2-sol" || model == "gpt-6.2-astra"
        GEMINI -> model in reasoningModels && model != "gemini-2.5-flash-lite"
        MOONSHOT -> model in reasoningModels
        ZHIPU -> model == "glm-5.4" || model == "glm-5.3" || model == "glm-5.3-flash"
        GROQ -> model == "openai/gpt-oss-20b" || model == "openai/gpt-oss-120b"
        CEREBRAS -> model == "gpt-oss-120b"
        OHMYGPT -> model.startsWith("google/gemini-4-") || model.startsWith("openai/gpt-6.2-")
        FIREWORKS ->
            model == "accounts/fireworks/models/gpt-oss-120b" ||
                model == "accounts/fireworks/models/gpt-oss-20b"
        else -> false
    }

    /** Check if the current model supports reasoning control */
    fun supportsReasoningControl(model: String): Boolean = when (reasoningMode) {
        ReasoningMode.NONE -> false
        ReasoningMode.MODEL_SELECTION -> false // Controlled via model selection, no switch needed
        else -> reasoningModels.isEmpty() || reasoningModels.contains(model)
    }

    companion object {
        /** Get vendor by ID, defaulting to SF_FREE if not found */
        fun fromId(id: String?): LlmVendor = when (id?.lowercase()) {
            OPENAI.id -> OPENAI
            GEMINI.id -> GEMINI
            DEEPSEEK.id -> DEEPSEEK
            MOONSHOT.id -> MOONSHOT
            ZHIPU.id -> ZHIPU
            VOLCENGINE.id -> VOLCENGINE
            GROQ.id -> GROQ
            CEREBRAS.id -> CEREBRAS
            OHMYGPT.id -> OHMYGPT
            REQUESTY.id -> REQUESTY
            FIREWORKS.id -> FIREWORKS
            DASHSCOPE.id -> DASHSCOPE
            TYPESAFE.id -> TYPESAFE
            CUSTOM.id -> CUSTOM
            else -> SF_FREE
        }

        /**
         * Get all vendors for UI selection.
         * Ordered by: Free tier -> Domestic (China) -> International -> Custom
         */
        fun allVendors(): List<LlmVendor> = listOf(
            SF_FREE, // 1. Free service
            DEEPSEEK, // 2. Domestic - popular
            ZHIPU, // 3. Domestic
            MOONSHOT, // 4. Domestic
            VOLCENGINE, // 5. Domestic
            DASHSCOPE, // 6. Domestic - Alibaba
            OPENAI, // 7. International
            GEMINI, // 8. International
            GROQ, // 9. International - free tier
            CEREBRAS, // 10. International - free tier
            FIREWORKS, // 11. International - fast inference
            OHMYGPT, // 12. Relay platform
            REQUESTY, // 13. Relay platform
            TYPESAFE, // 14. Decision-only classifier
            CUSTOM // 15. Custom
        )

        /** Get built-in vendors (excluding custom) */
        fun builtinVendors(): List<LlmVendor> = allVendors().filter { it != CUSTOM }
    }
}
