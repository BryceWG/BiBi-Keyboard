// plugins/openrouter/index.ts
var DEFAULT_ENDPOINT = "https://openrouter.ai/api/v1/audio/transcriptions";
var DEFAULT_BATCH_MODEL = "qwen/qwen3-asr-flash-2026-02-10";
var DEFAULT_REALTIME_MODEL = "inworld/inworld-stt-1.5-realtime";
var REALTIME_SAMPLE_RATE = 24e3;
var REALTIME_READY_FALLBACK_MS = 1200;
var REALTIME_FINISH_WAIT_MS = 4500;
var BASE64_PLACEHOLDER = "{{base64}}";
var APPEND_AUDIO_TEMPLATE = JSON.stringify({
  type: "input_audio_buffer.append",
  audio: BASE64_PLACEHOLDER
});
var COMMIT_MESSAGE = JSON.stringify({ type: "input_audio_buffer.commit" });
function l(en, zhCN, zhTW, ja, ar) {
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
function readText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
function readTrimmed(record, key) {
  return readText(record[key]).trim();
}
function resolveApiKey(ctx) {
  return String(ctx.config.apiKey ?? "").trim().replace(/^Bearer\s+/i, "").trim();
}
function isStreamingEnabled(ctx) {
  return ctx.config.streamingEnabled === true;
}
function resolveBatchModel(ctx) {
  const model = String(ctx.config.model ?? "").trim();
  return model.length > 0 ? model : DEFAULT_BATCH_MODEL;
}
function resolveRealtimeModel(ctx) {
  const model = String(ctx.config.realtimeModel ?? "").trim();
  return model.length > 0 ? model : DEFAULT_REALTIME_MODEL;
}
function buildRealtimeWsUrl(ctx) {
  const rawEndpoint = String(ctx.config.endpoint ?? "").trim() || DEFAULT_ENDPOINT;
  const match = /^(https?):\/\/([^/?#]+)/i.exec(rawEndpoint);
  if (!match) return null;
  const scheme = match[1].toLowerCase() === "http" ? "ws" : "wss";
  const authority = match[2];
  const model = resolveRealtimeModel(ctx);
  return `${scheme}://${authority}/api/alpha/realtime?model=${encodeURIComponent(model)}`;
}
function buildSessionUpdate(model) {
  return JSON.stringify({
    type: "session.update",
    session: {
      type: "transcription",
      audio: {
        input: {
          format: {
            type: "audio/pcm",
            rate: REALTIME_SAMPLE_RATE
          },
          transcription: {
            model
          },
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
var plugin = {
  manifest: {
    id: "openrouter",
    legacyIds: ["open_router"],
    name: l("OpenRouter", "OpenRouter", "OpenRouter", "OpenRouter", "OpenRouter"),
    description: l(
      "OpenRouter speech recognition (HTTP transcription and Alpha Realtime WebSocket streaming).",
      "OpenRouter 语音识别（支持 HTTP 文件转写与 Alpha Realtime WebSocket 实时流式）。",
      "OpenRouter 語音辨識（支援 HTTP 檔案轉寫與 Alpha Realtime WebSocket 即時串流）。",
      "OpenRouter 音声認識（HTTP ファイル文字起こしと Alpha Realtime WebSocket ストリーミング対応）。",
      "التعرّف على الكلام عبر OpenRouter (نسخ HTTP والبث الفوري عبر Alpha Realtime WebSocket)."
    ),
    releaseNotes: l(
      "Added OpenRouter Alpha Realtime streaming speech recognition (including inworld/inworld-stt-1.5-realtime).",
      "新增 OpenRouter Alpha Realtime 实时流式识别支持（默认 inworld/inworld-stt-1.5-realtime 等实时模型）。",
      "新增 OpenRouter Alpha Realtime 即時串流辨識支援（預設 inworld/inworld-stt-1.5-realtime 等即時模型）。",
      "OpenRouter Alpha Realtime によるリアルタイムストリーミング認識（デフォルトは inworld/inworld-stt-1.5-realtime など）を追加しました。",
      "إضافة التعرّف الفوري عبر OpenRouter Alpha Realtime (بما في ذلك inworld/inworld-stt-1.5-realtime افتراضياً وطرازات فورية أخرى)."
    ),
    updateUrl: "https://brycewg.github.io/BiBi-Keyboard-Plugins/plugins/openrouter.bibi-asr.js",
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "custom"],
    capabilities: ["batch", "streaming", "backup_candidate"],
    allowedDomains: ["openrouter.ai"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: REALTIME_SAMPLE_RATE,
    streamFrameMs: 200,
    logRedaction: {
      sensitiveHeaders: ["authorization"],
      redactErrorBody: true
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "streamingEnabled", equals: true },
          mode: "replay_stream"
        }
      ],
      defaultMode: "direct_file"
    },
    configSchema: [
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        required: true,
        label: l(
          "OpenRouter API Key",
          "OpenRouter API Key",
          "OpenRouter API Key",
          "OpenRouter API Key",
          "مفتاح OpenRouter API"
        )
      },
      {
        key: "streamingEnabled",
        type: "switch",
        role: "streaming_toggle",
        defaultValue: false,
        label: l(
          "Realtime Streaming (Alpha)",
          "开启实时流式识别（Alpha）",
          "開啟即時串流辨識（Alpha）",
          "リアルタイムストリーミング（Alpha）",
          "البث الفوري (Alpha)"
        ),
        explainer: {
          title: l(
            "OpenRouter Realtime API (Alpha)",
            "OpenRouter Realtime 实时流式（内测）",
            "OpenRouter Realtime 即時串流（內測）",
            "OpenRouter Realtime API（Alpha）",
            "واجهة OpenRouter Realtime (Alpha)"
          ),
          offDesc: l(
            "Use HTTP file transcription (/api/v1/audio/transcriptions) after recording finishes.",
            "关闭时使用 HTTP 文件转写接口（/api/v1/audio/transcriptions），停录后一次性上传识别。",
            "關閉時使用 HTTP 檔案轉寫介面（/api/v1/audio/transcriptions），停錄後一次上傳辨識。",
            "オフ時は HTTP ファイル文字起こし（/api/v1/audio/transcriptions）を使用します。",
            "عند الإيقاف يُستخدم نسخ الملفات عبر HTTP بعد انتهاء التسجيل."
          ),
          onDesc: l(
            "Stream PCM audio in real time via wss://openrouter.ai/api/alpha/realtime using supported realtime STT models.",
            "开启后通过 wss://openrouter.ai/api/alpha/realtime 实时推送音频流，支持 Inworld STT 1.5 等实时转写模型。",
            "開啟後透過 wss://openrouter.ai/api/alpha/realtime 即時推送音訊串流，支援 Inworld STT 1.5 等即時轉寫模型。",
            "オン時は wss://openrouter.ai/api/alpha/realtime 経由でリアルタイム音声認識を行います。",
            "عند التفعيل يتم بث الصوت فورياً عبر wss://openrouter.ai/api/alpha/realtime."
          )
        }
      },
      {
        key: "realtimeModel",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_REALTIME_MODEL,
        allowCustom: true,
        visibleWhen: { field: "streamingEnabled", equals: true },
        options: [
          {
            value: "inworld/inworld-stt-1.5-realtime",
            label: "inworld/inworld-stt-1.5-realtime"
          },
          {
            value: "inworld/inworld-stt-1.5-realtime:free",
            label: "inworld/inworld-stt-1.5-realtime:free"
          },
          {
            value: "elevenlabs/scribe-v2-realtime",
            label: "elevenlabs/scribe-v2-realtime"
          },
          {
            value: "openai/gpt-4o-transcribe",
            label: "openai/gpt-4o-transcribe"
          },
          {
            value: "openai/gpt-4o-mini-transcribe",
            label: "openai/gpt-4o-mini-transcribe"
          }
        ],
        label: l(
          "Realtime Model",
          "实时流式模型",
          "即時串流模型",
          "リアルタイムモデル",
          "نموذج البث الفوري"
        )
      },
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        defaultValue: DEFAULT_ENDPOINT,
        visibleWhen: { field: "streamingEnabled", notEquals: true },
        label: l(
          "ASR Endpoint(../transcriptions)",
          "ASR Endpoint(../transcriptions)",
          "ASR Endpoint(../transcriptions)",
          "ASR Endpoint(../transcriptions)",
          "نقطة نهاية ASR (../transcriptions)"
        )
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_BATCH_MODEL,
        allowCustom: true,
        visibleWhen: { field: "streamingEnabled", notEquals: true },
        options: [
          { value: DEFAULT_BATCH_MODEL, label: DEFAULT_BATCH_MODEL }
        ],
        label: l(
          "Recognition model",
          "识别模型",
          "辨識模型",
          "認識モデル",
          "نموذج التعرّف"
        )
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
        label: l(
          "View Configuration Guide",
          "去查看配置教程",
          "去查看配置教學",
          "設定ガイドを表示",
          "عرض دليل الإعداد"
        )
      }
    ]
  },
  resolveMode(ctx) {
    return isStreamingEnabled(ctx) ? "streaming" : "batch";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      streamSampleRate: REALTIME_SAMPLE_RATE
    };
  },
  async recognize(audio, ctx) {
    const apiKey = resolveApiKey(ctx);
    if (!apiKey) {
      return {
        error: {
          code: "MISSING_API_KEY",
          message: "Please configure OpenRouter API Key first",
          retryable: false
        }
      };
    }
    const endpoint = String(ctx.config.endpoint ?? "").trim() || DEFAULT_ENDPOINT;
    const model = resolveBatchModel(ctx);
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
      },
      logModel: model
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
    if (!isRecord(data)) {
      return { text: "" };
    }
    const text = typeof data.text === "string" ? data.text.trim() : "";
    if (text.length > 0) return { text };
    const outputText = typeof data.output_text === "string" ? data.output_text.trim() : "";
    return { text: outputText };
  },
  createStreamSession(ctx, emitter) {
    let ws = null;
    let terminal = false;
    let canceled = false;
    let finishing = false;
    let sessionReady = false;
    let committed = false;
    let hasReceivedFinalSegment = false;
    let finishResolver = null;
    let finishPromise = null;
    let finalCommitItemId = null;
    const committedOrder = [];
    const committedPrev = /* @__PURE__ */ new Map();
    const committedTranscript = /* @__PURE__ */ new Map();
    const inProgressDelta = /* @__PURE__ */ new Map();
    const completedItems = /* @__PURE__ */ new Set();
    let looseCommittedText = "";
    let looseInterimText = "";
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
    function markAudioReady() {
      if (sessionReady || terminal || canceled) return;
      const client = ws;
      if (!client) return;
      sessionReady = true;
      try {
        client.setAudioReady(true);
      } catch (_) {
        emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
        closeClient(1e3, "config_error");
        return;
      }
      if (finishing && !committed) sendCommit();
    }
    function recordCommittedItem(itemId, previousItemId) {
      if (committedPrev.has(itemId)) return;
      committedPrev.set(itemId, previousItemId);
      if (committedOrder.length === 0 || !previousItemId) {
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
        const piece = stable.trim().length > 0 && delta.trim().length > 0 ? mergeWithOverlapDedup(stable, delta) : stable.trim().length > 0 ? stable : delta;
        const trimmed = piece.trim();
        if (!trimmed) continue;
        if (combined.length > 0 && !/\s$/.test(combined)) combined += " ";
        combined += trimmed;
      }
      if (combined.length === 0 && inProgressDelta.size > 0) {
        for (const delta of inProgressDelta.values()) {
          const trimmed = delta.trim();
          if (!trimmed) continue;
          if (combined.length > 0 && !/\s$/.test(combined)) combined += " ";
          combined += trimmed;
        }
      }
      if (combined.length === 0) {
        const base = looseCommittedText.trim();
        const interim = looseInterimText.trim();
        if (base && interim) {
          combined = `${base} ${interim}`;
        } else {
          combined = base || interim;
        }
      }
      return combined.trim();
    }
    function emitPartialIfNeeded() {
      if (terminal || canceled || finishing) return;
      const preview = buildPreviewText();
      if (!preview) return;
      try {
        emitter.emitPartial(preview);
      } catch (_) {
      }
    }
    function finalizeFromPreview() {
      if (terminal || canceled) return;
      emitFinalOnce(buildPreviewText());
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
      if (Object.prototype.hasOwnProperty.call(parsed, "error") || parsed.type === "error") {
        const errorValue = parsed.error;
        let detail = "";
        if (isRecord(errorValue)) {
          detail = readText(errorValue.message).trim();
        } else if (typeof errorValue === "string") {
          detail = errorValue.trim();
        }
        if (!detail) detail = readText(parsed.message).trim();
        const lower = detail.toLowerCase();
        const commitBufferTooSmall = lower.indexOf("error committing input audio buffer") >= 0 && lower.indexOf("buffer too small") >= 0;
        if (commitBufferTooSmall && finishing) {
          finalizeFromPreview();
          return;
        }
        if (!sessionReady && lower.indexOf("session.update") >= 0) {
          markAudioReady();
          return;
        }
        emitErrorOnce(detail ? `OpenRouter Realtime: ${detail}` : "OpenRouter Realtime error", "server_error");
        closeClient(1e3, "server_error");
        return;
      }
      const type = readText(parsed.type);
      if (type === "session.created") {
        void host.sleep(REALTIME_READY_FALLBACK_MS).then(() => {
          if (!sessionReady && !terminal && !canceled) markAudioReady();
        });
        return;
      }
      if (type === "session.updated") {
        markAudioReady();
        return;
      }
      if (type === "input_audio_buffer.committed") {
        const itemId = readTrimmed(parsed, "item_id");
        const previousRaw = readTrimmed(parsed, "previous_item_id");
        if (itemId) {
          recordCommittedItem(itemId, previousRaw || null);
          if (finishing) finalCommitItemId = itemId;
        }
        return;
      }
      if (type === "conversation.item.input_audio_transcription.delta") {
        const itemId = readTrimmed(parsed, "item_id");
        const delta = readText(parsed.delta);
        if (itemId && delta) {
          if (!committedPrev.has(itemId)) recordCommittedItem(itemId, null);
          inProgressDelta.set(itemId, (inProgressDelta.get(itemId) ?? "") + delta);
          emitPartialIfNeeded();
        }
        return;
      }
      if (type === "conversation.item.input_audio_transcription.completed") {
        const itemId = readTrimmed(parsed, "item_id");
        const transcript = readTrimmed(parsed, "transcript");
        if (!itemId) return;
        if (!committedPrev.has(itemId)) recordCommittedItem(itemId, null);
        if (transcript) committedTranscript.set(itemId, transcript);
        completedItems.add(itemId);
        inProgressDelta.delete(itemId);
        hasReceivedFinalSegment = true;
        emitPartialIfNeeded();
        if (finishing) {
          if (finalCommitItemId === null && committed) finalCommitItemId = itemId;
          finalizeWhenCommittedCompleted();
        }
        return;
      }
      if (type === "partial_transcript" || type === "transcript.delta" || type === "transcript.partial") {
        const text = readTrimmed(parsed, "text") || readTrimmed(parsed, "transcript") || readTrimmed(parsed, "delta");
        if (text) {
          looseInterimText = text;
          emitPartialIfNeeded();
        }
        return;
      }
      if (type === "committed_transcript" || type === "transcript.final" || type === "transcript.completed") {
        const text = readTrimmed(parsed, "text") || readTrimmed(parsed, "transcript");
        if (text) {
          looseCommittedText = looseCommittedText ? `${looseCommittedText} ${text}` : text;
          looseInterimText = "";
          hasReceivedFinalSegment = true;
          emitPartialIfNeeded();
          if (finishing) finalizeFromPreview();
        }
        return;
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      ws = null;
      const detail = message.trim();
      emitErrorOnce(detail || "WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
    }
    function handleSocketClose(code, reason) {
      if (terminal || canceled) return;
      ws = null;
      const preview = buildPreviewText();
      if (finishing && (hasReceivedFinalSegment || preview.length > 0)) {
        emitFinalOnce(preview);
        return;
      }
      const detail = reason.trim();
      emitErrorOnce(
        detail ? `WebSocket closed (${code}): ${detail}` : `WebSocket closed (${code})`,
        "closed_without_final"
      );
    }
    return {
      async start() {
        if (terminal || canceled) return;
        const apiKey = resolveApiKey(ctx);
        if (!apiKey) {
          emitErrorOnce("Please configure OpenRouter API Key first", "MISSING_API_KEY");
          return;
        }
        const wsUrl = buildRealtimeWsUrl(ctx);
        if (!wsUrl) {
          emitErrorOnce("Invalid OpenRouter Endpoint URL", "INVALID_URL");
          return;
        }
        const model = resolveRealtimeModel(ctx);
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
          client.sendText(buildSessionUpdate(model));
        } catch (_) {
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          closeClient(1e3, "config_error");
          return;
        }
        void host.sleep(REALTIME_READY_FALLBACK_MS).then(() => {
          if (!sessionReady && !terminal && !canceled) markAudioReady();
        });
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
          const preview = buildPreviewText();
          if (hasReceivedFinalSegment || preview.length > 0) {
            emitFinalOnce(preview);
          } else {
            emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
          }
          return finishPromise;
        }
        if (sessionReady) sendCommit();
        void host.sleep(REALTIME_FINISH_WAIT_MS).then(() => {
          if (!terminal && !canceled && finishing) {
            finalizeFromPreview();
          }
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
