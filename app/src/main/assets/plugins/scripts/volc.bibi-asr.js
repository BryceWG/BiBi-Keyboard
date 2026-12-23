// plugins/volc/index.ts
var WS_URL = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async";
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
var DEFAULT_MODEL_ID = "doubao_streaming_v2";
var STREAMING_MODEL_IDS = ["doubao_streaming_v2", "doubao_streaming_v1"];
var AUTO_LANGUAGE = "auto";
var MODELS = {
  doubao_streaming_v2: {
    id: "doubao_streaming_v2",
    protocol: "stream",
    streaming: true,
    resourceId: "volc.seedasr.sauc.duration",
    fileFallbackId: "doubao_file_v2"
  },
  doubao_streaming_v1: {
    id: "doubao_streaming_v1",
    protocol: "stream",
    streaming: true,
    resourceId: "volc.bigasr.sauc.duration",
    fileFallbackId: "doubao_file_turbo_v1"
  },
  doubao_file_v2: {
    id: "doubao_file_v2",
    protocol: "standard_file",
    streaming: false,
    resourceId: "volc.seedasr.auc",
    fileFallbackId: null
  },
  doubao_file_v1: {
    id: "doubao_file_v1",
    protocol: "standard_file",
    streaming: false,
    resourceId: "volc.bigasr.auc",
    fileFallbackId: null
  },
  doubao_file_turbo_v1: {
    id: "doubao_file_turbo_v1",
    protocol: "turbo_file",
    streaming: false,
    resourceId: "volc.bigasr.auc_turbo",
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
function resolveModel(ctx) {
  const raw = readString(configOf(ctx).model).trim();
  return MODELS[raw] ?? MODELS[DEFAULT_MODEL_ID];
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
function buildRequestOptions(ddcEnabled, ctx, includeHotwords) {
  const request = {
    model_name: "bigmodel",
    enable_itn: true,
    enable_punc: true,
    enable_ddc: ddcEnabled
  };
  if (!includeHotwords) return request;
  const seen = /* @__PURE__ */ new Set();
  const words = [];
  for (const { word } of ctx.hotwords) {
    const term = word.trim();
    if (!term) continue;
    const key = term.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    words.push(term);
  }
  const contextText = (ctx.contextPrompt ?? "").trim();
  if (words.length > 0 || contextText.length > 0) {
    const payload = {};
    if (words.length > 0) {
      payload.hotwords = words.map((word) => ({ word }));
    }
    if (contextText.length > 0) {
      payload.context_type = "dialog_ctx";
      payload.context_data = [{ text: contextText }];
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
  const base64Audio = host.crypto.base64Encode(audio);
  const ddcEnabled = readBool(configOf(ctx).ddcEnabled, true);
  const body = {
    user: { uid: creds.appKey },
    audio: buildFlashAudioPayload(base64Audio, audio),
    request: buildRequestOptions(ddcEnabled, ctx, true)
  };
  const requestId = host.crypto.uuid();
  const headers = buildFileHeaders(creds, model.resourceId, requestId);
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
  const base64Audio = host.crypto.base64Encode(audio);
  const config = configOf(ctx);
  const ddcEnabled = readBool(config.ddcEnabled, true);
  const language = normalizeLanguage(config.language);
  const requestId = host.crypto.uuid();
  const secrets = credentialSecrets(creds);
  const submitBody = {
    user: { uid: creds.appKey },
    audio: buildStandardAudioPayload(base64Audio, audio, language),
    request: buildRequestOptions(ddcEnabled, ctx, false)
  };
  const submitHeaders = buildFileHeaders(creds, model.resourceId, requestId);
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
    const queryHeaders = buildFileHeaders(creds, model.resourceId, requestId);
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
    user: { uid: creds.appKey },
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
function createStreamSession(ctx, emitter) {
  const model = resolveModel(ctx);
  const creds = readCredentials(ctx);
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
          headers: buildWsHeaders(creds, model.resourceId, connectId),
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
var MODEL_OPTIONS = [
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
        "Uses the classic App Key / Access Key authentication.",
        "使用经典的 App Key / Access Key 鉴权方式。",
        "使用經典的 App Key / Access Key 鑑權方式。",
        "従来の App Key / Access Key 認証を使用します。",
        "يستخدم مصادقة App Key / Access Key التقليدية."
      ),
      onDesc: localized(
        "Uses the newer X-Api-Key authentication. Choose the method that matches your Volcano Engine console credentials.",
        "使用较新的 X-Api-Key 鉴权方式。请选择与火山引擎控制台凭证一致的方式。",
        "使用較新的 X-Api-Key 鑑權方式。請選擇與火山引擎控制台憑證一致的方式。",
        "新しい X-Api-Key 認証を使用します。Volcano Engine コンソールの認証情報に合う方式を選んでください。",
        "يستخدم مصادقة X-Api-Key الأحدث. اختر الطريقة التي تطابق بيانات اعتماد وحدة تحكم Volcano Engine."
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
    defaultValue: DEFAULT_MODEL_ID,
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
    key: "ddcEnabled",
    type: "switch",
    role: "runtime_option",
    defaultValue: true,
    label: localized(
      "Enable semantic smoothing (experimental)",
      "启用语义顺滑（实验性）",
      "啟用語義順滑（實驗性）",
      "セマンティックスムージングを有効化（実験的）",
      "تفعيل التنعيم الدلالي (تجريبي)"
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
        "Enables semantic smoothing to automatically optimize expression and formatting of recognition results. Experimental feature.",
        "启用语义顺滑，自动优化识别结果的表达和格式。实验性功能。",
        "啟用語義順滑，自動最佳化識別結果的表達和格式。實驗性功能。",
        "意味スムージングを有効にして、認識結果の表現と書式設定を自動的に最適化します。実験的機能です。",
        "يفعّل التنعيم الدلالي لتحسين التعبير والتنسيق تلقائياً. ميزة تجريبية."
      )
    }
  },
  {
    key: "nonstreamEnabled",
    type: "switch",
    role: "runtime_option",
    defaultValue: true,
    visibleWhen: { field: "model", in: STREAMING_MODEL_IDS },
    label: localized(
      "Enable two-pass recognition (experimental)",
      "启用二遍识别（实验性）",
      "啟用二遍識別（實驗性）",
      "2パス認識を有効化（実験的）",
      "تفعيل التعرّف بمرورتين (تجريبي)"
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
      "Enable VAD segmentation (experimental)",
      "启用 VAD 分句（实验性）",
      "啟用 VAD 分句（實驗性）",
      "VADセグメンテーションを有効化（実験的）",
      "تفعيل تقسيم VAD (تجريبي)"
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
    visibleWhen: { field: "model", in: STREAMING_MODEL_IDS },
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
      "Volcano Engine / Doubao speech recognition (streaming WebSocket, standard file submit/query, and turbo flash file recognition).",
      "火山引擎 / 豆包语音识别（流式 WebSocket、普通文件提交/查询与极速文件识别）。",
      "火山引擎 / 豆包語音辨識（串流 WebSocket、普通檔案提交/查詢與極速檔案辨識）。",
      "Volcano Engine / Doubao 音声認識（ストリーミング WebSocket、標準ファイルの送信/照会、高速ファイル認識）。",
      "التعرّف على الكلام عبر Volcano Engine / Doubao (بث WebSocket، وإرسال/استعلام الملفات القياسي، وتعرّف الملفات السريع)."
    ),
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["online", "recommended", "streaming", "non_streaming", "chinese_dialect", "accurate"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords", "context_prompt"],
    allowedDomains: ["openspeech.bytedance.com"],
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: SAMPLE_RATE,
    streamFrameMs: 200,
    logRedaction: {
      sensitiveHeaders: ["x-api-key", "x-api-access-key", "x-api-app-key"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "model", in: ["", "doubao_streaming_v2"] },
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
    const model = resolveModel(ctx);
    if (model.protocol === "standard_file") {
      return recognizeStandardFile(audio, ctx, model, creds);
    }
    return recognizeTurboFile(audio, ctx, model, creds);
  },
  createStreamSession(ctx, emitter) {
    return createStreamSession(ctx, emitter);
  }
};
var index_default = plugin;
export {
  index_default as default
};
