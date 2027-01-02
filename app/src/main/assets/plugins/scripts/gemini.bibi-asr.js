// plugins/gemini/index.ts
var DEFAULT_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta";
var DEFAULT_GEMINI_MODEL = "gemini-2.5-flash";
var DEFAULT_TRANSCRIBE_MODEL = "gemini-3.5-transcribe";
var BASE64_PLACEHOLDER = "{{base64}}";
var LIVE_AUDIO_MIME = "audio/pcm;rate=16000";
var LIVE_AUDIO_TEMPLATE = JSON.stringify({
  realtimeInput: {
    audio: {
      data: BASE64_PLACEHOLDER,
      mimeType: LIVE_AUDIO_MIME
    }
  }
});
var LIVE_ACTIVITY_START_MESSAGE = JSON.stringify({
  realtimeInput: { activityStart: {} }
});
var LIVE_ACTIVITY_END_MESSAGE = JSON.stringify({
  realtimeInput: { activityEnd: {} }
});
var TRANSCRIBE_MODEL_PRESETS = [
  { id: "gemini-transcribe-1", live: false },
  { id: "gemini-transcribe-live-1", live: true },
  { id: DEFAULT_TRANSCRIBE_MODEL, live: false },
  { id: "gemini-3.5-transcribe-live", live: true }
];
var DEFAULT_PROMPTS = {
  en: "Please transcribe the following audio verbatim into text. Do not output explanations, prefixes, or suffixes.",
  zhCN: "请将以下音频逐字转写为文本，不要输出解释或前后缀。",
  zhTW: "請將以下音訊逐字轉寫為文字，不要輸出解釋或前後綴。",
  ja: "以下の音声を文字起こししてください。説明や前後の文言は出力しないでください。",
  ar: "يرجى نسخ الصوت التالي حرفياً إلى نص. لا تُخرج شروحات أو بادئات أو لاحقات."
};
function localized(en, zhCN, zhTW, ja, ar) {
  return {
    default: en,
    "zh-CN": zhCN,
    "zh-TW": zhTW,
    ja,
    ar
  };
}
function isRecord(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
function hasOwn(record, key) {
  return Object.prototype.hasOwnProperty.call(record, key);
}
function readDirectText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
function resolveAsrMode(ctx) {
  return readDirectText(ctx.config.asrMode).trim() === "transcribe" ? "transcribe" : "gemini";
}
function resolveGeminiEndpoint(ctx) {
  const endpoint = readDirectText(ctx.config.endpoint).trim();
  return endpoint.length > 0 ? endpoint : DEFAULT_ENDPOINT;
}
function resolveTranscribeEndpoint(ctx) {
  return readDirectText(ctx.config.transcribeEndpoint);
}
function resolveGeminiModel(ctx) {
  const model = readDirectText(ctx.config.geminiModel).trim();
  return model.length > 0 ? model : DEFAULT_GEMINI_MODEL;
}
function resolveTranscribeModel(ctx) {
  const model = readDirectText(ctx.config.transcribeModel).trim();
  return model.length > 0 ? model : DEFAULT_TRANSCRIBE_MODEL;
}
function resolveTranscribeLanguages(ctx) {
  const raw = ctx.config.transcribeLanguages;
  const values = [];
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (typeof item === "string") values.push(item);
    }
  } else if (typeof raw === "string") {
    for (const item of raw.split(/[,，]/)) values.push(item);
  }
  const result = [];
  const seen = /* @__PURE__ */ new Set();
  for (const value of values) {
    const code = value.trim();
    if (code.length === 0) continue;
    const key = code.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(code);
  }
  return result;
}
function usesTranscribeLiveApi(ctx) {
  const model = readDirectText(ctx.config.transcribeModel).trim();
  if (model.length === 0) return false;
  const preset = TRANSCRIBE_MODEL_PRESETS.find((item) => item.id === model);
  if (preset) return preset.live;
  return ctx.config.transcribeLiveEnabled === true;
}
function readConfiguredKeys(value) {
  const result = [];
  const add = (raw) => {
    const key = raw.trim();
    if (key.length > 0 && !result.includes(key)) result.push(key);
  };
  if (Array.isArray(value)) {
    for (const item of value) {
      if (typeof item === "string") {
        for (const line of item.split(/\r?\n/)) add(line);
      }
    }
  } else if (typeof value === "string") {
    for (const line of value.split(/\r?\n/)) add(line);
  }
  return result;
}
function resolveGeminiApiKey(ctx) {
  try {
    const selected = host.secrets.nextKey("apiKey");
    if (typeof selected === "string" && selected.trim().length > 0) return selected.trim();
  } catch (_) {
  }
  const configured = readConfiguredKeys(ctx.config.apiKey);
  return configured.length > 0 ? configured[0] : "";
}
function resolveTranscribeApiKey(ctx) {
  return readDirectText(ctx.config.transcribeApiKey).trim();
}
function defaultPrompt(appLocale) {
  const locale = appLocale.trim().toLowerCase().replace(/_/g, "-");
  if (locale.startsWith("zh")) {
    return locale.includes("tw") || locale.includes("hk") || locale.includes("mo") || locale.includes("hant") ? DEFAULT_PROMPTS.zhTW : DEFAULT_PROMPTS.zhCN;
  }
  if (locale.startsWith("ja")) return DEFAULT_PROMPTS.ja;
  if (locale.startsWith("ar")) return DEFAULT_PROMPTS.ar;
  return DEFAULT_PROMPTS.en;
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
function resolveGeminiPrompt(ctx) {
  const raw = typeof ctx.config.prompt === "string" ? ctx.config.prompt : "";
  const prompt = raw.trim().length > 0 ? raw : defaultPrompt(ctx.appLocale);
  const contextText = formatStructuredContext(ctx);
  const terms = hotwordTerms(ctx);
  if (contextText.length === 0 && terms.length === 0) return prompt;
  let result = prompt;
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
function stripRepeatedModelPrefix(raw) {
  let value = raw.trim();
  while (value.toLowerCase().startsWith("models/")) {
    value = value.slice("models/".length);
  }
  return value;
}
function isValidPort(port) {
  if (!/^\d{1,5}$/.test(port)) return false;
  const value = Number(port);
  return Number.isInteger(value) && value >= 1 && value <= 65535;
}
function isValidNetworkUrl(raw, allowWebSocketScheme) {
  if (raw.length === 0 || /\s/.test(raw)) return false;
  const match = /^([A-Za-z][A-Za-z0-9+.-]*):\/\/([^/?#]*)([^\s]*)$/.exec(raw);
  if (!match) return false;
  const scheme = match[1].toLowerCase();
  if (allowWebSocketScheme) {
    if (scheme !== "http" && scheme !== "https" && scheme !== "ws" && scheme !== "wss") return false;
  } else if (scheme !== "http" && scheme !== "https") {
    return false;
  }
  let authority = match[2];
  if (authority.length === 0) return false;
  const at = authority.lastIndexOf("@");
  if (at >= 0) authority = authority.slice(at + 1);
  if (authority.length === 0) return false;
  if (authority.startsWith("[")) {
    const close = authority.indexOf("]");
    if (close <= 1) return false;
    const inner = authority.slice(1, close);
    if (!/^[0-9A-Fa-f:.]+$/.test(inner)) return false;
    const rest = authority.slice(close + 1);
    if (rest.length > 0) {
      if (!rest.startsWith(":") || !isValidPort(rest.slice(1))) return false;
    }
    return true;
  }
  const colon = authority.indexOf(":");
  let host2 = authority;
  if (colon >= 0) {
    if (authority.indexOf(":", colon + 1) >= 0) return false;
    host2 = authority.slice(0, colon);
    if (!isValidPort(authority.slice(colon + 1))) return false;
  }
  if (host2.length === 0) return false;
  if (/[\/?#@\\]/.test(host2)) return false;
  return !host2.startsWith(".") && !host2.includes("..");
}
function normalizeGeminiEndpointBase(raw) {
  const cleaned = raw.trim().replace(/\/+$/, "");
  if (cleaned.length === 0) return DEFAULT_ENDPOINT;
  const versionPattern = /\/v\d+(?:beta)?(?:\/|$)/i;
  return versionPattern.test(cleaned) ? cleaned : `${cleaned}/v1beta`;
}
function buildGeminiRequestUrl(endpoint, model, apiKey) {
  const trimmed = endpoint.trim();
  const qIndex = trimmed.indexOf("?");
  const basePart = qIndex >= 0 ? trimmed.slice(0, qIndex) : trimmed;
  const queryPart = qIndex >= 0 ? trimmed.slice(qIndex + 1) : void 0;
  const normalizedBase = normalizeGeminiEndpointBase(basePart);
  const baseWithPath = `${normalizedBase}/models/${model}:generateContent`;
  const withQuery = queryPart !== void 0 && queryPart.trim().length > 0 ? `${baseWithPath}?${queryPart}` : baseWithPath;
  const separator = withQuery.indexOf("?") >= 0 ? "&" : "?";
  return `${withQuery}${separator}key=${apiKey}`;
}
function buildGeminiThinkingConfig(model, disableThinking) {
  if (!disableThinking) return null;
  const slash = model.lastIndexOf("/");
  const modelName = (slash >= 0 ? model.slice(slash + 1) : model).toLowerCase();
  if (modelName.startsWith("gemini-3")) {
    return { thinkingLevel: modelName.includes("pro") ? "low" : "minimal" };
  }
  if (modelName.includes("2.5-pro")) {
    return { thinkingBudget: 128 };
  }
  if (modelName.includes("2.5-flash")) {
    return { thinkingBudget: 0 };
  }
  return null;
}
function extractGeminiError(body) {
  if (body.trim().length === 0) return "";
  try {
    const parsed = JSON.parse(body);
    if (isRecord(parsed) && hasOwn(parsed, "error")) {
      const error = parsed.error;
      if (!isRecord(error)) return "";
      const status = readDirectText(error.status).trim();
      const message = readDirectText(error.message).trim();
      return [status, message].filter((item) => item.length > 0).join(": ");
    }
  } catch (_) {
    return body.slice(0, 200).trim();
  }
  return body.slice(0, 200).trim();
}
function httpFailure(response) {
  const hint = extractGeminiError(response.text);
  return {
    error: {
      code: response.status,
      message: hint.length > 0 ? `HTTP ${response.status}: ${hint}` : `HTTP ${response.status}`,
      retryable: response.status === 429 || response.status >= 500
    }
  };
}
function parseGeminiText(body) {
  if (body.trim().length === 0) return "";
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return "";
    const candidates = parsed.candidates;
    if (!Array.isArray(candidates) || candidates.length === 0) return "";
    const candidate = candidates[0];
    if (!isRecord(candidate)) return "";
    const content = candidate.content;
    if (!isRecord(content)) return "";
    const parts = content.parts;
    if (!Array.isArray(parts)) return "";
    for (const part of parts) {
      if (!isRecord(part)) continue;
      const text = readDirectText(part.text).trim();
      if (text.length > 0) return text;
    }
    return "";
  } catch (_) {
    return "";
  }
}
function transcribeApiRoot(raw) {
  const trimmed = raw.trim();
  const qIndex = trimmed.indexOf("?");
  const base = qIndex >= 0 ? trimmed.slice(0, qIndex) : trimmed;
  const query = qIndex >= 0 ? trimmed.slice(qIndex + 1) : void 0;
  let cleaned = base.trim().replace(/\/+$/, "");
  if (cleaned.length === 0) cleaned = DEFAULT_ENDPOINT;
  const versionMatch = /\/v\d+(?:beta)?/i.exec(cleaned);
  const apiBase = versionMatch !== null ? cleaned.slice(0, versionMatch.index + versionMatch[0].length) : `${cleaned}/v1beta`;
  return query !== void 0 && query.trim().length > 0 ? `${apiBase}?${query}` : apiBase;
}
function appendPath(url, path) {
  const qIndex = url.indexOf("?");
  const base = qIndex >= 0 ? url.slice(0, qIndex) : url;
  const query = qIndex >= 0 ? url.slice(qIndex + 1) : void 0;
  const joined = `${base.replace(/\/+$/, "")}/${path.replace(/^\/+/, "")}`;
  return query !== void 0 && query.trim().length > 0 ? `${joined}?${query}` : joined;
}
function parseTranscribeOutput(body) {
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return null;
    const steps = parsed.steps;
    if (!Array.isArray(steps)) return null;
    for (let index = steps.length - 1; index >= 0; index--) {
      const step = steps[index];
      if (!isRecord(step) || readDirectText(step.type) !== "model_output") continue;
      const content = step.content;
      if (!Array.isArray(content)) return null;
      let text = "";
      for (const item of content) {
        if (isRecord(item) && readDirectText(item.type) === "text") {
          text += readDirectText(item.text);
        }
      }
      return text.trim();
    }
    return null;
  } catch (_) {
    return null;
  }
}
function buildLiveUrl(endpoint, apiKey) {
  const raw = endpoint.trim().length > 0 ? endpoint.trim() : DEFAULT_ENDPOINT;
  if (!isValidNetworkUrl(raw, true)) return null;
  const lower = raw.toLowerCase();
  const isWsInput = lower.startsWith("ws://") || lower.startsWith("wss://");
  if (isWsInput) {
    const schemeEnd = raw.indexOf("://");
    const scheme = raw.slice(0, schemeEnd).toLowerCase();
    const rest = raw.slice(schemeEnd + 3).replace(/\/+$/, "");
    if (rest.length === 0) return null;
    const base2 = `${scheme}://${rest}`;
    const separator = base2.indexOf("?") >= 0 ? "&" : "?";
    const url2 = `${base2}${separator}key=${apiKey}`;
    return isValidNetworkUrl(url2, true) && /^wss?:\/\//i.test(url2) ? url2 : null;
  }
  const cleaned = raw.replace(/\/+$/, "");
  const qIndex = cleaned.indexOf("?");
  const base = (qIndex >= 0 ? cleaned.slice(0, qIndex) : cleaned).replace(/\/+$/, "");
  const rawQueryIndex = raw.indexOf("?");
  const rawQuery = rawQueryIndex >= 0 ? raw.slice(rawQueryIndex + 1) : "";
  const versionMatch = /\/v(\d+(?:beta)?)$/i.exec(base);
  let version = "v1beta";
  let root;
  if (versionMatch !== null) {
    version = `v${versionMatch[1].toLowerCase()}`;
    root = base.slice(0, versionMatch.index);
  } else {
    root = `${base}/v1beta`.split("/v1beta")[0];
  }
  const wsRoot = root.replace(/^https:\/\//i, "wss://").replace(/^http:\/\//i, "ws://");
  const liveEndpoint = `${wsRoot}/ws/google.ai.generativelanguage.${version}.GenerativeService.BidiGenerateContent`;
  const query = rawQuery.trim().length > 0 ? rawQuery : null;
  const url = query === null ? `${liveEndpoint}?key=${apiKey}` : `${liveEndpoint}?${query}&key=${apiKey}`;
  return isValidNetworkUrl(url, true) && /^wss?:\/\//i.test(url) ? url : null;
}
function sanitizeLiveError(raw, apiKey) {
  let value = raw.replace(/(key=)[^&\s]+/gi, "$1***");
  if (apiKey.length > 0) {
    value = value.split(apiKey).join("***");
  }
  return value.slice(0, 200);
}
function hotwordTerms(ctx) {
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
function buildLiveSetupMessage(model, languages, smart, sourceText, customVocabulary) {
  const inputAudioTranscription = {};
  if (languages.length > 0) inputAudioTranscription.languageCodes = languages;
  if (customVocabulary.length > 0) inputAudioTranscription.customVocabulary = customVocabulary;
  if (sourceText !== null) {
    inputAudioTranscription.mode = "SMART";
    inputAudioTranscription.sourceText = sourceText;
  } else if (smart) {
    inputAudioTranscription.mode = "SMART";
  }
  return JSON.stringify({
    setup: {
      model: `models/${stripRepeatedModelPrefix(model)}`,
      generationConfig: {
        responseModalities: ["TEXT"]
      },
      inputAudioTranscription,
      realtimeInputConfig: {
        automaticActivityDetection: {
          disabled: true
        }
      }
    }
  });
}
function withStreamingNote(id, live) {
  return live ? localized(
    `${id} (Streaming)`,
    `${id}（流式）`,
    `${id}（流式）`,
    `${id}（ストリーミング）`,
    `${id} (بث مباشر)`
  ) : localized(
    `${id} (Non-streaming)`,
    `${id}（非流式）`,
    `${id}（非串流）`,
    `${id}（非ストリーミング）`,
    `${id} (غير متدفق)`
  );
}
var LANGUAGE_OPTIONS = [
  {
    value: "cmn-Hans-CN",
    label: localized(
      "Mandarin Chinese (cmn-Hans-CN)",
      "简体普通话 (cmn-Hans-CN)",
      "簡體普通話 (cmn-Hans-CN)",
      "中国語（簡体字）(cmn-Hans-CN)",
      "الصينية المبسطة (cmn-Hans-CN)"
    )
  },
  {
    value: "yue-Hant-HK",
    label: localized(
      "Traditional Cantonese (yue-Hant-HK)",
      "繁体粤语 (yue-Hant-HK)",
      "繁體粵語 (yue-Hant-HK)",
      "広東語（繁体字）(yue-Hant-HK)",
      "الكانتونية التقليدية (yue-Hant-HK)"
    )
  },
  {
    value: "en-US",
    label: localized(
      "US English (en-US)",
      "美式英语 (en-US)",
      "美式英語 (en-US)",
      "英語（米国）(en-US)",
      "الإنجليزية الأمريكية (en-US)"
    )
  },
  {
    value: "ja-JP",
    label: localized(
      "Japanese (ja-JP)",
      "日语 (ja-JP)",
      "日語 (ja-JP)",
      "日本語 (ja-JP)",
      "اليابانية (ja-JP)"
    )
  },
  {
    value: "ko-KR",
    label: localized(
      "Korean (ko-KR)",
      "韩语 (ko-KR)",
      "韓語 (ko-KR)",
      "韓国語 (ko-KR)",
      "الكورية (ko-KR)"
    )
  }
];
var plugin = {
  manifest: {
    id: "gemini",
    name: localized("Google Gemini", "Google Gemini", "Google Gemini", "Google Gemini", "Google Gemini"),
    description: localized(
      "Google Gemini speech recognition (native multimodal generateContent, Transcribe Interactions API, and Live WebSocket streaming).",
      "Google Gemini 语音识别（原生多模态 generateContent、Transcribe Interactions API 与 Live WebSocket 流式）。",
      "Google Gemini 語音辨識（原生多模態 generateContent、Transcribe Interactions API 與 Live WebSocket 串流）。",
      "Google Gemini 音声認識（ネイティブマルチモーダル generateContent、Transcribe Interactions API、Live WebSocket ストリーミング）。",
      "التعرّف على الكلام عبر Google Gemini (generateContent متعدد الوسائط الأصلي، وTranscribe Interactions API، وبث Live عبر WebSocket)."
    ),
    version: "1.1.1",
    releaseNotes: localized(
      "Added structured recognition context segments for Gemini multimodal mode and explicit hotword/context manifest declarations.",
      "支持结构化识别上下文分段注入（Gemini 多模态模式）及热词/上下文条件声明。",
      "支援結構化辨識上下文分段注入（Gemini 多模態模式）及熱詞/上下文條件宣告。",
      "Gemini マルチモーダルモード向けの構造化認識コンテキストと、ホットワード・文脈条件宣言に対応しました。",
      "تم دعم مقاطع سياق التعرّف المهيكلة لوضع Gemini متعدد الوسائط وإعلانات الكلمات الساخنة والسياق الشرطية."
    ),
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "custom"],
    capabilities: ["batch", "streaming", "backup_candidate", "voice_edit_native", "hotwords", "context_prompt"],
    hotwords: {
      maxWords: 1e3
    },
    contextInput: {
      when: { field: "asrMode", equals: "gemini" },
      maxChars: 1e3
    },
    allowedDomains: ["generativelanguage.googleapis.com"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: 16e3,
    streamFrameMs: 100,
    logRedaction: {
      redactPath: true,
      sensitiveHeaders: ["x-goog-api-key"]
    },
    nativeVoiceEdit: {
      when: { field: "asrMode", equals: "transcribe" },
      maxSourceBytes: 65536
    },
    recordedAudioReplay: {
      rules: [
        {
          when: [
            { field: "asrMode", equals: "transcribe" },
            { field: "transcribeModel", in: ["gemini-transcribe-live-1", "gemini-3.5-transcribe-live"] }
          ],
          mode: "replay_stream"
        },
        {
          when: [
            { field: "asrMode", equals: "transcribe" },
            { field: "transcribeModel", custom: true },
            { field: "transcribeLiveEnabled", equals: true }
          ],
          mode: "replay_stream"
        }
      ],
      defaultMode: "direct_file"
    },
    configSchema: [
      {
        key: "asrMode",
        type: "select",
        role: "runtime_option",
        required: true,
        defaultValue: "gemini",
        options: [
          {
            value: "gemini",
            label: localized(
              "Gemini Native Multimodal",
              "Gemini 原生多模态",
              "Gemini 原生多模態",
              "Gemini ネイティブマルチモーダル",
              "Gemini الأصلي متعدد الوسائط"
            )
          },
          {
            value: "transcribe",
            label: localized(
              "Transcribe API",
              "Transcribe API",
              "Transcribe API",
              "Transcribe API",
              "Transcribe API"
            )
          }
        ],
        label: localized(
          "Call mode",
          "调用模式",
          "呼叫模式",
          "呼び出しモード",
          "وضع الاستدعاء"
        )
      },
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        visibleWhen: { field: "asrMode", equals: "gemini" },
        label: localized(
          "Endpoint",
          "Endpoint",
          "Endpoint",
          "Endpoint",
          "نقطة النهاية"
        )
      },
      {
        key: "apiKey",
        type: "secret_list",
        multiline: true,
        role: "credential",
        required: true,
        defaultValue: [],
        visibleWhen: { field: "asrMode", equals: "gemini" },
        label: localized(
          "Gemini API Key",
          "Gemini API Key",
          "Gemini API Key",
          "Gemini API キー",
          "مفتاح Gemini API"
        ),
        description: localized(
          "One API key per line.",
          "每行填写一个 API Key。",
          "每行填寫一個 API Key。",
          "1行に1つの API キーを入力します。",
          "أدخل مفتاح API واحدًا في كل سطر."
        )
      },
      {
        key: "geminiModel",
        type: "text",
        role: "model",
        required: true,
        defaultValue: DEFAULT_GEMINI_MODEL,
        visibleWhen: { field: "asrMode", equals: "gemini" },
        label: localized(
          "Recognition model",
          "识别模型",
          "辨識模型",
          "認識モデル",
          "نموذج التعرّف"
        )
      },
      {
        key: "prompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        visibleWhen: { field: "asrMode", equals: "gemini" },
        label: localized(
          "Transcription Prompt",
          "转录提示词（Prompt）",
          "轉錄提示詞（Prompt）",
          "文字起こしプロンプト",
          "موجّه النسخ النصي"
        )
      },
      {
        key: "disableThinking",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: { field: "asrMode", equals: "gemini" },
        label: localized(
          "Minimal thinking",
          "最低思考强度",
          "降低思考強度",
          "思考を抑制",
          "تفكير أدنى"
        ),
        explainer: {
          offDesc: localized(
            "Uses the model default thinking mode, which may generate more accurate but potentially rephrased results.",
            "使用模型默认思考模式，可能生成更准确但也可能改写原意的结果。",
            "使用模型預設思考模式，可能產生更準確但也可能改寫原意的結果。",
            "モデル既定の思考モードを使用します。より正確な結果が得られる可能性がありますが、言い換えられる可能性もあります。",
            "يستخدم وضع التفكير الافتراضي للنموذج؛ قد يكون أدق لكنه قد يعيد صياغة النتيجة."
          ),
          onDesc: localized(
            "Uses the lowest supported thinking setting for faster transcription that stays closer to the original audio.",
            "使用模型支持的最低思考设置，更快返回更接近原始音频的转写结果。",
            "使用模型支援的最低思考設定，更快回傳更接近原始音訊的轉寫結果。",
            "対応する最小の思考設定を使用し、元の音声に近い文字起こしをより高速に返します。",
            "يستخدم أدنى إعداد تفكير مدعوم لنسخ نصي أسرع أقرب للصوت الأصلي."
          )
        }
      },
      {
        key: "transcribeEndpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        visibleWhen: { field: "asrMode", equals: "transcribe" },
        label: localized(
          "Endpoint",
          "Endpoint",
          "Endpoint",
          "Endpoint",
          "نقطة النهاية"
        )
      },
      {
        key: "transcribeApiKey",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "asrMode", equals: "transcribe" },
        label: localized(
          "Gemini API Key",
          "Gemini API Key",
          "Gemini API Key",
          "Gemini API キー",
          "مفتاح Gemini API"
        )
      },
      {
        key: "transcribeModel",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_TRANSCRIBE_MODEL,
        allowCustom: true,
        customPlaceholder: localized(
          "Custom model ID",
          "自定义模型 ID",
          "自訂模型 ID",
          "カスタムモデル ID",
          "معرّف نموذج مخصص"
        ),
        options: TRANSCRIBE_MODEL_PRESETS.map((preset) => ({
          value: preset.id,
          label: withStreamingNote(preset.id, preset.live)
        })),
        visibleWhen: { field: "asrMode", equals: "transcribe" },
        label: localized(
          "Recognition model",
          "识别模型",
          "辨識模型",
          "認識モデル",
          "نموذج التعرّف"
        )
      },
      {
        key: "transcribeLiveEnabled",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: [
          { field: "asrMode", equals: "transcribe" },
          { field: "transcribeModel", custom: true }
        ],
        label: localized(
          "Live API",
          "Live API 开关",
          "Live API 開關",
          "Live API",
          "Live API"
        ),
        explainer: {
          offDesc: localized(
            "When off, transcription uses the non-streaming Interactions API.",
            "关闭时通过 Interactions API 进行非流式转写。",
            "關閉時透過 Interactions API 進行非串流轉寫。",
            "オフの場合は Interactions API による非ストリーミング文字起こしを使用します。",
            "عند الإيقاف يستخدم النسخ النصي غير المتدفق عبر Interactions API."
          ),
          onDesc: localized(
            "When on, transcription uses the Gemini Live API WebSocket. Make sure the custom model ID supports BidiGenerateContent.",
            "开启后通过 Gemini Live API WebSocket 进行流式转写，请确认自定义模型 ID 支持 BidiGenerateContent。",
            "開啟後透過 Gemini Live API WebSocket 進行串流轉寫，請確認自訂模型 ID 支援 BidiGenerateContent。",
            "オンの場合は Gemini Live API WebSocket によるストリーミング文字起こしを使用します。カスタムモデル ID が BidiGenerateContent に対応していることを確認してください。",
            "عند التشغيل يستخدم النسخ النصي المتدفق عبر Gemini Live API WebSocket. تأكد من دعم معرّف النموذج المخصص لـ BidiGenerateContent."
          )
        }
      },
      {
        key: "transcribeLanguages",
        type: "multi_select",
        role: "language",
        defaultValue: [],
        allowCustom: true,
        customPlaceholder: localized(
          "Custom language codes",
          "自定义语言代码",
          "自訂語言代碼",
          "カスタム言語コード",
          "رموز اللغة المخصصة"
        ),
        placeholder: localized("Automatic", "自动识别", "自動辨識", "自動", "تلقائي"),
        options: LANGUAGE_OPTIONS,
        visibleWhen: { field: "asrMode", equals: "transcribe" },
        label: localized(
          "Recognition language",
          "识别语言",
          "識別語言",
          "認識言語",
          "لغة التعرّف"
        )
      },
      {
        key: "transcribeSmartEnabled",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: { field: "asrMode", equals: "transcribe" },
        label: localized(
          "Smart polish",
          "Smart 润色",
          "Smart 潤色",
          "Smart 補正",
          "تنقيح Smart"
        ),
        explainer: {
          offDesc: localized(
            "Uses verbatim transcription and preserves fillers, repetitions, and false starts.",
            "使用逐字转录，保留语气词、重复和口误。",
            "使用逐字轉錄，保留語氣詞、重複和口誤。",
            "逐語文字起こしを使用し、フィラー、繰り返し、言い直しを保持します。",
            "يستخدم النسخ الحرفي ويحافظ على كلمات الحشو والتكرار وتصحيحات الكلام."
          ),
          onDesc: localized(
            "Removes fillers, resolves speech corrections, and restructures formatting. This may change the verbatim content.",
            "移除语气词、纠正口误并重排格式，可能改变逐字内容。",
            "移除語氣詞、修正口誤並重排格式，可能改變逐字內容。",
            "フィラーを除去し、言い直しを修正して書式を再構成します。逐語内容が変わる場合があります。",
            "يزيل كلمات الحشو ويصحح زلات الكلام ويعيد تنسيق النص، وقد يغير المحتوى الحرفي."
          )
        }
      },
      {
        key: "gemini_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#gemini",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#gemini",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#gemini",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#gemini"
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
  resolveMode(ctx) {
    if (resolveAsrMode(ctx) !== "transcribe") return "batch";
    return usesTranscribeLiveApi(ctx) ? "streaming" : "batch";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      compressedBatchFormat: "aac_adts_16k",
      streamSampleRate: 16e3
    };
  },
  async recognize(audio, ctx) {
    if (resolveAsrMode(ctx) === "transcribe") {
      return recognizeTranscribe(audio, ctx);
    }
    return recognizeGeminiNative(audio, ctx);
  },
  createStreamSession(ctx, emitter) {
    const apiKey = resolveTranscribeApiKey(ctx);
    const model = resolveTranscribeModel(ctx);
    const sourceText = typeof ctx.voiceEditSourceText === "string" ? ctx.voiceEditSourceText : null;
    const smartEnabled = ctx.config.transcribeSmartEnabled === true;
    const smart = smartEnabled || sourceText !== null;
    const languages = resolveTranscribeLanguages(ctx);
    let ws = null;
    let terminal = false;
    let canceled = false;
    let finishing = false;
    let finishResolver = null;
    let finishPromise = null;
    let setupComplete = false;
    let activityStarted = false;
    let activityEnded = false;
    let transcript = "";
    let finalTranscriptReceived = false;
    let responseNoted = false;
    function settleFinish() {
      const resolve = finishResolver;
      finishResolver = null;
      if (resolve) resolve();
    }
    function emitFinalOnce(text) {
      if (terminal || canceled) return;
      terminal = true;
      try {
        emitter.emitFinal(text.trim());
      } finally {
        settleFinish();
      }
    }
    function emitErrorOnce(message, code) {
      if (terminal || canceled) return;
      terminal = true;
      try {
        emitter.emitError(message, code);
      } finally {
        settleFinish();
      }
    }
    function emitPartial(text) {
      if (terminal || canceled) return;
      const preview = text.trim();
      if (preview.length === 0) return;
      try {
        emitter.emitPartial(preview);
      } catch (_) {
      }
    }
    function closeClient(code, reason) {
      const client = ws;
      ws = null;
      if (!client) return;
      try {
        client.close(code, reason.slice(0, 120));
      } catch (_) {
      }
    }
    function finishSuccess(text) {
      if (terminal || canceled) return;
      emitFinalOnce(text);
      closeClient(1e3, "done");
    }
    function finishFailure(message, code, closeReason) {
      if (terminal || canceled) return;
      emitErrorOnce(message, code);
      closeClient(1e3, closeReason);
    }
    function noteResponseOnce(client) {
      if (responseNoted) return;
      responseNoted = true;
      try {
        client.noteResponse(
          "response keys=setupComplete,serverContent; serverContent keys=inputTranscription,interimInputTranscription"
        );
      } catch (_) {
      }
    }
    function maybeCompleteTurn() {
      if (terminal || canceled) return;
      const text = transcript.trim();
      if (text.length === 0 && sourceText === null) {
        finishFailure("Empty ASR result", "empty_result", "empty_result");
        return;
      }
      finishSuccess(text);
    }
    function completeNativeEditTurn() {
      if (terminal || canceled) return;
      if (!finalTranscriptReceived) {
        finishFailure("Empty ASR result", "empty_result", "empty_result");
        return;
      }
      maybeCompleteTurn();
    }
    function sendActivityEnd() {
      if (terminal || canceled || activityEnded || !activityStarted) return;
      const client = ws;
      if (!client) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "send_failed");
        return;
      }
      activityEnded = true;
      try {
        client.sendText(LIVE_ACTIVITY_END_MESSAGE);
      } catch (_) {
        finishFailure(
          "Network connection failed. Check connection and retry.",
          "WEBSOCKET_CONNECT_FAILED",
          "send_failed"
        );
        return;
      }
      if (sourceText !== null && finalTranscriptReceived) {
        maybeCompleteTurn();
      }
    }
    function handleSetupComplete() {
      if (setupComplete || terminal || canceled) return;
      const client = ws;
      if (!client) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "send_failed");
        return;
      }
      setupComplete = true;
      try {
        client.sendText(LIVE_ACTIVITY_START_MESSAGE);
      } catch (_) {
        finishFailure(
          "Network connection failed. Check connection and retry.",
          "WEBSOCKET_CONNECT_FAILED",
          "send_failed"
        );
        return;
      }
      activityStarted = true;
      try {
        client.setAudioReady(true);
      } catch (_) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "config_error");
        return;
      }
      if (finishing) {
        sendActivityEnd();
      }
    }
    function handleInvalidJson() {
      finishFailure("ASR Error: invalid_json", "invalid_json", "invalid_json");
    }
    function handleServerError(rawMessage) {
      if (terminal || canceled) return;
      const detail = sanitizeLiveError(readDirectText(rawMessage), apiKey).trim() || "server_error";
      finishFailure(`ASR Error: ${detail}`, "server_error", "server_error");
    }
    function handleTextMessage(raw) {
      if (terminal || canceled) return;
      let parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (_) {
        handleInvalidJson();
        return;
      }
      if (!isRecord(parsed)) {
        handleInvalidJson();
        return;
      }
      const client = ws;
      if (client) noteResponseOnce(client);
      if (hasOwn(parsed, "setupComplete")) {
        handleSetupComplete();
        return;
      }
      const errorValue = parsed.error;
      if (isRecord(errorValue)) {
        handleServerError(errorValue.message);
        return;
      }
      if (hasOwn(parsed, "goAway")) {
        finishFailure("ASR Error: goAway", "go_away", "go_away");
        return;
      }
      const serverContent = isRecord(parsed.serverContent) ? parsed.serverContent : null;
      if (!serverContent) return;
      const interim = isRecord(serverContent.interimInputTranscription) ? serverContent.interimInputTranscription : null;
      if (interim) {
        const text = readDirectText(interim.text);
        if (text.trim().length > 0) {
          emitPartial(smart ? text : transcript + text);
        }
      }
      const inputValue = serverContent.inputTranscription;
      if (isRecord(inputValue)) {
        if (smart) transcript = "";
        const chunk = inputValue.text === null || inputValue.text === void 0 ? "" : readDirectText(inputValue.text);
        transcript += chunk;
        finalTranscriptReceived = true;
        if (activityEnded) {
          maybeCompleteTurn();
        } else if (sourceText === null) {
          emitPartial(transcript);
        }
      }
      if (sourceText !== null && activityEnded && (serverContent.turnComplete === true || serverContent.generationComplete === true)) {
        completeNativeEditTurn();
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      ws = null;
      const detail = sanitizeLiveError(readDirectText(message), apiKey).trim();
      emitErrorOnce(
        detail.length > 0 ? `ASR Error: ${detail}` : "WebSocket connection failed",
        "WEBSOCKET_CONNECT_FAILED"
      );
    }
    function handleSocketClose(code, _reason) {
      if (terminal || canceled) return;
      ws = null;
      emitErrorOnce(`ASR Error: closed_${code}`, "closed_without_final");
    }
    return {
      async start() {
        if (terminal || canceled) return;
        if (apiKey.length === 0) {
          emitErrorOnce("Gemini API Key not set", "MISSING_API_KEY");
          return;
        }
        if (model.length === 0) {
          emitErrorOnce("Gemini Transcribe model ID not set", "MISSING_MODEL");
          return;
        }
        const liveUrl = buildLiveUrl(resolveTranscribeEndpoint(ctx), apiKey);
        if (liveUrl === null) {
          emitErrorOnce("Invalid WebSocket URL", "INVALID_URL");
          return;
        }
        let client;
        try {
          client = await host.ws.connect({
            url: liveUrl,
            audioTransport: {
              type: "json_base64",
              templateJson: LIVE_AUDIO_TEMPLATE
            },
            deferAudioUntilReady: true,
            logModel: model,
            onTextMessage: (text) => handleTextMessage(text),
            onBinaryMessage: (bytes) => {
              if (terminal || canceled) return;
              try {
                handleTextMessage(host.codec.utf8Decode(bytes));
              } catch (_) {
                handleInvalidJson();
              }
            },
            onError: (message) => handleSocketError(message),
            onClose: (code, reason) => handleSocketClose(code, reason)
          });
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          return;
        }
        if (terminal || canceled) {
          try {
            client.close(1e3, "canceled");
          } catch (_) {
          }
          return;
        }
        ws = client;
        try {
          client.sendText(buildLiveSetupMessage(
            model,
            languages,
            smartEnabled,
            sourceText,
            hotwordTerms(ctx).slice(0, 1e3)
          ));
        } catch (_) {
          finishFailure("ASR Error: send setup failed", "WEBSOCKET_CONNECT_FAILED", "send_setup_failed");
          return;
        }
      },
      finish() {
        if (terminal || canceled) return Promise.resolve();
        if (finishPromise) return finishPromise;
        finishing = true;
        finishPromise = new Promise((resolve) => {
          finishResolver = resolve;
        });
        if (!ws) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          return finishPromise;
        }
        if (setupComplete && activityStarted) {
          sendActivityEnd();
        }
        return finishPromise;
      },
      cancel() {
        if (canceled) return;
        canceled = true;
        settleFinish();
        closeClient(1e3, "cancel");
      }
    };
  }
};
async function recognizeGeminiNative(audio, ctx) {
  const apiKey = resolveGeminiApiKey(ctx);
  if (apiKey.length === 0) {
    return {
      error: {
        code: "MISSING_API_KEY",
        message: "Gemini API Key not set",
        retryable: false
      }
    };
  }
  const endpoint = resolveGeminiEndpoint(ctx);
  if (!isValidNetworkUrl(endpoint, false)) {
    return {
      error: {
        code: "INVALID_URL",
        message: "Invalid HTTP(S) URL",
        retryable: false
      }
    };
  }
  const model = resolveGeminiModel(ctx);
  const url = buildGeminiRequestUrl(endpoint, model, apiKey);
  if (!isValidNetworkUrl(url, false)) {
    return {
      error: {
        code: "INVALID_URL",
        message: "Invalid HTTP(S) URL",
        retryable: false
      }
    };
  }
  const base64Audio = host.crypto.base64Encode(audio);
  const prompt = resolveGeminiPrompt(ctx);
  const generationConfig = { temperature: 0 };
  const thinkingConfig = buildGeminiThinkingConfig(model, ctx.config.disableThinking === true);
  if (thinkingConfig !== null) generationConfig.thinkingConfig = thinkingConfig;
  const body = {
    system_instruction: {
      parts: [{ text: prompt }]
    },
    contents: [{
      role: "user",
      parts: [{
        inline_data: {
          mime_type: audio.mimeType,
          data: base64Audio
        }
      }]
    }],
    generationConfig
  };
  const response = await host.http.request({
    url,
    method: "POST",
    headers: {
      "Content-Type": "application/json; charset=utf-8"
    },
    jsonBody: body,
    logModel: model,
    logRequestStructure: "json object keys=contents; inline_data.data=base64 omitted"
  });
  if (!response.ok) return httpFailure(response);
  const text = parseGeminiText(response.text);
  return { text };
}
async function recognizeTranscribe(audio, ctx) {
  const apiKey = resolveTranscribeApiKey(ctx);
  if (apiKey.length === 0) {
    return {
      error: {
        code: "MISSING_API_KEY",
        message: "Gemini API Key not set",
        retryable: false
      }
    };
  }
  const model = resolveTranscribeModel(ctx);
  if (model.length === 0) {
    return {
      error: {
        code: "MISSING_MODEL",
        message: "Gemini Transcribe model ID not set",
        retryable: false
      }
    };
  }
  const endpoint = resolveTranscribeEndpoint(ctx);
  const url = appendPath(transcribeApiRoot(endpoint), "interactions");
  if (!isValidNetworkUrl(url, false)) {
    return {
      error: {
        code: "INVALID_URL",
        message: "Invalid HTTP(S) URL",
        retryable: false
      }
    };
  }
  const sourceText = typeof ctx.voiceEditSourceText === "string" ? ctx.voiceEditSourceText : null;
  const smart = ctx.config.transcribeSmartEnabled === true;
  const languages = resolveTranscribeLanguages(ctx);
  const body = {
    model: `models/${stripRepeatedModelPrefix(model)}`,
    input: [{
      type: "audio",
      data: host.crypto.base64Encode(audio),
      mime_type: audio.mimeType
    }]
  };
  const transcriptionConfig = {};
  if (languages.length > 0) transcriptionConfig.language_codes = languages;
  const vocabulary = hotwordTerms(ctx).slice(0, 1e3);
  if (vocabulary.length > 0) transcriptionConfig.custom_vocabulary = vocabulary;
  if (sourceText !== null) {
    transcriptionConfig.mode = { type: "smart", source_text: sourceText };
  } else if (smart) {
    transcriptionConfig.mode = { type: "smart" };
  }
  if (Object.keys(transcriptionConfig).length > 0) {
    body.generation_config = { transcription_config: transcriptionConfig };
  }
  const response = await host.http.request({
    url,
    method: "POST",
    headers: {
      "x-goog-api-key": apiKey,
      "Content-Type": "application/json; charset=utf-8"
    },
    jsonBody: body,
    logModel: model,
    logRequestStructure: "json keys=model,input,generation_config; audio.data=base64 omitted; source_text omitted"
  });
  if (!response.ok) return httpFailure(response);
  const output = parseTranscribeOutput(response.text);
  const nativeEdit = sourceText !== null;
  if (output === null || !nativeEdit && output.length === 0) {
    return { text: "" };
  }
  return { text: output };
}
var index_default = plugin;
export {
  index_default as default
};
