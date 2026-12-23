// plugins/deepseek/index.ts
var ENDPOINT = "https://api.deepseek.com/v1/tools/asr";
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
    id: "deepseek",
    name: {
      default: "DeepSeek",
      "zh-CN": "DeepSeek",
      "zh-TW": "DeepSeek",
      ja: "DeepSeek",
      ar: "DeepSeek"
    },
    description: {
      default: "DeepSeek speech recognition.",
      "zh-CN": "DeepSeek 语音识别。",
      "zh-TW": "DeepSeek 語音辨識。",
      ja: "DeepSeek 音声認識。",
      ar: "التعرّف على الكلام عبر DeepSeek."
    },
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["online", "non_streaming"],
    capabilities: ["batch", "backup_candidate"],
    allowedDomains: ["api.deepseek.com"],
    batchAudioFormat: "wav_16k_mono",
    logRedaction: {
      sensitiveHeaders: ["authorization"],
      redactErrorBody: true
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: {
          default: "DeepSeek ASR API Key",
          "zh-CN": "DeepSeek ASR API Key",
          "zh-TW": "DeepSeek ASR API Key",
          ja: "DeepSeek ASR API キー",
          ar: "مفتاح API لـ DeepSeek ASR"
        }
      },
      {
        key: "deepseek_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#deepseek-asr",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#deepseek-asr",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#deepseek-asr",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#deepseek-asr"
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
          message: "Please configure DeepSeek ASR API Key first",
          retryable: false
        }
      };
    }
    const response = await host.http.request({
      url: ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      multipart: [{ name: "file", audioHandle: audio }]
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
