// plugins/cohere/index.ts
var ENDPOINT = "https://api.cohere.com/v2/audio/transcriptions";
var DEFAULT_MODEL = "cohere-transcribe-03-2026";
var ARABIC_MODEL = "cohere-transcribe-arabic-07-2026";
var DEFAULT_LANGUAGE = "zh";
var GENERAL_LANGUAGES = [
  "zh",
  "en",
  "ar",
  "ja",
  "ko",
  "de",
  "fr",
  "it",
  "es",
  "pt",
  "el",
  "nl",
  "pl",
  "vi"
];
var ARABIC_LANGUAGES = ["ar", "en"];
var LANGUAGE_OPTIONS = [
  {
    value: "zh",
    label: { default: "Chinese", "zh-CN": "中文", "zh-TW": "中文", ja: "中国語", ar: "الصينية" }
  },
  {
    value: "en",
    label: { default: "English", "zh-CN": "英语", "zh-TW": "英語", ja: "英語", ar: "الإنجليزية" }
  },
  {
    value: "ar",
    label: { default: "Arabic", "zh-CN": "阿拉伯语", "zh-TW": "阿拉伯語", ja: "アラビア語", ar: "العربية" }
  },
  {
    value: "ja",
    label: { default: "Japanese", "zh-CN": "日语", "zh-TW": "日語", ja: "日本語", ar: "اليابانية" }
  },
  {
    value: "ko",
    label: { default: "Korean", "zh-CN": "韩语", "zh-TW": "韓語", ja: "韓国語", ar: "الكورية" }
  },
  {
    value: "de",
    label: { default: "German", "zh-CN": "德语", "zh-TW": "德語", ja: "ドイツ語", ar: "الألمانية" }
  },
  {
    value: "fr",
    label: { default: "French", "zh-CN": "法语", "zh-TW": "法語", ja: "フランス語", ar: "الفرنسية" }
  },
  {
    value: "it",
    label: { default: "Italian", "zh-CN": "意大利语", "zh-TW": "義大利語", ja: "イタリア語", ar: "الإيطالية" }
  },
  {
    value: "es",
    label: { default: "Spanish", "zh-CN": "西班牙语", "zh-TW": "西班牙語", ja: "スペイン語", ar: "الإسبانية" }
  },
  {
    value: "pt",
    label: { default: "Portuguese", "zh-CN": "葡萄牙语", "zh-TW": "葡萄牙語", ja: "ポルトガル語", ar: "البرتغالية" }
  },
  {
    value: "el",
    label: { default: "Greek", "zh-CN": "希腊语", "zh-TW": "希臘語", ja: "ギリシャ語", ar: "اليونانية" }
  },
  {
    value: "nl",
    label: { default: "Dutch", "zh-CN": "荷兰语", "zh-TW": "荷蘭語", ja: "オランダ語", ar: "الهولندية" }
  },
  {
    value: "pl",
    label: { default: "Polish", "zh-CN": "波兰语", "zh-TW": "波蘭語", ja: "ポーランド語", ar: "البولندية" }
  },
  {
    value: "vi",
    label: { default: "Vietnamese", "zh-CN": "越南语", "zh-TW": "越南語", ja: "ベトナム語", ar: "الفيتنامية" }
  }
];
function supportedLanguages(model) {
  if (model === DEFAULT_MODEL) return GENERAL_LANGUAGES;
  if (model === ARABIC_MODEL) return ARABIC_LANGUAGES;
  return null;
}
function normalizeLanguage(model, rawLanguage) {
  const language = String(rawLanguage ?? "").trim();
  const supported = supportedLanguages(model);
  if (supported === null) return language.length > 0 ? language : DEFAULT_LANGUAGE;
  if (supported.includes(language)) return language;
  return model === ARABIC_MODEL ? "ar" : DEFAULT_LANGUAGE;
}
function parseJson(response) {
  try {
    return response.json();
  } catch (error) {
    host.http.markBusinessError(response.requestId, "INVALID_JSON", "Response body is not valid JSON");
    throw error;
  }
}
function handleBusinessError(response, data) {
  if (data === null || typeof data !== "object" || Array.isArray(data)) return null;
  const errorValue = data.error;
  if (errorValue && typeof errorValue === "object" && !Array.isArray(errorValue)) {
    const errorRecord = errorValue;
    const rawCode = errorRecord.code;
    const code = typeof rawCode === "string" || typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "API_ERROR";
    const message = typeof errorRecord.message === "string" && errorRecord.message.trim().length > 0 ? errorRecord.message.trim() : "API error";
    host.http.markBusinessError(response.requestId, code, message);
    return { error: { code, message, retryable: false } };
  }
  if (typeof errorValue === "string" && errorValue.trim().length > 0) {
    const message = errorValue.trim();
    host.http.markBusinessError(response.requestId, "API_ERROR", message);
    return { error: { code: "API_ERROR", message, retryable: false } };
  }
  return null;
}
var plugin = {
  manifest: {
    id: "cohere",
    name: {
      default: "Cohere",
      "zh-CN": "Cohere",
      "zh-TW": "Cohere",
      ja: "Cohere",
      ar: "Cohere"
    },
    description: {
      default: "Cohere speech recognition (Cohere Transcribe).",
      "zh-CN": "Cohere 语音识别（Cohere Transcribe）。",
      "zh-TW": "Cohere 語音辨識（Cohere Transcribe）。",
      ja: "Cohere 音声認識（Cohere Transcribe）。",
      ar: "التعرّف على الكلام عبر Cohere (Cohere Transcribe)."
    },
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["online", "non_streaming", "custom"],
    capabilities: ["batch", "backup_candidate"],
    allowedDomains: ["api.cohere.com"],
    batchAudioFormat: "wav_16k_mono",
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: {
          default: "Cohere API Key",
          "zh-CN": "Cohere API Key",
          "zh-TW": "Cohere API Key",
          ja: "Cohere APIキー",
          ar: "مفتاح Cohere API"
        }
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_MODEL,
        allowCustom: true,
        options: [
          { value: DEFAULT_MODEL, label: DEFAULT_MODEL },
          { value: ARABIC_MODEL, label: ARABIC_MODEL }
        ],
        label: {
          default: "Recognition model",
          "zh-CN": "识别模型",
          "zh-TW": "辨識模型",
          ja: "認識モデル",
          ar: "نموذج التعرّف"
        }
      },
      {
        key: "language",
        type: "select",
        role: "language",
        required: true,
        defaultValue: DEFAULT_LANGUAGE,
        options: LANGUAGE_OPTIONS,
        label: {
          default: "Recognition language",
          "zh-CN": "识别语言",
          "zh-TW": "辨識語言",
          ja: "認識言語",
          ar: "لغة التعرّف"
        }
      },
      {
        key: "cohere_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#cohere",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#cohere",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#cohere",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#cohere"
        },
        label: {
          default: "View Configuration Guide",
          "zh-CN": "去查看配置教程",
          "zh-TW": "去查看配置教學",
          ja: "設定ガイドを表示",
          ar: "عرض دليل الإعداد"
        }
      }
    ]
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      compressedBatchFormat: "ogg_opus_16k"
    };
  },
  async recognize(audio, ctx) {
    const apiKey = String(ctx.config.apiKey ?? "").trim();
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure Cohere API Key first",
          retryable: false
        }
      };
    }
    const model = String(ctx.config.model ?? "").trim();
    if (!model) {
      return {
        error: {
          code: "MISSING_MODEL",
          message: "Please configure Cohere model ID first",
          retryable: false
        }
      };
    }
    const language = normalizeLanguage(model, ctx.config.language);
    const response = await host.http.request({
      url: ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      multipart: [
        { name: "model", value: model },
        { name: "language", value: language },
        { name: "file", audioHandle: audio }
      ]
    });
    if (!response.ok) {
      return {
        error: {
          code: response.status,
          message: `HTTP ${response.status}`,
          retryable: response.status === 429 || response.status >= 500
        }
      };
    }
    const data = parseJson(response);
    const businessError = handleBusinessError(response, data);
    if (businessError) return businessError;
    const text = data !== null && typeof data === "object" && !Array.isArray(data) && typeof data.text === "string" ? data.text.trim() : "";
    return { text };
  }
};
var index_default = plugin;
export {
  index_default as default
};
