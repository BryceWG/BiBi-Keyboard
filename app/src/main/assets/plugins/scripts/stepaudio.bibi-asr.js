// plugins/stepaudio/index.ts
var PAYGO_BATCH_ENDPOINT = "https://api.stepfun.com/v1/audio/asr/sse";
var CODING_PLAN_BATCH_ENDPOINT = "https://api.stepfun.com/step_plan/v1/audio/asr/sse";
var PAYGO_STREAM_ENDPOINT = "wss://api.stepfun.com/v1/realtime/asr/stream";
var CODING_PLAN_STREAM_ENDPOINT = "wss://api.stepfun.com/step_plan/v1/realtime/asr/stream";
var DEFAULT_MODEL = "stepaudio-2.5-asr";
var STREAM_MODEL = "stepaudio-2.5-asr-stream";
var SAMPLE_RATE = 16e3;
var BASE64_PLACEHOLDER = "{{base64}}";
var API_KEY_FIELD_BY_PRESET = {
  paygo: "apiKeyPaygo",
  coding_plan: "apiKeyCodingPlan",
  custom: "apiKeyCustom"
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
function resolvePreset(ctx) {
  const preset = String(ctx.config.endpointPreset ?? "").trim();
  return preset === "coding_plan" || preset === "custom" ? preset : "paygo";
}
function resolveBatchEndpoint(ctx) {
  const preset = resolvePreset(ctx);
  if (preset === "coding_plan") return CODING_PLAN_BATCH_ENDPOINT;
  if (preset === "custom") return String(ctx.config.endpoint ?? "").trim();
  return PAYGO_BATCH_ENDPOINT;
}
function resolveStreamEndpoint(ctx) {
  const preset = resolvePreset(ctx);
  if (preset === "coding_plan") return CODING_PLAN_STREAM_ENDPOINT;
  if (preset === "custom") return String(ctx.config.streamEndpoint ?? "").trim();
  return PAYGO_STREAM_ENDPOINT;
}
function resolveModel(ctx) {
  const model = String(ctx.config.model ?? "").trim();
  return model.length > 0 ? model : DEFAULT_MODEL;
}
function resolveApiKey(ctx) {
  const field = API_KEY_FIELD_BY_PRESET[resolvePreset(ctx)];
  if (!field) return "";
  return String(ctx.config[field] ?? "").trim();
}
function resolveLanguage(ctx) {
  const language = String(ctx.config.language ?? "").trim();
  if (language.length === 0 || language.toLowerCase() === "auto") return "";
  return language;
}
function resolveUseItn(ctx) {
  return ctx.config.useItn !== false;
}
function readDirectText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
function extractText(data, key) {
  const direct = readDirectText(data[key]);
  if (direct.trim().length > 0) return direct;
  const nested = data[key];
  if (isRecord(nested)) {
    const text = readDirectText(nested.text);
    if (text.trim().length > 0) return text;
    const content = readDirectText(nested.content);
    if (content.trim().length > 0) return content;
  }
  return "";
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
          const message2 = readDirectText(error.message);
          if (message2.trim().length > 0) return message2.trim();
          const text = readDirectText(error.text);
          if (text.trim().length > 0) return text.trim();
          const content = readDirectText(error.content);
          if (content.trim().length > 0) return content.trim();
        }
      }
      const message = readDirectText(parsed.message);
      if (message.trim().length > 0) return message.trim();
      return trimmed.slice(0, 200).trim();
    }
    if (Array.isArray(parsed)) {
      const first = parsed[0];
      if (isRecord(first)) {
        const message = readDirectText(first.message);
        if (message.trim().length > 0) return message.trim();
      }
      return trimmed.slice(0, 200).trim();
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
function appendSseDataText(out, event, data) {
  try {
    const parsed = JSON.parse(data);
    if (!isRecord(parsed)) {
      throw new Error("SSE data is not a JSON object");
    }
    const rawType = parsed.type;
    const type = typeof rawType === "string" ? rawType : event;
    const delta = extractText(parsed, "delta");
    const text = extractText(parsed, "text");
    const isDelta = event === "transcript.text.delta" || type === "transcript.text.delta";
    const isDone = event === "transcript.text.done" || type === "transcript.text.done";
    if (isDelta) {
      out.push(delta.trim().length > 0 ? delta : text);
      return;
    }
    if (isDone) {
      if (out.join("").trim().length === 0 && text.trim().length > 0) out.push(text);
      return;
    }
    if (delta.trim().length > 0) {
      out.push(delta);
    } else if (out.join("").trim().length === 0 && text.trim().length > 0) {
      out.push(text);
    }
  } catch (_) {
    if (event === "transcript.text.delta") out.push(data);
  }
}
function normalizeSseErrorCode(raw) {
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  if (typeof raw === "string" && raw.trim().length > 0) return raw.trim().slice(0, 64);
  return "API_ERROR";
}
function detectSseBusinessError(event, data) {
  const eventName = event.trim().toLowerCase();
  const raw = data.trim();
  if (raw.length === 0) {
    return eventName === "error" ? { code: "API_ERROR", message: "StepAudio SSE error" } : null;
  }
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch (_) {
    return eventName === "error" ? { code: "API_ERROR", message: raw.slice(0, 200) } : null;
  }
  if (!isRecord(parsed)) {
    return eventName === "error" ? { code: "API_ERROR", message: raw.slice(0, 200) } : null;
  }
  const type = readDirectText(parsed.type).trim().toLowerCase();
  const isErrorEvent = eventName === "error" || type === "error";
  const rawError = parsed.error;
  if (rawError !== void 0 && rawError !== null) {
    let code = normalizeSseErrorCode(parsed.code);
    let message = "";
    if (typeof rawError === "string") {
      message = rawError.trim();
    } else if (isRecord(rawError)) {
      code = normalizeSseErrorCode(rawError.code ?? parsed.code);
      message = readDirectText(rawError.message).trim() || readDirectText(rawError.text).trim() || readDirectText(rawError.content).trim();
    }
    if (message.length === 0) {
      message = readDirectText(parsed.message).trim() || "StepAudio SSE error";
    }
    return { code, message: message.slice(0, 200) };
  }
  if (isErrorEvent) {
    const code = normalizeSseErrorCode(parsed.code ?? parsed.error_code);
    const message = readDirectText(parsed.message).trim() || readDirectText(parsed.msg).trim() || readDirectText(parsed.detail).trim() || "StepAudio SSE error";
    return { code, message: message.slice(0, 200) };
  }
  return null;
}
function parseSseText(body) {
  if (body.trim().length === 0) return { text: "", error: null };
  const out = [];
  let currentEvent = "";
  let dataLines = [];
  let businessError = null;
  let sawSseField = false;
  function flush() {
    const event = currentEvent;
    const lines2 = dataLines;
    currentEvent = "";
    dataLines = [];
    if (lines2.length === 0) {
      if (businessError === null && event.trim().toLowerCase() === "error") {
        businessError = detectSseBusinessError(event, "");
      }
      return;
    }
    const data = lines2.join("\n").trim();
    if (data.length === 0 || data === "[DONE]") return;
    if (businessError === null) {
      const detected = detectSseBusinessError(event, data);
      if (detected !== null) {
        businessError = detected;
        return;
      }
    }
    appendSseDataText(out, event, data);
  }
  const lines = body.split(/\r\n|\n|\r/);
  for (const rawLine of lines) {
    const line = rawLine.trimEnd();
    if (line.length === 0) {
      flush();
    } else if (line.startsWith("event:")) {
      sawSseField = true;
      currentEvent = line.slice("event:".length).trim();
    } else if (line.startsWith("data:")) {
      sawSseField = true;
      dataLines.push(line.slice("data:".length).trim());
    }
  }
  flush();
  if (businessError === null && !sawSseField) {
    const detected = detectSseBusinessError("", body.trim());
    if (detected !== null) businessError = detected;
  }
  return { text: out.join("").trim(), error: businessError };
}
function buildBatchHotwords(ctx) {
  const seen = /* @__PURE__ */ new Set();
  const hotwords = [];
  for (const { word } of ctx.hotwords) {
    const term = word.replace(/\n/g, " ").replace(/\r/g, " ").trim().replace(/\s+/g, " ");
    if (!term || term.length > 120) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    hotwords.push(term);
  }
  return hotwords;
}
function buildStreamHotwords(ctx) {
  const seen = /* @__PURE__ */ new Set();
  const hotwords = [];
  for (const { word } of ctx.hotwords) {
    const term = word.trim();
    if (!term) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    hotwords.push(term);
  }
  return hotwords;
}
function buildTranscription(ctx, model, hotwords) {
  const transcription = {
    model,
    enable_itn: resolveUseItn(ctx)
  };
  const language = resolveLanguage(ctx);
  if (language.length > 0) transcription.language = language;
  if (hotwords.length > 0) transcription.hotwords = hotwords;
  return transcription;
}
function buildAudioFormat(audio) {
  if (audio.format === "ogg_opus_16k") {
    return {
      type: "ogg",
      codec: "opus",
      rate: SAMPLE_RATE,
      channel: 1
    };
  }
  return {
    type: "pcm",
    codec: "pcm_s16le",
    rate: SAMPLE_RATE,
    bits: 16,
    channel: 1
  };
}
function buildStreamSessionConfig(ctx) {
  const transcription = buildTranscription(ctx, STREAM_MODEL, buildStreamHotwords(ctx));
  transcription.full_rerun_on_commit = true;
  return {
    audio: {
      input: {
        format: {
          type: "pcm",
          codec: "pcm_s16le",
          rate: SAMPLE_RATE,
          bits: 16,
          channel: 1
        },
        transcription
      }
    }
  };
}
var plugin = {
  manifest: {
    id: "stepaudio",
    legacyIds: ["step_audio", "stepfun"],
    name: localized("StepAudio", "StepAudio", "StepAudio", "StepAudio", "StepAudio"),
    description: localized(
      "StepFun StepAudio speech recognition (batch SSE and realtime streaming).",
      "阶跃星辰 StepAudio 语音识别（批处理 SSE 与实时流式）。",
      "階躍星辰 StepAudio 語音辨識（批次 SSE 與即時串流）。",
      "StepFun StepAudio 音声認識（バッチ SSE とリアルタイムストリーミング）。",
      "التعرّف على الكلام عبر StepFun StepAudio (دفعة SSE وبث فوري)."
    ),
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "chinese_dialect", "accurate"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords"],
    allowedDomains: ["api.stepfun.com"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "pcm_16k_mono",
    streamSampleRate: SAMPLE_RATE,
    streamFrameMs: 100,
    logRedaction: {
      sensitiveHeaders: ["authorization"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "model", equals: "stepaudio-2.5-asr-stream" },
          mode: "replay_stream"
        }
      ],
      defaultMode: "direct_file"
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
            value: "paygo",
            label: localized(
              "Pay-as-you-go",
              "按量付费",
              "按量付費",
              "従量課金",
              "الدفع حسب الاستخدام"
            )
          },
          {
            value: "coding_plan",
            label: localized("Coding Plan", "Coding Plan", "Coding Plan", "Coding Plan", "Coding Plan")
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
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: PAYGO_BATCH_ENDPOINT,
        visibleWhen: { field: "endpointPreset", equals: "custom" },
        label: localized(
          "StepAudio Endpoint",
          "StepAudio Endpoint",
          "StepAudio Endpoint",
          "StepAudio Endpoint",
          "نقطة نهاية StepAudio"
        )
      },
      {
        key: "streamEndpoint",
        type: "text",
        role: "endpoint",
        defaultValue: "",
        visibleWhen: { field: "endpointPreset", equals: "custom" },
        placeholder: localized(
          "wss://api.stepfun.com/v1/realtime/asr/stream",
          "wss://api.stepfun.com/v1/realtime/asr/stream",
          "wss://api.stepfun.com/v1/realtime/asr/stream",
          "wss://api.stepfun.com/v1/realtime/asr/stream",
          "wss://api.stepfun.com/v1/realtime/asr/stream"
        ),
        label: localized(
          "StepAudio (wss://)",
          "StepAudio（wss://）",
          "StepAudio（wss://）",
          "StepAudio（wss://）",
          "StepAudio (wss://)"
        )
      },
      {
        key: "apiKeyPaygo",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "paygo" },
        label: localized(
          "StepFun API Key",
          "阶跃星辰 API Key",
          "階躍星辰 API Key",
          "StepFun APIキー",
          "مفتاح StepFun API"
        )
      },
      {
        key: "apiKeyCodingPlan",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "coding_plan" },
        label: localized(
          "StepFun API Key",
          "阶跃星辰 API Key",
          "階躍星辰 API Key",
          "StepFun APIキー",
          "مفتاح StepFun API"
        )
      },
      {
        key: "apiKeyCustom",
        type: "secret",
        role: "credential",
        required: true,
        visibleWhen: { field: "endpointPreset", equals: "custom" },
        label: localized(
          "StepFun API Key",
          "阶跃星辰 API Key",
          "階躍星辰 API Key",
          "StepFun APIキー",
          "مفتاح StepFun API"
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
          {
            value: DEFAULT_MODEL,
            label: localized(
              "stepaudio-2.5-asr (Non-streaming)",
              "stepaudio-2.5-asr（非流式）",
              "stepaudio-2.5-asr（非串流）",
              "stepaudio-2.5-asr（非ストリーミング）",
              "stepaudio-2.5-asr (غير متدفق)"
            )
          },
          {
            value: "stepaudio-3-asr-max",
            label: localized(
              "stepaudio-3-asr-max (Non-streaming)",
              "stepaudio-3-asr-max（非流式）",
              "stepaudio-3-asr-max（非串流）",
              "stepaudio-3-asr-max（非ストリーミング）",
              "stepaudio-3-asr-max (غير متدفق)"
            )
          },
          {
            value: STREAM_MODEL,
            label: localized(
              "stepaudio-2.5-asr-stream (Streaming)",
              "stepaudio-2.5-asr-stream（流式）",
              "stepaudio-2.5-asr-stream（串流）",
              "stepaudio-2.5-asr-stream（ストリーミング）",
              "stepaudio-2.5-asr-stream (بث)"
            )
          }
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
        defaultValue: "zh",
        options: [
          {
            value: "zh",
            label: localized("Chinese", "中文", "中文", "中国語", "الصينية")
          },
          {
            value: "en",
            label: localized("English", "英文", "英文", "英語", "الإنجليزية")
          },
          {
            value: "auto",
            label: localized("Auto", "自动", "自動", "自動", "تلقائي")
          }
        ],
        label: localized(
          "Recognition language",
          "识别语言",
          "辨識語言",
          "認識言語",
          "لغة التعرّف"
        )
      },
      {
        key: "useItn",
        type: "switch",
        role: "runtime_option",
        defaultValue: true,
        explainer: {
          offDesc: localized(
            "Keeps spoken forms, such as “one thousand two hundred thirty-four”.",
            "保留口语写法，例如“一千二百三十四”。",
            "保留口語寫法，例如「一千二百三十四」。",
            "話し言葉の表記をそのまま残します（例：「千二百三十四」）。",
            "يحافظ على الصيغة المنطوقة، مثل «ألف ومئتان وأربعة وثلاثون»."
          ),
          onDesc: localized(
            "Converts supported Chinese numbers, dates, and times to common written forms, such as “1234”.",
            "自动把支持的中文数字、日期和时间改成常用书面写法，例如将“一千二百三十四”写成“1234”。",
            "自動把支援的中文數字、日期和時間改成常用書面寫法，例如將「一千二百三十四」寫成「1234」。",
            "対応する中国語の数字・日付・時刻を一般的な表記に変換します（例：「1234」）。",
            "يحوّل الأرقام والتواريخ والأوقات الصينية المدعومة إلى صيغة مكتوبة شائعة، مثل «1234»."
          )
        },
        label: localized(
          "Enable ITN (smart number recognition)",
          "启用 ITN（数字智能识别）",
          "啟用 ITN（數字智慧識別）",
          "ITN を有効にする（数字のスマート認識）",
          "تفعيل ITN (التعرّف الذكي على الأرقام)"
        )
      },
      {
        key: "stepaudio_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#stepaudio",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#stepaudio",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#stepaudio",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#stepaudio"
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
    return resolveModel(ctx) === STREAM_MODEL ? "streaming" : "batch";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "pcm_16k_mono",
      compressedBatchFormat: "ogg_opus_16k",
      streamSampleRate: SAMPLE_RATE
    };
  },
  async recognize(audio, ctx) {
    const apiKey = resolveApiKey(ctx);
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure StepFun API Key first",
          retryable: false
        }
      };
    }
    const endpoint = resolveBatchEndpoint(ctx);
    if (!endpoint) {
      return {
        error: {
          code: "MISSING_ENDPOINT",
          message: "Please configure StepAudio endpoint first",
          retryable: false
        }
      };
    }
    const model = resolveModel(ctx);
    const body = {
      audio: {
        data: host.crypto.base64Encode(audio),
        input: {
          transcription: buildTranscription(ctx, model, buildBatchHotwords(ctx)),
          format: buildAudioFormat(audio)
        }
      }
    };
    const response = await host.http.request({
      url: endpoint,
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        Accept: "text/event-stream"
      },
      jsonBody: body
    });
    if (!response.ok) return httpFailure(response);
    const sse = parseSseText(response.text);
    if (sse.error !== null) {
      try {
        host.http.markBusinessError(response.requestId, sse.error.code, sse.error.message);
      } catch (_) {
      }
      return {
        error: {
          code: sse.error.code,
          message: sse.error.message,
          retryable: false
        }
      };
    }
    return { text: sse.text };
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
    function settleFinish() {
      const resolve = finishResolver;
      finishResolver = null;
      if (resolve) resolve();
    }
    function emitFinalOnce(text) {
      if (terminal || canceled) return;
      terminal = true;
      try {
        emitter.emitFinal(text);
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
    function failInvalidEvent() {
      emitErrorOnce("ASR Error: invalid_event", "invalid_event");
      closeClient(1e3, "invalid_event");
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
        client.sendText(JSON.stringify({
          event_id: host.crypto.uuid(),
          type: "input_audio_buffer.commit"
        }));
      } catch (_) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        closeClient(1e3, "finish_error");
      }
    }
    function complete(text) {
      if (terminal || canceled) return;
      const client = ws;
      if (client) {
        try {
          client.noteResponse("transcription.completed");
        } catch (_) {
        }
      }
      emitFinalOnce(text.trim());
      closeClient(1e3, "final");
    }
    function handleTextMessage(raw) {
      if (terminal || canceled) return;
      let parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (_) {
        failInvalidEvent();
        return;
      }
      if (!isRecord(parsed) || typeof parsed.type !== "string") {
        failInvalidEvent();
        return;
      }
      switch (parsed.type) {
        case "session.updated": {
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
        case "conversation.item.input_audio_transcription.delta": {
          if (finishing) return;
          const preview = readDirectText(parsed.text) + readDirectText(parsed.stash);
          if (preview.trim().length > 0) emitter.emitPartial(preview);
          return;
        }
        case "conversation.item.input_audio_transcription.completed": {
          if (!committed) return;
          if (typeof parsed.transcript !== "string") {
            failInvalidEvent();
            return;
          }
          complete(parsed.transcript);
          return;
        }
        case "error": {
          const errorValue = parsed.error;
          const detail = isRecord(errorValue) ? readDirectText(errorValue.message).trim() : "";
          emitErrorOnce(detail.length > 0 ? `ASR Error: ${detail}` : "ASR Error", "server_error");
          closeClient(1e3, "server_error");
          return;
        }
        default:
          return;
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      ws = null;
      const detail = message.trim().length > 0 ? message.trim() : "WebSocket connection failed";
      emitErrorOnce(detail, "WEBSOCKET_CONNECT_FAILED");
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
        const apiKey = resolveApiKey(ctx);
        if (!apiKey) {
          emitErrorOnce("Please configure StepFun API Key first", "MISSING_API_KEY");
          return;
        }
        const endpoint = resolveStreamEndpoint(ctx);
        if (!endpoint) {
          emitErrorOnce("Please configure StepAudio stream endpoint first", "MISSING_ENDPOINT");
          return;
        }
        if (!/^wss?:\/\//i.test(endpoint)) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          return;
        }
        const appendTemplate = JSON.stringify({
          event_id: "{{eventId}}",
          type: "input_audio_buffer.append",
          audio: BASE64_PLACEHOLDER
        });
        let client;
        try {
          client = await host.ws.connect({
            url: endpoint,
            headers: {
              Authorization: `Bearer ${apiKey}`
            },
            audioTransport: {
              type: "json_base64",
              templateJson: appendTemplate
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
          client.sendText(JSON.stringify({
            event_id: host.crypto.uuid(),
            type: "session.update",
            session: buildStreamSessionConfig(ctx)
          }));
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "config_error");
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
