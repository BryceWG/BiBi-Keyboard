// plugins/soniox/index.ts
var FILES_ENDPOINT = "https://api.soniox.com/v1/files";
var TRANSCRIPTIONS_ENDPOINT = "https://api.soniox.com/v1/transcriptions";
var WS_URL = "wss://stt-rt.soniox.com/transcribe-websocket";
var BATCH_MODEL = "stt-async-v6";
var STREAM_MODEL = "stt-rt-v6";
var DEFAULT_ENDPOINT_SENSITIVITY_LEVEL = 10;
var MIN_ENDPOINT_SENSITIVITY_LEVEL = 0;
var MAX_ENDPOINT_SENSITIVITY_LEVEL = 20;
var POLL_INTERVAL_MS = 1e3;
function localized(en, zhCN, zhTW, ja, ar) {
  return {
    default: en,
    "zh-CN": zhCN,
    "zh-TW": zhTW,
    ja,
    ar
  };
}
var LANGUAGE_OPTIONS = [
  {
    value: "en",
    label: localized("English (en)", "英语 (en)", "英語 (en)", "英語（en）", "الإنجليزية (en)")
  },
  {
    value: "zh",
    label: localized("Chinese (zh)", "中文 (zh)", "中文 (zh)", "中国語（zh）", "الصينية (zh)")
  },
  {
    value: "ja",
    label: localized("Japanese (ja)", "日语 (ja)", "日語 (ja)", "日本語（ja）", "اليابانية (ja)")
  },
  {
    value: "ko",
    label: localized("Korean (ko)", "韩语 (ko)", "韓語 (ko)", "韓国語（ko）", "الكورية (ko)")
  },
  {
    value: "es",
    label: localized("Spanish (es)", "西班牙语 (es)", "西班牙語 (es)", "スペイン語（es）", "الإسبانية (es)")
  },
  {
    value: "pt",
    label: localized("Portuguese (pt)", "葡萄牙语 (pt)", "葡萄牙語 (pt)", "ポルトガル語（pt）", "البرتغالية (pt)")
  },
  {
    value: "de",
    label: localized("German (de)", "德语 (de)", "德語 (de)", "ドイツ語（de）", "الألمانية (de)")
  },
  {
    value: "fr",
    label: localized("French (fr)", "法语 (fr)", "法語 (fr)", "フランス語（fr）", "الفرنسية (fr)")
  },
  {
    value: "id",
    label: localized("Indonesian (id)", "印尼语 (id)", "印尼語 (id)", "インドネシア語（id）", "الإندونيسية (id)")
  },
  {
    value: "ru",
    label: localized("Russian (ru)", "俄语 (ru)", "俄語 (ru)", "ロシア語（ru）", "الروسية (ru)")
  },
  {
    value: "ar",
    label: localized("Arabic (ar)", "阿拉伯语 (ar)", "阿拉伯語 (ar)", "アラビア語（ar）", "العربية (ar)")
  },
  {
    value: "hi",
    label: localized("Hindi (hi)", "印地语 (hi)", "印地語 (hi)", "ヒンディー語（hi）", "الهندية (hi)")
  },
  {
    value: "vi",
    label: localized("Vietnamese (vi)", "越南语 (vi)", "越南語 (vi)", "ベトナム語（vi）", "الفيتنامية (vi)")
  },
  {
    value: "th",
    label: localized("Thai (th)", "泰语 (th)", "泰語 (th)", "タイ語（th）", "التايلاندية (th)")
  },
  {
    value: "ms",
    label: localized("Malay (ms)", "马来语 (ms)", "馬來語 (ms)", "マレー語（ms）", "الماليزية (ms)")
  },
  {
    value: "fil",
    label: localized("Filipino (fil)", "菲律宾语 (fil)", "菲律賓語 (fil)", "フィリピン語（fil）", "الفلبينية (fil)")
  }
];
function isRecord(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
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
  if (!isRecord(data)) return null;
  const errorValue = data.error;
  if (isRecord(errorValue)) {
    const rawCode = errorValue.code;
    const code = typeof rawCode === "string" || typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "API_ERROR";
    const message = typeof errorValue.message === "string" && errorValue.message.trim().length > 0 ? errorValue.message.trim() : "API error";
    host.http.markBusinessError(response.requestId, code, message);
    return { error: { code, message, retryable: false } };
  }
  if (typeof errorValue === "string" && errorValue.trim().length > 0) {
    const message = errorValue.trim();
    host.http.markBusinessError(response.requestId, "API_ERROR", message);
    return { error: { code: "API_ERROR", message, retryable: false } };
  }
  const errorMessage = typeof data.error_message === "string" ? data.error_message.trim() : "";
  if (errorMessage.length > 0) {
    const rawCode = data.error_code;
    const code = typeof rawCode === "string" || typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "API_ERROR";
    host.http.markBusinessError(response.requestId, code, errorMessage);
    return { error: { code, message: errorMessage, retryable: false } };
  }
  return null;
}
function httpFailure(response) {
  return {
    error: {
      code: response.status,
      message: `HTTP ${response.status}`,
      retryable: response.status === 429 || response.status >= 500
    }
  };
}
function readId(data) {
  if (!isRecord(data)) return "";
  return typeof data.id === "string" ? data.id.trim() : "";
}
function resolveLanguages(ctx) {
  const raw = ctx.config.languages;
  if (!Array.isArray(raw)) return [];
  const result = [];
  for (const item of raw) {
    if (typeof item !== "string") continue;
    const code = item.trim();
    if (code.length > 0 && !result.includes(code)) result.push(code);
  }
  return result;
}
function resolveEndpointSensitivityLevel(ctx) {
  const value = ctx.config.endpointSensitivityLevel;
  if (typeof value !== "number" || !Number.isFinite(value)) {
    return DEFAULT_ENDPOINT_SENSITIVITY_LEVEL;
  }
  return Math.min(
    MAX_ENDPOINT_SENSITIVITY_LEVEL,
    Math.max(MIN_ENDPOINT_SENSITIVITY_LEVEL, Math.round(value))
  );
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
        if (seg.kind === "selected") return `Selected text:
${seg.text}`;
        if (seg.kind === "before_cursor") return `Text before cursor:
${seg.text}`;
        if (seg.kind === "after_cursor") return `Text after cursor:
${seg.text}`;
        return seg.text;
      }).join("\n\n");
    }
  }
  return (ctx.contextPrompt ?? "").trim();
}
function appendRecognitionHints(target, ctx) {
  const languages = resolveLanguages(ctx);
  if (languages.length > 0) {
    target.language_hints = languages;
    if (ctx.config.languageHintsStrict === true) target.language_hints_strict = true;
  }
  const contextText = formatStructuredContext(ctx);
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
  if (contextText.length > 0 || terms.length > 0) {
    const context = {};
    if (contextText.length > 0) context.text = contextText;
    if (terms.length > 0) context.terms = terms;
    target.context = context;
  }
}
function parseTranscriptText(data) {
  if (!isRecord(data)) return "";
  const tokens = data.tokens;
  if (!Array.isArray(tokens)) return "";
  let text = "";
  for (const token of tokens) {
    if (!isRecord(token) || typeof token.text !== "string") continue;
    if (token.text.length > 0) text += token.text;
  }
  return text.trim();
}
function buildStreamConfig(ctx) {
  const config = {
    model: STREAM_MODEL,
    audio_format: "pcm_s16le",
    sample_rate: 16e3,
    num_channels: 1,
    enable_endpoint_detection: true,
    enable_language_identification: true
  };
  const level = resolveEndpointSensitivityLevel(ctx);
  if (level !== DEFAULT_ENDPOINT_SENSITIVITY_LEVEL) {
    config.endpoint_sensitivity = (DEFAULT_ENDPOINT_SENSITIVITY_LEVEL - level) / DEFAULT_ENDPOINT_SENSITIVITY_LEVEL;
  }
  appendRecognitionHints(config, ctx);
  return config;
}
function sanitizeBearerToken(raw) {
  let result = "";
  for (let index = 0; index < raw.length; index += 1) {
    const code = raw.charCodeAt(index);
    if (code >= 33 && code <= 126) result += raw[index];
  }
  return result;
}
function mergeWithOverlapDedup(stable, tail) {
  if (stable.length === 0) return tail;
  if (tail.length === 0) return stable;
  const max = Math.min(stable.length, tail.length);
  for (let overlap = max; overlap > 0; overlap -= 1) {
    if (stable.slice(stable.length - overlap) === tail.slice(0, overlap)) {
      return stable + tail.slice(overlap);
    }
  }
  return stable + tail;
}
function stripEndMarker(text) {
  if (text.length === 0) return text;
  return text.replace(/<end>/g, "").replace(/<fin>/g, "").trimEnd();
}
var plugin = {
  manifest: {
    id: "soniox",
    name: localized("Soniox", "Soniox", "Soniox", "Soniox", "Soniox"),
    description: localized(
      "Soniox speech recognition (async batch and realtime streaming).",
      "Soniox 语音识别（异步批处理与实时流式）。",
      "Soniox 語音辨識（非同步批次與即時串流）。",
      "Soniox 音声認識（非同期バッチとリアルタイムストリーミング）。",
      "التعرّف على الكلام عبر Soniox (دفعة غير متزامنة وبث فوري)."
    ),
    version: "1.1.1",
    releaseNotes: localized(
      "Added structured recognition context segment formatting for context.text and explicit hotword/context manifest declarations.",
      "支持结构化识别上下文分段注入 context.text，并补充热词与上下文能力声明。",
      "支援結構化辨識上下文分段注入 context.text，並補充熱詞與上下文能力宣告。",
      "context.text 向けの構造化認識コンテキスト整形と、ホットワード・文脈能力宣言に対応しました。",
      "تم دعم تنسيق مقاطع سياق التعرّف المهيكلة لحقل context.text وإعلانات الكلمات الساخنة والسياق."
    ),
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "accurate"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords", "context_prompt"],
    hotwords: {
      maxWords: 500
    },
    contextInput: {
      maxChars: 1e3
    },
    allowedDomains: ["api.soniox.com", "stt-rt.soniox.com"],
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: 16e3,
    streamFrameMs: 200,
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: localized(
          "API Key (Bearer)",
          "API Key（Bearer）",
          "API Key（Bearer）",
          "APIキー（Bearer）",
          "مفتاح API (Bearer)"
        )
      },
      {
        key: "streamingEnabled",
        type: "switch",
        role: "streaming_toggle",
        defaultValue: true,
        label: localized(
          "Streaming recognition",
          "流式识别",
          "串流識別",
          "ストリーミング認識",
          "التعرّف بالبث"
        ),
        explainer: {
          offDesc: localized(
            "Uses non-streaming recognition. Processing starts after recording ends.",
            "使用非流式识别。录音结束后开始处理。",
            "使用非串流識別。錄音結束後開始處理。",
            "非ストリーミング認識を使用します。録音終了後に処理が開始されます。",
            "يستخدم تعرّفاً غير متدفق. تبدأ المعالجة بعد انتهاء التسجيل."
          ),
          onDesc: localized(
            "Uses streaming recognition for real-time transcription as you speak.",
            "使用流式识别，边说话边实时转写。",
            "使用串流識別，邊說話邊即時轉寫。",
            "ストリーミング認識を使用して、話しながらリアルタイムで文字起こしを行います。",
            "يستخدم التعرّف بالبث للنسخ النصي الفوري أثناء الكلام."
          )
        }
      },
      {
        key: "endpointSensitivityLevel",
        type: "slider",
        role: "runtime_option",
        defaultValue: DEFAULT_ENDPOINT_SENSITIVITY_LEVEL,
        min: MIN_ENDPOINT_SENSITIVITY_LEVEL,
        max: MAX_ENDPOINT_SENSITIVITY_LEVEL,
        step: 1,
        label: localized(
          "Recognition strategy",
          "识别策略",
          "識別策略",
          "認識方針",
          "استراتيجية التعرّف"
        ),
        description: localized(
          "0 = Low latency (+1.0), 10 = Default (0.0), 20 = High accuracy (-1.0)",
          "0 = 低延迟（+1.0），10 = 默认（0.0），20 = 高精度（-1.0）",
          "0 = 低延遲（+1.0），10 = 預設（0.0），20 = 高精度（-1.0）",
          "0 = 低レイテンシ（+1.0）、10 = デフォルト（0.0）、20 = 高精度（-1.0）",
          "0 = زمن استجابة منخفض (+1.0)، 10 = افتراضي (0.0)، 20 = دقة عالية (-1.0)"
        )
      },
      {
        key: "languages",
        type: "multi_select",
        role: "language",
        defaultValue: [],
        options: LANGUAGE_OPTIONS,
        label: localized(
          "Recognition language (Multiple)",
          "识别语言（可多选）",
          "識別語言（可複選）",
          "認識言語（言語ヒント）",
          "لغة التعرّف (متعدد)"
        ),
        description: localized(
          "Leave empty for automatic multilingual detection.",
          "留空表示自动（多语言）。",
          "留空表示自動（多語言）。",
          "空のままにすると自動（多言語）になります。",
          "اتركه فارغاً للاكتشاف التلقائي متعدد اللغات."
        )
      },
      {
        key: "languageHintsStrict",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        label: localized(
          "Strict language restriction",
          "严格限制识别语言",
          "嚴格限制識別語言",
          "言語を厳格に制限",
          "تقييد اللغة بصرامة"
        ),
        explainer: {
          offDesc: localized(
            "Language hints provide only a preference bias. Other languages may still be recognized.",
            "语言提示仅作为偏好参考，仍可能识别出其他语言。",
            "語言提示僅作為偏好參考，仍可能識別出其他語言。",
            "言語ヒントは優先度の参考としてのみ使用され、他の言語が認識される可能性があります。",
            "تلميحات اللغة تفضيل فقط. قد تُتعرّف لغات أخرى."
          ),
          onDesc: localized(
            "Strongly restricts recognition to the specified languages only, avoiding accidental transcription in other languages.",
            "严格限制仅识别指定语言，避免误转写为其他语言。",
            "嚴格限制僅識別指定語言，避免誤轉寫為其他語言。",
            "指定された言語のみに認識を厳格に制限し、他の言語への誤変換を防ぎます。",
            "يقيّد التعرّف بقوة إلى اللغات المحددة فقط، لتجنّب النسخ النصي بلغات أخرى بالخطأ."
          )
        }
      },
      {
        key: "soniox_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#soniox",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#soniox",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#soniox",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#soniox"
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
    return ctx.config.streamingEnabled === false ? "batch" : "streaming";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      compressedBatchFormat: "m4a_aac_16k",
      streamSampleRate: 16e3
    };
  },
  async recognize(audio, ctx) {
    const apiKey = String(ctx.config.apiKey ?? "").trim();
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure Soniox API Key first",
          retryable: false
        }
      };
    }
    const uploadResponse = await host.http.request({
      url: FILES_ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      multipart: [
        {
          name: "file",
          audioHandle: audio,
          fileName: audio.fileName,
          contentType: audio.mimeType
        }
      ]
    });
    if (!uploadResponse.ok) return httpFailure(uploadResponse);
    const uploadData = parseJson(uploadResponse);
    const uploadBusinessError = handleBusinessError(uploadResponse, uploadData);
    if (uploadBusinessError) return uploadBusinessError;
    const fileId = readId(uploadData);
    if (!fileId) {
      host.http.markBusinessError(
        uploadResponse.requestId,
        "INVALID_RESPONSE",
        "Missing file id in Soniox upload response"
      );
      return {
        error: {
          code: "INVALID_RESPONSE",
          message: "Soniox upload response did not include a file id",
          retryable: false
        }
      };
    }
    const createBody = {
      file_id: fileId,
      model: BATCH_MODEL,
      enable_language_identification: true
    };
    appendRecognitionHints(createBody, ctx);
    const createResponse = await host.http.request({
      url: TRANSCRIPTIONS_ENDPOINT,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`
      },
      jsonBody: createBody
    });
    if (!createResponse.ok) return httpFailure(createResponse);
    const createData = parseJson(createResponse);
    const createBusinessError = handleBusinessError(createResponse, createData);
    if (createBusinessError) return createBusinessError;
    const transcriptionId = readId(createData);
    if (!transcriptionId) {
      host.http.markBusinessError(
        createResponse.requestId,
        "INVALID_RESPONSE",
        "Missing transcription id in Soniox response"
      );
      return {
        error: {
          code: "INVALID_RESPONSE",
          message: "Soniox response did not include a transcription id",
          retryable: false
        }
      };
    }
    const transcriptionUrl = `${TRANSCRIPTIONS_ENDPOINT}/${encodeURIComponent(transcriptionId)}`;
    while (true) {
      const statusResponse = await host.http.request({
        url: transcriptionUrl,
        method: "GET",
        headers: {
          Authorization: `Bearer ${apiKey}`
        }
      });
      if (!statusResponse.ok) return httpFailure(statusResponse);
      const statusData = parseJson(statusResponse);
      if (!isRecord(statusData)) {
        host.http.markBusinessError(
          statusResponse.requestId,
          "INVALID_RESPONSE",
          "Invalid Soniox transcription status response"
        );
        return {
          error: {
            code: "INVALID_RESPONSE",
            message: "Soniox transcription status response is invalid",
            retryable: false
          }
        };
      }
      const status = typeof statusData.status === "string" ? statusData.status.toLowerCase() : "";
      if (status === "completed") break;
      if (status === "error") {
        const errorMessage = typeof statusData.error_message === "string" && statusData.error_message.trim().length > 0 ? statusData.error_message.trim() : "Soniox transcription failed";
        host.http.markBusinessError(statusResponse.requestId, "TRANSCRIPTION_ERROR", errorMessage);
        return {
          error: {
            code: "TRANSCRIPTION_ERROR",
            message: errorMessage,
            retryable: false
          }
        };
      }
      await host.sleep(POLL_INTERVAL_MS);
    }
    const transcriptResponse = await host.http.request({
      url: `${transcriptionUrl}/transcript`,
      method: "GET",
      headers: {
        Authorization: `Bearer ${apiKey}`
      }
    });
    if (!transcriptResponse.ok) return httpFailure(transcriptResponse);
    const transcriptData = parseJson(transcriptResponse);
    const transcriptBusinessError = handleBusinessError(transcriptResponse, transcriptData);
    if (transcriptBusinessError) return transcriptBusinessError;
    return { text: parseTranscriptText(transcriptData) };
  },
  createStreamSession(ctx, emitter) {
    let ws = null;
    let finalText = "";
    let terminal = false;
    let canceled = false;
    let finishing = false;
    let finishResolver = null;
    let finishPromise = null;
    function settleFinish() {
      const resolve = finishResolver;
      finishResolver = null;
      if (resolve) resolve();
    }
    function emitFinalOnce(text) {
      if (terminal || canceled) return;
      terminal = true;
      try {
        emitter.emitFinal(stripEndMarker(text));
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
    function handleTextMessage(raw) {
      if (terminal || canceled) return;
      let parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (_) {
        return;
      }
      if (!isRecord(parsed)) return;
      if (Object.prototype.hasOwnProperty.call(parsed, "error_code")) {
        const rawCode = parsed.error_code;
        const code = typeof rawCode === "string" && rawCode.trim().length > 0 ? rawCode.trim() : typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "SONIOX_ERROR";
        const rawMessage = typeof parsed.error_message === "string" ? parsed.error_message.trim() : "";
        const message = rawMessage.length > 0 ? `ASR Error ${String(code)}: ${rawMessage}` : `ASR Error ${String(code)}`;
        emitErrorOnce(message, code);
        closeClient(1e3, "server_error");
        return;
      }
      const tokens = parsed.tokens;
      let nonFinal = "";
      let messageFinal = "";
      if (Array.isArray(tokens)) {
        for (const token of tokens) {
          if (!isRecord(token) || typeof token.text !== "string") continue;
          const rawText = token.text;
          if (rawText.trim() === "<end>") continue;
          if (rawText.length === 0) continue;
          if (token.is_final === true) {
            messageFinal += rawText;
          } else {
            nonFinal += rawText;
          }
        }
      }
      if (messageFinal.length > 0) {
        const merged = mergeWithOverlapDedup(finalText, messageFinal);
        if (merged.length > finalText.length) {
          finalText = merged;
        }
      }
      const stable = stripEndMarker(finalText);
      const preview = nonFinal.length > 0 ? stripEndMarker(mergeWithOverlapDedup(stable, nonFinal)) : stable;
      if (preview.length > 0 && !finishing && !terminal && !canceled) {
        emitter.emitPartial(preview);
      }
      if (parsed.finished === true) {
        emitFinalOnce(finalText);
        closeClient(1e3, "final");
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      emitErrorOnce(
        message.trim().length > 0 ? message : "WebSocket connection failed",
        "WEBSOCKET_CONNECT_FAILED"
      );
      ws = null;
    }
    function handleSocketClose(_code, reason) {
      ws = null;
      if (terminal || canceled) return;
      const trimmedReason = reason.trim();
      emitErrorOnce(
        trimmedReason.length > 0 ? `WebSocket closed before final result: ${trimmedReason}` : "WebSocket closed before final result",
        "closed_without_final"
      );
    }
    return {
      async start() {
        if (terminal || canceled) return;
        const apiKey = sanitizeBearerToken(String(ctx.config.apiKey ?? "").trim());
        if (!apiKey) {
          emitErrorOnce("Please configure Soniox API Key first", "MISSING_API_KEY");
          return;
        }
        let client;
        try {
          client = await host.ws.connect({
            url: WS_URL,
            headers: {
              Authorization: `Bearer ${apiKey}`
            },
            audioTransport: { type: "raw_binary" },
            deferAudioUntilReady: true,
            onTextMessage: (text) => handleTextMessage(text),
            onBinaryMessage: (bytes) => {
              try {
                handleTextMessage(host.codec.utf8Decode(bytes));
              } catch (_) {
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
          client.sendText(JSON.stringify(buildStreamConfig(ctx)));
          client.setAudioReady(true);
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "config_error");
        }
      },
      finish() {
        if (terminal || canceled) return Promise.resolve();
        if (finishPromise) return finishPromise;
        finishing = true;
        const client = ws;
        if (!client) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          return Promise.resolve();
        }
        try {
          client.sendText(JSON.stringify({ type: "finalize" }));
          client.sendText("");
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "finish_error");
          return Promise.resolve();
        }
        if (terminal || canceled) return Promise.resolve();
        finishPromise = new Promise((resolve) => {
          finishResolver = resolve;
        });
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
