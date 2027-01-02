// plugins/dashscope/index.ts
var DEFAULT_MODEL = "qwen-audio-3.0-asr-flash";
var LEGACY_QWEN3_REALTIME_MODEL = "qwen3-asr-flash-realtime-2026-02-10";
var QWEN3_REALTIME_MODEL = "qwen3-asr-flash-realtime";
var QWEN3_FLASH_MODEL = "qwen3-asr-flash";
var QWEN_AUDIO_4_STREAMING_MODEL = "qwen-audio-4-asr-streaming";
var QWEN_AUDIO_4_MODEL = "qwen-audio-4-asr";
var QWEN_AUDIO_31_FLASH_MODEL = "qwen-audio-3.1-asr-flash";
var QWEN_AUDIO_31_STREAMING_MODEL = "qwen-audio-3.1-asr-flash-streaming";
var QWEN_AUDIO_31_MESSAGE_MODEL = "qwen-audio-3.1-asr-flash-message";
var QWEN_AUDIO_30_STREAMING_MODEL = "qwen-audio-3.0-asr-flash-streaming";
var QWEN_AUDIO_30_FLASH_MODEL = "qwen-audio-3.0-asr-flash";
var FUN_ASR_REALTIME_MODEL = "fun-asr-realtime";
var FUN_ASR_FLASH_MODEL = "fun-asr-flash-2026-06-15";
var QWEN35_OMNI_FLASH_MODEL = "qwen3.5-omni-flash";
var QWEN38_OMNI_FLASH_MODEL = "qwen3.8-omni-flash";
var QWEN35_OMNI_PLUS_MODEL = "qwen3.5-omni-plus";
var CN_HTTP_ORIGIN = "https://maas.qianwenaiapi.com";
var INTL_HTTP_ORIGIN = "https://maas.qwencloudapi.com";
var GENERATION_PATH = "/api/v1/services/aigc/multimodal-generation/generation";
var CHAT_COMPLETIONS_PATH = "/compatible-mode/v1/chat/completions";
var CUSTOMIZATION_PATH = "/api/v1/services/audio/asr/customization";
var INFERENCE_WS_PATH = "/api-ws/v1/inference";
var REALTIME_WS_PATH = "/api-ws/v1/realtime";
var SAMPLE_RATE = 16e3;
var MAX_LANGUAGE_HINTS = 4;
var BASE64_PLACEHOLDER = "{{base64}}";
var SPEECH_BIASING_MODEL = "speech-biasing";
var DEFAULT_VOCAB_PREFIX = "asrkb";
var MAX_DASH_HOTWORDS = 2e3;
var MAX_DASH_SUPER_HOTWORDS = 50;
var SUPER_DASH_HOTWORD_WEIGHT = 50;
var DEFAULT_DASH_HOTWORD_WEIGHT = 4;
var MIN_DASH_HOTWORD_WEIGHT = 1;
var MAX_DASH_HOTWORD_WEIGHT = 5;
var MAX_CONTEXT_TURN_CHARS = 400;
var DEFAULT_POLISH_MODE = "level_2";
var DEFAULT_SMOOTH_LEVEL = 2;
var VOCAB_STATUS_POLL_ATTEMPTS = 8;
var VOCAB_STATUS_POLL_INTERVAL_MS = 500;
var VOCAB_LIST_PAGE_SIZE = 10;
var HOTWORD_SYNC_REQUEST_TIMEOUT_MS = 2e4;
var APPEND_AUDIO_TEMPLATE = JSON.stringify({
  event_id: "event_{{eventId}}",
  type: "input_audio_buffer.append",
  audio: BASE64_PLACEHOLDER
});
var DEFAULT_OMNI_PROMPTS = {
  en: "Please transcribe the following audio verbatim into text. Do not output explanations, prefixes, or suffixes. The input language may be Chinese, English, or other languages.",
  zhCN: "请将以下音频逐字转写为文本，不要输出解释或前后缀。输入语言可能是中文、英文或其他语言。",
  zhTW: "請將以下音訊逐字轉寫為文字，不要輸出解釋或前後綴。輸入語言可能是中文、英文或其他語言。",
  ja: "以下の音声を文字起こししてください。説明や前後の文言は出力しないでください。入力言語は中国語・英語・その他の言語の可能性があります。",
  ar: "يرجى نسخ الصوت التالي حرفياً إلى نص. لا تُخرج شروحات أو بادئات أو لاحقات. قد تكون لغة الإدخال صينية أو إنجليزية أو غيرها."
};
var GENERATION_MODELS = /* @__PURE__ */ new Set([
  FUN_ASR_FLASH_MODEL,
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_30_FLASH_MODEL
]);
var QWEN_AUDIO_MODELS = /* @__PURE__ */ new Set([
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_30_FLASH_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL,
  QWEN_AUDIO_30_STREAMING_MODEL
]);
var OMNI_MODELS = /* @__PURE__ */ new Set([
  QWEN35_OMNI_FLASH_MODEL,
  QWEN38_OMNI_FLASH_MODEL,
  QWEN35_OMNI_PLUS_MODEL
]);
var RECOGNITION_STREAMING_MODELS = /* @__PURE__ */ new Set([
  FUN_ASR_REALTIME_MODEL,
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_31_MESSAGE_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL,
  QWEN_AUDIO_30_STREAMING_MODEL
]);
var LANGUAGE_MODELS = [
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_30_FLASH_MODEL,
  QWEN3_FLASH_MODEL,
  FUN_ASR_REALTIME_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL,
  QWEN_AUDIO_30_STREAMING_MODEL,
  QWEN3_REALTIME_MODEL
];
var KEEP_DIALECT_MODELS = [
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_31_MESSAGE_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL
];
var AUTO_POLISH_MODELS = [
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_31_MESSAGE_MODEL
];
var DETAILED_POLISH_MODELS = [
  QWEN_AUDIO_4_STREAMING_MODEL
];
var DETAILED_POLISH_MODEL_SET = new Set(DETAILED_POLISH_MODELS);
var PROMPT_MODELS = [
  QWEN3_FLASH_MODEL,
  QWEN3_REALTIME_MODEL,
  QWEN38_OMNI_FLASH_MODEL,
  QWEN35_OMNI_FLASH_MODEL,
  QWEN35_OMNI_PLUS_MODEL
];
var PRECOMPILED_HOTWORD_MODELS = /* @__PURE__ */ new Set([
  FUN_ASR_REALTIME_MODEL,
  FUN_ASR_FLASH_MODEL,
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_4_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL,
  QWEN_AUDIO_31_MESSAGE_MODEL,
  QWEN_AUDIO_31_FLASH_MODEL,
  QWEN_AUDIO_30_STREAMING_MODEL,
  QWEN_AUDIO_30_FLASH_MODEL
]);
var INLINE_HOTWORD_MODELS = /* @__PURE__ */ new Set([
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_4_MODEL
]);
var STREAM_CONTEXT_MODELS = /* @__PURE__ */ new Set([
  QWEN_AUDIO_4_STREAMING_MODEL,
  QWEN_AUDIO_31_STREAMING_MODEL,
  QWEN_AUDIO_31_MESSAGE_MODEL,
  QWEN_AUDIO_30_STREAMING_MODEL,
  FUN_ASR_REALTIME_MODEL
]);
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
function readRawString(value) {
  return typeof value === "string" ? value : "";
}
function configOf(ctx) {
  return isRecord(ctx.config) ? ctx.config : {};
}
function readBool(value, fallback) {
  if (typeof value === "boolean") return value;
  if (typeof value === "string") {
    const normalized = value.trim().toLowerCase();
    if (normalized === "true") return true;
    if (normalized === "false") return false;
  }
  return fallback;
}
function readHostErrorCode(error) {
  try {
    if (error !== null && typeof error === "object") {
      const code = error.code;
      if (typeof code === "string") return code;
    }
  } catch (_) {
  }
  return "";
}
function normalizeModel(raw) {
  const trimmed = readDirectText(raw).trim();
  if (trimmed.length === 0) return DEFAULT_MODEL;
  if (trimmed.toLowerCase() === LEGACY_QWEN3_REALTIME_MODEL) return QWEN3_REALTIME_MODEL;
  return trimmed;
}
function resolveModelFromConfig(config) {
  return normalizeModel(config.model);
}
function resolveModel(ctx) {
  return resolveModelFromConfig(configOf(ctx));
}
function modelKey(model) {
  return model.toLowerCase();
}
function isGenerationModel(model) {
  return GENERATION_MODELS.has(modelKey(model));
}
function isQwenAudioModel(model) {
  return QWEN_AUDIO_MODELS.has(modelKey(model));
}
function isQwenAudio4Model(model) {
  return modelKey(model) === QWEN_AUDIO_4_MODEL;
}
function isQwenAudio4Streaming(model) {
  return modelKey(model) === QWEN_AUDIO_4_STREAMING_MODEL;
}
function isDetailedPolishModel(model) {
  return DETAILED_POLISH_MODEL_SET.has(modelKey(model));
}
function isQwenAudio31Flash(model) {
  return modelKey(model) === QWEN_AUDIO_31_FLASH_MODEL;
}
function isQwenAudio31Message(model) {
  return modelKey(model) === QWEN_AUDIO_31_MESSAGE_MODEL;
}
function isOmniModel(model) {
  return OMNI_MODELS.has(modelKey(model));
}
function isQwen38OmniFlash(model) {
  return modelKey(model) === QWEN38_OMNI_FLASH_MODEL;
}
function isQwen3FlashModel(model) {
  return modelKey(model) === QWEN3_FLASH_MODEL;
}
function isQwen3RealtimeModel(model) {
  return modelKey(model) === QWEN3_REALTIME_MODEL;
}
function isRecognitionStreamingModel(model) {
  return RECOGNITION_STREAMING_MODELS.has(modelKey(model));
}
function isStreamingModel(model) {
  return isRecognitionStreamingModel(model) || isQwen3RealtimeModel(model);
}
function isBatchModel(model) {
  return isGenerationModel(model) || isQwen3FlashModel(model) || isOmniModel(model);
}
function resolveApiKey(ctx) {
  return readDirectText(configOf(ctx).apiKey).trim();
}
function normalizeLanguages(value) {
  const result = [];
  const seen = /* @__PURE__ */ new Set();
  const push = (raw) => {
    const code = raw.trim();
    if (code.length === 0) return;
    if (seen.has(code)) return;
    seen.add(code);
    if (result.length < MAX_LANGUAGE_HINTS) result.push(code);
  };
  if (Array.isArray(value)) {
    for (const item of value) {
      if (typeof item !== "string") continue;
      for (const part of item.split(",")) push(part);
    }
  } else if (typeof value === "string") {
    for (const part of value.split(",")) push(part);
  }
  return result;
}
function resolveLanguages(ctx) {
  return normalizeLanguages(configOf(ctx).language);
}
function resolveRegionFromConfig(config) {
  const region = readDirectText(config.region).trim().toLowerCase();
  if (region === "intl") return "intl";
  if (region === "custom") return "custom";
  return "cn";
}
function resolveCustomEndpointFromConfig(config) {
  return readRawString(config.customEndpoint);
}
function normalizeCustomHttpOrigin(raw) {
  const trimmed = raw.trim();
  if (trimmed.length === 0 || /\s/.test(trimmed)) return null;
  const match = /^([A-Za-z][A-Za-z0-9+.-]*):\/\/([^/?#]*)(?:[/?#].*)?$/.exec(trimmed);
  if (!match) return null;
  const scheme = match[1].toLowerCase();
  if (scheme !== "http" && scheme !== "https") return null;
  let authority = match[2];
  const at = authority.lastIndexOf("@");
  if (at >= 0) authority = authority.slice(at + 1);
  if (authority.length === 0) return null;
  let host2 = "";
  let port = "";
  let hasPort = false;
  if (authority.startsWith("[")) {
    const close = authority.indexOf("]");
    if (close <= 1) return null;
    const inner = authority.slice(1, close);
    if (!/^[0-9A-Fa-f:.]+$/.test(inner)) return null;
    host2 = `[${inner}]`;
    const rest = authority.slice(close + 1);
    if (rest.length > 0) {
      if (!rest.startsWith(":")) return null;
      hasPort = true;
      port = rest.slice(1);
    }
  } else {
    const colon = authority.indexOf(":");
    if (colon >= 0) {
      if (authority.indexOf(":", colon + 1) >= 0) return null;
      host2 = authority.slice(0, colon);
      hasPort = true;
      port = authority.slice(colon + 1);
    } else {
      host2 = authority;
    }
    if (host2.length === 0) return null;
    if (/[/?#@\\]/.test(host2)) return null;
    if (host2.startsWith(".") || host2.includes("..")) return null;
  }
  if (hasPort) {
    if (!/^\d{1,5}$/.test(port)) return null;
    const value = Number(port);
    if (!Number.isInteger(value) || value < 1 || value > 65535) return null;
    port = String(value);
  }
  return `${scheme}://${host2}${hasPort ? `:${port}` : ""}`;
}
function resolveHttpOriginFromConfig(config) {
  const region = resolveRegionFromConfig(config);
  if (region === "intl") return INTL_HTTP_ORIGIN;
  if (region === "custom") {
    const custom = resolveCustomEndpointFromConfig(config);
    return normalizeCustomHttpOrigin(custom) ?? custom;
  }
  return CN_HTTP_ORIGIN;
}
function resolveHttpOrigin(ctx) {
  return resolveHttpOriginFromConfig(configOf(ctx));
}
function toWebsocketOrigin(httpOrigin) {
  if (/^https?:\/\//i.test(httpOrigin)) {
    return "wss://" + httpOrigin.replace(/^https?:\/\//i, "");
  }
  return httpOrigin;
}
function resolveGenerationEndpoint(ctx) {
  return resolveHttpOrigin(ctx) + GENERATION_PATH;
}
function resolveChatCompletionsEndpoint(ctx) {
  return resolveHttpOrigin(ctx) + CHAT_COMPLETIONS_PATH;
}
function resolveInferenceWsUrl(ctx) {
  return toWebsocketOrigin(resolveHttpOrigin(ctx)) + INFERENCE_WS_PATH;
}
function resolveRealtimeWsUrl(ctx, model) {
  return `${toWebsocketOrigin(resolveHttpOrigin(ctx))}${REALTIME_WS_PATH}?model=${model}`;
}
function defaultOmniPrompt(appLocale) {
  const locale = readDirectText(appLocale).trim().toLowerCase().replace(/_/g, "-");
  if (locale.startsWith("zh")) {
    return locale.includes("tw") || locale.includes("hk") || locale.includes("mo") || locale.includes("hant") ? DEFAULT_OMNI_PROMPTS.zhTW : DEFAULT_OMNI_PROMPTS.zhCN;
  }
  if (locale.startsWith("ja")) return DEFAULT_OMNI_PROMPTS.ja;
  if (locale.startsWith("ar")) return DEFAULT_OMNI_PROMPTS.ar;
  return DEFAULT_OMNI_PROMPTS.en;
}
function resolveOmniPrompt(ctx) {
  const trimmed = readRawString(configOf(ctx).prompt).trim();
  return trimmed.length > 0 ? trimmed : defaultOmniPrompt(ctx.appLocale);
}
function resolveUploadFormat(audio) {
  switch (audio.format) {
    case "m4a_aac_16k":
      return { format: "m4a", mimeType: "audio/mp4" };
    case "aac_adts_16k":
      return { format: "aac", mimeType: "audio/aac" };
    case "wav_16k_mono":
      return { format: "wav", mimeType: "audio/wav" };
    default:
      return { format: "wav", mimeType: "audio/wav" };
  }
}
function buildAudioDataUri(base64Audio, mimeType) {
  return `data:${mimeType};base64,${base64Audio}`;
}
function extractContextSegments(ctx) {
  const rawSegments = ctx.contextSegments;
  if (Array.isArray(rawSegments) && rawSegments.length > 0) {
    const cleaned = [];
    for (const seg of rawSegments) {
      if (!isRecord(seg)) continue;
      const kind = seg.kind;
      const text = typeof seg.text === "string" ? seg.text.trim() : "";
      if (text.length > 0 && (kind === "selected" || kind === "before_cursor" || kind === "after_cursor" || kind === "global_prompt")) {
        cleaned.push({ kind, text });
      }
    }
    if (cleaned.length > 0) return cleaned;
  }
  const fallback = (ctx.contextPrompt ?? "").trim();
  return fallback.length > 0 ? [{ kind: "global_prompt", text: fallback }] : [];
}
function clipSegmentText(seg, maxChars) {
  if (seg.text.length <= maxChars) return seg.text;
  return seg.kind === "before_cursor" ? seg.text.slice(-maxChars).trim() : seg.text.slice(0, maxChars).trim();
}
function formatStructuredContext(ctx) {
  const segments = extractContextSegments(ctx);
  if (segments.length === 0) return "";
  if (segments.length === 1 && segments[0].kind === "global_prompt") {
    return segments[0].text;
  }
  const parts = [];
  for (const seg of segments) {
    switch (seg.kind) {
      case "selected":
        parts.push(`当前选中文本：
${seg.text}`);
        break;
      case "before_cursor":
        parts.push(`光标前文：
${seg.text}`);
        break;
      case "after_cursor":
        parts.push(`光标后文：
${seg.text}`);
        break;
      default:
        parts.push(seg.text);
        break;
    }
  }
  return parts.join("\n\n");
}
function buildMultiTurnContextMessages(ctx) {
  const segments = extractContextSegments(ctx);
  const messages = [];
  for (const seg of segments) {
    const text = clipSegmentText(seg, MAX_CONTEXT_TURN_CHARS);
    if (text.length === 0) continue;
    messages.push({
      role: "user",
      content: [{ type: "input_text", text }]
    });
  }
  return messages;
}
function appendContextPrompt(basePrompt, ctx) {
  const contextText = formatStructuredContext(ctx);
  if (contextText.length === 0) return basePrompt;
  const section = `## 场景/上下文信息
${contextText}`;
  return basePrompt.trim().length > 0 ? `${basePrompt}

${section}` : section;
}
function supportsPrecompiledHotwords(model) {
  return PRECOMPILED_HOTWORD_MODELS.has(modelKey(model));
}
function supportsInlineHotwords(model) {
  return INLINE_HOTWORD_MODELS.has(modelKey(model));
}
function supportsStreamContext(model) {
  return STREAM_CONTEXT_MODELS.has(modelKey(model));
}
function buildStreamContextInput(ctx, model) {
  if (!supportsStreamContext(model)) return {};
  const messages = buildMultiTurnContextMessages(ctx);
  if (messages.length === 0) return {};
  return { context: messages };
}
function buildInlineVocabulary(ctx, model) {
  if (!supportsInlineHotwords(model)) return null;
  const items = ctx.hotwords;
  if (!Array.isArray(items) || items.length === 0) return null;
  const seen = /* @__PURE__ */ new Set();
  const vocabulary = {};
  let count = 0;
  let superCount = 0;
  for (const item of items) {
    if (!isRecord(item)) continue;
    const text = normalizeDashHotwordText(item.word);
    if (!isLikelyDashscopeValidHotword(text)) continue;
    const key = text.toLowerCase();
    if (seen.has(key)) continue;
    let weight = DEFAULT_DASH_HOTWORD_WEIGHT;
    const rawWeight = item.weight;
    if (typeof rawWeight === "number" && Number.isFinite(rawWeight)) {
      const truncated = Math.trunc(rawWeight);
      if (truncated === SUPER_DASH_HOTWORD_WEIGHT && superCount < MAX_DASH_SUPER_HOTWORDS) {
        weight = SUPER_DASH_HOTWORD_WEIGHT;
        superCount += 1;
      } else {
        weight = Math.min(
          MAX_DASH_HOTWORD_WEIGHT,
          Math.max(MIN_DASH_HOTWORD_WEIGHT, truncated)
        );
      }
    }
    seen.add(key);
    vocabulary[text] = weight;
    count += 1;
    if (count >= MAX_DASH_HOTWORDS) break;
  }
  return count > 0 ? vocabulary : null;
}
function resolvePolishMode(config) {
  const mode = readDirectText(config.polishMode).trim().toLowerCase();
  if (mode === "level_1" || mode === "level_2" || mode === "level_3" || mode === "level_4" || mode === "custom") {
    return mode;
  }
  return DEFAULT_POLISH_MODE;
}
function resolveSmoothLevel(polishMode) {
  switch (polishMode) {
    case "level_1":
      return 1;
    case "level_3":
      return 3;
    case "level_4":
      return 4;
    default:
      return DEFAULT_SMOOTH_LEVEL;
  }
}
function applyPolishParameters(parameters, model, autoPolish, polishMode, smoothPrompt) {
  if (isDetailedPolishModel(model)) {
    parameters.disfluency_removal_enabled = autoPolish;
    if (!autoPolish) return;
    if (polishMode === "custom") {
      const trimmedPrompt = smoothPrompt.trim();
      if (trimmedPrompt.length > 0) {
        parameters.smooth_prompt = trimmedPrompt;
        return;
      }
    }
    parameters.smooth_level = resolveSmoothLevel(polishMode);
    return;
  }
  if (isQwenAudio4Model(model) || isQwenAudio31Flash(model) || isQwenAudio31Message(model)) {
    parameters.disfluency_removal_enabled = autoPolish;
  }
}
function getPrecompiledDashVocabularyId(ctx, model) {
  if (resolveApiKey(ctx).length === 0 || !supportsPrecompiledHotwords(model)) return null;
  const raw = ctx.precompiledHotwordId;
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  return trimmed.length > 0 ? trimmed : null;
}
function buildGenerationRequestBody(ctx, model, base64Audio, upload, languages, keepDialect, autoPolish, polishMode, smoothPrompt, vocabularyId, inlineVocabulary) {
  const parameters = {
    format: upload.format,
    sample_rate: String(SAMPLE_RATE)
  };
  if (isQwenAudioModel(model) && languages.length > 0) {
    parameters.language_hints = languages;
  }
  if (isQwenAudio4Model(model)) {
    parameters.acoustic_scene = "near_field";
    parameters.keep_dialect = keepDialect;
    applyPolishParameters(parameters, model, autoPolish, polishMode, smoothPrompt);
  } else if (isQwenAudio31Flash(model)) {
    parameters.keep_dialect = keepDialect;
    applyPolishParameters(parameters, model, autoPolish, polishMode, smoothPrompt);
  }
  if (supportsPrecompiledHotwords(model) && vocabularyId !== null && vocabularyId.length > 0) {
    parameters.vocabulary_id = vocabularyId;
  } else if (inlineVocabulary !== null) {
    parameters.vocabulary = inlineVocabulary;
  }
  const messages = [];
  if (modelKey(model) === FUN_ASR_FLASH_MODEL || isQwenAudioModel(model)) {
    const contextMessages = buildMultiTurnContextMessages(ctx);
    for (const msg of contextMessages) {
      messages.push(msg);
    }
  }
  messages.push({
    role: "user",
    content: [
      {
        type: "input_audio",
        input_audio: {
          data: buildAudioDataUri(base64Audio, upload.mimeType)
        }
      }
    ]
  });
  return {
    model,
    input: { messages },
    parameters
  };
}
function buildQwen3FlashRequestBody(model, base64Audio, upload, prompt, languages, ctx) {
  const messages = [];
  const trimmedPrompt = appendContextPrompt(prompt.trim(), ctx).trim();
  if (trimmedPrompt.length > 0) {
    messages.push({
      role: "system",
      content: [{ text: trimmedPrompt }]
    });
  }
  messages.push({
    role: "user",
    content: [{ audio: buildAudioDataUri(base64Audio, upload.mimeType) }]
  });
  const asrOptions = { enable_itn: true };
  if (languages.length > 0 && languages[0].trim().length > 0) {
    asrOptions.language = languages[0].trim();
  }
  return {
    model,
    input: { messages },
    parameters: { asr_options: asrOptions }
  };
}
function buildOmniRequestBody(model, base64Audio, upload, prompt) {
  const body = {
    model,
    stream: true,
    modalities: ["text"]
  };
  if (isQwen38OmniFlash(model)) body.reasoning_effort = "none";
  body.messages = [
    {
      role: "system",
      content: [{ type: "text", text: prompt }]
    },
    {
      role: "user",
      content: [
        {
          type: "input_audio",
          input_audio: {
            data: buildAudioDataUri(base64Audio, upload.mimeType),
            format: upload.format
          }
        }
      ]
    }
  ];
  return body;
}
function appendSentence(existing, sentence) {
  const next = sentence.trim();
  if (next.length === 0) return existing;
  const current = existing.trim();
  if (current.length === 0) return next;
  const last = current.charCodeAt(current.length - 1);
  const first = next.charCodeAt(0);
  const lastIsAscii = last >= 48 && last <= 57 || last >= 65 && last <= 90 || last >= 97 && last <= 122;
  const firstIsAscii = first >= 48 && first <= 57 || first >= 65 && first <= 90 || first >= 97 && first <= 122;
  return lastIsAscii && firstIsAscii ? `${current} ${next}` : current + next;
}
function buildRecognitionParameters(model, languages, keepDialect, autoPolish, polishMode, smoothPrompt, taskId, vocabularyId, inlineVocabulary) {
  const parameters = {
    format: "pcm",
    sample_rate: SAMPLE_RATE
  };
  const isV4 = isQwenAudio4Streaming(model);
  const isMessage = isQwenAudio31Message(model);
  if (!isMessage) {
    const hints = isQwenAudioModel(model) ? languages : languages.slice(0, 1);
    if (hints.length > 0) parameters.language_hints = hints;
  }
  if (isV4) {
    parameters.semantic_punctuation_enabled = true;
    parameters.heartbeat = true;
    parameters.intermediate_result_enabled = true;
    parameters.keep_dialect = keepDialect;
    applyPolishParameters(parameters, model, autoPolish, polishMode, smoothPrompt);
  } else {
    parameters.disfluency_removal_enabled = false;
    if (isRecognitionStreamingModel(model)) {
      parameters.semantic_punctuation_enabled = true;
      parameters.heartbeat = true;
    }
    if (modelKey(model) === QWEN_AUDIO_31_STREAMING_MODEL || isMessage) {
      parameters.keep_dialect = keepDialect;
    }
    if (isMessage) {
      parameters.intermediate_result_enabled = true;
      applyPolishParameters(parameters, model, autoPolish, polishMode, smoothPrompt);
    }
    parameters.pre_task_id = taskId;
  }
  if (supportsPrecompiledHotwords(model) && vocabularyId !== null && vocabularyId.length > 0) {
    parameters.vocabulary_id = vocabularyId;
  } else if (inlineVocabulary !== null) {
    parameters.vocabulary = inlineVocabulary;
  }
  return parameters;
}
function buildRealtimeSessionConfig(ctx) {
  const config = configOf(ctx);
  const languages = resolveLanguages(ctx);
  const firstLanguage = languages.length > 0 ? languages[0] : "";
  const trimmedPrompt = appendContextPrompt(readRawString(config.prompt).trim(), ctx);
  const transcription = { model: null };
  if (firstLanguage.length > 0) transcription.language = firstLanguage;
  if (trimmedPrompt.length > 0) transcription.corpus = { text: trimmedPrompt };
  return {
    modalities: ["text"],
    input_audio_format: "pcm",
    output_audio_format: "pcm24",
    sample_rate: SAMPLE_RATE,
    input_audio_transcription: transcription,
    turn_detection: null
  };
}
function sanitizeSensitive(raw, secrets) {
  let out = raw;
  for (const secret of secrets) {
    if (secret.length === 0) continue;
    out = out.split(secret).join("***");
  }
  out = out.replace(
    /\b(authorization)\b\s*[:=]\s*(?:(?:bearer|basic)\s+)?(?:"[^"]*"|'[^']*'|[^\s,;}]+)/gi,
    "$1=***"
  );
  out = out.replace(/\b(bearer)\s+[A-Za-z0-9._~+/=-]+/gi, "$1 ***");
  return out.length > 200 ? out.slice(0, 200) : out;
}
function extractErrorHint(body, secrets) {
  const trimmed = body.trim();
  if (trimmed.length === 0) return "";
  try {
    const parsed = JSON.parse(trimmed);
    if (isRecord(parsed)) {
      if (hasOwn(parsed, "error")) {
        const errorValue = parsed.error;
        const errorMessage = isRecord(errorValue) ? readDirectText(errorValue.message).trim() : "";
        const rootMessage = readDirectText(parsed.message).trim();
        return sanitizeSensitive(errorMessage.length > 0 ? errorMessage : rootMessage, secrets);
      }
      if (hasOwn(parsed, "message")) {
        return sanitizeSensitive(readDirectText(parsed.message).trim(), secrets);
      }
      return sanitizeSensitive(trimmed.slice(0, 200).trim(), secrets);
    }
  } catch (_) {
  }
  return sanitizeSensitive(trimmed.slice(0, 200).trim(), secrets);
}
function httpFailure(response, secrets) {
  const hint = extractErrorHint(response.text, secrets);
  const message = hint.length > 0 ? `Recognition request failed: HTTP ${response.status} — ${hint}` : `Recognition request failed: HTTP ${response.status}`;
  return {
    error: {
      code: response.status,
      message,
      retryable: response.status === 429 || response.status >= 500
    }
  };
}
function normalizeBusinessCode(raw) {
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  if (typeof raw === "string" && raw.trim().length > 0) return raw.trim().slice(0, 64);
  return "API_ERROR";
}
function detectBusinessError(data, secrets) {
  if (!isRecord(data)) return null;
  if (hasOwn(data, "error")) {
    const errorValue = data.error;
    if (isRecord(errorValue)) {
      const message = readDirectText(errorValue.message).trim();
      return {
        code: normalizeBusinessCode(errorValue.code),
        message: sanitizeSensitive(message.length > 0 ? message : "API error", secrets)
      };
    }
    if (typeof errorValue === "string" && errorValue.trim().length > 0) {
      return {
        code: "API_ERROR",
        message: sanitizeSensitive(errorValue.trim(), secrets)
      };
    }
  }
  if (hasOwn(data, "code") && !hasOwn(data, "output") && !hasOwn(data, "choices") && !hasOwn(data, "text") && !hasOwn(data, "sentence") && hasOwn(data, "message")) {
    const rawCode = readDirectText(data.code).trim();
    const message = readDirectText(data.message).trim();
    if (rawCode.length > 0 && rawCode !== "0" && rawCode.toLowerCase() !== "200" && message.length > 0) {
      return {
        code: normalizeBusinessCode(data.code),
        message: sanitizeSensitive(message, secrets)
      };
    }
  }
  return null;
}
function markBusinessError(response, info) {
  try {
    host.http.markBusinessError(response.requestId, info.code, info.message);
  } catch (_) {
  }
}
function parseDashscopeSdkText(body) {
  if (body.trim().length === 0) return "";
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed) || !isRecord(parsed.output)) return "";
    const choices = parsed.output.choices;
    if (!Array.isArray(choices) || choices.length === 0) return "";
    const firstChoice = choices[0];
    if (!isRecord(firstChoice) || !isRecord(firstChoice.message)) return "";
    const content = firstChoice.message.content;
    if (!Array.isArray(content)) return "";
    for (const item of content) {
      if (!isRecord(item) || !hasOwn(item, "text")) continue;
      const text = readDirectText(item.text).trim();
      if (text.length > 0) return text;
    }
    return "";
  } catch (_) {
    return "";
  }
}
function parseGenerationText(body) {
  const sdkText = parseDashscopeSdkText(body);
  if (sdkText.length > 0) return sdkText;
  if (body.trim().length === 0) return "";
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return "";
    const output = isRecord(parsed.output) ? parsed.output : null;
    const topSentence = isRecord(parsed.sentence) ? parsed.sentence.text : parsed.sentence;
    const outputSentence = output !== null ? isRecord(output.sentence) ? output.sentence.text : output.sentence : void 0;
    const candidates = [
      parsed.text,
      topSentence
    ];
    if (output !== null) {
      candidates.push(
        output.text,
        outputSentence,
        output.transcript,
        output.transcription,
        output.result
      );
    }
    candidates.push(
      parsed.transcript,
      parsed.transcription,
      parsed.result
    );
    for (const candidate of candidates) {
      const text = readDirectText(candidate).trim();
      if (text.length > 0) return text;
    }
    return "";
  } catch (_) {
    return "";
  }
}
function appendChatDeltaContent(delta, chunks) {
  if (!isRecord(delta)) return;
  const content = delta.content;
  if (typeof content === "string") {
    if (content.length > 0) chunks.push(content);
    return;
  }
  if (!Array.isArray(content)) return;
  for (const item of content) {
    if (typeof item === "string") {
      if (item.length > 0) chunks.push(item);
      continue;
    }
    if (!isRecord(item)) continue;
    let piece = readDirectText(item.text);
    if (piece.trim().length === 0) piece = readDirectText(item.content);
    if (piece.trim().length > 0) chunks.push(piece);
  }
}
function parseOmniSseText(body, secrets) {
  if (body.trim().length === 0) return { text: "", businessError: null };
  const chunks = [];
  let eventData = "";
  let businessError = null;
  const flushEvent = () => {
    const rawData = eventData.trim();
    eventData = "";
    if (rawData.length === 0 || rawData === "[DONE]") return;
    try {
      const parsed = JSON.parse(rawData);
      if (businessError === null) {
        const detected = detectBusinessError(parsed, secrets);
        if (detected !== null) {
          businessError = detected;
          return;
        }
      }
      if (!isRecord(parsed)) return;
      const choices = parsed.choices;
      if (!Array.isArray(choices) || choices.length === 0) return;
      const firstChoice = choices[0];
      if (!isRecord(firstChoice)) return;
      appendChatDeltaContent(firstChoice.delta, chunks);
    } catch (_) {
    }
  };
  const lines = body.split(/\r\n|\n|\r/);
  for (const line of lines) {
    if (line.length === 0) {
      flushEvent();
    } else if (line.startsWith("data:")) {
      eventData += line.slice(5).trim() + "\n";
    }
  }
  flushEvent();
  return { text: chunks.join("").trim(), businessError };
}
function parseOmniChatText(body) {
  if (body.trim().length === 0) return "";
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return "";
    const choices = parsed.choices;
    if (!Array.isArray(choices) || choices.length === 0) return "";
    const firstChoice = choices[0];
    if (!isRecord(firstChoice) || !isRecord(firstChoice.message)) return "";
    const message = firstChoice.message;
    if (!hasOwn(message, "content") || message.content === null) return "";
    const content = message.content;
    if (typeof content === "string") return content.trim();
    if (!Array.isArray(content)) return "";
    const pieces = [];
    for (const item of content) {
      if (typeof item === "string") {
        if (item.trim().length > 0) pieces.push(item);
        continue;
      }
      if (!isRecord(item)) continue;
      let piece = readDirectText(item.text);
      if (piece.trim().length === 0) piece = readDirectText(item.content);
      if (piece.trim().length > 0) pieces.push(piece);
    }
    return pieces.join("").trim();
  } catch (_) {
    return "";
  }
}
function getHeader(headers, name) {
  const target = name.toLowerCase();
  for (const key of Object.keys(headers)) {
    if (key.toLowerCase() === target) return headers[key] ?? "";
  }
  return "";
}
function looksLikeSse(response) {
  const contentType = getHeader(response.headers, "content-type");
  if (contentType.toLowerCase().includes("text/event-stream")) return true;
  return response.text.split(/\r\n|\n|\r/).some((line) => line.startsWith("data:"));
}
function mapBatchHostError(error) {
  const code = readHostErrorCode(error);
  switch (code) {
    case "INVALID_URL":
      return {
        error: {
          code: "INVALID_URL",
          message: "Invalid HTTP(S) URL",
          retryable: false
        }
      };
    case "DOMAIN_NOT_ALLOWED":
      return {
        error: {
          code: "DOMAIN_NOT_ALLOWED",
          message: "Request host is not allowed by plugin manifest",
          retryable: false
        }
      };
    case "TIMEOUT":
      return {
        error: {
          code: "TIMEOUT",
          message: "Network request timed out",
          retryable: true
        }
      };
    case "CANCELED":
      return {
        error: {
          code: "CANCELED",
          message: "Request canceled",
          retryable: false
        }
      };
    case "RESPONSE_TOO_LARGE":
      return {
        error: {
          code: "RESPONSE_TOO_LARGE",
          message: "Response body exceeds the maximum allowed size",
          retryable: false
        }
      };
    default:
      return {
        error: {
          code: "NETWORK_ERROR",
          message: "Network request failed",
          retryable: true
        }
      };
  }
}
function mapStreamConnectError(error) {
  const code = readHostErrorCode(error);
  switch (code) {
    case "INVALID_URL":
      return { code: "INVALID_URL", message: "Invalid WebSocket URL" };
    case "DOMAIN_NOT_ALLOWED":
      return { code: "DOMAIN_NOT_ALLOWED", message: "Request host is not allowed by plugin manifest" };
    case "CANCELED":
      return { code: "CANCELED", message: "WebSocket connection canceled" };
    case "WEBSOCKET_CONNECT_FAILED":
      return { code: "WEBSOCKET_CONNECT_FAILED", message: "WebSocket connection failed" };
    default:
      return { code: "WEBSOCKET_CONNECT_FAILED", message: "WebSocket connection failed" };
  }
}
function missingKeyResult() {
  return {
    error: {
      code: "MISSING_API_KEY",
      message: "DashScope API Key not set",
      retryable: false
    }
  };
}
function unsupportedBatchModelResult(model) {
  return {
    error: {
      code: "UNSUPPORTED_MODEL",
      message: `Recognition failed: Unsupported DashScope ASR model: ${model}`,
      retryable: false
    }
  };
}
function createUnsupportedStreamSession(ctx, emitter, model) {
  return {
    async start() {
      const apiKey = resolveApiKey(ctx);
      if (apiKey.length === 0) {
        emitter.emitError("DashScope API Key not set", "MISSING_API_KEY");
        return;
      }
      emitter.emitError(
        `Recognition failed: Unsupported DashScope ASR model: ${model}`,
        "UNSUPPORTED_MODEL"
      );
    },
    finish() {
      return Promise.resolve();
    },
    cancel() {
    }
  };
}
function createRecognitionStreamSession(ctx, emitter, model) {
  const config = configOf(ctx);
  const languages = resolveLanguages(ctx);
  const keepDialect = readBool(config.keepDialect, false);
  const autoPolish = readBool(config.autoPolish, true);
  const polishMode = resolvePolishMode(config);
  const smoothPrompt = readRawString(config.smoothPrompt);
  let ws = null;
  let connecting = false;
  let terminal = false;
  let canceled = false;
  let finishing = false;
  let ready = false;
  let endSent = false;
  let finishResolver = null;
  let finishPromise = null;
  let taskId = "";
  let currentTurnText = "";
  let currentTurnStash = "";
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
    try {
      emitter.emitPartial(text);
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
  function noteResponse(client, summary) {
    if (!client) return;
    try {
      client.noteResponse(summary);
    } catch (_) {
    }
  }
  function failInvalidEvent() {
    const client = ws;
    noteResponse(client, "invalid_event");
    emitErrorOnce("Recognition failed: Invalid response from DashScope", "server_error");
    closeClient(1e3, "invalid_event");
  }
  function handleSentence(sentence) {
    const sentenceText = readDirectText(sentence.text);
    if (sentenceText.trim().length === 0) return;
    const isEnd = typeof sentence.sentence_end === "boolean" ? sentence.sentence_end : sentence.end_time !== void 0 && sentence.end_time !== null;
    if (isEnd) {
      currentTurnText = appendSentence(currentTurnText, sentenceText);
      currentTurnStash = "";
    } else {
      currentTurnStash = sentenceText;
    }
    if (terminal || canceled || finishing) return;
    const preview = (currentTurnText + currentTurnStash).trim();
    if (preview.length > 0) emitPartial(preview);
  }
  function handleOutput(output) {
    if (!isRecord(output)) return;
    const rawSentence = output.sentence;
    if (!isRecord(rawSentence)) return;
    if (rawSentence.heartbeat === true || output.heartbeat === true) return;
    handleSentence(rawSentence);
  }
  function sendFinishTask() {
    if (terminal || canceled || endSent || !ready) return;
    const client = ws;
    if (!client) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      return;
    }
    endSent = true;
    const message = {
      header: {
        action: "finish-task",
        task_id: taskId,
        streaming: "duplex"
      },
      payload: {
        input: {}
      }
    };
    try {
      client.sendText(JSON.stringify(message));
    } catch (_) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      closeClient(1e3, "finish_error");
    }
  }
  function handleTaskStarted(parsed) {
    if (ready) return;
    ready = true;
    const client = ws;
    if (!client) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      return;
    }
    try {
      client.setAudioReady(true);
    } catch (_) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      closeClient(1e3, "config_error");
      return;
    }
    const payload = isRecord(parsed.payload) ? parsed.payload : null;
    if (payload !== null && isRecord(payload.output)) handleOutput(payload.output);
    if (finishing) sendFinishTask();
  }
  function handleTaskFailed(parsed, header) {
    const code = readDirectText(header.error_code).trim() || readDirectText(parsed.code).trim();
    const message = readDirectText(header.error_message).trim() || readDirectText(parsed.message).trim();
    const parts = [code, message].filter((part) => part.length > 0);
    const detail = sanitizeSensitive(parts.length > 0 ? parts.join(": ") : "Task failed", [resolveApiKey(ctx)]);
    noteResponse(ws, "task.failed");
    emitErrorOnce(`Recognition failed: ${detail}`, "server_error");
    closeClient(1e3, "task_failed");
  }
  function handleTextMessage(raw) {
    if (terminal || canceled) return;
    let parsedValue;
    try {
      parsedValue = JSON.parse(raw);
    } catch (_) {
      failInvalidEvent();
      return;
    }
    if (!isRecord(parsedValue)) {
      failInvalidEvent();
      return;
    }
    const header = isRecord(parsedValue.header) ? parsedValue.header : null;
    if (header === null) {
      failInvalidEvent();
      return;
    }
    const event = readDirectText(header.event);
    if (event.length === 0) {
      failInvalidEvent();
      return;
    }
    const payload = isRecord(parsedValue.payload) ? parsedValue.payload : {};
    switch (event) {
      case "task-started":
        handleTaskStarted(parsedValue);
        return;
      case "result-generated": {
        if (isRecord(payload.output)) handleOutput(payload.output);
        return;
      }
      case "task-finished": {
        if (isRecord(payload.output)) handleOutput(payload.output);
        if (terminal || canceled) return;
        noteResponse(ws, "task.finished");
        emitFinalOnce(currentTurnText + currentTurnStash);
        closeClient(1e3, "task_finished");
        return;
      }
      case "task-failed":
        handleTaskFailed(parsedValue, header);
        return;
      default:
        return;
    }
  }
  function handleSocketError(message) {
    if (terminal || canceled) return;
    ws = null;
    const trimmed = message.trim();
    const detail = sanitizeSensitive(
      trimmed.length > 0 ? trimmed : "WebSocket connection failed",
      [resolveApiKey(ctx)]
    );
    emitErrorOnce(
      detail === "WebSocket connection failed" ? detail : `Recognition failed: ${detail}`,
      "WEBSOCKET_CONNECT_FAILED"
    );
  }
  function handleSocketClose(_code, reason) {
    const client = ws;
    ws = null;
    if (terminal || canceled) return;
    if (finishing) {
      noteResponse(client, "task.closed_fallback");
      emitFinalOnce(currentTurnText + currentTurnStash);
      return;
    }
    noteResponse(client, "closed_without_final");
    const trimmedReason = reason.trim();
    emitErrorOnce(
      trimmedReason.length > 0 ? `WebSocket closed before final result: ${trimmedReason}` : "WebSocket closed before final result",
      "closed_without_final"
    );
  }
  return {
    async start() {
      if (terminal || canceled) return;
      const apiKey = resolveApiKey(ctx);
      if (apiKey.length === 0) {
        emitErrorOnce("DashScope API Key not set", "MISSING_API_KEY");
        return;
      }
      if (!isRecognitionStreamingModel(model)) {
        emitErrorOnce(
          `Recognition failed: Unsupported DashScope ASR model: ${model}`,
          "UNSUPPORTED_MODEL"
        );
        return;
      }
      taskId = host.crypto.uuid();
      const wsUrl = resolveInferenceWsUrl(ctx);
      connecting = true;
      let client;
      try {
        client = await host.ws.connect({
          url: wsUrl,
          headers: {
            Authorization: `Bearer ${apiKey}`
          },
          audioTransport: { type: "raw_binary" },
          deferAudioUntilReady: true,
          logModel: model,
          onTextMessage: (text) => handleTextMessage(text),
          onClose: (code, reason) => handleSocketClose(code, reason),
          onError: (message) => handleSocketError(message)
        });
      } catch (error) {
        connecting = false;
        if (terminal || canceled) return;
        const mapped = mapStreamConnectError(error);
        emitErrorOnce(mapped.message, mapped.code);
        return;
      }
      connecting = false;
      if (terminal || canceled) {
        try {
          client.close(1e3, "canceled");
        } catch (_) {
        }
        return;
      }
      ws = client;
      const runTask = {
        header: {
          action: "run-task",
          task_id: taskId,
          streaming: "duplex"
        },
        payload: {
          model,
          task_group: "audio",
          task: "asr",
          function: "recognition",
          input: buildStreamContextInput(ctx, model),
          parameters: buildRecognitionParameters(
            model,
            languages,
            keepDialect,
            autoPolish,
            polishMode,
            smoothPrompt,
            taskId,
            getPrecompiledDashVocabularyId(ctx, model),
            buildInlineVocabulary(ctx, model)
          )
        }
      };
      try {
        client.sendText(JSON.stringify(runTask));
      } catch (_) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        closeClient(1e3, "run_task_error");
      }
    },
    finish() {
      if (terminal || canceled) return Promise.resolve();
      if (finishPromise) return finishPromise;
      finishing = true;
      finishPromise = new Promise((resolve) => {
        finishResolver = resolve;
      });
      if (ready) {
        sendFinishTask();
      } else if (!connecting && !ws) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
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
function createQwen3RealtimeStreamSession(ctx, emitter, model) {
  let ws = null;
  let connecting = false;
  let terminal = false;
  let canceled = false;
  let finishing = false;
  let ready = false;
  let endSent = false;
  let finishResolver = null;
  let finishPromise = null;
  let currentTurnText = "";
  let currentTurnStash = "";
  let completedReceived = false;
  let completedTranscript = "";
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
    try {
      emitter.emitPartial(text);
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
  function noteResponse(client, summary) {
    if (!client) return;
    try {
      client.noteResponse(summary);
    } catch (_) {
    }
  }
  function newEventId() {
    return "event_" + host.crypto.uuid().replace(/-/g, "");
  }
  function failInvalidEvent() {
    const client = ws;
    noteResponse(client, "invalid_event");
    emitErrorOnce("Recognition failed: Invalid response from DashScope", "server_error");
    closeClient(1e3, "invalid_event");
  }
  function finalizeCompleted(note) {
    if (terminal || canceled) return;
    const client = ws;
    noteResponse(client, note);
    emitFinalOnce(completedTranscript);
    closeClient(1e3, "final");
  }
  function fallbackFinal(note) {
    if (terminal || canceled) return;
    const client = ws;
    noteResponse(client, note);
    const fallback = completedReceived ? completedTranscript : currentTurnText + currentTurnStash;
    emitFinalOnce(fallback);
  }
  function sendEndMessages() {
    if (terminal || canceled || endSent || !ready) return;
    const client = ws;
    if (!client) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      return;
    }
    endSent = true;
    try {
      client.sendText(JSON.stringify({
        event_id: newEventId(),
        type: "input_audio_buffer.commit"
      }));
      client.sendText(JSON.stringify({
        event_id: newEventId(),
        type: "session.finish"
      }));
    } catch (_) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      closeClient(1e3, "finish_error");
    }
  }
  function handleSessionUpdated() {
    if (ready) return;
    ready = true;
    const client = ws;
    if (!client) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      return;
    }
    try {
      client.setAudioReady(true);
    } catch (_) {
      emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
      closeClient(1e3, "config_error");
      return;
    }
    if (finishing) sendEndMessages();
  }
  function handleTextMessage(raw) {
    if (terminal || canceled) return;
    let parsedValue;
    try {
      parsedValue = JSON.parse(raw);
    } catch (_) {
      failInvalidEvent();
      return;
    }
    if (!isRecord(parsedValue)) {
      failInvalidEvent();
      return;
    }
    const eventType = readDirectText(parsedValue.type);
    if (eventType.length === 0) return;
    switch (eventType) {
      case "session.updated":
        handleSessionUpdated();
        return;
      case "input_audio_buffer.committed":
        return;
      case "conversation.item.input_audio_transcription.text": {
        if (terminal || canceled || finishing) return;
        currentTurnText = readDirectText(parsedValue.text);
        currentTurnStash = readDirectText(parsedValue.stash);
        const preview = currentTurnText + currentTurnStash;
        if (preview.length > 0) emitPartial(preview);
        return;
      }
      case "conversation.item.input_audio_transcription.completed": {
        if (terminal || canceled) return;
        completedReceived = true;
        completedTranscript = readDirectText(parsedValue.transcript);
        currentTurnText = completedTranscript;
        currentTurnStash = "";
        noteResponse(ws, "transcription.completed");
        return;
      }
      case "conversation.item.input_audio_transcription.failed": {
        const errorValue = isRecord(parsedValue.error) ? parsedValue.error : null;
        const rawMessage = errorValue ? readDirectText(errorValue.message).trim() : "";
        const detail = sanitizeSensitive(
          rawMessage.length > 0 ? rawMessage : "Transcription failed",
          [resolveApiKey(ctx)]
        );
        if (completedReceived) {
          finalizeCompleted("transcription.completed");
          return;
        }
        noteResponse(ws, "transcription.failed");
        emitErrorOnce(`Recognition failed: ${detail}`, "server_error");
        closeClient(1e3, "transcription_failed");
        return;
      }
      case "error": {
        const errorValue = isRecord(parsedValue.error) ? parsedValue.error : null;
        const rawMessage = errorValue ? readDirectText(errorValue.message).trim() : readDirectText(parsedValue.message).trim();
        const detail = sanitizeSensitive(
          rawMessage.length > 0 ? rawMessage : "Unknown error",
          [resolveApiKey(ctx)]
        );
        if (completedReceived) {
          finalizeCompleted("transcription.completed");
          return;
        }
        noteResponse(ws, "server_error");
        emitErrorOnce(`Recognition failed: ${detail}`, "server_error");
        closeClient(1e3, "server_error");
        return;
      }
      case "session.finished": {
        const finalText = completedReceived ? completedTranscript : currentTurnText + currentTurnStash;
        const client = ws;
        noteResponse(client, "session.finished");
        emitFinalOnce(finalText);
        closeClient(1e3, "session_finished");
        return;
      }
      default:
        return;
    }
  }
  function handleSocketError(message) {
    if (terminal || canceled) return;
    ws = null;
    if (finishing) {
      fallbackFinal("session.error_fallback");
      return;
    }
    const trimmed = sanitizeSensitive(
      message.trim().length > 0 ? message.trim() : "WebSocket connection failed",
      [resolveApiKey(ctx)]
    );
    emitErrorOnce(
      trimmed === "WebSocket connection failed" ? trimmed : `Recognition failed: ${trimmed}`,
      "WEBSOCKET_CONNECT_FAILED"
    );
  }
  function handleSocketClose(_code, reason) {
    const client = ws;
    ws = null;
    if (terminal || canceled) return;
    if (finishing) {
      fallbackFinal("session.closed_fallback");
      return;
    }
    noteResponse(client, "closed_without_final");
    const trimmedReason = reason.trim();
    emitErrorOnce(
      trimmedReason.length > 0 ? `WebSocket closed before final result: ${trimmedReason}` : "WebSocket closed before final result",
      "closed_without_final"
    );
  }
  return {
    async start() {
      if (terminal || canceled) return;
      const apiKey = resolveApiKey(ctx);
      if (apiKey.length === 0) {
        emitErrorOnce("DashScope API Key not set", "MISSING_API_KEY");
        return;
      }
      if (!isQwen3RealtimeModel(model)) {
        emitErrorOnce(
          `Recognition failed: Unsupported DashScope ASR model: ${model}`,
          "UNSUPPORTED_MODEL"
        );
        return;
      }
      const wsUrl = resolveRealtimeWsUrl(ctx, model);
      connecting = true;
      let client;
      try {
        client = await host.ws.connect({
          url: wsUrl,
          headers: {
            Authorization: `Bearer ${apiKey}`
          },
          audioTransport: {
            type: "json_base64",
            templateJson: APPEND_AUDIO_TEMPLATE
          },
          deferAudioUntilReady: true,
          logModel: model,
          onTextMessage: (text) => handleTextMessage(text),
          onClose: (code, reason) => handleSocketClose(code, reason),
          onError: (message) => handleSocketError(message)
        });
      } catch (error) {
        connecting = false;
        if (terminal || canceled) return;
        const mapped = mapStreamConnectError(error);
        emitErrorOnce(mapped.message, mapped.code);
        return;
      }
      connecting = false;
      if (terminal || canceled) {
        try {
          client.close(1e3, "canceled");
        } catch (_) {
        }
        return;
      }
      ws = client;
      const update = {
        event_id: newEventId(),
        type: "session.update",
        session: buildRealtimeSessionConfig(ctx)
      };
      try {
        client.sendText(JSON.stringify(update));
      } catch (_) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        closeClient(1e3, "session_update_error");
      }
    },
    finish() {
      if (terminal || canceled) return Promise.resolve();
      if (finishPromise) return finishPromise;
      finishing = true;
      finishPromise = new Promise((resolve) => {
        finishResolver = resolve;
      });
      if (ready) {
        sendEndMessages();
      } else if (!connecting && !ws) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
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
var MODEL_OPTIONS = [
  {
    value: QWEN_AUDIO_4_STREAMING_MODEL,
    label: localized(
      "Qwen-Audio-4-ASR-Streaming",
      "Qwen-Audio-4-ASR-Streaming（流式）",
      "Qwen-Audio-4-ASR-Streaming（串流）",
      "Qwen-Audio-4-ASR-Streaming（ストリーミング）",
      "Qwen-Audio-4-ASR-Streaming (بث)"
    )
  },
  {
    value: QWEN_AUDIO_4_MODEL,
    label: localized(
      "Qwen-Audio-4-ASR (non-streaming)",
      "Qwen-Audio-4-ASR（非流式）",
      "Qwen-Audio-4-ASR（非串流）",
      "Qwen-Audio-4-ASR（非ストリーミング）",
      "Qwen-Audio-4-ASR (غير متدفق)"
    )
  },
  {
    value: QWEN_AUDIO_31_MESSAGE_MODEL,
    label: localized(
      "Qwen-Audio-3.1-ASR-Flash-Message (streaming)",
      "Qwen-Audio-3.1-ASR-Flash-Message（流式）",
      "Qwen-Audio-3.1-ASR-Flash-Message（串流）",
      "Qwen-Audio-3.1-ASR-Flash-Message（ストリーミング）",
      "Qwen-Audio-3.1-ASR-Flash-Message (بث)"
    )
  },
  {
    value: QWEN_AUDIO_31_STREAMING_MODEL,
    label: localized(
      "Qwen-Audio-3.1-ASR-Flash-Streaming",
      "Qwen-Audio-3.1-ASR-Flash-Streaming（流式）",
      "Qwen-Audio-3.1-ASR-Flash-Streaming（串流）",
      "Qwen-Audio-3.1-ASR-Flash-Streaming（ストリーミング）",
      "Qwen-Audio-3.1-ASR-Flash-Streaming (بث)"
    )
  },
  {
    value: QWEN_AUDIO_31_FLASH_MODEL,
    label: localized(
      "Qwen-Audio-3.1-ASR-Flash (non-streaming)",
      "Qwen-Audio-3.1-ASR-Flash（非流式）",
      "Qwen-Audio-3.1-ASR-Flash（非串流）",
      "Qwen-Audio-3.1-ASR-Flash（非ストリーミング）",
      "Qwen-Audio-3.1-ASR-Flash (غير متدفق)"
    )
  },
  {
    value: QWEN_AUDIO_30_STREAMING_MODEL,
    label: localized(
      "Qwen-Audio-3.0-ASR-Flash-Streaming",
      "Qwen-Audio-3.0-ASR-Flash-Streaming（流式）",
      "Qwen-Audio-3.0-ASR-Flash-Streaming（串流）",
      "Qwen-Audio-3.0-ASR-Flash-Streaming（ストリーミング）",
      "Qwen-Audio-3.0-ASR-Flash-Streaming (بث)"
    )
  },
  {
    value: QWEN_AUDIO_30_FLASH_MODEL,
    label: localized(
      "Qwen-Audio-3.0-ASR-Flash (non-streaming)",
      "Qwen-Audio-3.0-ASR-Flash（非流式）",
      "Qwen-Audio-3.0-ASR-Flash（非串流）",
      "Qwen-Audio-3.0-ASR-Flash（非ストリーミング）",
      "Qwen-Audio-3.0-ASR-Flash (غير متدفق)"
    )
  },
  {
    value: FUN_ASR_REALTIME_MODEL,
    label: localized(
      "Fun-ASR-Realtime (streaming)",
      "Fun-ASR-Realtime（流式）",
      "Fun-ASR-Realtime（串流）",
      "Fun-ASR-Realtime（ストリーミング）",
      "Fun-ASR-Realtime (بث)"
    )
  },
  {
    value: FUN_ASR_FLASH_MODEL,
    label: localized(
      "Fun-ASR-Flash (non-streaming)",
      "Fun-ASR-Flash（非流式）",
      "Fun-ASR-Flash（非串流）",
      "Fun-ASR-Flash（非ストリーミング）",
      "Fun-ASR-Flash (غير متدفق)"
    )
  },
  {
    value: QWEN3_REALTIME_MODEL,
    label: localized(
      "Qwen3-ASR-Flash-Realtime",
      "Qwen3-ASR-Flash-Realtime（流式）",
      "Qwen3-ASR-Flash-Realtime（串流）",
      "Qwen3-ASR-Flash-Realtime（ストリーミング）",
      "Qwen3-ASR-Flash-Realtime (بث)"
    )
  },
  {
    value: QWEN3_FLASH_MODEL,
    label: localized(
      "Qwen3-ASR-Flash (non-streaming)",
      "Qwen3-ASR-Flash（非流式）",
      "Qwen3-ASR-Flash（非串流）",
      "Qwen3-ASR-Flash（非ストリーミング）",
      "Qwen3-ASR-Flash (غير متدفق)"
    )
  },
  {
    value: QWEN38_OMNI_FLASH_MODEL,
    label: localized(
      "Qwen3.8-Omni-Flash (non-streaming)",
      "Qwen3.8-Omni-Flash（非流式）",
      "Qwen3.8-Omni-Flash（非串流）",
      "Qwen3.8-Omni-Flash（非ストリーミング）",
      "Qwen3.8-Omni-Flash (غير متدفق)"
    )
  },
  {
    value: QWEN35_OMNI_FLASH_MODEL,
    label: localized(
      "Qwen3.5-Omni-Flash (non-streaming)",
      "Qwen3.5-Omni-Flash（非流式）",
      "Qwen3.5-Omni-Flash（非串流）",
      "Qwen3.5-Omni-Flash（非ストリーミング）",
      "Qwen3.5-Omni-Flash (غير متدفق)"
    )
  },
  {
    value: QWEN35_OMNI_PLUS_MODEL,
    label: localized(
      "Qwen3.5-Omni-Plus (non-streaming)",
      "Qwen3.5-Omni-Plus（非流式）",
      "Qwen3.5-Omni-Plus（非串流）",
      "Qwen3.5-Omni-Plus（非ストリーミング）",
      "Qwen3.5-Omni-Plus (غير متدفق)"
    )
  }
];
function hotwordSyncError(code, message, retryable) {
  return {
    status: "not_applicable",
    vocabId: null,
    error: {
      code: code.slice(0, 64) || "SYNC_FAILED",
      message: message.slice(0, 200),
      retryable
    }
  };
}
function normalizeSyncErrorCode(value, fallback) {
  const text = readDirectText(value).trim();
  return (text.length > 0 ? text : fallback).slice(0, 64);
}
function isRetryableSyncHttpStatus(status) {
  return status === 408 || status === 429 || status >= 500;
}
function extractDashscopeErrorInfo(response, secrets) {
  const fallback = `HTTP_${response.status}`;
  const trimmed = response.text.trim();
  if (trimmed.length > 0) {
    try {
      const parsed = JSON.parse(trimmed);
      if (isRecord(parsed)) {
        if (isRecord(parsed.error)) {
          const code2 = readDirectText(parsed.error.code).trim();
          const message2 = readDirectText(parsed.error.message).trim();
          return {
            code: normalizeSyncErrorCode(code2, fallback),
            message: sanitizeSensitive(
              message2.length > 0 ? message2 : trimmed.slice(0, 200),
              secrets
            )
          };
        }
        const code = readDirectText(parsed.code).trim();
        const message = readDirectText(parsed.message).trim();
        if (code.length > 0 || message.length > 0) {
          return {
            code: normalizeSyncErrorCode(code, fallback),
            message: sanitizeSensitive(
              message.length > 0 ? message : trimmed.slice(0, 200),
              secrets
            )
          };
        }
      }
    } catch (_) {
    }
  }
  const hint = extractErrorHint(response.text, secrets);
  return {
    code: fallback,
    message: hint.length > 0 ? hint : `HTTP ${response.status}`
  };
}
function mapDashSyncHostFailure(error) {
  const code = normalizeSyncErrorCode(readHostErrorCode(error), "HOST_ERROR");
  let message = "DashScope hotword sync request failed";
  if (code === "TIMEOUT") message = "DashScope hotword sync request timed out";
  else if (code === "NETWORK_ERROR") message = "DashScope hotword sync network request failed";
  else if (code === "DOMAIN_NOT_ALLOWED") message = "Request host is not allowed by plugin manifest";
  else if (code === "INVALID_URL") message = "Invalid HTTP(S) URL";
  else if (code === "CANCELED") message = "DashScope hotword sync request canceled";
  return {
    ok: false,
    code,
    message,
    retryable: code === "TIMEOUT" || code === "NETWORK_ERROR"
  };
}
function isFatalDashSyncFailure(failure) {
  if (failure.retryable) return true;
  if (failure.httpStatus === 401 || failure.httpStatus === 403) return true;
  return /apikey|api_key|unauthor|forbidden|accessdenied|permission/i.test(failure.code);
}
function dashApiFailureResult(failure) {
  return hotwordSyncError(failure.code, failure.message, failure.retryable);
}
function normalizeDashHotwordText(raw) {
  return readDirectText(raw).replace(/[\r\n]/g, " ").trim().replace(/\s+/g, " ");
}
function isLikelyDashscopeValidHotword(text) {
  if (text.length === 0 || text.length > 120) return false;
  for (let index = 0; index < text.length; index++) {
    if (text.charCodeAt(index) > 127) return text.length <= 15;
  }
  const wordCount = text.split(/\s+/).filter((part) => part.length > 0).length;
  return wordCount <= 7;
}
function normalizeDashHotwords(items) {
  if (!Array.isArray(items) || items.length === 0) return [];
  const seen = /* @__PURE__ */ new Set();
  const result = [];
  for (const item of items) {
    if (!isRecord(item)) continue;
    const text = normalizeDashHotwordText(item.word);
    if (!isLikelyDashscopeValidHotword(text)) continue;
    const key = text.toLowerCase();
    if (seen.has(key)) continue;
    let weight = DEFAULT_DASH_HOTWORD_WEIGHT;
    const rawWeight = item.weight;
    if (typeof rawWeight === "number" && Number.isFinite(rawWeight)) {
      weight = Math.trunc(rawWeight);
    }
    weight = Math.min(
      MAX_DASH_HOTWORD_WEIGHT,
      Math.max(MIN_DASH_HOTWORD_WEIGHT, weight)
    );
    seen.add(key);
    result.push({ text, weight });
  }
  result.sort((left, right) => {
    const a = left.text.toLowerCase();
    const b = right.text.toLowerCase();
    return a < b ? -1 : a > b ? 1 : 0;
  });
  return result.slice(0, MAX_DASH_HOTWORDS);
}
function resolveDashVocabPrefix(raw) {
  const trimmed = readDirectText(raw).trim();
  return trimmed.length > 0 ? trimmed : DEFAULT_VOCAB_PREFIX;
}
async function callDashVocabularyAction(ctx, bridge, apiKey, input) {
  const origin = resolveHttpOriginFromConfig(ctx.config).trim().replace(/\/+$/, "");
  if (!/^https?:\/\//i.test(origin)) {
    return {
      ok: false,
      code: "INVALID_URL",
      message: "Invalid DashScope endpoint",
      retryable: false
    };
  }
  const action = readDirectText(input.action).trim();
  let response;
  try {
    response = await bridge.http.request({
      url: origin + CUSTOMIZATION_PATH,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json; charset=utf-8"
      },
      jsonBody: {
        model: SPEECH_BIASING_MODEL,
        input
      },
      timeoutMs: HOTWORD_SYNC_REQUEST_TIMEOUT_MS,
      logModel: SPEECH_BIASING_MODEL,
      logRequestStructure: `json model=speech-biasing; input.action=${action}; vocabulary omitted`
    });
  } catch (error) {
    return mapDashSyncHostFailure(error);
  }
  const secrets = [apiKey];
  if (!response.ok) {
    const info = extractDashscopeErrorInfo(response, secrets);
    return {
      ok: false,
      code: info.code,
      message: `DashScope hotword sync failed: ${info.message}`,
      retryable: isRetryableSyncHttpStatus(response.status),
      httpStatus: response.status
    };
  }
  let parsed;
  try {
    parsed = JSON.parse(response.text);
  } catch (_) {
    return {
      ok: false,
      code: "INVALID_RESPONSE",
      message: "DashScope returned invalid JSON",
      retryable: true,
      httpStatus: response.status
    };
  }
  if (!isRecord(parsed)) {
    return {
      ok: false,
      code: "INVALID_RESPONSE",
      message: "DashScope returned an invalid response",
      retryable: true,
      httpStatus: response.status
    };
  }
  const businessError = detectBusinessError(parsed, secrets);
  if (businessError !== null) {
    try {
      bridge.http.markBusinessError(
        response.requestId,
        businessError.code,
        businessError.message
      );
    } catch (_) {
    }
    return {
      ok: false,
      code: normalizeSyncErrorCode(businessError.code, "API_ERROR"),
      message: `DashScope hotword sync failed: ${businessError.message}`,
      retryable: false,
      httpStatus: response.status
    };
  }
  const output = isRecord(parsed.output) ? parsed.output : {};
  return { ok: true, response, data: parsed, output };
}
function readDashOutputText(output, key) {
  return readDirectText(output[key]).trim();
}
function isUndeployedDashStatus(status) {
  return status.toUpperCase() === "UNDEPLOYED";
}
function isReadyDashStatus(status) {
  return status.toUpperCase() === "OK";
}
async function queryDashVocabulary(ctx, bridge, apiKey, vocabularyId) {
  return callDashVocabularyAction(ctx, bridge, apiKey, {
    action: "query_vocabulary",
    vocabulary_id: vocabularyId
  });
}
async function findExistingDashVocabularyId(ctx, bridge, apiKey, prefix, targetModel) {
  const listed = await callDashVocabularyAction(ctx, bridge, apiKey, {
    action: "list_vocabulary",
    prefix,
    page_index: 0,
    page_size: VOCAB_LIST_PAGE_SIZE
  });
  if (!listed.ok) return listed;
  const rawList = listed.output.vocabulary_list;
  if (!Array.isArray(rawList)) return { ok: true, id: null };
  let readyId = null;
  let fallbackId = null;
  for (const item of rawList) {
    if (!isRecord(item)) continue;
    const vocabularyId = readDirectText(item.vocabulary_id).trim();
    if (vocabularyId.length === 0) continue;
    let status = readDirectText(item.status).trim();
    if (isUndeployedDashStatus(status)) continue;
    let itemTarget = readDirectText(item.target_model).trim();
    if (itemTarget.length === 0) {
      const detail = await queryDashVocabulary(ctx, bridge, apiKey, vocabularyId);
      if (!detail.ok) {
        if (isFatalDashSyncFailure(detail)) return detail;
        continue;
      }
      itemTarget = readDashOutputText(detail.output, "target_model");
      const detailStatus = readDashOutputText(detail.output, "status");
      if (detailStatus.length > 0) status = detailStatus;
      if (isUndeployedDashStatus(status)) continue;
    }
    if (itemTarget.length > 0 && itemTarget.toLowerCase() !== targetModel.toLowerCase()) {
      continue;
    }
    if (isReadyDashStatus(status)) {
      if (readyId === null) readyId = vocabularyId;
    } else if (fallbackId === null) {
      fallbackId = vocabularyId;
    }
  }
  return { ok: true, id: readyId ?? fallbackId };
}
async function waitUntilDashVocabularyReady(ctx, bridge, apiKey, vocabularyId, targetModel) {
  for (let attempt = 0; attempt < VOCAB_STATUS_POLL_ATTEMPTS; attempt++) {
    const queried = await queryDashVocabulary(ctx, bridge, apiKey, vocabularyId);
    if (!queried.ok) return dashApiFailureResult(queried);
    const status = readDashOutputText(queried.output, "status");
    const returnedTarget = readDashOutputText(queried.output, "target_model");
    if (returnedTarget.length > 0 && returnedTarget.toLowerCase() !== targetModel.toLowerCase()) {
      return hotwordSyncError(
        "INVALID_RESPONSE",
        "DashScope vocabulary target model mismatch",
        false
      );
    }
    if (isReadyDashStatus(status)) {
      return { status: "synced", vocabId: vocabularyId };
    }
    if (isUndeployedDashStatus(status)) {
      return hotwordSyncError(
        "VOCABULARY_UNDEPLOYED",
        "DashScope vocabulary is undeployed",
        true
      );
    }
    if (attempt < VOCAB_STATUS_POLL_ATTEMPTS - 1) {
      await bridge.sleep(VOCAB_STATUS_POLL_INTERVAL_MS);
    }
  }
  return hotwordSyncError(
    "VOCABULARY_NOT_READY",
    "DashScope vocabulary did not become ready in time",
    true
  );
}
async function syncDashscopeHotwords(ctx, bridge) {
  const apiKey = readDirectText(ctx.config.apiKey).trim();
  const model = resolveModelFromConfig(ctx.config);
  if (apiKey.length === 0 || !supportsPrecompiledHotwords(model)) {
    return { status: "not_applicable", vocabId: null };
  }
  try {
    const hotwords = normalizeDashHotwords(ctx.hotwords);
    const previousVocabId = readDirectText(ctx.previousVocabId).trim();
    if (hotwords.length === 0) {
      if (previousVocabId.length === 0) {
        return { status: "deleted", vocabId: null };
      }
      const deleted = await callDashVocabularyAction(ctx, bridge, apiKey, {
        action: "delete_vocabulary",
        vocabulary_id: previousVocabId
      });
      if (!deleted.ok) {
        if (deleted.httpStatus === 404) return { status: "deleted", vocabId: null };
        return dashApiFailureResult(deleted);
      }
      return { status: "deleted", vocabId: null };
    }
    const vocabulary = hotwords.map((item) => ({
      text: item.text,
      weight: item.weight
    }));
    const prefix = resolveDashVocabPrefix(ctx.vocabNamePrefix);
    if (previousVocabId.length > 0) {
      const current = await queryDashVocabulary(ctx, bridge, apiKey, previousVocabId);
      if (!current.ok) {
        if (isFatalDashSyncFailure(current)) return dashApiFailureResult(current);
      } else {
        const currentTarget = readDashOutputText(current.output, "target_model");
        const currentStatus = readDashOutputText(current.output, "status");
        const targetMatches = currentTarget.length === 0 || currentTarget.toLowerCase() === model.toLowerCase();
        if (targetMatches && !isUndeployedDashStatus(currentStatus)) {
          const updated = await callDashVocabularyAction(ctx, bridge, apiKey, {
            action: "update_vocabulary",
            vocabulary_id: previousVocabId,
            vocabulary
          });
          if (!updated.ok) return dashApiFailureResult(updated);
          return waitUntilDashVocabularyReady(
            ctx,
            bridge,
            apiKey,
            previousVocabId,
            model
          );
        }
      }
    }
    const existing = await findExistingDashVocabularyId(
      ctx,
      bridge,
      apiKey,
      prefix,
      model
    );
    if (!existing.ok) return dashApiFailureResult(existing);
    let vocabularyId = existing.id;
    if (vocabularyId !== null) {
      const updated = await callDashVocabularyAction(ctx, bridge, apiKey, {
        action: "update_vocabulary",
        vocabulary_id: vocabularyId,
        vocabulary
      });
      if (!updated.ok) return dashApiFailureResult(updated);
    } else {
      const created = await callDashVocabularyAction(ctx, bridge, apiKey, {
        action: "create_vocabulary",
        target_model: model,
        prefix,
        vocabulary
      });
      if (!created.ok) return dashApiFailureResult(created);
      vocabularyId = readDashOutputText(created.output, "vocabulary_id");
      if (vocabularyId.length === 0) {
        return hotwordSyncError(
          "INVALID_RESPONSE",
          "DashScope did not return a vocabulary_id",
          true
        );
      }
    }
    return waitUntilDashVocabularyReady(ctx, bridge, apiKey, vocabularyId, model);
  } catch (error) {
    return dashApiFailureResult(mapDashSyncHostFailure(error));
  }
}
var POLISH_MODE_OPTIONS = [
  {
    value: "level_1",
    label: localized("Light", "轻度", "輕度", "軽度", "خفيف")
  },
  {
    value: "level_2",
    label: localized("Basic", "基础", "基礎", "標準", "أساسي")
  },
  {
    value: "level_3",
    label: localized("Smart", "智能", "智慧", "スマート", "ذكي")
  },
  {
    value: "level_4",
    label: localized("Deep", "深度", "深度", "ディープ", "عميق")
  },
  {
    value: "custom",
    label: localized("Custom Prompt", "自定义 Prompt", "自訂 Prompt", "カスタムプロンプト", "موجّه مخصص")
  }
];
var LANGUAGE_OPTIONS = [
  {
    value: "zh",
    label: localized("Chinese (zh)", "中文 (zh)", "中文 (zh)", "中国語（zh）", "الصينية (zh)")
  },
  {
    value: "yue",
    label: localized("Cantonese (yue)", "粤语 (yue)", "粵語 (yue)", "広東語 (yue)", "الكانتونية (yue)")
  },
  {
    value: "en",
    label: localized("English (en)", "英语 (en)", "英語 (en)", "英語（en）", "الإنجليزية (en)")
  },
  {
    value: "ja",
    label: localized("Japanese (ja)", "日语 (ja)", "日語 (ja)", "日本語（ja）", "اليابانية (ja)")
  },
  {
    value: "de",
    label: localized("German (de)", "德语 (de)", "德語 (de)", "ドイツ語（de）", "الألمانية (de)")
  },
  {
    value: "ko",
    label: localized("Korean (ko)", "韩语 (ko)", "韓語 (ko)", "韓国語（ko）", "الكورية (ko)")
  },
  {
    value: "ru",
    label: localized("Russian (ru)", "俄语 (ru)", "俄語 (ru)", "ロシア語（ru）", "الروسية (ru)")
  },
  {
    value: "fr",
    label: localized("French (fr)", "法语 (fr)", "法語 (fr)", "フランス語（fr）", "الفرنسية (fr)")
  },
  {
    value: "pt",
    label: localized("Portuguese (pt)", "葡萄牙语 (pt)", "葡萄牙語 (pt)", "ポルトガル語（pt）", "البرتغالية (pt)")
  },
  {
    value: "ar",
    label: localized("Arabic (ar)", "阿拉伯语 (ar)", "阿拉伯語 (ar)", "アラビア語（ar）", "العربية (ar)")
  },
  {
    value: "it",
    label: localized("Italian (it)", "意大利语 (it)", "義大利語 (it)", "イタリア語（it）", "الإيطالية (it)")
  },
  {
    value: "es",
    label: localized("Spanish (es)", "西班牙语 (es)", "西班牙語 (es)", "スペイン語（es）", "الإسبانية (es)")
  }
];
var plugin = {
  manifest: {
    id: "dashscope",
    name: localized(
      "Alibaba Qianwen",
      "阿里千问",
      "阿里千問",
      "Alibaba Qianwen",
      "Alibaba Qianwen"
    ),
    description: localized(
      "Alibaba Qianwen (DashScope) speech recognition (Fun-ASR / Qwen-Audio file recognition and realtime WebSocket streaming).",
      "阿里千问（DashScope）语音识别（Fun-ASR / Qwen-Audio 文件识别与实时 WebSocket 流式）。",
      "阿里千問（DashScope）語音辨識（Fun-ASR / Qwen-Audio 檔案辨識與即時 WebSocket 串流）。",
      "Alibaba Qianwen（DashScope）音声認識（Fun-ASR / Qwen-Audio ファイル認識とリアルタイム WebSocket ストリーミング）。",
      "التعرّف على الكلام عبر Alibaba Qianwen (DashScope) (التعرّف على الملفات وبث WebSocket الفوري لنماذج Fun-ASR / Qwen-Audio)."
    ),
    version: "1.4.2",
    releaseNotes: localized(
      "Added structured recognition context segments and conditional hotword/context declarations for better input-field context awareness.",
      "支持结构化识别上下文分段（光标前后/选中/全局场景）及按模型条件声明热词与上下文能力。",
      "支援結構化辨識上下文分段（游標前後/選取/全域場景）及按模型條件宣告熱詞與上下文能力。",
      "構造化された認識コンテキストセグメント（カーソル前後／選択テキスト／全体プロンプト）およびモデル別のホットワード・文脈宣言に対応しました。",
      "تم دعم مقاطع سياق التعرّف المهيكلة وإعلانات الكلمات الساخنة والسياق الشرطية حسب النموذج."
    ),
    minApiVersion: 1,
    tags: ["online", "recommended", "streaming", "non_streaming", "chinese_dialect", "accurate"],
    capabilities: [
      "batch",
      "streaming",
      "backup_candidate",
      "hotwords",
      "precompiled_hotwords",
      "context_prompt"
    ],
    allowedDomains: ["maas.qianwenaiapi.com", "maas.qwencloudapi.com"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: 16e3,
    streamFrameMs: 100,
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "model", equals: "qwen-audio-4-asr-streaming" },
          mode: "mapped_fallback",
          fallbackModel: "qwen-audio-4-asr",
          fallbackModelLabel: localized(
            "Qwen-Audio-4-ASR (non-streaming)",
            "Qwen-Audio-4-ASR（非流式）",
            "Qwen-Audio-4-ASR（非串流）",
            "Qwen-Audio-4-ASR（非ストリーミング）",
            "Qwen-Audio-4-ASR (غير متدفق)"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Qwen-Audio-4-ASR (non-streaming)”",
            "录音重识别回退：支持，将使用“Qwen-Audio-4-ASR（非流式）”",
            "錄音重新辨識回退：支援，將使用「Qwen-Audio-4-ASR（非串流）」",
            "録音の再認識フォールバック：対応済み。「Qwen-Audio-4-ASR（非ストリーミング）」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “Qwen-Audio-4-ASR (غير متدفق)”"
          )
        },
        {
          when: { field: "model", equals: "fun-asr-realtime" },
          mode: "mapped_fallback",
          fallbackModel: "fun-asr-flash-2026-06-15",
          fallbackModelLabel: localized(
            "Fun-ASR-Flash (non-streaming)",
            "Fun-ASR-Flash（非流式）",
            "Fun-ASR-Flash（非串流）",
            "Fun-ASR-Flash（非ストリーミング）",
            "Fun-ASR-Flash (غير متدفق)"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Fun-ASR-Flash (non-streaming)”",
            "录音重识别回退：支持，将使用“Fun-ASR-Flash（非流式）”",
            "錄音重新辨識回退：支援，將使用「Fun-ASR-Flash（非串流）」",
            "録音の再認識フォールバック：対応済み。「Fun-ASR-Flash（非ストリーミング）」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “Fun-ASR-Flash (غير متدفق)”"
          )
        },
        {
          when: {
            field: "model",
            in: ["qwen-audio-3.1-asr-flash-message", "qwen-audio-3.1-asr-flash-streaming"]
          },
          mode: "mapped_fallback",
          fallbackModel: "qwen-audio-3.1-asr-flash",
          fallbackModelLabel: localized(
            "Qwen-Audio-3.1-ASR-Flash (non-streaming)",
            "Qwen-Audio-3.1-ASR-Flash（非流式）",
            "Qwen-Audio-3.1-ASR-Flash（非串流）",
            "Qwen-Audio-3.1-ASR-Flash（非ストリーミング）",
            "Qwen-Audio-3.1-ASR-Flash (غير متدفق)"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Qwen-Audio-3.1-ASR-Flash (non-streaming)”",
            "录音重识别回退：支持，将使用“Qwen-Audio-3.1-ASR-Flash（非流式）”",
            "錄音重新辨識回退：支援，將使用「Qwen-Audio-3.1-ASR-Flash（非串流）」",
            "録音の再認識フォールバック：対応済み。「Qwen-Audio-3.1-ASR-Flash（非ストリーミング）」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “Qwen-Audio-3.1-ASR-Flash (غير متدفق)”"
          )
        },
        {
          when: { field: "model", equals: "qwen-audio-3.0-asr-flash-streaming" },
          mode: "mapped_fallback",
          fallbackModel: "qwen-audio-3.0-asr-flash",
          fallbackModelLabel: localized(
            "Qwen-Audio-3.0-ASR-Flash (non-streaming)",
            "Qwen-Audio-3.0-ASR-Flash（非流式）",
            "Qwen-Audio-3.0-ASR-Flash（非串流）",
            "Qwen-Audio-3.0-ASR-Flash（非ストリーミング）",
            "Qwen-Audio-3.0-ASR-Flash (غير متدفق)"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Qwen-Audio-3.0-ASR-Flash (non-streaming)”",
            "录音重识别回退：支持，将使用“Qwen-Audio-3.0-ASR-Flash（非流式）”",
            "錄音重新辨識回退：支援，將使用「Qwen-Audio-3.0-ASR-Flash（非串流）」",
            "録音の再認識フォールバック：対応済み。「Qwen-Audio-3.0-ASR-Flash（非ストリーミング）」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “Qwen-Audio-3.0-ASR-Flash (غير متدفق)”"
          )
        },
        {
          when: {
            field: "model",
            in: ["qwen3-asr-flash-realtime", "qwen3-asr-flash-realtime-2026-02-10"]
          },
          mode: "mapped_fallback",
          fallbackModel: "qwen3-asr-flash",
          fallbackModelLabel: localized(
            "Qwen3-ASR-Flash (non-streaming)",
            "Qwen3-ASR-Flash（非流式）",
            "Qwen3-ASR-Flash（非串流）",
            "Qwen3-ASR-Flash（非ストリーミング）",
            "Qwen3-ASR-Flash (غير متدفق)"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Qwen3-ASR-Flash (non-streaming)”",
            "录音重识别回退：支持，将使用“Qwen3-ASR-Flash（非流式）”",
            "錄音重新辨識回退：支援，將使用「Qwen3-ASR-Flash（非串流）」",
            "録音の再認識フォールバック：対応済み。「Qwen3-ASR-Flash（非ストリーミング）」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “Qwen3-ASR-Flash (غير متدفق)”"
          )
        },
        {
          when: {
            field: "model",
            in: [
              "",
              "qwen-audio-4-asr",
              "qwen-audio-3.0-asr-flash",
              "fun-asr-flash-2026-06-15",
              "qwen-audio-3.1-asr-flash",
              "qwen3-asr-flash",
              "qwen3.5-omni-flash",
              "qwen3.8-omni-flash",
              "qwen3.5-omni-plus"
            ]
          },
          mode: "direct_file"
        }
      ],
      defaultMode: "unsupported"
    },
    hotwordSync: {
      when: { field: "model", in: Array.from(PRECOMPILED_HOTWORD_MODELS) },
      scopeConfigKeys: ["apiKey", "region", "customEndpoint", "model"],
      maxWords: 2e3
    },
    hotwords: {
      when: { field: "model", in: Array.from(INLINE_HOTWORD_MODELS) },
      maxWords: 2e3
    },
    contextInput: {
      maxChars: MAX_CONTEXT_TURN_CHARS
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        defaultValue: "",
        label: localized(
          "DashScope API Key (Bearer)",
          "DashScope API Key（Bearer）",
          "DashScope API Key（Bearer）",
          "DashScope APIキー（Bearer）",
          "مفتاح DashScope API (Bearer)"
        )
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_MODEL,
        options: MODEL_OPTIONS,
        label: localized(
          "Recognition model",
          "识别模型",
          "辨識模型",
          "認識モデル",
          "نموذج التعرّف"
        )
      },
      {
        key: "language",
        type: "multi_select",
        role: "language",
        defaultValue: [],
        maxSelection: 1,
        maxSelectionWhen: { when: { field: "model", in: [...QWEN_AUDIO_MODELS] }, count: MAX_LANGUAGE_HINTS },
        placeholder: localized("Auto detect", "自动识别", "自動辨識", "自動検出", "الاكتشاف التلقائي"),
        options: LANGUAGE_OPTIONS,
        visibleWhen: { field: "model", in: LANGUAGE_MODELS },
        label: localized(
          "Recognition language",
          "识别语言",
          "辨識語言",
          "認識言語",
          "لغة التعرّف"
        )
      },
      {
        key: "keepDialect",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: { field: "model", in: KEEP_DIALECT_MODELS },
        label: localized(
          "Keep dialect expressions",
          "保留方言表达",
          "保留方言表達",
          "方言表現を残す",
          "الإبقاء على تعبيرات اللهجة"
        ),
        explainer: {
          offDesc: localized(
            "Transcribes dialect speech as standard Mandarin.",
            "将方言转写为普通话。",
            "將方言轉寫為普通話。",
            "方言を標準中国語に書き起こします。",
            "يحوّل الكلام باللهجة إلى الصينية المعيارية."
          ),
          onDesc: localized(
            "Preserves dialect expressions in the transcript.",
            "在转写结果中保留方言表达。",
            "在轉寫結果中保留方言表達。",
            "書き起こし結果に方言表現を残します。",
            "يبقي تعبيرات اللهجة في نص التعرّف."
          )
        }
      },
      {
        key: "autoPolish",
        type: "switch",
        role: "runtime_option",
        defaultValue: true,
        visibleWhen: { field: "model", in: AUTO_POLISH_MODELS },
        label: localized(
          "Auto polish",
          "自动润色",
          "自動潤色",
          "自動整形",
          "تنميق تلقائي"
        ),
        explainer: {
          offDesc: localized(
            "Keeps the raw spoken transcript, including filler words and disfluencies.",
            "保留原始口语转写，包括语气词与口吃重复。",
            "保留原始口語轉寫，包括語氣詞與口吃重複。",
            "フィラーや言い淀みを含む、そのままの口語書き起こしを残します。",
            "يبقي النص المنطوق كما هو، بما في ذلك كلمات الحشو والتلعثم."
          ),
          onDesc: localized(
            "Filters filler words and stuttered repetitions, and polishes colloquial speech.",
            "过滤语气词、口吃重复，并润色口语表达。",
            "過濾語氣詞、口吃重複，並潤色口語表達。",
            "フィラーや言い淀みの繰り返しを除き、口語表現を整えます。",
            "يزيل كلمات الحشو وتكرار التلعثم وينمّق التعبير الشفهي."
          )
        }
      },
      {
        key: "polishMode",
        type: "select",
        role: "runtime_option",
        defaultValue: DEFAULT_POLISH_MODE,
        options: POLISH_MODE_OPTIONS,
        visibleWhen: [
          { field: "model", in: DETAILED_POLISH_MODELS },
          { field: "autoPolish", equals: true }
        ],
        label: localized(
          "Polish level",
          "润色强度",
          "潤色強度",
          "整形レベル",
          "مستوى التنميق"
        )
      },
      {
        key: "smoothPrompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        visibleWhen: [
          { field: "model", in: DETAILED_POLISH_MODELS },
          { field: "autoPolish", equals: true },
          { field: "polishMode", equals: "custom" }
        ],
        label: localized(
          "Polish Prompt",
          "润色 Prompt",
          "潤色 Prompt",
          "整形プロンプト",
          "موجّه التنميق"
        ),
        placeholder: localized(
          "Describe the desired rewrite in one sentence, e.g. remove repetitions and keep times and numbers.",
          "用一句话描述改写要求，例如：去除重复表达，保留原话中的时间和数字",
          "用一句話描述改寫要求，例如：去除重複表達，保留原話中的時間和數字",
          "希望する整形方針を一文で入力してください（例：重複を除き、時間や数字はそのまま残す）",
          "صف التعديل المطلوب في جملة واحدة، مثل: إزالة التكرار والإبقاء على الأوقات والأرقام."
        )
      },
      {
        key: "region",
        type: "select",
        role: "runtime_option",
        defaultValue: "cn",
        options: [
          {
            value: "cn",
            label: localized(
              "Mainland China (maas.qianwenaiapi.com)",
              "中国大陆（maas.qianwenaiapi.com）",
              "中國大陸（maas.qianwenaiapi.com）",
              "中国本土（maas.qianwenaiapi.com）",
              "الصين القارية (maas.qianwenaiapi.com)"
            )
          },
          {
            value: "intl",
            label: localized(
              "International (maas.qwencloudapi.com)",
              "国际（maas.qwencloudapi.com）",
              "國際（maas.qwencloudapi.com）",
              "国際（maas.qwencloudapi.com）",
              "دولي (maas.qwencloudapi.com)"
            )
          },
          {
            value: "custom",
            label: localized("Custom", "自定义", "自訂", "カスタム", "مخصص")
          }
        ],
        label: localized(
          "Request endpoint",
          "请求端点",
          "請求端點",
          "エンドポイント",
          "نقطة النهاية"
        )
      },
      {
        key: "customEndpoint",
        type: "text",
        role: "endpoint",
        defaultValue: "",
        visibleWhen: { field: "region", equals: "custom" },
        label: localized(
          "Custom endpoint",
          "自定义端点",
          "自訂端點",
          "カスタムエンドポイント",
          "نقطة نهاية مخصصة"
        ),
        description: localized(
          "Origin only; path, query and fragment are ignored.",
          "仅填写协议与主机；路径、查询参数与片段会被忽略。",
          "僅填寫協定與主機；路徑、查詢參數與片段會被忽略。",
          "プロトコルとホストのみを入力してください。パス・クエリ・フラグメントは無視されます。",
          "المضيف والبروتوكول فقط؛ يتم تجاهل المسار والاستعلام والجزء."
        )
      },
      {
        key: "prompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        visibleWhen: { field: "model", in: PROMPT_MODELS },
        label: localized(
          "Custom prompt / context (optional)",
          "自定义提示词/识别上下文（可选）",
          "自定義提示詞/識別上下文（可選）",
          "カスタムプロンプト/コンテキスト（オプション）",
          "موجّه / سياق مخصص (اختياري)"
        )
      },
      {
        key: "dash_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#alibaba-qwen",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#alibaba-qwen",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#alibaba-qwen",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#alibaba-qwen"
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
    return isStreamingModel(resolveModel(ctx)) ? "streaming" : "batch";
  },
  resolveAudioSpec(ctx) {
    const model = resolveModel(ctx);
    return {
      batchFormat: "wav_16k_mono",
      compressedBatchFormat: isOmniModel(model) ? "aac_adts_16k" : "m4a_aac_16k",
      streamSampleRate: SAMPLE_RATE
    };
  },
  async recognize(audio, ctx) {
    const apiKey = resolveApiKey(ctx);
    if (apiKey.length === 0) return missingKeyResult();
    const model = resolveModel(ctx);
    if (!isBatchModel(model)) return unsupportedBatchModelResult(model);
    const upload = resolveUploadFormat(audio);
    let base64Audio;
    try {
      base64Audio = host.crypto.base64Encode(audio);
    } catch (error) {
      return mapBatchHostError(error);
    }
    const isOmni = isOmniModel(model);
    const prompt = readRawString(configOf(ctx).prompt);
    const languages = resolveLanguages(ctx);
    const headers = {
      Authorization: `Bearer ${apiKey}`,
      "Content-Type": "application/json; charset=utf-8"
    };
    let url;
    let body;
    let requestStructure;
    if (isOmni) {
      url = resolveChatCompletionsEndpoint(ctx);
      body = buildOmniRequestBody(
        model,
        base64Audio,
        upload,
        appendContextPrompt(resolveOmniPrompt(ctx), ctx)
      );
      requestStructure = "json object keys=model,stream,modalities,messages; messages=system,user(input_audio)";
    } else if (isQwen3FlashModel(model)) {
      url = resolveGenerationEndpoint(ctx);
      headers["X-DashScope-SSE"] = "disable";
      body = buildQwen3FlashRequestBody(model, base64Audio, upload, prompt, languages, ctx);
      requestStructure = "json object keys=model,input,parameters; messages=system?,user(audio); parameters=asr_options";
    } else {
      const config = configOf(ctx);
      url = resolveGenerationEndpoint(ctx);
      headers["X-DashScope-SSE"] = "disable";
      body = buildGenerationRequestBody(
        ctx,
        model,
        base64Audio,
        upload,
        languages,
        readBool(config.keepDialect, false),
        readBool(config.autoPolish, true),
        resolvePolishMode(config),
        readRawString(config.smoothPrompt),
        getPrecompiledDashVocabularyId(ctx, model),
        buildInlineVocabulary(ctx, model)
      );
      requestStructure = "json object keys=model,input,parameters; messages=input_text?,input_audio; parameters=format,sample_rate,acoustic_scene?,language_hints?,vocabulary_id?,vocabulary?,keep_dialect?,disfluency_removal_enabled?";
    }
    let response;
    try {
      response = await host.http.request({
        url,
        method: "POST",
        headers,
        jsonBody: body,
        logModel: model,
        logRequestStructure: requestStructure
      });
    } catch (error) {
      return mapBatchHostError(error);
    }
    const secrets = [apiKey];
    if (!response.ok) return httpFailure(response, secrets);
    if (isOmni) {
      if (!looksLikeSse(response)) {
        try {
          const parsed = JSON.parse(response.text);
          const businessError = detectBusinessError(parsed, secrets);
          if (businessError !== null) {
            markBusinessError(response, businessError);
            return {
              error: {
                code: businessError.code,
                message: businessError.message,
                retryable: false
              }
            };
          }
        } catch (_) {
        }
        return { text: parseOmniChatText(response.text) };
      }
      const sse = parseOmniSseText(response.text, secrets);
      if (sse.businessError !== null) {
        markBusinessError(response, sse.businessError);
        return {
          error: {
            code: sse.businessError.code,
            message: sse.businessError.message,
            retryable: false
          }
        };
      }
      return { text: sse.text };
    }
    try {
      const parsed = JSON.parse(response.text);
      const businessError = detectBusinessError(parsed, secrets);
      if (businessError !== null) {
        markBusinessError(response, businessError);
        return {
          error: {
            code: businessError.code,
            message: businessError.message,
            retryable: false
          }
        };
      }
    } catch (_) {
    }
    return { text: parseGenerationText(response.text) };
  },
  createStreamSession(ctx, emitter) {
    const model = resolveModel(ctx);
    if (isRecognitionStreamingModel(model)) {
      return createRecognitionStreamSession(ctx, emitter, model);
    }
    if (isQwen3RealtimeModel(model)) {
      return createQwen3RealtimeStreamSession(ctx, emitter, model);
    }
    return createUnsupportedStreamSession(ctx, emitter, model);
  },
  syncHotwords(ctx, bridge) {
    return syncDashscopeHotwords(ctx, bridge);
  }
};
var index_default = plugin;
export {
  index_default as default
};
