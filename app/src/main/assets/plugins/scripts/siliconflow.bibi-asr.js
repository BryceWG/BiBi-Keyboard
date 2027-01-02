// plugins/siliconflow/index.ts
var TRANSCRIPTIONS_ENDPOINT = "https://api.siliconflow.cn/v1/audio/transcriptions";
var CHAT_COMPLETIONS_ENDPOINT = "https://api.siliconflow.cn/v1/chat/completions";
var DEFAULT_MODEL = "FunAudioLLM/SenseVoiceSmall";
var OMNI_MODEL_INSTRUCT = "Qwen/Qwen3-Omni-30B-A3B-Instruct";
var OMNI_MODEL_THINKING = "Qwen/Qwen3-Omni-30B-A3B-Thinking";
var OMNI_MODEL_PREFIX = "Qwen/Qwen3-Omni-30B-A3B-";
var PAID_MODELS = [
  OMNI_MODEL_INSTRUCT,
  OMNI_MODEL_THINKING,
  "Qwen/Qwen3-ASR-1.7B",
  "XingChenAGI/XingChenASR-V3.2",
  "XingChenAGI/XingChenASR-V3.2-Ultra",
  "XingChenAGI/XingChenGSR-V1.0",
  DEFAULT_MODEL
];
var OMNI_PROMPT_DEFAULTS = {
  en: "Please transcribe the following audio verbatim into text. Do not output explanations, prefixes, or suffixes. The input language may be Chinese, English, or other languages.",
  zhCN: "请将以下音频逐字转写为文本，不要输出解释或前后缀。输入语言可能是中文、英文或其他语言。",
  zhTW: "請將以下音訊逐字轉寫為文字，不要輸出解釋或前後綴。輸入語言可能是中文、英文或其他語言。",
  ja: "以下の音声を文字起こししてください。説明や前後の文言は出力しないでください。入力言語は中国語・英語・その他の言語の可能性があります。",
  ar: "يرجى نسخ الصوت التالي حرفياً إلى نص. لا تُخرج شروحات أو بادئات أو لاحقات. قد تكون لغة الإدخال صينية أو إنجليزية أو غيرها."
};
function defaultOmniPrompt(appLocale) {
  const locale = appLocale.trim().toLowerCase();
  if (locale.startsWith("zh")) {
    return locale.includes("tw") || locale.includes("hk") || locale.includes("mo") || locale.includes("hant") ? OMNI_PROMPT_DEFAULTS.zhTW : OMNI_PROMPT_DEFAULTS.zhCN;
  }
  if (locale.startsWith("ja")) return OMNI_PROMPT_DEFAULTS.ja;
  if (locale.startsWith("ar")) return OMNI_PROMPT_DEFAULTS.ar;
  return OMNI_PROMPT_DEFAULTS.en;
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
function parseTranscriptionText(data) {
  if (data === null || typeof data !== "object" || Array.isArray(data)) return "";
  const text = data.text;
  return typeof text === "string" ? text.trim() : "";
}
function parseChatText(data) {
  if (data === null || typeof data !== "object" || Array.isArray(data)) return "";
  const choices = data.choices;
  if (!Array.isArray(choices) || choices.length === 0) return "";
  const firstChoice = choices[0];
  if (firstChoice === null || typeof firstChoice !== "object" || Array.isArray(firstChoice)) return "";
  const message = firstChoice.message;
  if (message === null || typeof message !== "object" || Array.isArray(message)) return "";
  const content = message.content;
  if (typeof content === "string") return content.trim();
  if (!Array.isArray(content)) return "";
  let combined = "";
  for (const rawPart of content) {
    if (rawPart === null || typeof rawPart !== "object" || Array.isArray(rawPart)) continue;
    const part = rawPart;
    const type = typeof part.type === "string" ? part.type : "";
    if (type !== "text" && type !== "output_text") continue;
    let text = typeof part.text === "string" ? part.text : "";
    if (text.trim().length === 0) {
      text = typeof part.content === "string" ? part.content : "";
    }
    if (text.trim().length > 0) combined += text;
  }
  return combined.trim();
}
var plugin = {
  manifest: {
    id: "siliconflow",
    name: {
      default: "SiliconFlow",
      "zh-CN": "SiliconFlow",
      "zh-TW": "SiliconFlow",
      ja: "SiliconFlow",
      ar: "SiliconFlow"
    },
    description: {
      default: "SiliconFlow speech recognition with your own API key.",
      "zh-CN": "SiliconFlow 语音识别（自有 API Key）。",
      "zh-TW": "SiliconFlow 語音辨識（自有 API Key）。",
      ja: "SiliconFlow 音声認識（独自のAPIキーを使用）。",
      ar: "التعرّف على الكلام عبر SiliconFlow باستخدام مفتاح API خاص بك."
    },
    version: "1.1.1",
    releaseNotes: {
      default: "Added structured recognition context segments and Omni-model conditional hotword/context declarations.",
      "zh-CN": "支持结构化识别上下文分段注入，并为 Omni 模型补充条件热词与上下文声明。",
      "zh-TW": "支援結構化辨識上下文分段注入，並為 Omni 模型補充條件熱詞與上下文宣告。",
      ja: "構造化された認識コンテキストセグメントと、Omni モデル向けの条件付きホットワード・文脈宣言に対応しました。",
      ar: "تم دعم مقاطع سياق التعرّف المهيكلة وإعلانات الكلمات الساخنة والسياق الشرطية لنماذج Omni."
    },
    minApiVersion: 1,
    tags: ["online", "non_streaming", "custom"],
    // hotwords/context_prompt are supported by the Omni chat-completions models only;
    // the OpenAI-compatible /v1/audio/transcriptions endpoint accepts only model and file.
    capabilities: ["batch", "backup_candidate", "hotwords", "context_prompt"],
    hotwords: {
      when: { field: "model", in: [OMNI_MODEL_INSTRUCT, OMNI_MODEL_THINKING] },
      maxWords: 200
    },
    contextInput: {
      when: { field: "model", in: [OMNI_MODEL_INSTRUCT, OMNI_MODEL_THINKING] },
      maxChars: 1e3
    },
    allowedDomains: ["api.siliconflow.cn"],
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
          default: "API Key (Bearer)",
          "zh-CN": "API Key（Bearer）",
          "zh-TW": "API Key（Bearer）",
          ja: "APIキー（Bearer）",
          ar: "مفتاح API (Bearer)"
        }
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_MODEL,
        options: PAID_MODELS.map((model) => ({ value: model, label: model })),
        label: {
          default: "Recognition model",
          "zh-CN": "识别模型",
          "zh-TW": "辨識模型",
          ja: "認識モデル",
          ar: "نموذج التعرّف"
        }
      },
      {
        key: "omniPrompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        visibleWhen: { field: "model", in: [OMNI_MODEL_INSTRUCT, OMNI_MODEL_THINKING] },
        label: {
          default: "Multimodal transcription prompt (optional)",
          "zh-CN": "多模态识别提示词（可选）",
          "zh-TW": "多模態識別提示詞（可選）",
          ja: "マルチモーダル文字起こしプロンプト（オプション）",
          ar: "موجّه النسخ النصي متعدد الوسائط (اختياري)"
        }
      },
      {
        key: "sf_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#siliconflow",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#硅基流动-siliconflow",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#硅基流动-siliconflow",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#硅基流动-siliconflow"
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
          message: "Please configure SiliconFlow API Key first",
          retryable: false
        }
      };
    }
    const model = String(ctx.config.model ?? "").trim();
    if (!model) {
      return {
        error: {
          code: "MISSING_MODEL",
          message: "Please configure SiliconFlow model first",
          retryable: false
        }
      };
    }
    if (model.startsWith(OMNI_MODEL_PREFIX)) {
      const audioData = host.crypto.base64Encode(audio);
      const rawPrompt = String(ctx.config.omniPrompt ?? "");
      const basePrompt = rawPrompt.trim().length > 0 ? rawPrompt : defaultOmniPrompt(ctx.appLocale);
      const prompt = buildPromptWithContext(basePrompt, ctx);
      const response2 = await host.http.request({
        url: CHAT_COMPLETIONS_ENDPOINT,
        method: "POST",
        headers: {
          Authorization: `Bearer ${apiKey}`
        },
        jsonBody: {
          model,
          messages: [
            {
              role: "system",
              content: [{ type: "text", text: prompt }]
            },
            {
              role: "user",
              content: [
                {
                  type: "audio_url",
                  audio_url: {
                    url: `data:${audio.mimeType};base64,${audioData}`
                  }
                }
              ]
            }
          ]
        }
      });
      if (!response2.ok) {
        return {
          error: {
            code: response2.status,
            message: `HTTP ${response2.status}`,
            retryable: response2.status === 429 || response2.status >= 500
          }
        };
      }
      const data2 = parseJson(response2);
      const businessError2 = handleBusinessError(response2, data2);
      if (businessError2) return businessError2;
      return { text: parseChatText(data2) };
    }
    const response = await host.http.request({
      url: TRANSCRIPTIONS_ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      multipart: [
        { name: "model", value: model },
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
    return { text: parseTranscriptionText(data) };
  }
};
var index_default = plugin;
export {
  index_default as default
};
