// plugins/openai/index.ts
var DEFAULT_ENDPOINT = "https://api.openai.com/v1/audio/transcriptions";
var DEFAULT_MODEL = "gpt-4o-mini-transcribe";
var OFFICIAL_HOST = "api.openai.com";
var SAMPLE_RATE_OFFICIAL = 24e3;
var SAMPLE_RATE_NON_OFFICIAL = 16e3;
var BASE64_PLACEHOLDER = "{{base64}}";
var APPEND_AUDIO_TEMPLATE = JSON.stringify({
  type: "input_audio_buffer.append",
  audio: BASE64_PLACEHOLDER
});
var COMMIT_MESSAGE = JSON.stringify({ type: "input_audio_buffer.commit" });
var DEFAULT_OMNI_PROMPTS = {
  en: "Please transcribe the following audio verbatim into text. Do not output explanations, prefixes, or suffixes. The input language may be Chinese, English, or other languages.",
  zhCN: "请将以下音频逐字转写为文本，不要输出解释或前后缀。输入语言可能是中文、英文或其他语言。",
  zhTW: "請將以下音訊逐字轉寫為文字，不要輸出解釋或前後綴。輸入語言可能是中文、英文或其他語言。",
  ja: "以下の音声を文字起こししてください。説明や前後の文言は出力しないでください。入力言語は中国語・英語・その他の言語の可能性があります。",
  ar: "يرجى نسخ الصوت التالي حرفياً إلى نص. لا تُخرج شروحات أو بادئات أو لاحقات. قد تكون لغة الإدخال صينية أو إنجليزية أو غيرها."
};
var LANGUAGE_OPTIONS = [
  {
    value: "auto",
    label: localized("Auto detect", "自动识别", "自動辨識", "自動検出", "اكتشاف تلقائي")
  },
  {
    value: "zh",
    label: localized("Chinese (zh)", "中文 (zh)", "中文 (zh)", "中国語（zh）", "الصينية (zh)")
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
function localized(en, zhCN, zhTW, ja, ar) {
  return {
    default: en,
    "zh-CN": zhCN,
    "zh-TW": zhTW,
    ja,
    ar
  };
}
function defaultOmniPrompt(appLocale) {
  const locale = appLocale.trim().toLowerCase();
  if (locale.startsWith("zh")) {
    return locale.includes("tw") || locale.includes("hk") || locale.includes("mo") || locale.includes("hant") ? DEFAULT_OMNI_PROMPTS.zhTW : DEFAULT_OMNI_PROMPTS.zhCN;
  }
  if (locale.startsWith("ja")) return DEFAULT_OMNI_PROMPTS.ja;
  if (locale.startsWith("ar")) return DEFAULT_OMNI_PROMPTS.ar;
  return DEFAULT_OMNI_PROMPTS.en;
}
function isRecord(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
function readDirectText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
function readTrimmedField(record, key) {
  return readDirectText(record[key]).trim();
}
function parseEndpointUrl(raw) {
  if (raw.length === 0 || /\s/.test(raw)) return null;
  const match = /^([A-Za-z][A-Za-z0-9+.-]*):\/\/([^/?#]*)([^?#]*)(?:\?[^#]*)?(?:#.*)?$/.exec(raw);
  if (!match) return null;
  const scheme = match[1].toLowerCase();
  if (scheme !== "http" && scheme !== "https") return null;
  let authority = match[2];
  const at = authority.lastIndexOf("@");
  if (at >= 0) authority = authority.slice(at + 1);
  if (authority.length === 0) return null;
  let rawHost = "";
  let urlHost = "";
  let port = "";
  let hasPort = false;
  if (authority.startsWith("[")) {
    const close = authority.indexOf("]");
    if (close <= 1) return null;
    const inner = authority.slice(1, close);
    if (!/^[0-9A-Fa-f:.]+$/.test(inner)) return null;
    rawHost = inner.toLowerCase();
    urlHost = "[" + rawHost + "]";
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
      hasPort = true;
      rawHost = authority.slice(0, colon);
      port = authority.slice(colon + 1);
    } else {
      rawHost = authority;
    }
    if (rawHost.length === 0) return null;
    if (/[\/?#@\\]/.test(rawHost)) return null;
    if (rawHost.startsWith(".") || rawHost.includes("..")) return null;
    urlHost = rawHost.toLowerCase();
  }
  const hostname = rawHost.replace(/\.$/, "");
  if (hostname.length === 0) return null;
  if (hasPort) {
    if (!/^\d{1,5}$/.test(port)) return null;
    const portNumber = Number(port);
    if (!Number.isInteger(portNumber) || portNumber < 1 || portNumber > 65535) return null;
    port = String(portNumber);
  }
  const path = match[3].length > 0 ? match[3] : "/";
  const segments = path.split("/").filter((segment) => segment.trim().length > 0);
  return {
    scheme,
    hostname,
    urlHost,
    port,
    segments
  };
}
function isOfficialHost(parsed) {
  return parsed !== null && parsed.hostname.toLowerCase() === OFFICIAL_HOST;
}
function configuredEndpoint(ctx) {
  return String(ctx.config.endpoint ?? "").trim();
}
function resolveEndpoint(ctx) {
  const configured = configuredEndpoint(ctx);
  if (configured.length === 0) {
    return {
      endpoint: DEFAULT_ENDPOINT,
      parsed: parseEndpointUrl(DEFAULT_ENDPOINT),
      invalid: false
    };
  }
  const parsed = parseEndpointUrl(configured);
  return {
    endpoint: configured,
    parsed,
    invalid: parsed === null
  };
}
function normalizeTranscriptionsEndpoint(raw) {
  const trimmed = raw.trim();
  const endpoint = trimmed.length > 0 ? trimmed : DEFAULT_ENDPOINT;
  return endpoint.replace(/\/+$/, "");
}
function isOfficialTranscriptionsEndpoint(ctx) {
  const endpoint = normalizeTranscriptionsEndpoint(configuredEndpoint(ctx)).toLowerCase();
  const official = normalizeTranscriptionsEndpoint(DEFAULT_ENDPOINT).toLowerCase();
  return endpoint === official;
}
function resolveStreamSampleRate(ctx) {
  const resolved = resolveEndpoint(ctx);
  return isOfficialHost(resolved.parsed) ? SAMPLE_RATE_OFFICIAL : SAMPLE_RATE_NON_OFFICIAL;
}
function buildRealtimeWsUrl(parsed) {
  const scheme = parsed.scheme === "https" ? "wss" : "ws";
  const v1Index = parsed.segments.indexOf("v1");
  const prefix = v1Index >= 0 ? parsed.segments.slice(0, v1Index) : [];
  const prefixPath = prefix.length > 0 ? "/" + prefix.join("/") : "";
  const portPart = parsed.port.length > 0 ? ":" + parsed.port : "";
  return `${scheme}://${parsed.urlHost}${portPart}${prefixPath}/v1/realtime?intent=transcription`;
}
function resolveApiKey(ctx) {
  return String(ctx.config.apiKey ?? "").trim();
}
function resolveModel(ctx) {
  const model = String(ctx.config.model ?? "").trim();
  return model.length > 0 ? model : DEFAULT_MODEL;
}
function resolvePrompt(ctx) {
  return String(ctx.config.prompt ?? "").trim();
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
var MAX_PROMPT_CONTEXT_CHARS = 200;
function resolveContextForPrompt(ctx, allowAfterCursor) {
  const segments = ctx.contextSegments;
  if (Array.isArray(segments) && segments.length > 0) {
    if (allowAfterCursor) {
      const parts = [];
      for (const seg of segments) {
        if (!seg || typeof seg !== "object") continue;
        const text = typeof seg.text === "string" ? seg.text.trim() : "";
        if (!text) continue;
        if (seg.kind === "selected") parts.push(`选中:${text}`);
        else if (seg.kind === "before_cursor") parts.push(`前文:${text}`);
        else if (seg.kind === "after_cursor") parts.push(`后文:${text}`);
        else parts.push(text);
      }
      if (parts.length > 0) return parts.join("\n");
      return "";
    }
    let beforeText = "";
    let selectedText = "";
    let globalText = "";
    for (const seg of segments) {
      if (!seg || typeof seg !== "object") continue;
      const text = typeof seg.text === "string" ? seg.text.trim() : "";
      if (!text) continue;
      if (seg.kind === "before_cursor" && !beforeText) beforeText = text;
      else if (seg.kind === "selected" && !selectedText) selectedText = text;
      else if (seg.kind === "global_prompt" && !globalText) globalText = text;
    }
    if (beforeText) {
      return beforeText.length > MAX_PROMPT_CONTEXT_CHARS ? beforeText.slice(-MAX_PROMPT_CONTEXT_CHARS).trim() : beforeText;
    }
    const chosen = selectedText || globalText;
    if (chosen) {
      return chosen.length > MAX_PROMPT_CONTEXT_CHARS ? chosen.slice(0, MAX_PROMPT_CONTEXT_CHARS).trim() : chosen;
    }
    return "";
  }
  const fallback = (ctx.contextPrompt ?? "").trim();
  if (!fallback) return "";
  return fallback.length > MAX_PROMPT_CONTEXT_CHARS ? fallback.slice(0, MAX_PROMPT_CONTEXT_CHARS) : fallback;
}
function buildPromptWithContext(basePrompt, ctx) {
  const allowAfterCursor = resolveUseCompletions(ctx);
  const contextText = resolveContextForPrompt(ctx, allowAfterCursor);
  const terms = dedupeHotwordTerms(ctx);
  const parts = [];
  const trimmedBase = basePrompt.trim();
  if (trimmedBase.length > 0) parts.push(trimmedBase);
  if (contextText.length > 0) {
    parts.push(`上下文:${contextText}`);
  }
  if (terms.length > 0) {
    parts.push(`热词:${terms.slice(0, 10).join("、")}`);
  }
  return parts.join("\n");
}
function resolveUsePrompt(ctx) {
  return ctx.config.usePrompt === true;
}
function resolveUseCompletions(ctx) {
  return ctx.config.useCompletions === true;
}
function resolveStreamingEnabled(ctx) {
  return ctx.config.streamingEnabled !== false;
}
function resolveLanguage(ctx) {
  const language = String(ctx.config.language ?? "").trim();
  if (language.length === 0 || language.toLowerCase() === "auto") return "";
  return language;
}
function audioFormatFromMimeType(mimeType) {
  const slash = mimeType.indexOf("/");
  return slash >= 0 ? mimeType.slice(slash + 1) : mimeType;
}
function extractErrorHint(body) {
  const trimmed = body.trim();
  if (trimmed.length === 0) return "";
  try {
    const parsed = JSON.parse(trimmed);
    if (isRecord(parsed)) {
      if (Object.prototype.hasOwnProperty.call(parsed, "error")) {
        const error = parsed.error;
        if (typeof error === "string" && error.trim().length > 0) return error.trim();
        if (isRecord(error)) {
          const message2 = readDirectText(error.message).trim();
          if (message2.length > 0) return message2;
          const text = readDirectText(error.text).trim();
          if (text.length > 0) return text;
          const content = readDirectText(error.content).trim();
          if (content.length > 0) return content;
        }
      }
      const message = readDirectText(parsed.message).trim();
      if (message.length > 0) return message;
    }
  } catch (_) {
  }
  return trimmed.slice(0, 200).trim();
}
function httpFailure(response) {
  const hint = extractErrorHint(response.text);
  return {
    error: {
      code: response.status,
      message: hint.length > 0 ? `HTTP ${response.status}: ${hint}` : `HTTP ${response.status}`,
      retryable: response.status === 429 || response.status >= 500
    }
  };
}
function parseResponseJson(response) {
  try {
    return { ok: true, data: response.json() };
  } catch (_) {
    host.http.markBusinessError(response.requestId, "INVALID_JSON", "Response body is not valid JSON");
    return { ok: false };
  }
}
function invalidJsonFailure() {
  return {
    error: {
      code: "INVALID_JSON",
      message: "Response body is not valid JSON",
      retryable: false
    }
  };
}
function handleBusinessError(response, data) {
  if (!isRecord(data)) return null;
  const errorValue = data.error;
  if (isRecord(errorValue)) {
    const rawCode = errorValue.code;
    const code = typeof rawCode === "string" || typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "API_ERROR";
    const message = readDirectText(errorValue.message).trim();
    const resolvedMessage = message.length > 0 ? message : "API error";
    host.http.markBusinessError(response.requestId, code, resolvedMessage);
    return { error: { code, message: resolvedMessage, retryable: false } };
  }
  if (typeof errorValue === "string" && errorValue.trim().length > 0) {
    const message = errorValue.trim();
    host.http.markBusinessError(response.requestId, "API_ERROR", message);
    return { error: { code: "API_ERROR", message, retryable: false } };
  }
  return null;
}
function parseTranscriptionText(data) {
  if (!isRecord(data)) return "";
  return readDirectText(data.text).trim();
}
function parseChatText(data) {
  if (!isRecord(data)) return "";
  const choices = data.choices;
  if (!Array.isArray(choices) || choices.length === 0) return "";
  const firstChoice = choices[0];
  if (!isRecord(firstChoice)) return "";
  const message = firstChoice.message;
  if (!isRecord(message)) return "";
  const content = message.content;
  if (content === null || content === void 0) return "";
  if (typeof content === "string") return content.trim();
  if (!Array.isArray(content)) return "";
  let combined = "";
  for (const item of content) {
    if (typeof item === "string") {
      if (item.trim().length > 0) combined += item;
      continue;
    }
    if (!isRecord(item)) continue;
    let piece = readDirectText(item.text);
    if (piece.trim().length === 0) piece = readDirectText(item.content);
    if (piece.trim().length > 0) combined += piece;
  }
  return combined.trim();
}
function buildChatCompletionsBody(model, base64Audio, mimeType, prompt) {
  return {
    model,
    stream: false,
    messages: [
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
              data: base64Audio,
              format: audioFormatFromMimeType(mimeType)
            }
          }
        ]
      }
    ]
  };
}
function buildSessionUpdate(ctx, sampleRate) {
  const transcription = {
    model: resolveModel(ctx)
  };
  const prompt = buildPromptWithContext(resolveUsePrompt(ctx) ? resolvePrompt(ctx) : "", ctx);
  if (prompt.length > 0) transcription.prompt = prompt;
  const language = resolveLanguage(ctx);
  if (language.length > 0) transcription.language = language;
  return JSON.stringify({
    type: "session.update",
    session: {
      type: "transcription",
      audio: {
        input: {
          format: {
            type: "audio/pcm",
            rate: sampleRate
          },
          noise_reduction: {
            type: "near_field"
          },
          transcription,
          turn_detection: {
            type: "server_vad",
            threshold: 0.5,
            prefix_padding_ms: 300,
            silence_duration_ms: 500
          }
        }
      }
    }
  });
}
function mergeWithOverlapDedup(stable, tail) {
  if (stable.length === 0) return tail;
  if (tail.length === 0) return stable;
  const max = Math.min(stable.length, tail.length);
  for (let k = max; k > 0; k--) {
    if (stable.slice(stable.length - k) === tail.slice(0, k)) {
      return stable + tail.slice(k);
    }
  }
  return stable + tail;
}
function stripEndMarkers(text) {
  if (text.length === 0) return text;
  return text.split("<end>").join("").split("<fin>").join("").replace(/\s+$/, "");
}
var plugin = {
  manifest: {
    id: "openai",
    name: localized("OpenAI", "OpenAI", "OpenAI", "OpenAI", "OpenAI"),
    description: localized(
      "OpenAI speech recognition (transcriptions, Chat Completions, and Realtime streaming).",
      "OpenAI 语音识别（转写、Chat Completions 与 Realtime 流式）。",
      "OpenAI 語音辨識（轉寫、Chat Completions 與 Realtime 串流）。",
      "OpenAI 音声認識（文字起こし、Chat Completions、Realtime ストリーミング）。",
      "التعرّف على الكلام عبر OpenAI (النسخ النصي وChat Completions والبث الفوري Realtime)."
    ),
    version: "1.1.1",
    releaseNotes: localized(
      "Added structured recognition context support (filtering after-cursor text for transcription/Realtime prompts) and explicit hotword/context manifest declarations.",
      "支持结构化识别上下文（转写与 Realtime 模式自动过滤光标后文）及热词/上下文能力声明。",
      "支援結構化辨識上下文（轉寫與 Realtime 模式自動過濾游標後文）及熱詞/上下文能力宣告。",
      "構造化された認識コンテキスト（文字起こし／Realtime でのカーソル後文除外）と、ホットワード・文脈能力宣言に対応しました。",
      "تم دعم سياق التعرّف المهيكل (مع استبعاد النص بعد المؤشر في النسخ والبث الفوري) وإعلانات الكلمات الساخنة والسياق."
    ),
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "custom"],
    capabilities: ["batch", "streaming", "backup_candidate", "multi_profile", "hotwords", "context_prompt"],
    hotwords: {
      maxWords: 10
    },
    contextInput: {
      maxChars: MAX_PROMPT_CONTEXT_CHARS
    },
    allowedDomains: ["api.openai.com"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: SAMPLE_RATE_NON_OFFICIAL,
    streamFrameMs: 100,
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "useCompletions", equals: true },
          mode: "direct_file"
        },
        {
          when: { field: "streamingEnabled", equals: false },
          mode: "direct_file"
        }
      ],
      defaultMode: "unsupported",
      defaultNotice: localized(
        "The current OpenAI streaming model does not support re-recognition from recordings.",
        "当前 OpenAI 流式模型不支持根据录音重新识别。",
        "目前的 OpenAI 串流模型不支援依錄音重新辨識。",
        "現在の OpenAI ストリーミングモデルは、録音からの再認識に対応していません。",
        "نموذج OpenAI البثّي الحالي لا يدعم إعادة التعرّف من التسجيلات."
      )
    },
    configSchema: [
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        label: localized(
          "Endpoint(../transcriptions or ../chat/completions)",
          "Endpoint（../transcriptions 或 ../chat/completions）",
          "Endpoint（../transcriptions 或 ../chat/completions）",
          "エンドポイント（../transcriptions または ../chat/completions）",
          "نقطة النهاية (../transcriptions أو ../chat/completions)"
        )
      },
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: false,
        label: localized(
          "API Key (Bearer)",
          "API Key（Bearer）",
          "API Key（Bearer）",
          "APIキー（Bearer）",
          "مفتاح API (Bearer)"
        )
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
          { value: "whisper-1", label: "whisper-1" }
        ],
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
        type: "select",
        role: "language",
        required: true,
        defaultValue: "auto",
        allowCustom: true,
        options: LANGUAGE_OPTIONS,
        visibleWhen: { field: "useCompletions", equals: false },
        label: localized(
          "Recognition language",
          "识别语言",
          "識別語言",
          "認識言語",
          "لغة التعرّف"
        )
      },
      {
        key: "streamingEnabled",
        type: "switch",
        role: "streaming_toggle",
        defaultValue: true,
        visibleWhen: { field: "useCompletions", equals: false },
        label: localized(
          "Streaming recognition",
          "流式识别",
          "串流識別",
          "ストリーミング認識",
          "التعرّف بالبث"
        ),
        explainer: {
          offDesc: localized(
            "Uses file upload transcription. Results are returned after recording stops.",
            "关闭时使用文件上传识别，停止录音后返回结果。",
            "關閉時使用檔案上傳識別，停止錄音後回傳結果。",
            "オフの場合、録音終了後に音声ファイルをアップロードして結果を取得します。",
            "يستخدم النسخ النصي عبر رفع الملفات. تُعاد النتائج بعد إيقاف التسجيل."
          ),
          onDesc: localized(
            "Uses Realtime WebSocket streaming. Shows partial results while speaking. Requires the provider to support the Realtime API.",
            "开启后使用 Realtime WebSocket 流式识别，说话时实时显示中间结果。需要服务商支持 Realtime API。",
            "開啟後使用 Realtime WebSocket 串流識別，說話時即時顯示中間結果。需要服務商支援 Realtime API。",
            "オンの場合、Realtime WebSocket で音声を送信し、話している間に中間結果を表示します。プロバイダー側が Realtime API に対応している必要があります。",
            "يستخدم بث Realtime عبر WebSocket. يعرض نتائج جزئية أثناء الكلام. يتطلّب دعم Realtime API من المزود."
          )
        }
      },
      {
        key: "useCompletions",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        label: localized(
          "Use Completions API",
          "使用 Completions 接口",
          "使用 Completions 介面",
          "Completions APIを使用",
          "استخدام Completions API"
        ),
        explainer: {
          offDesc: localized(
            "Uses the transcription endpoint for recognition.",
            "使用转写接口进行识别。",
            "使用轉寫介面進行識別。",
            "認識には文字起こしエンドポイントを使用します。",
            "يستخدم نقطة نهاية النسخ النصي للتعرّف."
          ),
          onDesc: localized(
            "Uses the Completions-compatible endpoint instead. Needed for some compatible providers or custom deployments.",
            "改为使用 Completions 兼容接口。部分兼容服务商或自建部署需要此选项。",
            "改為使用 Completions 相容介面。部分相容服務商或自建部署需要此選項。",
            "代わりに Completions 互換エンドポイントを使用します。一部の互換プロバイダーや独自デプロイで必要です。",
            "يستخدم بدلاً من ذلك نقطة نهاية متوافقة مع Completions. مطلوب لبعض المزودين المتوافقين أو عمليات النشر المخصصة."
          )
        }
      },
      {
        key: "usePrompt",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        label: localized(
          "Custom prompt (some models unsupported)",
          "自定义 Prompt（仅部分模型可用）",
          "自訂 Prompt（部分模型支援）",
          "カスタムプロンプトを使用（一部のモデルでは非対応）",
          "موجّه مخصص (بعض النماذج غير مدعومة)"
        ),
        explainer: {
          offDesc: localized(
            "Transcribes audio directly without guidance.",
            "直接转写音频，不使用引导。",
            "直接轉寫音訊，不使用引導。",
            "ガイダンスなしで音声を直接文字起こしします。",
            "ينسخ الصوت مباشرة إلى نص دون توجيه."
          ),
          onDesc: localized(
            "Sends the prompt with the recognition request to suggest terminology or context. Support and results depend on the selected model and provider.",
            "将提示词随识别请求发送，用来提示专有名词或上下文。是否生效以及效果取决于所选模型和服务商。",
            "將提示詞隨辨識請求傳送，用來提示專有名詞或上下文。是否生效及效果取決於所選模型與服務商。",
            "認識リクエストと一緒にプロンプトを送り、固有名詞や文脈を伝えます。対応状況と効果は選択したモデルとプロバイダーによって異なります。",
            "يرسل الموجّه مع طلب التعرّف لاقتراح مصطلحات أو سياق. الدعم والنتيجة يعتمدان على النموذج والمزود."
          )
        }
      },
      {
        key: "prompt",
        type: "text",
        role: "prompt",
        multiline: true,
        defaultValue: "",
        visibleWhen: { field: "usePrompt", equals: true },
        label: localized(
          "Custom prompt (optional)",
          "自定义 Prompt（可选）",
          "自訂 Prompt（可選）",
          "カスタムプロンプト（オプション）",
          "موجّه مخصص (اختياري)"
        )
      },
      {
        key: "openai_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#openai-compatible-endpoints",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#openai-compatible-endpoints",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#openai-compatible-endpoints",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#openai-compatible-endpoints"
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
    return !resolveUseCompletions(ctx) && resolveStreamingEnabled(ctx) ? "streaming" : "batch";
  },
  resolveAudioSpec(ctx) {
    const spec = {
      batchFormat: "wav_16k_mono",
      streamSampleRate: resolveStreamSampleRate(ctx)
    };
    if (!resolveUseCompletions(ctx) && isOfficialTranscriptionsEndpoint(ctx)) {
      spec.compressedBatchFormat = "m4a_aac_16k";
    }
    return spec;
  },
  async recognize(audio, ctx) {
    const resolvedEndpoint = resolveEndpoint(ctx);
    if (resolvedEndpoint.invalid) {
      return {
        error: {
          code: "INVALID_URL",
          message: "Invalid HTTP(S) URL",
          retryable: false
        }
      };
    }
    const apiKey = resolveApiKey(ctx);
    if (isOfficialHost(resolvedEndpoint.parsed) && apiKey.length === 0) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure OpenAI API Key first",
          retryable: false
        }
      };
    }
    const headers = {};
    if (apiKey.length > 0) {
      headers.Authorization = `Bearer ${apiKey}`;
    }
    const model = resolveModel(ctx);
    if (resolveUseCompletions(ctx)) {
      const customPrompt = resolvePrompt(ctx);
      const basePrompt = resolveUsePrompt(ctx) && customPrompt.length > 0 ? customPrompt : defaultOmniPrompt(ctx.appLocale);
      const prompt = buildPromptWithContext(basePrompt, ctx);
      const base64Audio = host.crypto.base64Encode(audio);
      const response2 = await host.http.request({
        url: resolvedEndpoint.endpoint,
        method: "POST",
        headers,
        jsonBody: buildChatCompletionsBody(model, base64Audio, audio.mimeType, prompt)
      });
      if (!response2.ok) return httpFailure(response2);
      const parsed2 = parseResponseJson(response2);
      if (!parsed2.ok) return invalidJsonFailure();
      const businessError2 = handleBusinessError(response2, parsed2.data);
      if (businessError2) return businessError2;
      return { text: parseChatText(parsed2.data) };
    }
    const parts = [
      { name: "model", value: model },
      { name: "file", audioHandle: audio },
      { name: "response_format", value: "json" }
    ];
    const batchPrompt = buildPromptWithContext(
      resolveUsePrompt(ctx) ? resolvePrompt(ctx) : "",
      ctx
    );
    if (batchPrompt.length > 0) {
      parts.push({ name: "prompt", value: batchPrompt });
    }
    const language = resolveLanguage(ctx);
    if (language.length > 0) {
      parts.push({ name: "language", value: language });
    }
    const response = await host.http.request({
      url: resolvedEndpoint.endpoint,
      method: "POST",
      headers,
      multipart: parts
    });
    if (!response.ok) return httpFailure(response);
    const parsed = parseResponseJson(response);
    if (!parsed.ok) return invalidJsonFailure();
    const businessError = handleBusinessError(response, parsed.data);
    if (businessError) return businessError;
    return { text: parseTranscriptionText(parsed.data) };
  },
  createStreamSession(ctx, emitter) {
    let ws = null;
    let terminal = false;
    let canceled = false;
    let finishing = false;
    let sessionReady = false;
    let committed = false;
    let finishResolver = null;
    let finishPromise = null;
    let finalCommitItemId = null;
    const committedOrder = [];
    const committedPrev = /* @__PURE__ */ new Map();
    const committedTranscript = /* @__PURE__ */ new Map();
    const inProgressDelta = /* @__PURE__ */ new Map();
    const completedItems = /* @__PURE__ */ new Set();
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
    function closeClient(code, reason) {
      const client = ws;
      ws = null;
      if (!client) return;
      try {
        client.close(code, reason);
      } catch (_) {
      }
    }
    function recordCommittedItem(itemId, previousItemId) {
      if (committedPrev.has(itemId)) return;
      committedPrev.set(itemId, previousItemId);
      if (committedOrder.length === 0) {
        committedOrder.push(itemId);
        return;
      }
      if (previousItemId === null || previousItemId.length === 0) {
        committedOrder.push(itemId);
        return;
      }
      const previousIndex = committedOrder.indexOf(previousItemId);
      if (previousIndex >= 0 && previousIndex < committedOrder.length - 1) {
        committedOrder.splice(previousIndex + 1, 0, itemId);
      } else {
        committedOrder.push(itemId);
      }
    }
    function buildPreviewText() {
      let combined = "";
      for (const itemId of committedOrder) {
        const stable = committedTranscript.get(itemId) ?? "";
        const delta = inProgressDelta.get(itemId) ?? "";
        let piece;
        if (stable.trim().length > 0 && delta.trim().length > 0) {
          piece = mergeWithOverlapDedup(stable, delta);
        } else if (stable.trim().length > 0) {
          piece = stable;
        } else {
          piece = delta;
        }
        piece = piece.trim();
        if (piece.length === 0) continue;
        if (combined.length > 0 && !/\s$/.test(combined)) combined += " ";
        combined += piece;
      }
      if (combined.length === 0 && inProgressDelta.size > 0) {
        for (const delta of inProgressDelta.values()) {
          const piece = delta.trim();
          if (piece.length === 0) continue;
          if (combined.length > 0 && !/\s$/.test(combined)) combined += " ";
          combined += piece;
        }
      }
      return stripEndMarkers(combined);
    }
    function emitPartialIfNeeded() {
      if (terminal || canceled || finishing) return;
      const preview = buildPreviewText().trim();
      if (preview.length === 0) return;
      try {
        emitter.emitPartial(preview);
      } catch (_) {
      }
    }
    function finalizeFromPreview() {
      if (terminal || canceled) return;
      const text = buildPreviewText().trim();
      emitFinalOnce(text);
      closeClient(1e3, "final");
    }
    function finalizeWhenCommittedCompleted() {
      if (!finishing) return;
      const finalId = finalCommitItemId;
      if (finalId === null || !completedItems.has(finalId)) return;
      for (const id of committedOrder) {
        if (!completedItems.has(id)) return;
      }
      finalizeFromPreview();
    }
    function sendCommit() {
      if (terminal || canceled || committed) return;
      const client = ws;
      if (!client) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        return;
      }
      committed = true;
      try {
        client.sendText(COMMIT_MESSAGE);
      } catch (_) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        closeClient(1e3, "finish_error");
      }
    }
    function handleTextMessage(raw) {
      if (terminal || canceled) return;
      let parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (_) {
        return;
      }
      if (!isRecord(parsed)) return;
      if (Object.prototype.hasOwnProperty.call(parsed, "error")) {
        const errorValue = parsed.error;
        let detail = "";
        if (isRecord(errorValue)) {
          detail = readDirectText(errorValue.message).trim();
        } else if (typeof errorValue === "string") {
          detail = errorValue.trim();
        }
        if (detail.length === 0) detail = readDirectText(parsed.message).trim();
        if (detail.length === 0) detail = raw.slice(0, 200).trim();
        const lower = detail.toLowerCase();
        const commitBufferTooSmall = lower.indexOf("error committing input audio buffer") >= 0 && lower.indexOf("buffer too small") >= 0;
        if (commitBufferTooSmall && finishing) {
          finalizeFromPreview();
          return;
        }
        emitErrorOnce(detail.length > 0 ? `ASR Error: ${detail}` : "ASR Error", "server_error");
        closeClient(1e3, "server_error");
        return;
      }
      const type = readDirectText(parsed.type);
      if (type === "session.created") return;
      if (type === "session.updated") {
        if (!sessionReady) {
          sessionReady = true;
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
        }
        if (finishing && !committed) sendCommit();
        return;
      }
      if (type === "input_audio_buffer.committed") {
        const itemId = readTrimmedField(parsed, "item_id");
        const previousRaw = readTrimmedField(parsed, "previous_item_id");
        const previousItemId = previousRaw.length > 0 ? previousRaw : null;
        if (itemId.length > 0) {
          recordCommittedItem(itemId, previousItemId);
          if (finishing) {
            finalCommitItemId = itemId;
          }
        }
        return;
      }
      if (type === "conversation.item.input_audio_transcription.delta") {
        const itemId = readTrimmedField(parsed, "item_id");
        const delta = readTrimmedField(parsed, "delta");
        if (itemId.length > 0 && delta.length > 0) {
          inProgressDelta.set(itemId, (inProgressDelta.get(itemId) ?? "") + delta);
          emitPartialIfNeeded();
        }
        return;
      }
      if (type === "conversation.item.input_audio_transcription.completed") {
        const itemId = readTrimmedField(parsed, "item_id");
        const transcript = readTrimmedField(parsed, "transcript");
        if (itemId.length === 0) return;
        if (transcript.length > 0) committedTranscript.set(itemId, transcript);
        completedItems.add(itemId);
        inProgressDelta.delete(itemId);
        emitPartialIfNeeded();
        if (finishing) {
          if (finalCommitItemId === null && committed) {
            finalCommitItemId = itemId;
          }
          finalizeWhenCommittedCompleted();
        }
        return;
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      ws = null;
      if (finishing) {
        finalizeFromPreview();
        return;
      }
      const detail = message.trim();
      emitErrorOnce(
        detail.length > 0 ? detail : "WebSocket connection failed",
        "WEBSOCKET_CONNECT_FAILED"
      );
    }
    function handleSocketClose(_code, reason) {
      if (terminal || canceled) return;
      ws = null;
      if (finishing) {
        finalizeFromPreview();
        return;
      }
      const detail = reason.trim();
      emitErrorOnce(
        detail.length > 0 ? `WebSocket closed before final result: ${detail}` : "WebSocket closed before final result",
        "closed_without_final"
      );
    }
    return {
      async start() {
        if (terminal || canceled) return;
        const resolvedEndpoint = resolveEndpoint(ctx);
        if (resolvedEndpoint.invalid) {
          emitErrorOnce("Invalid WebSocket URL", "INVALID_URL");
          return;
        }
        const parsed = resolvedEndpoint.parsed;
        if (!parsed) {
          emitErrorOnce("Invalid WebSocket URL", "INVALID_URL");
          return;
        }
        const apiKey = resolveApiKey(ctx);
        if (isOfficialHost(parsed) && apiKey.length === 0) {
          emitErrorOnce("Please configure OpenAI API Key first", "MISSING_API_KEY");
          return;
        }
        const sampleRate = isOfficialHost(parsed) ? SAMPLE_RATE_OFFICIAL : SAMPLE_RATE_NON_OFFICIAL;
        const headers = {};
        if (apiKey.length > 0) {
          headers.Authorization = `Bearer ${apiKey}`;
        }
        let client;
        try {
          client = await host.ws.connect({
            url: buildRealtimeWsUrl(parsed),
            headers,
            audioTransport: {
              type: "json_base64",
              templateJson: APPEND_AUDIO_TEMPLATE
            },
            deferAudioUntilReady: true,
            onTextMessage: (text) => handleTextMessage(text),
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
          client.sendText(buildSessionUpdate(ctx, sampleRate));
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "config_error");
        }
      },
      finish() {
        if (terminal || canceled) return Promise.resolve();
        if (finishPromise) return finishPromise;
        finishing = true;
        if (committedOrder.length > 0) {
          finalCommitItemId = committedOrder[committedOrder.length - 1];
        }
        finishPromise = new Promise((resolve) => {
          finishResolver = resolve;
        });
        if (!ws) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          return finishPromise;
        }
        if (sessionReady) sendCommit();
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
var index_default = plugin;
export {
  index_default as default
};
