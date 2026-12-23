// plugins/zhipu/index.ts
var ENDPOINT = "https://open.bigmodel.cn/api/paas/v4/audio/transcriptions";
var DEFAULT_MODEL = "glm-asr-2512";
var plugin = {
  manifest: {
    id: "zhipu",
    name: {
      default: "Zhipu GLM",
      "zh-CN": "智谱 GLM",
      "zh-TW": "智譜 GLM",
      ja: "智譜 GLM",
      ar: "Zhipu GLM"
    },
    description: {
      default: "Zhipu GLM speech recognition (glm-asr-2512).",
      "zh-CN": "智谱 GLM 语音识别（glm-asr-2512）。",
      "zh-TW": "智譜 GLM 語音辨識（glm-asr-2512）。",
      ja: "智譜 GLM 音声認識（glm-asr-2512）。",
      ar: "التعرّف على الكلام عبر Zhipu GLM (glm-asr-2512)."
    },
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["online", "non_streaming", "chinese_dialect"],
    capabilities: ["batch", "backup_candidate", "hotwords"],
    allowedDomains: ["open.bigmodel.cn"],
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
          default: "Zhipu API Key",
          "zh-CN": "智谱 API Key",
          "zh-TW": "智譜 API Key",
          ja: "智譜 API キー",
          ar: "مفتاح Zhipu API"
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
          {
            value: DEFAULT_MODEL,
            label: DEFAULT_MODEL
          }
        ],
        label: {
          default: "Model",
          "zh-CN": "模型",
          "zh-TW": "模型",
          ja: "モデル",
          ar: "النموذج"
        }
      },
      {
        key: "temperature",
        type: "slider",
        role: "runtime_option",
        defaultValue: 0.95,
        min: 0,
        max: 1,
        step: 0.05,
        label: {
          default: "Temperature",
          "zh-CN": "Temperature（温度）",
          "zh-TW": "Temperature（溫度）",
          ja: "Temperature（温度）",
          ar: "درجة الحرارة"
        },
        description: {
          default: "0.0 - 1.0, default 0.95",
          "zh-CN": "0.0 - 1.0，默认 0.95",
          "zh-TW": "0.0 - 1.0，預設 0.95",
          ja: "0.0 - 1.0、デフォルト 0.95",
          ar: "0.0 - 1.0، الافتراضي 0.95"
        }
      },
      {
        key: "prompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        label: {
          default: "Context Prompt",
          "zh-CN": "上下文提示",
          "zh-TW": "上下文提示",
          ja: "コンテキストプロンプト",
          ar: "موجّه السياق"
        },
        description: {
          default: "Provide previous transcription as context for long-form audio. Recommended under 8000 characters.",
          "zh-CN": "在长文本场景中，可提供之前的转录结果作为上下文。建议小于 8000 字。",
          "zh-TW": "在長文本場景中，可提供之前的轉錄結果作為上下文。建議小於 8000 字。",
          ja: "長文音声のコンテキストとして以前の文字起こし結果を提供できます。8000文字以下を推奨。",
          ar: "قدّم النص السابق كسياق للتسجيلات الطويلة. يُفضّل أقل من 8000 حرف."
        }
      },
      {
        key: "zhipu_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#zhipu-glm",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#zhipu-glm",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#zhipu-glm",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#zhipu-glm"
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
    const apiKey = String(ctx.config.apiKey == null ? "" : ctx.config.apiKey).trim();
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure Zhipu API Key first",
          retryable: false
        }
      };
    }
    const model = String(ctx.config.model).trim();
    const temperature = String(ctx.config.temperature);
    const prompt = String(ctx.config.prompt == null ? "" : ctx.config.prompt).trim();
    const parts = [
      { name: "model", value: model },
      { name: "temperature", value: temperature },
      { name: "stream", value: "false" },
      {
        name: "file",
        audioHandle: audio,
        fileName: "audio.wav",
        contentType: "audio/wav"
      }
    ];
    if (prompt.length > 0) {
      parts.push({ name: "prompt", value: prompt });
    }
    const seen = /* @__PURE__ */ new Set();
    const hotwords = [];
    for (const { word } of ctx.hotwords.slice(0, 100)) {
      const term = word.trim();
      if (!term) continue;
      const key = term.toLowerCase();
      if (seen.has(key)) continue;
      seen.add(key);
      hotwords.push(term);
    }
    if (hotwords.length > 0) {
      parts.push({ name: "hotwords", value: JSON.stringify(hotwords) });
    }
    const response = await host.http.request({
      url: ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      multipart: parts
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
    let data;
    try {
      data = response.json();
    } catch (error) {
      host.http.markBusinessError(response.requestId, "INVALID_JSON", "Response body is not valid JSON");
      throw error;
    }
    if (data && typeof data === "object" && !Array.isArray(data)) {
      const errorObj = data.error;
      if (errorObj && typeof errorObj === "object" && !Array.isArray(errorObj)) {
        const errorRecord = errorObj;
        const code = errorRecord.code == null ? "API_ERROR" : errorRecord.code;
        const message = typeof errorRecord.message === "string" && errorRecord.message.trim().length > 0 ? errorRecord.message.trim() : "API error";
        host.http.markBusinessError(response.requestId, code, message);
        return {
          error: {
            code,
            message,
            retryable: false
          }
        };
      }
      if (typeof errorObj === "string" && errorObj.trim().length > 0) {
        const message = errorObj.trim();
        host.http.markBusinessError(response.requestId, "API_ERROR", message);
        return {
          error: {
            code: "API_ERROR",
            message,
            retryable: false
          }
        };
      }
    }
    const text = data && typeof data === "object" && typeof data.text === "string" ? data.text.trim() : "";
    return { text };
  }
};
var index_default = plugin;
export {
  index_default as default
};
