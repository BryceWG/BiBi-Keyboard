// plugins/openrouter/index.ts
var DEFAULT_ENDPOINT = "https://openrouter.ai/api/v1/audio/transcriptions";
var DEFAULT_MODEL = "qwen/qwen3-asr-flash-2026-02-10";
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
function inputAudioFormat(audio) {
  switch (audio.format) {
    case "ogg_opus_16k":
      return "ogg";
    case "m4a_aac_16k":
      return "m4a";
    case "aac_adts_16k":
      return "aac";
    case "mp3_16k":
      return "mp3";
    case "wav_16k_mono":
      return "wav";
    default:
      return "pcm";
  }
}
var plugin = {
  manifest: {
    id: "openrouter",
    legacyIds: ["open_router"],
    name: {
      default: "OpenRouter",
      "zh-CN": "OpenRouter",
      "zh-TW": "OpenRouter",
      ja: "OpenRouter",
      ar: "OpenRouter"
    },
    description: {
      default: "OpenRouter speech recognition.",
      "zh-CN": "OpenRouter 语音识别。",
      "zh-TW": "OpenRouter 語音辨識。",
      ja: "OpenRouter 音声認識。",
      ar: "التعرّف على الكلام عبر OpenRouter."
    },
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["online", "non_streaming", "custom"],
    capabilities: ["batch", "backup_candidate"],
    allowedDomains: ["openrouter.ai"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    configSchema: [
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        label: {
          default: "ASR Endpoint(../transcriptions)",
          "zh-CN": "ASR Endpoint(../transcriptions)",
          "zh-TW": "ASR Endpoint(../transcriptions)",
          ja: "ASR Endpoint(../transcriptions)",
          ar: "نقطة نهاية ASR (../transcriptions)"
        }
      },
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: {
          default: "OpenRouter API Key",
          "zh-CN": "OpenRouter API Key",
          "zh-TW": "OpenRouter API Key",
          ja: "OpenRouter API Key",
          ar: "مفتاح OpenRouter API"
        }
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_MODEL,
        allowCustom: true,
        options: [{ value: DEFAULT_MODEL, label: DEFAULT_MODEL }],
        label: {
          default: "Recognition model",
          "zh-CN": "识别模型",
          "zh-TW": "辨識模型",
          ja: "認識モデル",
          ar: "نموذج التعرّف"
        }
      },
      {
        key: "openrouter_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#openrouter",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#openrouter",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#openrouter",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#openrouter"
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
  async recognize(audio, ctx) {
    const apiKey = String(ctx.config.apiKey ?? "").trim().replace(/^Bearer\s+/i, "").trim();
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure OpenRouter API Key first",
          retryable: false
        }
      };
    }
    const endpoint = String(ctx.config.endpoint ?? "").trim();
    const model = String(ctx.config.model ?? "").trim();
    const audioData = host.crypto.base64Encode(audio);
    const response = await host.http.request({
      url: endpoint,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      jsonBody: {
        model,
        input_audio: {
          data: audioData,
          format: inputAudioFormat(audio)
        }
      }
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
    if (data === null || typeof data !== "object" || Array.isArray(data)) {
      return { text: "" };
    }
    const record = data;
    const text = typeof record.text === "string" ? record.text.trim() : "";
    if (text.length > 0) return { text };
    const outputText = typeof record.output_text === "string" ? record.output_text.trim() : "";
    return { text: outputText };
  }
};
var index_default = plugin;
export {
  index_default as default
};
