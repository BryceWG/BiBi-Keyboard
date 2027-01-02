// plugins/elevenlabs/index.ts
var BATCH_ENDPOINT = "https://api.elevenlabs.io/v1/speech-to-text";
var WS_ENDPOINT = "wss://api.elevenlabs.io/v1/speech-to-text/realtime";
var BATCH_MODEL = "scribe_v3";
var STREAM_MODEL = "scribe_v3_live";
var SAMPLE_RATE = 16e3;
var JSON_BASE64_PLACEHOLDER = "{{base64}}";
var NO_SPACE_BOUNDARY_REGEX = /[\u2E80-\u2EFF\u3000-\u303F\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF\uFF01-\uFF60\uFFE0-\uFFE6\u{20000}-\u{2EBEF}\u{2F800}-\u{2FA1F}]/u;
var CLOSING_PUNCTUATION_REGEX = /[.,!?;:%)}\]>，。！？；：、）】》」』”’]/;
var OPENING_PUNCTUATION_REGEX = /[([{“¿¡]/;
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
    value: "auto",
    label: localized(
      "Auto (enable language ID)",
      "自动（启用语种识别）",
      "自動（啟用語種識別）",
      "自動（言語識別を有効化）",
      "تلقائي (تفعيل تحديد اللغة)"
    )
  },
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
    value: "ko",
    label: localized("Korean (ko)", "韩语 (ko)", "韓語 (ko)", "韓国語（ko）", "الكورية (ko)")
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
    value: "es",
    label: localized("Spanish (es)", "西班牙语 (es)", "西班牙語 (es)", "スペイン語（es）", "الإسبانية (es)")
  },
  {
    value: "pt",
    label: localized("Portuguese (pt)", "葡萄牙语 (pt)", "葡萄牙語 (pt)", "ポルトガル語（pt）", "البرتغالية (pt)")
  },
  {
    value: "ru",
    label: localized("Russian (ru)", "俄语 (ru)", "俄語 (ru)", "ロシア語（ru）", "الروسية (ru)")
  },
  {
    value: "it",
    label: localized("Italian (it)", "意大利语 (it)", "義大利語 (it)", "イタリア語（it）", "الإيطالية (it)")
  }
];
function isRecord(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}
function normalizeLanguage(raw) {
  const value = String(raw ?? "").trim();
  if (value.length === 0 || value.toLowerCase() === "auto") return "";
  return value;
}
function joinTextSegments(left, right) {
  const a = left.trim();
  const b = right.trim();
  if (a.length === 0) return b;
  if (b.length === 0) return a;
  const last = Array.from(a).pop() ?? "";
  const first = Array.from(b)[0] ?? "";
  if (NO_SPACE_BOUNDARY_REGEX.test(last) || NO_SPACE_BOUNDARY_REGEX.test(first) || CLOSING_PUNCTUATION_REGEX.test(first) || OPENING_PUNCTUATION_REGEX.test(last)) {
    return `${a}${b}`;
  }
  return `${a} ${b}`;
}
function collectHotwords(ctx, streaming) {
  const seen = /* @__PURE__ */ new Set();
  const terms = [];
  const limit = streaming ? 1e4 : 1e3;
  for (const { word } of ctx.hotwords) {
    const term = word.replace(/\s+/g, " ").trim();
    if (!term || [...term].length > 50) continue;
    if (!streaming && (term.split(" ").length > 5 || /[<>{}\[\]\\]/.test(term))) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    terms.push(term);
    if (terms.length === limit) break;
  }
  return terms;
}
function resolveLiveKeyterms(hotwords) {
  return hotwords.filter((term) => [...term].length <= 20).slice(0, 50);
}
var MAX_PREVIOUS_TEXT_CHARS = 200;
function resolvePreviousText(ctx) {
  const segments = ctx.contextSegments;
  if (Array.isArray(segments) && segments.length > 0) {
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
      return beforeText.length > MAX_PREVIOUS_TEXT_CHARS ? beforeText.slice(-MAX_PREVIOUS_TEXT_CHARS).trim() : beforeText;
    }
    const chosen = selectedText || globalText;
    if (chosen) {
      return chosen.length > MAX_PREVIOUS_TEXT_CHARS ? chosen.slice(0, MAX_PREVIOUS_TEXT_CHARS).trim() : chosen;
    }
    return "";
  }
  const fallback = (ctx.contextPrompt ?? "").trim();
  if (!fallback) return "";
  return fallback.length > MAX_PREVIOUS_TEXT_CHARS ? fallback.slice(-MAX_PREVIOUS_TEXT_CHARS).trim() : fallback;
}
function buildFirstAudioChunk(hotwords, contextText) {
  if (hotwords.length === 0 && contextText.length === 0) return null;
  const payload = {
    message_type: "input_audio_chunk",
    audio_base_64: "",
    commit: false,
    sample_rate: SAMPLE_RATE
  };
  if (hotwords.length > 0) payload.keyterm_library = hotwords;
  if (contextText.length > 0) payload.previous_text = contextText;
  return JSON.stringify(payload);
}
function buildBatchMultipart(audio, ctx) {
  const parts = [
    {
      name: "file",
      audioHandle: audio,
      fileName: audio.fileName,
      contentType: audio.mimeType
    },
    { name: "model_id", value: BATCH_MODEL },
    { name: "tag_audio_events", value: "false" },
    { name: "num_speakers", value: "1" }
  ];
  const language = normalizeLanguage(ctx.config.language);
  if (language.length > 0) {
    parts.push({ name: "language_code", value: language });
  }
  for (const word of collectHotwords(ctx, false)) {
    parts.push({ name: "keyterms", value: word });
  }
  return parts;
}
function parseJson(response) {
  try {
    return response.json();
  } catch (error) {
    host.http.markBusinessError(response.requestId, "INVALID_JSON", "Response body is not valid JSON");
    throw error;
  }
}
function readHintValue(value) {
  if (typeof value === "string") return value.trim();
  if (isRecord(value)) {
    const message = value.message ?? value.msg;
    if (typeof message === "string") return message.trim();
  }
  return "";
}
function extractErrorHint(body) {
  const trimmed = body.trim();
  if (trimmed.length === 0) return "";
  try {
    const parsed = JSON.parse(trimmed);
    if (isRecord(parsed)) {
      for (const key of ["detail", "message", "error"]) {
        const hint = readHintValue(parsed[key]);
        if (hint.length > 0) return hint;
      }
      return trimmed.slice(0, 200).trim();
    }
    if (Array.isArray(parsed)) {
      const messages = [];
      for (let index = 0; index < Math.min(parsed.length, 5); index += 1) {
        const entry = parsed[index];
        if (!isRecord(entry)) continue;
        const messageValue = entry.msg ?? entry.message;
        const message = typeof messageValue === "string" ? messageValue.trim() : "";
        if (message.length === 0) continue;
        const loc = entry.loc;
        let location = "";
        if (Array.isArray(loc)) {
          location = loc.map((part) => String(part)).join(".");
        } else if (typeof loc === "string") {
          location = loc.trim();
        }
        messages.push(location.length > 0 ? `${location}: ${message}` : message);
      }
      return messages.length > 0 ? messages.join("; ") : trimmed.slice(0, 200).trim();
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
function handleBusinessError(response, data) {
  if (!isRecord(data)) return null;
  const errorValue = data.error;
  if (isRecord(errorValue)) {
    const rawCode = errorValue.code;
    const code = typeof rawCode === "string" || typeof rawCode === "number" && Number.isFinite(rawCode) ? rawCode : "API_ERROR";
    const hint = readHintValue(errorValue);
    const message = hint.length > 0 ? hint : "API error";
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
function parseTextFromResponse(data) {
  if (!isRecord(data)) return "";
  if (Object.prototype.hasOwnProperty.call(data, "text")) {
    const rawText = data.text;
    if (typeof rawText === "string") return rawText.trim();
    if (rawText !== null && rawText !== void 0) return String(rawText).trim();
    return "";
  }
  const transcripts = data.transcripts;
  if (!Array.isArray(transcripts)) return "";
  const lines = [];
  for (const item of transcripts) {
    if (!isRecord(item) || typeof item.text !== "string") continue;
    const text = item.text.trim();
    if (text.length > 0) lines.push(text);
  }
  return lines.join("\n").trim();
}
function buildStreamUrl(ctx, hotwords) {
  const params = [
    ["model_id", STREAM_MODEL],
    ["audio_format", "pcm_16000"],
    ["sample_rate", String(SAMPLE_RATE)],
    ["commit_strategy", "vad"]
  ];
  const language = normalizeLanguage(ctx.config.language);
  if (language.length > 0) {
    params.push(["language_code", language]);
  }
  for (const word of resolveLiveKeyterms(hotwords)) {
    params.push(["keyterms", word]);
  }
  const query = params.map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`).join("&");
  return `${WS_ENDPOINT}?${query}`;
}
var AUDIO_FRAME_TEMPLATE = JSON.stringify({
  message_type: "input_audio_chunk",
  audio_base_64: JSON_BASE64_PLACEHOLDER,
  commit: false,
  sample_rate: SAMPLE_RATE
});
var COMMIT_FRAME = JSON.stringify({
  message_type: "input_audio_chunk",
  audio_base_64: "",
  commit: true,
  sample_rate: SAMPLE_RATE
});
var plugin = {
  manifest: {
    id: "elevenlabs",
    name: localized("ElevenLabs", "ElevenLabs", "ElevenLabs", "ElevenLabs", "ElevenLabs"),
    description: localized(
      "ElevenLabs speech recognition (batch and realtime streaming).",
      "ElevenLabs 语音识别（批处理与实时流式）。",
      "ElevenLabs 語音辨識（批次與即時串流）。",
      "ElevenLabs 音声認識（バッチとリアルタイムストリーミング）。",
      "التعرّف على الكلام عبر ElevenLabs (معالجة دفعة وبث فوري)."
    ),
    version: "1.1.1",
    releaseNotes: localized(
      "Added structured recognition context handling for streaming previous_text (excluding after-cursor text) and explicit hotword/context manifest declarations.",
      "优化流式 previous_text 上下文提取（自动过滤光标后文）并补充热词与上下文条件声明。",
      "最佳化串流 previous_text 上下文擷取（自動過濾游標後文）並補充熱詞與上下文條件宣告。",
      "ストリーミングの previous_text 向け文脈抽出（カーソル後文を除外）およびホットワード・文脈条件宣言に対応しました。",
      "تم تحسين استخراج سياق previous_text للبث (مع استبعاد النص بعد المؤشر) وإضافة إعلانات الكلمات الساخنة والسياق."
    ),
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords", "context_prompt"],
    hotwords: {
      maxWords: 1e3
    },
    contextInput: {
      when: { field: "streamingEnabled", equals: true },
      maxChars: MAX_PREVIOUS_TEXT_CHARS
    },
    allowedDomains: ["api.elevenlabs.io"],
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: SAMPLE_RATE,
    streamFrameMs: 200,
    logRedaction: {
      sensitiveHeaders: ["xi-api-key"]
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: localized(
          "xi-api-key",
          "xi-api-key",
          "xi-api-key",
          "xi-api-key",
          "xi-api-key"
        )
      },
      {
        key: "language",
        type: "select",
        role: "language",
        required: true,
        defaultValue: "auto",
        options: LANGUAGE_OPTIONS,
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
        label: localized(
          "Streaming recognition",
          "流式识别",
          "串流識別",
          "ストリーミング認識",
          "التعرّف بالبث"
        ),
        explainer: {
          offDesc: localized(
            "Uses non-streaming transcription. Audio uploads after recording ends.",
            "使用非流式识别，录音结束后再上传处理。",
            "使用非串流識別，錄音結束後再上傳處理。",
            "非ストリーミング認識を使用します。録音終了後にアップロードして処理します。",
            "يستخدم نسخاً نصياً غير متدفق. يُرفع الصوت بعد انتهاء التسجيل."
          ),
          onDesc: localized(
            "Uses realtime streaming so you can see transcripts while speaking.",
            "使用流式识别，边说话边实时返回结果。",
            "使用串流識別，邊說話邊即時回傳結果。",
            "ストリーミング認識を使用し、話しながらリアルタイムで結果を受け取ります。",
            "يستخدم بثاً فورياً لعرض النص أثناء الكلام."
          )
        }
      },
      {
        key: "eleven_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#elevenlabs",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#elevenlabs",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#elevenlabs",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#elevenlabs"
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
      streamSampleRate: SAMPLE_RATE
    };
  },
  async recognize(audio, ctx) {
    const apiKey = String(ctx.config.apiKey ?? "").trim();
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure ElevenLabs API Key first",
          retryable: false
        }
      };
    }
    const response = await host.http.request({
      url: BATCH_ENDPOINT,
      method: "POST",
      headers: {
        "xi-api-key": apiKey
      },
      multipart: buildBatchMultipart(audio, ctx)
    });
    if (!response.ok) return httpFailure(response);
    const data = parseJson(response);
    const businessError = handleBusinessError(response, data);
    if (businessError) return businessError;
    return { text: parseTextFromResponse(data) };
  },
  createStreamSession(ctx, emitter) {
    let ws = null;
    const committedSegments = [];
    let currentDraft = "";
    let pendingTimestampText = null;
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
    function committedText() {
      let merged = "";
      for (const segment of committedSegments) {
        merged = joinTextSegments(merged, segment);
      }
      return merged;
    }
    function buildPreview() {
      const committed = committedText();
      if (currentDraft.trim().length === 0) return committed;
      return joinTextSegments(committed, currentDraft);
    }
    function appendCommittedSegment(rawText) {
      const text = rawText.trim();
      if (text.length > 0) committedSegments.push(text);
      currentDraft = "";
    }
    function settleCommittedSegment(rawText) {
      appendCommittedSegment(rawText);
      if (finishing) {
        const text = committedText();
        emitFinalOnce(text);
        closeClient(1e3, "stop");
        return;
      }
      const preview = committedText();
      if (preview.length > 0) emitter.emitPartial(preview);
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
      const messageType = typeof parsed.message_type === "string" ? parsed.message_type : "";
      if (messageType === "partial_transcript") {
        if (finishing) return;
        const draft = typeof parsed.text === "string" ? parsed.text : "";
        currentDraft = draft;
        if (draft.trim().length === 0) return;
        const preview = buildPreview();
        if (preview.length > 0) emitter.emitPartial(preview);
        return;
      }
      if (messageType === "committed_transcript" || messageType === "committed_transcript_with_timestamps") {
        const committed = typeof parsed.text === "string" ? parsed.text : "";
        const normalized = committed.trim();
        if (messageType === "committed_transcript_with_timestamps" && pendingTimestampText !== null && normalized === pendingTimestampText) {
          pendingTimestampText = null;
          return;
        }
        pendingTimestampText = messageType === "committed_transcript" ? normalized : null;
        settleCommittedSegment(committed);
        return;
      }
      if (messageType === "error" || messageType === "auth_error") {
        const rawError = parsed.error;
        const detail = typeof rawError === "string" && rawError.trim().length > 0 ? rawError.trim() : "unknown";
        emitErrorOnce(`ASR Error: ${detail}`, messageType);
        closeClient(1e3, "server_error");
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      ws = null;
      if (finishing) {
        emitFinalOnce(committedText());
        return;
      }
      const detail = message.trim().length > 0 ? message.trim() : "WebSocket connection failed";
      emitErrorOnce(detail, "WEBSOCKET_CONNECT_FAILED");
    }
    function handleSocketClose(_code, reason) {
      ws = null;
      if (terminal || canceled) return;
      if (finishing) {
        emitFinalOnce(committedText());
        return;
      }
      const trimmedReason = reason.trim();
      emitErrorOnce(
        trimmedReason.length > 0 ? `WebSocket closed before final result: ${trimmedReason}` : "WebSocket closed before final result",
        "closed_without_final"
      );
    }
    return {
      async start() {
        if (terminal || canceled) return;
        const apiKey = String(ctx.config.apiKey ?? "").trim();
        if (!apiKey) {
          emitErrorOnce("Please configure ElevenLabs API Key first", "MISSING_API_KEY");
          return;
        }
        const liveHotwords = collectHotwords(ctx, true);
        const contextText = resolvePreviousText(ctx);
        let client;
        try {
          client = await host.ws.connect({
            url: buildStreamUrl(ctx, liveHotwords),
            headers: {
              "xi-api-key": apiKey
            },
            audioTransport: {
              type: "json_base64",
              templateJson: AUDIO_FRAME_TEMPLATE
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
          const firstAudioChunk = buildFirstAudioChunk(liveHotwords, contextText);
          if (firstAudioChunk !== null) client.sendText(firstAudioChunk);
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
        finishPromise = new Promise((resolve) => {
          finishResolver = resolve;
        });
        try {
          client.sendText(COMMIT_FRAME);
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "finish_error");
          return finishPromise;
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
var index_default = plugin;
export {
  index_default as default
};
