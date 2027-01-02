// plugins/volc/index.ts
var WS_URL = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async";
var REALTIME_WS_URL = "wss://openspeech.bytedance.com/api/v3/speech-to-text/realtime";
var FLASH_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash";
var STANDARD_SUBMIT_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit";
var STANDARD_QUERY_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/query";
var SAMPLE_RATE = 16e3;
var POLL_INTERVAL_MS = 1e3;
var MSG_TYPE_FULL_SERVER_RESP = 9;
var MSG_TYPE_ERROR_SERVER = 15;
var SERIALIZE_JSON = 1;
var COMPRESS_GZIP = 1;
var SERVER_FINAL_MASK = 3;
var FULL_CLIENT_HEADER = [17, 16, 17, 0];
var LAST_AUDIO_HEADER = [17, 34, 1, 0];
var DEFAULT_LEGACY_MODEL_ID = "doubao_streaming_v2";
var DEFAULT_NEW_AUTH_MODEL_ID = "doubao_streaming_v25";
var STREAMING_MODEL_IDS = [
  "doubao_streaming_v25",
  "doubao_streaming_v2",
  "doubao_streaming_v1"
];
var LEGACY_ONLY_STREAMING_MODEL_IDS = [
  "doubao_streaming_v2",
  "doubao_streaming_v1"
];
var REALTIME_MODEL_IDS = ["doubao_streaming_v25", "doubao_streaming_v2"];
var AUTO_LANGUAGE = "auto";
var VALID_DELAYS = ["high", "medium", "low"];
var VALID_SCENARIOS = [
  "ime",
  "social_voice_input",
  "office_voice_input",
  "general",
  "meeting",
  "voice_assistant"
];
var MODELS = {
  doubao_streaming_v25: {
    id: "doubao_streaming_v25",
    protocol: "realtime_only",
    streaming: true,
    resourceId: null,
    realtimeModel: "seed-asr-realtime-2.5-261225",
    supportsSmartMode: true,
    fileFallbackId: "doubao_file_v2"
  },
  doubao_streaming_v2: {
    id: "doubao_streaming_v2",
    protocol: "stream",
    streaming: true,
    resourceId: "volc.seedasr.sauc.duration",
    realtimeModel: "seed-asr-realtime-2.0",
    supportsSmartMode: false,
    fileFallbackId: "doubao_file_v2"
  },
  doubao_streaming_v1: {
    id: "doubao_streaming_v1",
    protocol: "stream",
    streaming: true,
    resourceId: "volc.bigasr.sauc.duration",
    realtimeModel: null,
    supportsSmartMode: false,
    fileFallbackId: "doubao_file_turbo_v1"
  },
  doubao_file_v2: {
    id: "doubao_file_v2",
    protocol: "standard_file",
    streaming: false,
    resourceId: "volc.seedasr.auc",
    realtimeModel: null,
    supportsSmartMode: false,
    fileFallbackId: null
  },
  doubao_file_v1: {
    id: "doubao_file_v1",
    protocol: "standard_file",
    streaming: false,
    resourceId: "volc.bigasr.auc",
    realtimeModel: null,
    supportsSmartMode: false,
    fileFallbackId: null
  },
  doubao_file_turbo_v1: {
    id: "doubao_file_turbo_v1",
    protocol: "turbo_file",
    streaming: false,
    resourceId: "volc.bigasr.auc_turbo",
    realtimeModel: null,
    supportsSmartMode: false,
    fileFallbackId: null
  }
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
function configOf(ctx) {
  return isRecord(ctx.config) ? ctx.config : {};
}
function readString(value) {
  return typeof value === "string" ? value : "";
}
function readDirectText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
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
function readCredentials(ctx) {
  const config = configOf(ctx);
  return {
    useNewAuth: readBool(config.useNewAuth, false),
    apiKey: readString(config.apiKey).trim(),
    appKey: readString(config.appKey).trim(),
    accessKey: readString(config.accessKey).trim()
  };
}
function resolveModel(ctx) {
  const raw = readString(configOf(ctx).model).trim();
  if (raw.length > 0 && MODELS[raw]) return MODELS[raw];
  const creds = readCredentials(ctx);
  return creds.useNewAuth ? MODELS[DEFAULT_NEW_AUTH_MODEL_ID] : MODELS[DEFAULT_LEGACY_MODEL_ID];
}
function resolveBatchModel(model) {
  if (!model.streaming) return model;
  if (model.fileFallbackId && MODELS[model.fileFallbackId]) {
    return MODELS[model.fileFallbackId];
  }
  return MODELS.doubao_file_v2;
}
function resolveUserUid(creds) {
  return creds.appKey.length > 0 ? creds.appKey : "bibi-keyboard";
}
function credentialSecrets(creds) {
  const secrets = [];
  if (creds.apiKey.length > 0) secrets.push(creds.apiKey);
  if (creds.appKey.length > 0) secrets.push(creds.appKey);
  if (creds.accessKey.length > 0) secrets.push(creds.accessKey);
  return secrets;
}
function missingCredentialMessage(creds) {
  if (creds.useNewAuth) {
    return creds.apiKey.length === 0 ? "Volcano Engine X-Api-Key not set" : null;
  }
  if (creds.appKey.length === 0 || creds.accessKey.length === 0) {
    return "Volcano Engine X-Api-App-Key or X-Api-Access-Key not set";
  }
  return null;
}
function missingCredentialCode(creds) {
  return creds.useNewAuth ? "MISSING_API_KEY" : "MISSING_CREDENTIALS";
}
function missingCredentialResult(creds) {
  const message = missingCredentialMessage(creds) ?? "Volcano Engine credentials not set";
  return {
    error: {
      code: missingCredentialCode(creds),
      message,
      retryable: false
    }
  };
}
function authHeaders(creds) {
  if (creds.useNewAuth) {
    return { "X-Api-Key": creds.apiKey };
  }
  return {
    "X-Api-App-Key": creds.appKey,
    "X-Api-Access-Key": creds.accessKey
  };
}
function buildFileHeaders(creds, resourceId, requestId) {
  return {
    ...authHeaders(creds),
    "X-Api-Resource-Id": resourceId,
    "X-Api-Request-Id": requestId,
    "X-Api-Sequence": "-1",
    "Content-Type": "application/json; charset=utf-8"
  };
}
function buildWsHeaders(creds, resourceId, connectId) {
  return {
    ...authHeaders(creds),
    "X-Api-Resource-Id": resourceId,
    "X-Api-Connect-Id": connectId
  };
}
function normalizeLanguage(raw) {
  const value = readString(raw).trim();
  if (value.length === 0 || value.toLowerCase() === AUTO_LANGUAGE) return "";
  return value;
}
function normalizeDelay(raw) {
  const value = readString(raw).trim().toLowerCase();
  return VALID_DELAYS.includes(value) ? value : "high";
}
function normalizeScenario(raw) {
  const value = readString(raw).trim();
  return VALID_SCENARIOS.includes(value) ? value : "ime";
}
function resolveRealtimeDelay(rawDelay, useSmartMode, vadEnabled) {
  let delay = normalizeDelay(rawDelay);
  if (useSmartMode) {
    if (vadEnabled) {
      delay = "high";
    } else if (delay === "low") {
      delay = "medium";
    }
  }
  return delay;
}
function collectHotwords(ctx) {
  const seen = /* @__PURE__ */ new Set();
  const words = [];
  const rawHotwords = Array.isArray(ctx.hotwords) ? ctx.hotwords : [];
  for (const item of rawHotwords) {
    const word = isRecord(item) ? readString(item.word) : "";
    const term = word.trim();
    if (!term) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    words.push(term);
  }
  return words;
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
  out = out.replace(
    /\b(x-api-key|x-api-access-key|x-api-app-key)\b\s*[:=]\s*(?:"[^"]*"|'[^']*'|[^\s,;}]+)/gi,
    "$1=***"
  );
  return out.length > 200 ? out.slice(0, 200) : out;
}
function headerValue(response, name) {
  const direct = response.headers[name];
  if (typeof direct === "string") return direct.trim();
  const lower = name.toLowerCase();
  for (const key of Object.keys(response.headers)) {
    if (key.toLowerCase() === lower) {
      const value = response.headers[key];
      if (typeof value === "string") return value.trim();
    }
  }
  return "";
}
function parseStatusCode(response) {
  const raw = headerValue(response, "x-api-status-code");
  if (!/^[+-]?\d+$/.test(raw)) return null;
  const value = Number(raw);
  return Number.isFinite(value) ? value : null;
}
function formatHttpDetail(message, extra = null) {
  const primary = message.trim();
  const extraPart = extra === null ? "" : extra.trim();
  let detail = "";
  if (primary.length > 0) detail += `: ${primary}`;
  if (extraPart.length > 0) detail += ` — ${extraPart}`;
  return detail;
}
function httpFailure(response, secrets, includeStatus) {
  const apiMessage = sanitizeSensitive(headerValue(response, "x-api-message"), secrets);
  const status = includeStatus ? parseStatusCode(response) : null;
  const detail = formatHttpDetail(
    apiMessage,
    includeStatus ? `status=${status === null ? "unknown" : String(status)}` : null
  );
  return {
    error: {
      code: response.status,
      message: sanitizeSensitive(`Recognition request failed: HTTP ${response.status}${detail}`, secrets),
      retryable: response.status === 429 || response.status >= 500
    }
  };
}
function statusFailure(response, statusCode, secrets) {
  const apiMessage = sanitizeSensitive(headerValue(response, "x-api-message"), secrets);
  const detail = formatHttpDetail(
    apiMessage,
    `status=${statusCode === null ? "unknown" : String(statusCode)}`
  );
  return {
    error: {
      code: statusCode === null ? "API_ERROR" : statusCode,
      message: sanitizeSensitive(`Recognition request failed: HTTP ${response.status}${detail}`, secrets),
      retryable: false
    }
  };
}
function markBusinessError(response, statusCode, summary) {
  try {
    host.http.markBusinessError(
      response.requestId,
      statusCode === null ? "API_ERROR" : statusCode,
      summary
    );
  } catch (_) {
  }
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
function parseResultTextFromJson(json) {
  try {
    const parsed = JSON.parse(json);
    if (!isRecord(parsed)) return "";
    const result = parsed.result;
    if (!isRecord(result)) return "";
    return readDirectText(result.text);
  } catch (_) {
    return "";
  }
}
function parseResultText(body) {
  return parseResultTextFromJson(body);
}
function parseResultTextFromBytes(payload) {
  try {
    return parseResultTextFromJson(host.codec.utf8Decode(payload));
  } catch (_) {
    return "";
  }
}
function audioFormatPayload(audio) {
  switch (audio.format) {
    case "ogg_opus_16k":
      return { format: "ogg", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: "opus" };
    case "wav_16k_mono":
      return { format: "wav", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
    case "m4a_aac_16k":
      return { format: "m4a", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
    case "aac_adts_16k":
      return { format: "aac", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
    case "mp3_16k":
      return { format: "mp3", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
    case "pcm_16k_mono":
      return { format: "pcm", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
    case "pcm_24k_mono":
      return { format: "pcm", rate: 24e3, bits: 16, channel: 1, codec: null };
    default:
      return { format: "wav", rate: SAMPLE_RATE, bits: 16, channel: 1, codec: null };
  }
}
var MAX_VOLC_CONTEXT_CHARS = 600;
function collectContextTurns(ctx) {
  const rawSegments = ctx.contextSegments;
  if (Array.isArray(rawSegments) && rawSegments.length > 0) {
    const turns = [];
    let remaining = MAX_VOLC_CONTEXT_CHARS;
    for (const seg of rawSegments) {
      if (!isRecord(seg) || remaining <= 0) continue;
      const kind = seg.kind;
      const text = typeof seg.text === "string" ? seg.text.trim() : "";
      if (text.length === 0) continue;
      const clipped = text.length > remaining ? kind === "before_cursor" ? text.slice(-remaining).trim() : text.slice(0, remaining).trim() : text;
      if (clipped.length === 0) continue;
      turns.push(clipped);
      remaining -= clipped.length;
    }
    if (turns.length > 0) return turns;
  }
  const fallback = (ctx.contextPrompt ?? "").trim();
  if (fallback.length === 0) return [];
  return [fallback.length > MAX_VOLC_CONTEXT_CHARS ? fallback.slice(0, MAX_VOLC_CONTEXT_CHARS) : fallback];
}
function buildRequestOptions(ddcEnabled, ctx, includeHotwords) {
  const request = {
    model_name: "bigmodel",
    enable_itn: true,
    enable_punc: true,
    enable_ddc: ddcEnabled
  };
  if (!includeHotwords) return request;
  const words = collectHotwords(ctx);
  const contextTurns = collectContextTurns(ctx);
  if (words.length > 0 || contextTurns.length > 0) {
    const payload = {};
    if (words.length > 0) {
      payload.hotwords = words.map((word) => ({ word }));
    }
    if (contextTurns.length > 0) {
      payload.context_type = "dialog_ctx";
      payload.context_data = contextTurns.map((text) => ({ text }));
    }
    request.corpus = { context: JSON.stringify(payload) };
  }
  return request;
}
function buildFlashAudioPayload(base64Audio, audio) {
  const fmt = audioFormatPayload(audio);
  const audioBody = {
    data: base64Audio,
    format: fmt.format,
    rate: fmt.rate,
    bits: fmt.bits,
    channel: fmt.channel
  };
  if (fmt.codec !== null) audioBody.codec = fmt.codec;
  return audioBody;
}
function buildStandardAudioPayload(base64Audio, audio, language) {
  const fmt = audioFormatPayload(audio);
  const audioBody = {
    data: base64Audio,
    format: fmt.format
  };
  if (fmt.codec !== null) audioBody.codec = fmt.codec;
  audioBody.rate = fmt.rate;
  audioBody.bits = fmt.bits;
  audioBody.channel = fmt.channel;
  if (language.length > 0) audioBody.language = language;
  return audioBody;
}
async function recognizeTurboFile(audio, ctx, model, creds) {
  const resourceId = model.resourceId ?? MODELS.doubao_file_turbo_v1.resourceId;
  const base64Audio = host.crypto.base64Encode(audio);
  const ddcEnabled = readBool(configOf(ctx).ddcEnabled, true);
  const body = {
    user: { uid: resolveUserUid(creds) },
    audio: buildFlashAudioPayload(base64Audio, audio),
    request: buildRequestOptions(ddcEnabled, ctx, true)
  };
  const requestId = host.crypto.uuid();
  const headers = buildFileHeaders(creds, resourceId, requestId);
  let response;
  try {
    response = await host.http.request({
      url: FLASH_URL,
      method: "POST",
      headers,
      jsonBody: body
    });
  } catch (error) {
    return mapBatchHostError(error);
  }
  const secrets = credentialSecrets(creds);
  if (!response.ok) return httpFailure(response, secrets, false);
  return { text: parseResultText(response.text) };
}
async function recognizeStandardFile(audio, ctx, model, creds) {
  const resourceId = model.resourceId ?? MODELS.doubao_file_v2.resourceId;
  const base64Audio = host.crypto.base64Encode(audio);
  const config = configOf(ctx);
  const ddcEnabled = readBool(config.ddcEnabled, true);
  const language = normalizeLanguage(config.language);
  const requestId = host.crypto.uuid();
  const secrets = credentialSecrets(creds);
  const submitBody = {
    user: { uid: resolveUserUid(creds) },
    audio: buildStandardAudioPayload(base64Audio, audio, language),
    request: buildRequestOptions(ddcEnabled, ctx, false)
  };
  const submitHeaders = buildFileHeaders(creds, resourceId, requestId);
  let submitResponse;
  try {
    submitResponse = await host.http.request({
      url: STANDARD_SUBMIT_URL,
      method: "POST",
      headers: submitHeaders,
      jsonBody: submitBody
    });
  } catch (error) {
    return mapBatchHostError(error);
  }
  const submitStatus = parseStatusCode(submitResponse);
  if (!submitResponse.ok) return httpFailure(submitResponse, secrets, true);
  if (submitStatus !== 2e7) {
    markBusinessError(submitResponse, submitStatus, "Volcano Engine submit failed");
    return statusFailure(submitResponse, submitStatus, secrets);
  }
  while (true) {
    const queryHeaders = buildFileHeaders(creds, resourceId, requestId);
    let queryResponse;
    try {
      queryResponse = await host.http.request({
        url: STANDARD_QUERY_URL,
        method: "POST",
        headers: queryHeaders,
        jsonBody: {}
      });
    } catch (error) {
      return mapBatchHostError(error);
    }
    const queryStatus = parseStatusCode(queryResponse);
    if (!queryResponse.ok) return httpFailure(queryResponse, secrets, true);
    if (queryStatus === 2e7) {
      return { text: parseResultText(queryResponse.text) };
    }
    if (queryStatus === 20000003) {
      return { text: "" };
    }
    if (queryStatus === 20000001 || queryStatus === 20000002) {
      await host.sleep(POLL_INTERVAL_MS);
      continue;
    }
    markBusinessError(queryResponse, queryStatus, "Volcano Engine query failed");
    return statusFailure(queryResponse, queryStatus, secrets);
  }
}
function buildFullClientRequestJson(creds, ddcEnabled, nonstreamEnabled, vadEnabled, language, ctx) {
  const audio = {
    format: "pcm",
    rate: SAMPLE_RATE,
    bits: 16,
    channel: 1
  };
  if (language.length > 0) {
    audio.language = language;
  }
  const request = buildRequestOptions(ddcEnabled, ctx, true);
  if (nonstreamEnabled) {
    request.enable_nonstream = true;
  }
  if (vadEnabled) {
    request.show_utterances = true;
    request.end_window_size = 800;
    request.force_to_speech_time = 1e3;
  }
  return JSON.stringify({
    user: { uid: resolveUserUid(creds) },
    audio,
    request
  });
}
function buildClientFrame(header, payload) {
  const frame = new Uint8Array(8 + payload.length);
  frame[0] = header[0];
  frame[1] = header[1];
  frame[2] = header[2];
  frame[3] = header[3];
  const length = payload.length;
  frame[4] = length >>> 24 & 255;
  frame[5] = length >>> 16 & 255;
  frame[6] = length >>> 8 & 255;
  frame[7] = length & 255;
  frame.set(payload, 8);
  return frame;
}
function encodeFullClientFrame(fullJson) {
  const compressed = host.codec.gzipCompress(host.codec.utf8Encode(fullJson));
  return buildClientFrame(FULL_CLIENT_HEADER, compressed);
}
function encodeLastAudioFrame() {
  const compressed = host.codec.gzipCompress(new Uint8Array(0));
  return buildClientFrame(LAST_AUDIO_HEADER, compressed);
}
function readUInt32BE(bytes, offset) {
  return bytes[offset] * 16777216 + (bytes[offset + 1] << 16) + (bytes[offset + 2] << 8) + bytes[offset + 3];
}
function tryGunzip(bytes) {
  try {
    return host.codec.gzipDecompress(bytes);
  } catch (_) {
    return bytes;
  }
}
function buildRealtimeSessionCreateEvent(model, config, ctx) {
  const ddcEnabled = readBool(config.ddcEnabled, true);
  const vadEnabled = readBool(config.vadEnabled, false);
  const smartRequested = readBool(config.smartMode, false);
  const useSmartMode = model.supportsSmartMode && smartRequested;
  const delay = resolveRealtimeDelay(config.delay, useSmartMode, vadEnabled);
  const recognitionScenario = normalizeScenario(config.recognitionScenario);
  const noiseSuppression = readBool(config.noiseSuppression, false) ? 1 : 0;
  const enableAccelerateText = readBool(config.enableAccelerateText, false);
  const extRequest = {
    recognition_scenario: recognitionScenario,
    noise_suppression: noiseSuppression,
    enable_itn: true,
    enable_punc: true,
    enable_ddc: ddcEnabled,
    enable_accelerate_text: enableAccelerateText
  };
  if (model.supportsSmartMode) {
    extRequest.mode = useSmartMode ? "smart" : "transcribe";
  }
  const contextTurns = collectContextTurns(ctx);
  if (contextTurns.length > 0) {
    extRequest.context = contextTurns.map((text) => ({
      role: "user",
      content: [
        {
          type: "input_text",
          text
        }
      ]
    }));
  }
  const transcription = {
    model: model.realtimeModel,
    delay
  };
  const words = collectHotwords(ctx);
  if (words.length > 0) {
    transcription.keywords = words;
    extRequest.hotword_recall_level = 2;
  }
  const input = {
    format: {
      type: "pcm",
      rate: SAMPLE_RATE
    },
    transcription,
    turn_detection: vadEnabled ? {
      type: "server_vad",
      silence_duration_ms: 800,
      initial_forced_speech_duration_ms: 1e3
    } : null
  };
  return {
    type: "session.create",
    event_id: host.crypto.uuid(),
    session: {
      type: "transcription",
      audio: {
        input
      }
    },
    extension: {
      request: extRequest
    }
  };
}
function extractRealtimeError(payload) {
  const errObj = isRecord(payload.error) ? payload.error : payload;
  const rawCode = errObj.code;
  const code = typeof rawCode === "string" || typeof rawCode === "number" ? rawCode : "REALTIME_ERROR";
  const param = readDirectText(errObj.param);
  const baseMessage = readDirectText(errObj.message) || readDirectText(payload.message) || "Realtime ASR session error";
  const message = param.length > 0 && !baseMessage.includes(param) ? `${baseMessage} (param=${param})` : baseMessage;
  return { code, message, param };
}
function createRealtimeSession(ctx, emitter, model, creds) {
  const config = configOf(ctx);
  const useSmartMode = model.supportsSmartMode && readBool(config.smartMode, false);
  const secrets = credentialSecrets(creds);
  let ws = null;
  let connecting = false;
  let sessionReady = false;
  let finishing = false;
  let terminal = false;
  let canceled = false;
  let closeEventSent = false;
  let lastRealtimeError = null;
  let finishResolver = null;
  let finishPromise = null;
  const completedOrder = [];
  const completedByItemId = /* @__PURE__ */ new Map();
  const editByWindowIndex = /* @__PURE__ */ new Map();
  const editedSourceItemIds = /* @__PURE__ */ new Set();
  function settleFinish() {
    const resolve = finishResolver;
    finishResolver = null;
    if (resolve) resolve();
  }
  function emitPartial(text) {
    if (terminal || canceled) return;
    try {
      emitter.emitPartial(text);
    } catch (_) {
    }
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
    const current = ws;
    ws = null;
    sessionReady = false;
    if (!current) return;
    try {
      current.close(code, reason.slice(0, 120));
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
  function joinCompletedTranscripts() {
    const parts = [];
    for (const id of completedOrder) {
      const segment = completedByItemId.get(id);
      if (segment && segment.length > 0) parts.push(segment);
    }
    return parts.join("");
  }
  function joinEditedTexts() {
    const indices = Array.from(editByWindowIndex.keys()).sort((a, b) => a - b);
    const parts = [];
    for (const idx of indices) {
      const segment = editByWindowIndex.get(idx);
      if (segment && segment.length > 0) parts.push(segment);
    }
    return parts.join("");
  }
  function joinUneditedCompletedTranscripts() {
    const parts = [];
    for (const id of completedOrder) {
      if (editedSourceItemIds.has(id)) continue;
      const segment = completedByItemId.get(id);
      if (segment && segment.length > 0) parts.push(segment);
    }
    return parts.join("");
  }
  function buildSmartText() {
    const edited = joinEditedTexts();
    if (edited.length === 0) return joinCompletedTranscripts();
    if (editedSourceItemIds.size === 0) return edited;
    return edited + joinUneditedCompletedTranscripts();
  }
  function buildFinalText() {
    if (useSmartMode) {
      return buildSmartText();
    }
    return joinCompletedTranscripts();
  }
  function finishSuccess() {
    if (terminal || canceled) return;
    const text = buildFinalText();
    noteResponse(ws, "realtime.session.closed");
    emitFinalOnce(text);
    closeClient(1e3, "final");
  }
  function finishFailure(message, code, closeReason) {
    if (terminal || canceled) return;
    const safeMessage = sanitizeSensitive(message, secrets);
    noteResponse(ws, "realtime.session.failed");
    emitErrorOnce(safeMessage, code);
    closeClient(1e3, closeReason);
  }
  function sendSessionCloseOnce() {
    if (closeEventSent || terminal || canceled) return;
    const client = ws;
    if (!client) return;
    closeEventSent = true;
    try {
      client.sendText(
        JSON.stringify({
          type: "session.close",
          event_id: host.crypto.uuid()
        })
      );
    } catch (_) {
      finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "finish_error");
    }
  }
  function handleServerText(rawText) {
    if (terminal || canceled) return;
    let payload;
    try {
      payload = JSON.parse(rawText);
    } catch (_) {
      return;
    }
    if (!isRecord(payload)) return;
    const eventType = readString(payload.type);
    if (eventType === "session.created") {
      sessionReady = true;
      lastRealtimeError = null;
      noteResponse(ws, "realtime.session.created");
      const client = ws;
      if (client) {
        try {
          client.setAudioReady(true);
        } catch (_) {
          finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "ready_error");
          return;
        }
      }
      if (finishing) {
        sendSessionCloseOnce();
      }
      return;
    }
    if (eventType === "conversation.item.input_audio_transcription.partial") {
      if (finishing) return;
      const partial = readDirectText(payload.partial_transcript);
      if (partial.length === 0) return;
      const prefix = useSmartMode ? buildSmartText() : joinCompletedTranscripts();
      emitPartial(prefix + partial);
      return;
    }
    if (eventType === "conversation.item.input_audio_transcription.completed") {
      const itemId = readDirectText(payload.item_id) || `item_${completedOrder.length}`;
      const transcript = readDirectText(payload.transcript);
      if (!completedByItemId.has(itemId)) {
        completedOrder.push(itemId);
      }
      completedByItemId.set(itemId, transcript);
      if (!finishing) {
        const joined = useSmartMode ? buildSmartText() : joinCompletedTranscripts();
        if (joined.length > 0) emitPartial(joined);
      }
      return;
    }
    if (eventType === "conversation.transcript_edit.completed") {
      const rawWindowIndex = payload.window_index;
      const windowIndex = typeof rawWindowIndex === "number" && Number.isFinite(rawWindowIndex) ? rawWindowIndex : editByWindowIndex.size;
      const editedText = readDirectText(payload.text);
      editByWindowIndex.set(windowIndex, editedText);
      if (Array.isArray(payload.source_item_ids)) {
        for (const rawId of payload.source_item_ids) {
          const sourceId = readDirectText(rawId);
          if (sourceId.length > 0) editedSourceItemIds.add(sourceId);
        }
      }
      if (!finishing && useSmartMode) {
        const joined = buildSmartText();
        if (joined.length > 0) emitPartial(joined);
      }
      return;
    }
    if (eventType === "session.closed") {
      finishSuccess();
      return;
    }
    if (eventType === "error") {
      const err = extractRealtimeError(payload);
      lastRealtimeError = err;
      noteResponse(ws, `realtime.error:${String(err.code)}`);
      return;
    }
    if (eventType === "session.failed") {
      const err = extractRealtimeError(payload);
      const summary = err.param.length > 0 ? `realtime.session.failed:${String(err.code)}:${err.param}` : `realtime.session.failed:${String(err.code)}`;
      noteResponse(ws, summary);
      finishFailure(`ASR Error ${String(err.code)}: ${err.message}`, err.code, "session_failed");
    }
  }
  function handleSocketError(message) {
    if (terminal || canceled) return;
    const client = ws;
    ws = null;
    sessionReady = false;
    noteResponse(client, "socket.error");
    const detail = sanitizeSensitive(message.trim(), secrets);
    emitErrorOnce(
      detail.length > 0 ? detail : "WebSocket connection failed",
      "WEBSOCKET_CONNECT_FAILED"
    );
  }
  function handleSocketClose(_code, reason) {
    const client = ws;
    ws = null;
    sessionReady = false;
    if (terminal || canceled) return;
    const fallbackText = buildFinalText();
    if (finishing && fallbackText.length > 0) {
      noteResponse(client, "socket.closed_after_finishing");
      emitFinalOnce(fallbackText);
      return;
    }
    if (lastRealtimeError !== null) {
      noteResponse(client, `socket.closed_after_error:${String(lastRealtimeError.code)}`);
      const safeMessage = sanitizeSensitive(
        `ASR Error ${String(lastRealtimeError.code)}: ${lastRealtimeError.message}`,
        secrets
      );
      emitErrorOnce(safeMessage, lastRealtimeError.code);
      return;
    }
    noteResponse(client, "socket.closed_without_final");
    const detail = sanitizeSensitive(reason.trim(), secrets);
    emitErrorOnce(
      detail.length > 0 ? `WebSocket closed before final result: ${detail}` : "WebSocket closed before final result",
      "closed_without_final"
    );
  }
  const transport = {
    type: "json_base64",
    templateJson: JSON.stringify({
      type: "input_audio_buffer.append",
      event_id: "{{eventId}}",
      audio: "{{base64}}"
    }),
    placeholder: "{{base64}}"
  };
  return {
    async start() {
      if (terminal || canceled) return;
      const missing = missingCredentialMessage(creds);
      if (missing !== null) {
        emitErrorOnce(missing, missingCredentialCode(creds));
        return;
      }
      const sessionCreateEvent = buildRealtimeSessionCreateEvent(model, config, ctx);
      connecting = true;
      let client;
      try {
        client = await host.ws.connect({
          url: REALTIME_WS_URL,
          headers: { "X-Api-Key": creds.apiKey },
          audioTransport: transport,
          deferAudioUntilReady: true,
          onTextMessage: (text) => handleServerText(text),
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
      try {
        client.sendText(JSON.stringify(sessionCreateEvent));
      } catch (_) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "config_error");
      }
    },
    finish() {
      if (terminal || canceled) return Promise.resolve();
      if (finishPromise) return finishPromise;
      finishing = true;
      finishPromise = new Promise((resolve) => {
        finishResolver = resolve;
      });
      if (ws !== null && sessionReady) {
        sendSessionCloseOnce();
      } else if (!connecting && ws === null) {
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
function createLegacyStreamSession(ctx, emitter, model, creds) {
  const resourceId = model.resourceId ?? MODELS.doubao_streaming_v2.resourceId;
  const config = configOf(ctx);
  const ddcEnabled = readBool(config.ddcEnabled, true);
  const nonstreamEnabled = readBool(config.nonstreamEnabled, true);
  const vadEnabled = readBool(config.vadEnabled, false);
  const language = normalizeLanguage(config.language);
  const secrets = credentialSecrets(creds);
  let ws = null;
  let connecting = false;
  let ready = false;
  let finishing = false;
  let terminal = false;
  let canceled = false;
  let lastFrameSent = false;
  let finishResolver = null;
  let finishPromise = null;
  function settleFinish() {
    const resolve = finishResolver;
    finishResolver = null;
    if (resolve) resolve();
  }
  function emitPartial(text) {
    if (terminal || canceled) return;
    try {
      emitter.emitPartial(text);
    } catch (_) {
    }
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
    const current = ws;
    ws = null;
    ready = false;
    if (!current) return;
    try {
      current.close(code, reason.slice(0, 120));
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
  function finishSuccess(text) {
    if (terminal || canceled) return;
    noteResponse(ws, "server.final");
    emitFinalOnce(text);
    closeClient(1e3, "final");
  }
  function finishFailure(message, code, closeReason) {
    if (terminal || canceled) return;
    const safeMessage = sanitizeSensitive(message, secrets);
    noteResponse(ws, "server.error");
    emitErrorOnce(safeMessage, code);
    closeClient(1e3, closeReason);
  }
  function handleServerBinary(bytes) {
    if (terminal || canceled) return;
    if (bytes.length < 8) return;
    const headerSizeBytes = (bytes[0] & 15) * 4;
    const msgType = bytes[1] >> 4 & 15;
    const flags = bytes[1] & 15;
    const serialization = bytes[2] >> 4 & 15;
    const compression = bytes[2] & 15;
    let offset = headerSizeBytes;
    if (msgType === MSG_TYPE_FULL_SERVER_RESP) {
      if (bytes.length < offset + 4) return;
      offset += 4;
      if (bytes.length < offset + 4) return;
      const payloadSize = readUInt32BE(bytes, offset);
      offset += 4;
      if (bytes.length < offset + payloadSize) return;
      let payload = bytes.slice(offset, offset + payloadSize);
      if (compression === COMPRESS_GZIP) {
        payload = tryGunzip(payload);
      }
      if (serialization !== SERIALIZE_JSON) return;
      const text = parseResultTextFromBytes(payload);
      const isFinal = (flags & SERVER_FINAL_MASK) === SERVER_FINAL_MASK;
      if (finishing && !isFinal) return;
      if (isFinal) {
        finishSuccess(text);
      } else if (text.trim().length > 0) {
        emitPartial(text);
      }
      return;
    }
    if (msgType === MSG_TYPE_ERROR_SERVER) {
      if (bytes.length < offset + 8) return;
      const code = readUInt32BE(bytes, offset);
      const size = readUInt32BE(bytes, offset + 4);
      const start = offset + 8;
      const end = Math.min(start + size, bytes.length);
      let rawMessage = "";
      try {
        rawMessage = host.codec.utf8Decode(bytes.slice(start, end));
      } catch (_) {
        rawMessage = "";
      }
      const lowerMessage = rawMessage.toLowerCase();
      if (code === 45e6 && (lowerMessage.includes("decode ws request failed") || lowerMessage.includes("unable to decode"))) {
        return;
      }
      const safeMessage = sanitizeSensitive(rawMessage, secrets);
      finishFailure(`ASR Error ${code}: ${safeMessage}`, code, "server_error");
    }
  }
  function sendLastFrameOnce() {
    if (lastFrameSent || terminal || canceled) return;
    const client = ws;
    if (!client) return;
    lastFrameSent = true;
    try {
      client.sendBinary(encodeLastAudioFrame());
    } catch (_) {
      finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "finish_error");
    }
  }
  function handleSocketError(message) {
    if (terminal || canceled) return;
    const client = ws;
    ws = null;
    ready = false;
    noteResponse(client, "socket.error");
    const detail = sanitizeSensitive(message.trim(), secrets);
    emitErrorOnce(
      detail.length > 0 ? detail : "WebSocket connection failed",
      "WEBSOCKET_CONNECT_FAILED"
    );
  }
  function handleSocketClose(_code, reason) {
    const client = ws;
    ws = null;
    ready = false;
    if (terminal || canceled) return;
    noteResponse(client, "socket.closed_without_final");
    const detail = sanitizeSensitive(reason.trim(), secrets);
    emitErrorOnce(
      detail.length > 0 ? `WebSocket closed before final result: ${detail}` : "WebSocket closed before final result",
      "closed_without_final"
    );
  }
  const transport = {
    type: "binary_gzip_frame",
    header: [17, 32, 1, 0]
  };
  return {
    async start() {
      if (terminal || canceled) return;
      const missing = missingCredentialMessage(creds);
      if (missing !== null) {
        emitErrorOnce(missing, missingCredentialCode(creds));
        return;
      }
      const fullJson = buildFullClientRequestJson(
        creds,
        ddcEnabled,
        nonstreamEnabled,
        vadEnabled,
        language,
        ctx
      );
      const connectId = host.crypto.uuid();
      connecting = true;
      let client;
      try {
        client = await host.ws.connect({
          url: WS_URL,
          headers: buildWsHeaders(creds, resourceId, connectId),
          audioTransport: transport,
          deferAudioUntilReady: true,
          onBinaryMessage: (bytes) => handleServerBinary(bytes),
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
      try {
        client.sendBinary(encodeFullClientFrame(fullJson));
        client.setAudioReady(true);
        ready = true;
      } catch (_) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "config_error");
        return;
      }
      if (finishing) {
        sendLastFrameOnce();
      }
    },
    finish() {
      if (terminal || canceled) return Promise.resolve();
      if (finishPromise) return finishPromise;
      finishing = true;
      finishPromise = new Promise((resolve) => {
        finishResolver = resolve;
      });
      if (ws !== null && ready) {
        sendLastFrameOnce();
      } else if (!connecting && ws === null) {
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
function createStreamSession(ctx, emitter) {
  const model = resolveModel(ctx);
  const creds = readCredentials(ctx);
  if (model.protocol === "realtime_only" && !creds.useNewAuth) {
    let canceled = false;
    return {
      async start() {
        if (canceled) return;
        try {
          emitter.emitError(
            "Seed ASR 2.5 requires new X-Api-Key authentication. Please enable 'Use new authentication method' and fill in your X-Api-Key.",
            "AUTH_METHOD_UNSUPPORTED"
          );
        } catch (_) {
        }
      },
      finish() {
        return Promise.resolve();
      },
      cancel() {
        canceled = true;
      }
    };
  }
  if (creds.useNewAuth && model.realtimeModel !== null) {
    return createRealtimeSession(ctx, emitter, model, creds);
  }
  return createLegacyStreamSession(ctx, emitter, model, creds);
}
var MODEL_OPTIONS = [
  {
    value: "doubao_streaming_v25",
    label: localized(
      "Doubao streaming speech recognition 2.5 (New auth only)",
      "豆包流式语音识别 2.5（仅新版鉴权）",
      "豆包串流語音辨識 2.5（僅新版鑑權）",
      "Doubaoストリーミング音声認識 2.5（新認証のみ）",
      "التعرّف الصوتي المتدفق من Doubao 2.5 (المصادقة الجديدة فقط)"
    )
  },
  {
    value: "doubao_streaming_v2",
    label: localized(
      "Doubao streaming speech recognition 2.0",
      "豆包流式语音识别 2.0",
      "豆包串流語音辨識 2.0",
      "Doubaoストリーミング音声認識 2.0",
      "التعرّف الصوتي المتدفق من Doubao 2.0"
    )
  },
  {
    value: "doubao_streaming_v1",
    label: localized(
      "Doubao streaming speech recognition 1.0",
      "豆包流式语音识别 1.0",
      "豆包串流語音辨識 1.0",
      "Doubaoストリーミング音声認識 1.0",
      "التعرّف الصوتي المتدفق من Doubao 1.0"
    )
  },
  {
    value: "doubao_file_v2",
    label: localized(
      "Doubao standard file recognition 2.0",
      "豆包普通文件识别 2.0",
      "豆包普通檔案辨識 2.0",
      "Doubao標準ファイル認識 2.0",
      "تعرّف ملفات Doubao القياسي 2.0"
    )
  },
  {
    value: "doubao_file_v1",
    label: localized(
      "Doubao standard file recognition 1.0",
      "豆包普通文件识别 1.0",
      "豆包普通檔案辨識 1.0",
      "Doubao標準ファイル認識 1.0",
      "تعرّف ملفات Doubao القياسي 1.0"
    )
  },
  {
    value: "doubao_file_turbo_v1",
    label: localized(
      "Doubao turbo file recognition 1.0",
      "豆包极速文件识别 1.0",
      "豆包極速檔案辨識 1.0",
      "Doubao高速ファイル認識 1.0",
      "تعرّف ملفات Doubao السريع 1.0"
    )
  }
];
var DELAY_OPTIONS = [
  {
    value: "high",
    label: localized(
      "High (most accurate)",
      "high（侧重准确率）",
      "high（側重準確率）",
      "high（精度重視）",
      "high (أعلى دقة)"
    )
  },
  {
    value: "medium",
    label: localized(
      "Medium (balanced)",
      "medium（兼顾延迟与准确率）",
      "medium（兼顧延遲與準確率）",
      "medium（バランス）",
      "medium (متوازن)"
    )
  },
  {
    value: "low",
    label: localized(
      "Low (lowest latency)",
      "low（侧重低延迟）",
      "low（側重低延遲）",
      "low（低遅延重視）",
      "low (أقل زمن استجابة)"
    )
  }
];
var SCENARIO_OPTIONS = [
  {
    value: "ime",
    label: localized("Input method", "输入法", "輸入法", "入力メソッド", "أسلوب الإدخال")
  },
  {
    value: "social_voice_input",
    label: localized(
      "Social voice input",
      "社交语音输入",
      "社交語音輸入",
      "ソーシャル音声入力",
      "إدخال صوتي اجتماعي"
    )
  },
  {
    value: "office_voice_input",
    label: localized(
      "Office voice input",
      "办公语音输入",
      "辦公語音輸入",
      "オフィス音声入力",
      "إدخال صوتي مكتبي"
    )
  },
  {
    value: "general",
    label: localized("General", "通用场景", "通用場景", "汎用", "عام")
  },
  {
    value: "meeting",
    label: localized("Meeting", "会议记录", "會議記錄", "会議", "اجتماع")
  },
  {
    value: "voice_assistant",
    label: localized("Voice assistant", "语音助手", "語音助理", "音声アシスタント", "مساعد صوتي")
  }
];
var LANGUAGE_OPTIONS = [
  {
    value: AUTO_LANGUAGE,
    label: localized(
      "Auto (Chinese/English + dialects)",
      "自动（中英文与方言）",
      "自動（中英文與方言）",
      "自動（中国語/英語+方言）",
      "تلقائي (صيني/إنجليزي + لهجات)"
    )
  },
  {
    value: "yue-CN",
    label: localized(
      "Cantonese (yue-CN)",
      "粤语 (yue-CN)",
      "粵語 (yue-CN)",
      "広東語 (yue-CN)",
      "الكانتونية (yue-CN)"
    )
  },
  {
    value: "en-US",
    label: localized(
      "English (en-US)",
      "英语 (en-US)",
      "英語 (en-US)",
      "英語 (en-US)",
      "الإنجليزية (en-US)"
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
    value: "id-ID",
    label: localized(
      "Indonesian (id-ID)",
      "印尼语 (id-ID)",
      "印尼語 (id-ID)",
      "インドネシア語 (id-ID)",
      "الإندونيسية (id-ID)"
    )
  },
  {
    value: "es-MX",
    label: localized(
      "Spanish (es-MX)",
      "西班牙语 (es-MX)",
      "西班牙語 (es-MX)",
      "スペイン語 (es-MX)",
      "الإسبانية (es-MX)"
    )
  },
  {
    value: "pt-BR",
    label: localized(
      "Portuguese (pt-BR)",
      "葡萄牙语 (pt-BR)",
      "葡萄牙語 (pt-BR)",
      "ポルトガル語 (pt-BR)",
      "البرتغالية (pt-BR)"
    )
  },
  {
    value: "de-DE",
    label: localized(
      "German (de-DE)",
      "德语 (de-DE)",
      "德語 (de-DE)",
      "ドイツ語 (de-DE)",
      "الألمانية (de-DE)"
    )
  },
  {
    value: "fr-FR",
    label: localized(
      "French (fr-FR)",
      "法语 (fr-FR)",
      "法語 (fr-FR)",
      "フランス語 (fr-FR)",
      "الفرنسية (fr-FR)"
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
  },
  {
    value: "fil-PH",
    label: localized(
      "Filipino (fil-PH)",
      "菲律宾语 (fil-PH)",
      "菲律賓語 (fil-PH)",
      "フィリピン語 (fil-PH)",
      "الفلبينية (fil-PH)"
    )
  },
  {
    value: "ms-MY",
    label: localized(
      "Malay (ms-MY)",
      "马来语 (ms-MY)",
      "馬來語 (ms-MY)",
      "マレー語 (ms-MY)",
      "الماليزية (ms-MY)"
    )
  },
  {
    value: "th-TH",
    label: localized(
      "Thai (th-TH)",
      "泰语 (th-TH)",
      "泰語 (th-TH)",
      "タイ語 (th-TH)",
      "التايلاندية (th-TH)"
    )
  },
  {
    value: "ar-SA",
    label: localized(
      "Arabic (ar-SA)",
      "阿拉伯语 (ar-SA)",
      "阿拉伯語 (ar-SA)",
      "アラビア語 (ar-SA)",
      "العربية (ar-SA)"
    )
  }
];
var configSchema = [
  {
    key: "useNewAuth",
    type: "switch",
    role: "runtime_option",
    defaultValue: false,
    label: localized(
      "Use new authentication method",
      "使用新版鉴权方式",
      "使用新版鑑權方式",
      "新しい認証方式を使用",
      "استخدام طريقة المصادقة الجديدة"
    ),
    explainer: {
      offDesc: localized(
        "Uses the classic App Key / Access Key authentication and legacy streaming protocol.",
        "使用经典的 App Key / Access Key 鉴权与旧版二进制流式协议。",
        "使用經典的 App Key / Access Key 鑑權與舊版二進位串流協定。",
        "従来の App Key / Access Key 認証と旧バイナリストリーミングプロトコルを使用します。",
        "يستخدم مصادقة App Key / Access Key التقليدية وبروتوكول البث الثنائي القديم."
      ),
      onDesc: localized(
        "Uses X-Api-Key authentication and the new JSON Realtime protocol for 2.0 / 2.5 streaming models.",
        "使用新版 X-Api-Key 鉴权，并对 2.0 / 2.5 流式模型启用新版 JSON Realtime 协议。",
        "使用新版 X-Api-Key 鑑權，並對 2.0 / 2.5 串流模型啟用新版 JSON Realtime 協定。",
        "X-Api-Key 認証を使用し、2.0 / 2.5 ストリーミングモデルで新しい JSON Realtime プロトコルを有効にします。",
        "يستخدم مصادقة X-Api-Key ويفعّل بروتوكول JSON Realtime الجديد لنماذج البث 2.0 / 2.5."
      )
    }
  },
  {
    key: "apiKey",
    type: "secret",
    role: "credential",
    required: true,
    defaultValue: "",
    visibleWhen: { field: "useNewAuth", equals: true },
    label: localized("X-Api-Key", "X-Api-Key", "X-Api-Key", "X-Api-Key", "X-Api-Key")
  },
  {
    key: "appKey",
    type: "text",
    role: "credential",
    required: true,
    defaultValue: "",
    visibleWhen: { field: "useNewAuth", equals: false },
    label: localized(
      "X-Api-App-Key",
      "X-Api-App-Key",
      "X-Api-App-Key",
      "X-Api-App-Key",
      "X-Api-App-Key"
    )
  },
  {
    key: "accessKey",
    type: "secret",
    role: "credential",
    required: true,
    defaultValue: "",
    visibleWhen: { field: "useNewAuth", equals: false },
    label: localized(
      "X-Api-Access-Key",
      "X-Api-Access-Key",
      "X-Api-Access-Key",
      "X-Api-Access-Key",
      "X-Api-Access-Key"
    )
  },
  {
    key: "model",
    type: "select",
    role: "model",
    required: true,
    defaultValue: DEFAULT_LEGACY_MODEL_ID,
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
    key: "delay",
    type: "select",
    role: "runtime_option",
    defaultValue: "high",
    visibleWhen: [
      { field: "useNewAuth", equals: true },
      { field: "model", in: REALTIME_MODEL_IDS }
    ],
    options: DELAY_OPTIONS,
    label: localized(
      "Recognition delay tier",
      "识别档位",
      "辨識檔位",
      "認識ディレイ設定",
      "مستوى التأخير"
    )
  },
  {
    key: "recognitionScenario",
    type: "select",
    role: "runtime_option",
    defaultValue: "ime",
    visibleWhen: [
      { field: "useNewAuth", equals: true },
      { field: "model", in: REALTIME_MODEL_IDS }
    ],
    options: SCENARIO_OPTIONS,
    label: localized(
      "Recognition scenario",
      "识别场景",
      "辨識場景",
      "認識シナリオ",
      "سيناريو التعرّف"
    )
  },
  {
    key: "smartMode",
    type: "switch",
    role: "runtime_option",
    defaultValue: false,
    visibleWhen: [
      { field: "useNewAuth", equals: true },
      { field: "model", equals: "doubao_streaming_v25" }
    ],
    label: localized(
      "Smart polish",
      "Smart 润色",
      "Smart 潤色",
      "Smart 補正",
      "تنقيح Smart"
    ),
    explainer: {
      offDesc: localized(
        "Standard transcription mode: returns speech directly as text.",
        "标准转写模式：直接输出语音识别文本。",
        "標準轉寫模式：直接輸出語音辨識文字。",
        "標準文字起こしモード：音声をそのままテキスト化します。",
        "وضع النسخ القياسي: يُخرج النص كما نُطق مباشرةً."
      ),
      onDesc: localized(
        "Smart polish mode: edits spoken corrections, additions, and deletions in place within the current utterance window. Delay is clamped automatically.",
        "Smart 润色模式：在当前识别窗口内识别口语中的修改、补充或删除意图并返回润色稿；识别档位将按官方文档自动限制。",
        "Smart 潤色模式：在目前辨識視窗內識別口語修改、補充或刪除意圖並回傳潤色稿；辨識檔位將自動限制。",
        "Smart 補正モード：発話ウィンドウ内の修正・追加・削除意図を反映した編集テキストを返します。",
        "وضع تنقيح Smart: يطبق التعديلات والإضافات والحذف المنطوق داخل النافذة الحالية."
      )
    }
  },
  {
    key: "noiseSuppression",
    type: "switch",
    role: "runtime_option",
    defaultValue: false,
    visibleWhen: [
      { field: "useNewAuth", equals: true },
      { field: "model", in: REALTIME_MODEL_IDS }
    ],
    label: localized(
      "Background noise suppression",
      "背景降噪",
      "背景降噪",
      "背景ノイズ抑制",
      "كتم ضوضاء الخلفية"
    ),
    explainer: {
      offDesc: localized(
        "Sends input audio directly without extra server-side noise suppression.",
        "不对输入音频做额外的服务端降噪处理。",
        "不對輸入音訊做額外的服務端降噪處理。",
        "サーバー側の追加ノイズ抑制を行わず、入力音声をそのまま処理します。",
        "يعالج الصوت المدخل مباشرةً دون كتم ضوضاء إضافي من الخادم."
      ),
      onDesc: localized(
        "Enables server-side noise suppression to reduce ambient background noise.",
        "开启服务端降噪，减少环境背景噪音对识别结果的干扰。",
        "開啟服務端降噪，減少環境背景噪音對辨識結果的干擾。",
        "サーバー側のノイズ抑制を有効にし、周囲の雑音による認識への影響を抑えます。",
        "يفعّل كتم الضوضاء من جهة الخادم لتقليل تشويش الخلفية."
      )
    }
  },
  {
    key: "enableAccelerateText",
    type: "switch",
    role: "runtime_option",
    defaultValue: false,
    visibleWhen: [
      { field: "useNewAuth", equals: true },
      { field: "model", in: REALTIME_MODEL_IDS }
    ],
    label: localized(
      "Accelerate text output",
      "加速出字",
      "加速出字",
      "テキスト出力高速化",
      "تسريع إخراج النص"
    ),
    explainer: {
      offDesc: localized(
        "Returns recognized text at the standard streaming pace.",
        "按默认节奏返回流式识别结果。",
        "依預設節奏回傳串流辨識結果。",
        "既定のペースでストリーミング認識結果を返します。",
        "يعيد نتائج التعرّف المتدفق بالوتيرة الافتراضية."
      ),
      onDesc: localized(
        "Outputs partial text earlier for lower perceived latency; interim text may revise more frequently.",
        "更快输出首字和中间结果以降低感知延迟，但中间文字的修正次数可能增加。",
        "更快輸出首字與中間結果以降低感知延遲，但中間文字修正次數可能增加。",
        "途中結果をより早く出力して体感遅延を下げますが、確定前の修正が増える場合があります。",
        "يُخرج النص المؤقت بشكل أسرع لتقليل التأخير الملموس، مع احتمال زيادة التعديلات المؤقتة."
      )
    }
  },
  {
    key: "ddcEnabled",
    type: "switch",
    role: "runtime_option",
    defaultValue: true,
    label: localized(
      "Enable semantic smoothing",
      "启用语义顺滑",
      "啟用語義順滑",
      "セマンティックスムージングを有効化",
      "تفعيل التنعيم الدلالي"
    ),
    explainer: {
      offDesc: localized(
        "Outputs raw recognition results without additional processing.",
        "输出原始识别结果，不做额外处理。",
        "輸出原始識別結果，不做額外處理。",
        "追加処理なしで生の認識結果を出力します。",
        "يُخرج نتائج التعرّف الخام دون معالجة إضافية."
      ),
      onDesc: localized(
        "Enables semantic smoothing to automatically optimize expression and formatting of recognition results.",
        "启用语义顺滑，自动优化识别结果的表达和格式。",
        "啟用語義順滑，自動最佳化識別結果的表達和格式。",
        "意味スムージングを有効にして、認識結果の表現と書式設定を自動的に最適化します。",
        "يفعّل التنعيم الدلالي لتحسين التعبير والتنسيق تلقائياً."
      )
    }
  },
  {
    key: "nonstreamEnabled",
    type: "switch",
    role: "runtime_option",
    defaultValue: true,
    visibleWhen: [
      { field: "useNewAuth", equals: false },
      { field: "model", in: LEGACY_ONLY_STREAMING_MODEL_IDS }
    ],
    label: localized(
      "Enable two-pass recognition",
      "启用二遍识别",
      "啟用二遍識別",
      "2パス認識を有効化",
      "تفعيل التعرّف بمرورتين"
    ),
    explainer: {
      offDesc: localized(
        "Uses only the first-pass streaming result. Text returns directly, without a second correction pass.",
        "只使用流式识别的第一遍结果，文字返回更直接，但不会再进行二次修正。",
        "只使用串流辨識的第一遍結果，文字回傳較直接，但不會再進行第二次修正。",
        "ストリーミング認識の1回目の結果のみを使用し、2回目の修正は行いません。",
        "يستخدم نتيجة البث الأولى فقط. يُعاد النص مباشرة دون مرور تصحيح ثانٍ."
      ),
      onDesc: localized(
        "The provider performs a second correction pass on the streaming result. Final text may improve, but interim text may change.",
        "服务端会对流式识别结果再进行一次修正，最终文字可能更准确，但中间结果可能发生变化。",
        "服務端會對串流辨識結果再進行一次修正，最終文字可能更準確，但中間結果可能發生變化。",
        "サービス側がストリーミング結果をもう一度修正します。最終結果が改善する場合がありますが、途中の文字は変わることがあります。",
        "ينفّذ المزود مرور تصحيح ثانٍ على نتيجة البث. قد يتحسّن النص النهائي، وقد يتغيّر النص المؤقت."
      )
    }
  },
  {
    key: "vadEnabled",
    type: "switch",
    role: "runtime_option",
    defaultValue: false,
    visibleWhen: { field: "model", in: STREAMING_MODEL_IDS },
    label: localized(
      "Enable VAD segmentation",
      "启用 VAD 分句",
      "啟用 VAD 分句",
      "VADセグメンテーションを有効化",
      "تفعيل تقسيم VAD"
    ),
    explainer: {
      offDesc: localized(
        "The recording is recognized continuously without automatic segmentation based on speech and pauses.",
        "整段录音会连续识别，不根据说话和停顿自动分段。",
        "整段錄音會連續辨識，不根據說話與停頓自動分段。",
        "録音全体を連続して認識し、発話と間に基づく自動分割は行いません。",
        "يُتعرّف على التسجيل بشكل مستمر دون تقسيم تلقائي حسب الكلام والتوقفات."
      ),
      onDesc: localized(
        "The recording is automatically segmented based on speech and pauses, which may make long results easier to read. Results depend on the audio and provider.",
        "会根据说话和停顿自动分段，长录音可能更容易阅读；实际效果取决于音频和服务端。",
        "會根據說話與停頓自動分段，長錄音可能更容易閱讀；實際效果取決於音訊與服務端。",
        "発話と間に基づいて自動分割します。長い結果が読みやすくなる場合がありますが、効果は音声とサービス側によって異なります。",
        "يُقسَّم التسجيل تلقائياً حسب الكلام والتوقفات، مما قد يسهّل قراءة النتائج الطويلة. النتيجة تعتمد على الصوت والمزود."
      )
    }
  },
  {
    key: "language",
    type: "select",
    role: "language",
    required: true,
    defaultValue: AUTO_LANGUAGE,
    visibleWhen: [
      { field: "useNewAuth", equals: false },
      { field: "model", in: LEGACY_ONLY_STREAMING_MODEL_IDS }
    ],
    options: LANGUAGE_OPTIONS,
    label: localized(
      "Recognition language",
      "识别语言",
      "辨識語言",
      "認識言語",
      "لغة التعرّف"
    )
  },
  {
    key: "volc_get_key_guide",
    type: "action_link",
    url: {
      default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#volcengine",
      "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#火山引擎-volcengine",
      "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#火山引擎-volcengine",
      zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#火山引擎-volcengine"
    },
    label: {
      default: "View Configuration Guide",
      "zh-CN": "去查看配置教程",
      "zh-TW": "去查看配置教學",
      ja: "設定ガイドを表示",
      ar: "عرض دليل الإعداد"
    }
  }
];
var plugin = {
  manifest: {
    id: "volc",
    name: localized("Volcano Engine", "豆包语音", "豆包語音", "Volcano Engine", "Volcano Engine"),
    description: localized(
      "Volcano Engine / Doubao speech recognition (Realtime 2.5/2.0 JSON WebSocket, legacy streaming WebSocket, standard file submit/query, and turbo flash file recognition).",
      "火山引擎 / 豆包语音识别（新版 Realtime 2.5/2.0 JSON WebSocket、旧版二进制流式 WebSocket、普通文件提交/查询与极速文件识别）。",
      "火山引擎 / 豆包語音辨識（新版 Realtime 2.5/2.0 JSON WebSocket、舊版二進位串流 WebSocket、普通檔案提交/查詢與極速檔案辨識）。",
      "Volcano Engine / Doubao 音声認識（新 Realtime 2.5/2.0 JSON WebSocket、旧バイナリストリーミング WebSocket、標準ファイル、高速ファイル）。",
      "التعرّف على الكلام عبر Volcano Engine / Doubao (بث Realtime 2.5/2.0 JSON WebSocket، وبث قديم، والملفات القياسية والسريعة)."
    ),
    releaseNotes: localized(
      "Added structured recognition context segments (1-2 turns for Realtime 2.5 and dialog_ctx) and explicit hotword/context manifest declarations.",
      "支持结构化识别上下文分段（Realtime 2.5 与 dialog_ctx 多轮输入）及热词/上下文能力声明。",
      "支援結構化辨識上下文分段（Realtime 2.5 與 dialog_ctx 多輪輸入）及熱詞/上下文能力宣告。",
      "構造化された認識コンテキストセグメント（Realtime 2.5 および dialog_ctx の複数ターン）と、ホットワード・文脈能力宣言に対応しました。",
      "تم دعم مقاطع سياق التعرّف المهيكلة وإعلانات الكلمات الساخنة والسياق الصريحة."
    ),
    version: "1.2.3",
    minApiVersion: 1,
    tags: ["online", "recommended", "streaming", "non_streaming", "chinese_dialect", "accurate"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords", "context_prompt"],
    hotwords: {
      maxWords: 1e3
    },
    contextInput: {
      maxChars: MAX_VOLC_CONTEXT_CHARS
    },
    allowedDomains: ["openspeech.bytedance.com"],
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: SAMPLE_RATE,
    streamFrameMs: 100,
    logRedaction: {
      sensitiveHeaders: ["x-api-key", "x-api-access-key", "x-api-app-key"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "model", in: ["", "doubao_streaming_v25", "doubao_streaming_v2"] },
          mode: "mapped_fallback",
          fallbackModel: "doubao_file_v2",
          fallbackModelLabel: localized(
            "Doubao standard file recognition 2.0",
            "豆包普通文件识别 2.0",
            "豆包普通檔案辨識 2.0",
            "Doubao標準ファイル認識 2.0",
            "تعرّف ملفات Doubao القياسي 2.0"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Doubao standard file recognition 2.0”",
            "录音重识别回退：支持，将使用“豆包普通文件识别 2.0”",
            "錄音重新辨識回退：支援，將使用「豆包普通檔案辨識 2.0」",
            "録音の再認識フォールバック：対応済み。「Doubao標準ファイル認識 2.0」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “تعرّف ملفات Doubao القياسي 2.0”"
          )
        },
        {
          when: { field: "model", equals: "doubao_streaming_v1" },
          mode: "mapped_fallback",
          fallbackModel: "doubao_file_turbo_v1",
          fallbackModelLabel: localized(
            "Doubao turbo file recognition 1.0",
            "豆包极速文件识别 1.0",
            "豆包極速檔案辨識 1.0",
            "Doubao高速ファイル認識 1.0",
            "تعرّف ملفات Doubao السريع 1.0"
          ),
          notice: localized(
            "Recording re-recognition fallback: supported. Will use “Doubao turbo file recognition 1.0”",
            "录音重识别回退：支持，将使用“豆包极速文件识别 1.0”",
            "錄音重新辨識回退：支援，將使用「豆包極速檔案辨識 1.0」",
            "録音の再認識フォールバック：対応済み。「Doubao高速ファイル認識 1.0」を使用します",
            "الرجوع لإعادة التعرّف من التسجيل: مدعوم، وسيُستخدم “تعرّف ملفات Doubao السريع 1.0”"
          )
        },
        {
          when: { field: "model", in: ["doubao_file_v2", "doubao_file_v1", "doubao_file_turbo_v1"] },
          mode: "direct_file"
        }
      ],
      defaultMode: "unsupported"
    },
    configSchema
  },
  resolveMode(ctx) {
    return resolveModel(ctx).streaming ? "streaming" : "batch";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      compressedBatchFormat: "ogg_opus_16k",
      streamSampleRate: SAMPLE_RATE
    };
  },
  async recognize(audio, ctx) {
    const creds = readCredentials(ctx);
    if (missingCredentialMessage(creds) !== null) {
      return missingCredentialResult(creds);
    }
    const batchModel = resolveBatchModel(resolveModel(ctx));
    if (batchModel.protocol === "standard_file") {
      return recognizeStandardFile(audio, ctx, batchModel, creds);
    }
    return recognizeTurboFile(audio, ctx, batchModel, creds);
  },
  createStreamSession(ctx, emitter) {
    return createStreamSession(ctx, emitter);
  }
};
var index_default = plugin;
export {
  index_default as default
};
