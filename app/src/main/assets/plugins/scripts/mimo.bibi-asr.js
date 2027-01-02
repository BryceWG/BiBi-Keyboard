// plugins/mimo/index.ts
var MODEL_ASR = "mimo-v2.5-asr";
var MODEL_AUDIO_UNDERSTANDING = "mimo-v2.5";
var DEFAULT_ENDPOINT = "https://api.xiaomimimo.com/v1/chat/completions";
var ENDPOINT_PRESETS = {
  cn: "https://token-plan-cn.xiaomimimo.com/v1/chat/completions",
  sgp: "https://token-plan-sgp.xiaomimimo.com/v1/chat/completions",
  ams: "https://token-plan-ams.xiaomimimo.com/v1/chat/completions",
  paygo: DEFAULT_ENDPOINT
};
var DEFAULT_PROMPT = "请将以下音频准确转写为文字";
var DEFAULT_SYSTEM_PROMPT = "你是一个语音识别助手。请将用户输入的音频准确转写为文字，直接输出转写结果，不要添加任何额外说明。";
var DEFAULT_AUDIO_UNDERSTANDING_USER_TEXT = "请将这段音频准确转写为文字，直接输出转写结果。";
var AUDIO_UNDERSTANDING_MAX_TOKENS = 4096;
var API_KEY_FIELD_BY_PRESET = {
  cn: "apiKeyCn",
  sgp: "apiKeySgp",
  ams: "apiKeyAms",
  paygo: "apiKeyPaygo",
  custom: "apiKeyCustom"
};
var API_KEY_LABEL = {
  default: "MiMo API Key",
  "zh-CN": "MiMo API Key",
  "zh-TW": "MiMo API Key",
  ja: "MiMo APIキー",
  ar: "مفتاح MiMo API"
};
function isAudioUnderstandingModel(model) {
  const lower = model.toLowerCase();
  return lower === MODEL_AUDIO_UNDERSTANDING || model.startsWith(MODEL_AUDIO_UNDERSTANDING) && !lower.endsWith("-asr");
}
function dedupeHotwordTerms(ctx) {
  const seen = /* @__PURE__ */ new Set();
  const terms = [];
  for (const { word } of ctx.hotwords) {
    const term = word.trim();
    if (!term) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    terms.push(term);
  }
  return terms;
}
function formatStructuredContext(ctx) {
  const segments = ctx.contextSegments;
  if (Array.isArray(segments) && segments.length > 0) {
    const cleaned = [];
    for (const seg of segments) {
      if (!seg || typeof seg !== "object") continue;
      const text = typeof seg.text === "string" ? seg.text.trim() : "";
      if (!text) continue;
      cleaned.push({ kind: String(seg.kind ?? ""), text });
    }
    if (cleaned.length > 0) {
      if (cleaned.length === 1 && cleaned[0].kind === "global_prompt") {
        return cleaned[0].text;
      }
      return cleaned.map((seg) => {
        if (seg.kind === "selected") return `当前选中文本：
${seg.text}`;
        if (seg.kind === "before_cursor") return `光标前文：
${seg.text}`;
        if (seg.kind === "after_cursor") return `光标后文：
${seg.text}`;
        return seg.text;
      }).join("\n\n");
    }
  }
  return (ctx.contextPrompt ?? "").trim();
}
function buildPromptWithContext(basePrompt, ctx) {
  const contextText = formatStructuredContext(ctx);
  const terms = dedupeHotwordTerms(ctx);
  if (contextText.length === 0 && terms.length === 0) return basePrompt;
  let result = basePrompt;
  if (contextText.length > 0) {
    result += `

## 场景/上下文信息
${contextText}`;
  }
  if (terms.length > 0) {
    result += `

## 关注名词/术语/热词
${terms.join("、")}`;
  }
  return result;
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
    id: "mimo",
    legacyIds: ["mimo_asr"],
    name: {
      default: "小米 MiMo",
      "zh-CN": "小米 MiMo",
      "zh-TW": "小米 MiMo",
      ja: "小米 MiMo",
      ar: "小米 MiMo"
    },
    description: {
      default: "Xiaomi MiMo speech recognition (MiMo ASR).",
      "zh-CN": "小米 MiMo 语音识别（MiMo ASR）。",
      "zh-TW": "小米 MiMo 語音辨識（MiMo ASR）。",
      ja: "小米 MiMo 音声認識（MiMo ASR）。",
      ar: "التعرّف على الكلام عبر Xiaomi MiMo (MiMo ASR)."
    },
    version: "1.1.1",
    releaseNotes: {
      default: "Added structured recognition context segments and model-conditional hotword/context declarations for MiMo v2.5 audio understanding.",
      "zh-CN": "支持结构化识别上下文分段注入，并为 MiMo v2.5 音频理解模型补充条件热词与上下文声明。",
      "zh-TW": "支援結構化辨識上下文分段注入，並為 MiMo v2.5 音訊理解模型補充條件熱詞與上下文宣告。",
      ja: "構造化された認識コンテキストセグメントと、MiMo v2.5 音声理解モデル向けの条件付きホットワード・文脈宣言に対応しました。",
      ar: "تم دعم مقاطع سياق التعرّف المهيكلة وإعلانات الكلمات الساخنة والسياق الشرطية لنموذج MiMo v2.5."
    },
    minApiVersion: 1,
    tags: ["online", "non_streaming", "custom"],
    // hotwords/context_prompt are consumed only by the mimo-v2.5 audio-understanding path.
    // The default mimo-v2.5-asr endpoint supports only input_audio messages + asr_options.language.
    capabilities: ["batch", "backup_candidate", "hotwords", "context_prompt"],
    hotwords: {
      when: { field: "model", notEquals: MODEL_ASR },
      maxWords: 200
    },
    contextInput: {
      when: { field: "model", notEquals: MODEL_ASR },
      maxChars: 1e3
    },
    allowedDomains: [
      "api.xiaomimimo.com",
      "token-plan-cn.xiaomimimo.com",
      "token-plan-sgp.xiaomimimo.com",
      "token-plan-ams.xiaomimimo.com"
    ],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    logRedaction: {
      sensitiveHeaders: ["api-key"]
    },
    configSchema: [
      {
        key: "endpointPreset",
        type: "select",
        role: "runtime_option",
        required: true,
        defaultValue: "paygo",
        options: [
          {
            value: "cn",
            label: {
              default: "Token Plan (Mainland China)",
              "zh-CN": "Token Plan（中国大陆）",
              "zh-TW": "Token Plan（中國大陸）",
              ja: "Token Plan（中国大陸）",
              ar: "Token Plan (الصين القارية)"
            }
          },
          {
            value: "sgp",
            label: {
              default: "Token Plan (Singapore)",
              "zh-CN": "Token Plan（新加坡）",
              "zh-TW": "Token Plan（新加坡）",
              ja: "Token Plan（シンガポール）",
              ar: "Token Plan (سنغافورة)"
            }
          },
          {
            value: "ams",
            label: {
              default: "Token Plan (Europe)",
              "zh-CN": "Token Plan（欧洲）",
              "zh-TW": "Token Plan（歐洲）",
              ja: "Token Plan（ヨーロッパ）",
              ar: "Token Plan (أوروبا)"
            }
          },
          {
            value: "paygo",
            label: {
              default: "Pay-as-you-go",
              "zh-CN": "按量付费",
              "zh-TW": "按量付費",
              ja: "従量課金",
              ar: "الدفع حسب الاستخدام"
            }
          },
          {
            value: "custom",
            label: {
              default: "Custom",
              "zh-CN": "自定义",
              "zh-TW": "自訂",
              ja: "カスタム",
              ar: "مخصص"
            }
          }
        ],
        label: {
          default: "Request endpoint",
          "zh-CN": "请求端点",
          "zh-TW": "請求端點",
          ja: "エンドポイント",
          ar: "نقطة النهاية"
        }
      },
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        visibleWhen: { field: "endpointPreset", equals: "custom" },
        label: {
          default: "MiMo Endpoint",
          "zh-CN": "MiMo Endpoint",
          "zh-TW": "MiMo Endpoint",
          ja: "MiMo Endpoint",
          ar: "نقطة نهاية MiMo"
        }
      },
      {
        key: "apiKeyCn",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "cn" },
        label: API_KEY_LABEL
      },
      {
        key: "apiKeySgp",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "sgp" },
        label: API_KEY_LABEL
      },
      {
        key: "apiKeyAms",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "ams" },
        label: API_KEY_LABEL
      },
      {
        key: "apiKeyPaygo",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "paygo" },
        label: API_KEY_LABEL
      },
      {
        key: "apiKeyCustom",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "custom" },
        label: API_KEY_LABEL
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: MODEL_ASR,
        options: [
          { value: MODEL_ASR, label: MODEL_ASR },
          { value: MODEL_AUDIO_UNDERSTANDING, label: MODEL_AUDIO_UNDERSTANDING }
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
        defaultValue: "auto",
        options: [
          {
            value: "auto",
            label: { default: "Auto detect", "zh-CN": "自动检测", "zh-TW": "自動偵測", ja: "自動検出", ar: "اكتشاف تلقائي" }
          },
          {
            value: "zh",
            label: { default: "Chinese", "zh-CN": "中文", "zh-TW": "中文", ja: "中国語", ar: "الصينية" }
          },
          {
            value: "en",
            label: { default: "English", "zh-CN": "英文", "zh-TW": "英文", ja: "英語", ar: "الإنجليزية" }
          }
        ],
        label: {
          default: "Recognition language",
          "zh-CN": "识别语言",
          "zh-TW": "辨識語言",
          ja: "認識言語",
          ar: "لغة التعرّف"
        }
      },
      {
        key: "disableThinking",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: { field: "model", notEquals: MODEL_ASR },
        explainer: {
          offDesc: {
            default: "Uses the model default thinking mode, which may be more careful but slower.",
            "zh-CN": "使用模型默认的思考模式，可能更仔细但更慢。",
            "zh-TW": "使用模型預設的思考模式，可能更仔細但較慢。",
            ja: "モデル既定の思考モードを使います。より慎重になる一方で遅くなりやすいです。",
            ar: "يستخدم وضع التفكير الافتراضي للنموذج، وقد يكون أدق لكنه أبطأ."
          },
          onDesc: {
            default: "Disables thinking for faster transcription that stays closer to the original audio.",
            "zh-CN": "关闭思考，转写更快，也更贴近原始音频内容。",
            "zh-TW": "關閉思考，轉寫更快，也更貼近原始音訊內容。",
            ja: "思考を無効化し、元の音声により近い、より速い文字起こしを行います。",
            ar: "يعطّل التفكير لنسخ أسرع يبقى أقرب إلى الصوت الأصلي."
          }
        },
        label: {
          default: "Disable thinking",
          "zh-CN": "禁用推理",
          "zh-TW": "停用推理",
          ja: "推論を無効化",
          ar: "تعطيل التفكير"
        }
      },
      {
        key: "prompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: DEFAULT_PROMPT,
        visibleWhen: { field: "model", notEquals: MODEL_ASR },
        label: {
          default: "System Prompt (v2.5 only)",
          "zh-CN": "System Prompt（仅 v2.5 支持）",
          "zh-TW": "System Prompt（僅 v2.5 支援）",
          ja: "System Prompt（v2.5のみ）",
          ar: "موجّه النظام (v2.5 فقط)"
        }
      },
      {
        key: "mimo_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#mimo-xiaomi",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#mimo-xiaomi",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#mimo-xiaomi",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#mimo-xiaomi"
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
    const endpointPreset = String(ctx.config.endpointPreset ?? "").trim();
    const apiKeyField = API_KEY_FIELD_BY_PRESET[endpointPreset];
    const apiKey = apiKeyField ? String(ctx.config[apiKeyField] ?? "").trim() : "";
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure MiMo API Key first",
          retryable: false
        }
      };
    }
    const model = String(ctx.config.model ?? "").trim();
    if (!model) {
      return {
        error: {
          code: "MISSING_MODEL",
          message: "Please configure MiMo model first",
          retryable: false
        }
      };
    }
    const storedEndpoint = String(ctx.config.endpoint ?? "").trim();
    const endpoint = endpointPreset === "custom" ? storedEndpoint : ENDPOINT_PRESETS[endpointPreset] ?? storedEndpoint;
    if (!endpoint) {
      return {
        error: {
          code: "MISSING_ENDPOINT",
          message: "Please configure MiMo endpoint first",
          retryable: false
        }
      };
    }
    const language = String(ctx.config.language ?? "").trim();
    const isAuModel = isAudioUnderstandingModel(model);
    const rawPrompt = String(ctx.config.prompt ?? "");
    const prompt = rawPrompt.trim().length > 0 ? rawPrompt : DEFAULT_SYSTEM_PROMPT;
    const disableThinking = Boolean(ctx.config.disableThinking);
    const audioUrl = `data:${audio.mimeType};base64,${host.crypto.base64Encode(audio)}`;
    const content = [
      {
        type: "input_audio",
        input_audio: { data: audioUrl }
      }
    ];
    if (isAuModel) {
      content.push({ type: "text", text: DEFAULT_AUDIO_UNDERSTANDING_USER_TEXT });
    }
    const messages = [];
    if (isAuModel && prompt.length > 0) {
      messages.push({ role: "system", content: buildPromptWithContext(prompt, ctx) });
    }
    messages.push({ role: "user", content });
    const body = {
      model,
      messages
    };
    if (isAuModel) {
      body.max_completion_tokens = AUDIO_UNDERSTANDING_MAX_TOKENS;
      if (disableThinking) {
        body.thinking = { type: "disabled" };
      }
    } else {
      body.asr_options = { language };
    }
    const response = await host.http.request({
      url: endpoint,
      method: "POST",
      headers: {
        "api-key": apiKey
      },
      jsonBody: body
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
    const choices = data.choices;
    if (!Array.isArray(choices) || choices.length === 0) return { text: "" };
    const firstChoice = choices[0];
    if (firstChoice === null || typeof firstChoice !== "object" || Array.isArray(firstChoice)) {
      return { text: "" };
    }
    const message = firstChoice.message;
    if (message === null || typeof message !== "object" || Array.isArray(message)) {
      return { text: "" };
    }
    const messageRecord = message;
    const contentText = typeof messageRecord.content === "string" ? messageRecord.content.trim() : "";
    if (contentText.length > 0 || !isAuModel) {
      return { text: contentText };
    }
    const reasoning = typeof messageRecord.reasoning_content === "string" ? messageRecord.reasoning_content.trim() : "";
    return { text: reasoning };
  }
};
var index_default = plugin;
export {
  index_default as default
};
