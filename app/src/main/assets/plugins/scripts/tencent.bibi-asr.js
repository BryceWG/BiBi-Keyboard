// plugins/tencent/index.ts
var TENCENT_HOST = "asr.cloud.tencent.com";
var TENCENT_API_HOST = "asr.tencentcloudapi.com";
var TENCENT_API_SERVICE = "asr";
var TENCENT_API_VERSION = "2019-06-14";
var TENCENT_API_CONTENT_TYPE = "application/json; charset=utf-8";
var FLASH_PATH_PREFIX = "/asr/flash/v1/";
var LIVE_PATH_PREFIX = "/asr/v2/";
var CONTENT_TYPE_OCTET_STREAM = "application/octet-stream";
var LIVE_END_MESSAGE = '{"type": "end"}';
var DEFAULT_CATEGORY_ID = "standard_stream";
var DEFAULT_MODEL_ID = "16k_zh";
var VAD_CATEGORY_IDS = ["large_stream_2_0", "large_stream_1_0", "standard_stream"];
var DEFAULT_TENCENT_VOCAB_PREFIX = "asrkb";
var TENCENT_MAX_HOTWORDS = 1e3;
var TENCENT_DEFAULT_HOTWORD_WEIGHT = 4;
var TENCENT_MIN_HOTWORD_WEIGHT = 1;
var TENCENT_MAX_HOTWORD_WEIGHT = 11;
var TENCENT_MAX_CJK_CHARS = 10;
var TENCENT_MAX_LATIN_CHARS = 30;
var TENCENT_VOCAB_LIST_PAGE_SIZE = 100;
var TENCENT_VOCAB_LIST_MAX_PAGES = 5;
var TENCENT_SYNC_REQUEST_TIMEOUT_MS = 2e4;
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
function readDirectText(value) {
  if (typeof value === "string") return value;
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
function toInt(value, fallback) {
  if (typeof value === "number" && Number.isFinite(value)) return Math.trunc(value);
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (/^-?\d+$/.test(trimmed)) {
      const parsed = Number(trimmed);
      if (Number.isSafeInteger(parsed)) return parsed;
    }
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
var LABEL_APP_ID = localized("AppId", "AppId", "AppId", "AppId", "AppId");
var LABEL_SECRET_ID = localized("SecretId", "SecretId", "SecretId", "SecretId", "SecretId");
var LABEL_SECRET_KEY = localized("SecretKey", "SecretKey", "SecretKey", "SecretKey", "SecretKey");
var LABEL_ENGINE_CATEGORY = localized(
  "Recognition engine",
  "识别引擎",
  "辨識引擎",
  "認識エンジン",
  "محرك التعرف"
);
var LABEL_ENGINE_LANGUAGE = localized(
  "Language",
  "识别语言",
  "辨識語言",
  "認識言語",
  "اللغة"
);
var LABEL_VAD_ENABLED = localized(
  "Auto sentence break",
  "自动断句",
  "自動斷句",
  "自動文分割",
  "تقسيم الجمل تلقائيًا"
);
var LABEL_CATEGORY_HY_STREAM = localized(
  "Hy ASR (Streaming)",
  "混元 Hy ASR（流式）",
  "混元 Hy ASR（串流）",
  "Hy ASR（ストリーミング）",
  "Hy ASR (بث مباشر)"
);
var LABEL_CATEGORY_LARGE_STREAM_2_0 = localized(
  "Large model streaming ASR 2.0",
  "大模型流式语音识别 2.0",
  "大模型串流語音辨識 2.0",
  "大規模モデル ストリーミング音声認識 2.0",
  "التعرف الصوتي المتدفق بالنموذج الكبير 2.0"
);
var LABEL_CATEGORY_LARGE_STREAM_1_0 = localized(
  "Large model streaming ASR 1.0",
  "大模型流式语音识别 1.0",
  "大模型串流語音辨識 1.0",
  "大規模モデル ストリーミング音声認識 1.0",
  "التعرف الصوتي المتدفق بالنموذج الكبير 1.0"
);
var LABEL_CATEGORY_STANDARD_STREAM = localized(
  "Standard streaming ASR",
  "普通流式语音识别",
  "一般串流語音辨識",
  "標準ストリーミング音声認識",
  "التعرف الصوتي المتدفق القياسي"
);
var LABEL_CATEGORY_LARGE_FILE = localized(
  "Large model file ASR (Flash)",
  "大模型录音文件识别极速版",
  "大模型錄音檔辨識極速版",
  "大規模モデル 音声ファイル認識（高速版）",
  "التعرف على ملفات الصوت بالنموذج الكبير (سريع)"
);
var LABEL_CATEGORY_STANDARD_FILE = localized(
  "Standard file ASR (Flash)",
  "普通录音文件识别极速版",
  "一般錄音檔辨識極速版",
  "標準音声ファイル認識（高速版）",
  "التعرف القياسي على ملفات الصوت (سريع)"
);
var LABEL_LANG_ZH_EN = localized(
  "Chinese & English",
  "中英语言",
  "中英語言",
  "中国語・英語",
  "الصينية والإنجليزية"
);
var LABEL_LANG_MULTI_LANG = localized(
  "Multilingual",
  "多语言",
  "多語言",
  "多言語",
  "متعدد اللغات"
);
var LABEL_LANG_ZH = localized(
  "Chinese (general)",
  "中文通用",
  "中文通用",
  "中国語（標準）",
  "الصينية (عامة)"
);
var LABEL_LANG_ZH_TW = localized(
  "Chinese (traditional)",
  "中文繁体",
  "中文繁體",
  "中国語（繁体字）",
  "الصينية (التقليدية)"
);
var LABEL_LANG_ZH_EDU = localized(
  "Chinese (education)",
  "中文教育",
  "中文教育",
  "中国語（教育）",
  "الصينية (تعليمية)"
);
var LABEL_LANG_ZH_MEDICAL = localized(
  "Chinese (medical)",
  "中文医疗",
  "中文醫療",
  "中国語（医療）",
  "الصينية (طبية)"
);
var LABEL_LANG_ZH_COURT = localized(
  "Chinese (court)",
  "中文法庭",
  "中文法庭",
  "中国語（法廷）",
  "الصينية (محاكم)"
);
var LABEL_LANG_ZH_PY = localized(
  "Chinese-English-Cantonese",
  "中英粤混合",
  "中英粵混合",
  "中英粤混在",
  "مختلط صيني-إنجليزي-كانتوني"
);
var LABEL_LANG_YUE = localized("Cantonese", "粤语", "粵語", "広東語", "الكانتونية");
var LABEL_LANG_EN = localized(
  "English (general)",
  "英语通用",
  "英文通用",
  "英語（標準）",
  "الإنجليزية (عامة)"
);
var LABEL_LANG_EN_GAME = localized(
  "English (gaming)",
  "英语游戏",
  "英文遊戲",
  "英語（ゲーム）",
  "الإنجليزية (ألعاب)"
);
var LABEL_LANG_EN_EDU = localized(
  "English (education)",
  "英语教育",
  "英文教育",
  "英語（教育）",
  "الإنجليزية (تعليمية)"
);
var LABEL_LANG_KO = localized("Korean", "韩语", "韓語", "韓国語", "الكورية");
var LABEL_LANG_JA = localized("Japanese", "日语", "日語", "日本語", "اليابانية");
var LABEL_LANG_TH = localized("Thai", "泰语", "泰語", "タイ語", "التايلاندية");
var LABEL_LANG_ID = localized("Indonesian", "印尼语", "印尼語", "インドネシア語", "الإندونيسية");
var LABEL_LANG_VI = localized("Vietnamese", "越南语", "越南語", "ベトナム語", "الفيتنامية");
var LABEL_LANG_MS = localized("Malay", "马来语", "馬來語", "マレー語", "الماليزية");
var LABEL_LANG_FIL = localized("Filipino", "菲律宾语", "菲律賓語", "フィリピン語", "الفلبينية");
var LABEL_LANG_PT = localized("Portuguese", "葡萄牙语", "葡萄牙語", "ポルトガル語", "البرتغالية");
var LABEL_LANG_TR = localized("Turkish", "土耳其语", "土耳其語", "トルコ語", "التركية");
var LABEL_LANG_AR = localized("Arabic", "阿拉伯语", "阿拉伯語", "アラビア語", "العربية");
var LABEL_LANG_ES = localized("Spanish", "西班牙语", "西班牙語", "スペイン語", "الإسبانية");
var LABEL_LANG_HI = localized("Hindi", "印地语", "印地語", "ヒンディー語", "الهندية");
var LABEL_LANG_FR = localized("French", "法语", "法語", "フランス語", "الفرنسية");
var LABEL_LANG_DE = localized("German", "德语", "德語", "ドイツ語", "الألمانية");
var CATEGORIES = [
  {
    id: "hy_stream",
    label: LABEL_CATEGORY_HY_STREAM,
    streaming: true,
    supportsServerVad: false,
    models: [{ id: "Hy-ASR", label: LABEL_CATEGORY_HY_STREAM }]
  },
  {
    id: "large_stream_2_0",
    label: LABEL_CATEGORY_LARGE_STREAM_2_0,
    streaming: true,
    supportsServerVad: true,
    models: [{ id: "16k_zh_en_2.0", label: LABEL_LANG_ZH_EN }]
  },
  {
    id: "large_stream_1_0",
    label: LABEL_CATEGORY_LARGE_STREAM_1_0,
    streaming: true,
    supportsServerVad: true,
    models: [
      { id: "16k_zh_en", label: LABEL_LANG_ZH_EN },
      { id: "16k_multi_lang", label: LABEL_LANG_MULTI_LANG },
      { id: "16k_en_large", label: LABEL_LANG_EN }
    ]
  },
  {
    id: "standard_stream",
    label: LABEL_CATEGORY_STANDARD_STREAM,
    streaming: true,
    supportsServerVad: true,
    models: [
      { id: "16k_zh", label: LABEL_LANG_ZH },
      { id: "16k_zh-TW", label: LABEL_LANG_ZH_TW },
      { id: "16k_zh_edu", label: LABEL_LANG_ZH_EDU },
      { id: "16k_zh_medical", label: LABEL_LANG_ZH_MEDICAL },
      { id: "16k_zh_court", label: LABEL_LANG_ZH_COURT },
      { id: "16k_yue", label: LABEL_LANG_YUE },
      { id: "16k_en", label: LABEL_LANG_EN },
      { id: "16k_en_game", label: LABEL_LANG_EN_GAME },
      { id: "16k_en_edu", label: LABEL_LANG_EN_EDU },
      { id: "16k_ko", label: LABEL_LANG_KO },
      { id: "16k_ja", label: LABEL_LANG_JA },
      { id: "16k_th", label: LABEL_LANG_TH },
      { id: "16k_id", label: LABEL_LANG_ID },
      { id: "16k_vi", label: LABEL_LANG_VI },
      { id: "16k_ms", label: LABEL_LANG_MS },
      { id: "16k_fil", label: LABEL_LANG_FIL },
      { id: "16k_pt", label: LABEL_LANG_PT },
      { id: "16k_tr", label: LABEL_LANG_TR },
      { id: "16k_ar", label: LABEL_LANG_AR },
      { id: "16k_es", label: LABEL_LANG_ES },
      { id: "16k_hi", label: LABEL_LANG_HI },
      { id: "16k_fr", label: LABEL_LANG_FR },
      { id: "16k_de", label: LABEL_LANG_DE }
    ]
  },
  {
    id: "large_file",
    label: LABEL_CATEGORY_LARGE_FILE,
    streaming: false,
    supportsServerVad: false,
    models: [
      { id: "16k_zh_en", label: LABEL_LANG_ZH_EN },
      { id: "16k_multi_lang", label: LABEL_LANG_MULTI_LANG }
    ]
  },
  {
    id: "standard_file",
    label: LABEL_CATEGORY_STANDARD_FILE,
    streaming: false,
    supportsServerVad: false,
    models: [
      { id: "16k_zh", label: LABEL_LANG_ZH },
      { id: "16k_zh-PY", label: LABEL_LANG_ZH_PY },
      { id: "16k_yue", label: LABEL_LANG_YUE },
      { id: "16k_en", label: LABEL_LANG_EN },
      { id: "16k_ja", label: LABEL_LANG_JA },
      { id: "16k_ko", label: LABEL_LANG_KO },
      { id: "16k_vi", label: LABEL_LANG_VI },
      { id: "16k_ms", label: LABEL_LANG_MS },
      { id: "16k_id", label: LABEL_LANG_ID },
      { id: "16k_fil", label: LABEL_LANG_FIL },
      { id: "16k_th", label: LABEL_LANG_TH },
      { id: "16k_pt", label: LABEL_LANG_PT },
      { id: "16k_tr", label: LABEL_LANG_TR },
      { id: "16k_ar", label: LABEL_LANG_AR },
      { id: "16k_es", label: LABEL_LANG_ES },
      { id: "16k_hi", label: LABEL_LANG_HI },
      { id: "16k_fr", label: LABEL_LANG_FR },
      { id: "16k_de", label: LABEL_LANG_DE }
    ]
  }
];
var CATEGORY_OPTIONS = CATEGORIES.map((category) => ({
  value: category.id,
  label: category.label
}));
function buildModelOptions() {
  const options = [];
  const seen = /* @__PURE__ */ new Set();
  for (const category of CATEGORIES) {
    for (const model of category.models) {
      if (seen.has(model.id)) continue;
      seen.add(model.id);
      options.push({ value: model.id, label: model.label });
    }
  }
  return options;
}
var MODEL_OPTIONS = buildModelOptions();
function findCategory(categoryId) {
  return CATEGORIES.find((category) => category.id === categoryId) ?? null;
}
function defaultCategory() {
  const category = findCategory(DEFAULT_CATEGORY_ID) ?? CATEGORIES[0];
  if (!category) throw new Error("Tencent ASR category catalog is empty");
  return category;
}
function defaultModelFor(category) {
  const preferred = category.models.find((model) => model.id === DEFAULT_MODEL_ID);
  if (preferred) return preferred;
  const first = category.models[0];
  if (!first) throw new Error("Tencent ASR model catalog is empty");
  return first;
}
function resolveSelection(config) {
  const categoryId = readDirectText(config.engineCategory);
  const wantedModel = readDirectText(config.engineType).trim();
  if (wantedModel === "Hy-ASR-3.0-preview") {
    const hy = findCategory("hy_stream") ?? defaultCategory();
    return { category: hy, model: defaultModelFor(hy) };
  }
  const category = findCategory(categoryId);
  if (category) {
    const model = category.models.find((candidate) => candidate.id === wantedModel) ?? defaultModelFor(category);
    return { category, model };
  }
  if (wantedModel.length > 0) {
    for (const candidate of CATEGORIES) {
      const found = candidate.models.find((model) => model.id === wantedModel);
      if (found) return { category: candidate, model: found };
    }
  }
  const fallbackCategory = defaultCategory();
  return { category: fallbackCategory, model: defaultModelFor(fallbackCategory) };
}
function resolveCredentials(config) {
  const appId = readDirectText(config.appId).trim();
  const secretId = readDirectText(config.secretId).trim();
  const secretKey = readDirectText(config.secretKey).trim();
  if (appId.length === 0 || secretId.length === 0 || secretKey.length === 0) return null;
  return { appId, secretId, secretKey };
}
function urlEncode(value) {
  const bytes = host.codec.utf8Encode(value);
  let out = "";
  for (const byte of bytes) {
    if (byte >= 48 && byte <= 57 || byte >= 65 && byte <= 90 || byte >= 97 && byte <= 122 || byte === 45 || byte === 46 || byte === 95 || byte === 42) {
      out += String.fromCharCode(byte);
    } else if (byte === 32) {
      out += "+";
    } else {
      out += `%${byte.toString(16).toUpperCase().padStart(2, "0")}`;
    }
  }
  return out;
}
function buildSortedQuery(params) {
  return Object.keys(params).sort().map((key) => `${key}=${urlEncode(params[key] ?? "")}`).join("&");
}
function hmacSha1Base64(secretKey, plainText) {
  return host.crypto.base64Encode(host.crypto.hmacSha1(secretKey, plainText));
}
function getPrecompiledTencentHotwordId(ctx) {
  const creds = resolveCredentials(ctx.config);
  if (creds === null) return null;
  const raw = ctx.precompiledHotwordId;
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  return trimmed.length > 0 ? trimmed : null;
}
function sanitizeText(raw, values) {
  let out = raw;
  for (const value of values) {
    if (value.length === 0) continue;
    out = out.split(value).join("***");
  }
  out = out.replace(
    /\b(authorization)\b\s*[:=]\s*(?:(?:bearer|basic)\s+)?(?:"[^"]*"|'[^']*'|[^\s,;}]+)/gi,
    "$1=***"
  );
  out = out.replace(
    /\b(appid|signature|secretid|secret_key|secretkey)\b\s*[:=]\s*(?:"[^"]*"|'[^']*'|[^\s,;&}]+)/gi,
    "$1=***"
  );
  return out.slice(0, 200);
}
function buildFlashRequest(creds, engineType, timestampSeconds, hotwordId) {
  const params = {
    engine_type: engineType,
    secretid: creds.secretId,
    timestamp: String(timestampSeconds),
    voice_format: "wav"
  };
  if (hotwordId !== null && hotwordId.length > 0) params.hotword_id = hotwordId;
  const query = buildSortedQuery(params);
  const path = `${FLASH_PATH_PREFIX}${creds.appId}`;
  const signaturePlain = `POST${TENCENT_HOST}${path}?${query}`;
  const authorization = hmacSha1Base64(creds.secretKey, signaturePlain);
  return {
    url: `https://${TENCENT_HOST}${path}?${query}`,
    authorization
  };
}
function buildLiveWsUrl(selection, creds, vadEnabled, nowMs, hotwordId) {
  const timestamp = Math.floor(nowMs / 1e3);
  const expired = timestamp + 86400;
  const nonce = 1e6 + Math.floor(Math.random() * 9e6);
  const voiceId = host.crypto.uuid().replace(/-/g, "").toLowerCase();
  const needvad = selection.category.supportsServerVad && vadEnabled ? 1 : 0;
  const params = {
    engine_model_type: selection.model.id,
    expired: String(expired),
    needvad: String(needvad),
    nonce: String(nonce),
    secretid: creds.secretId,
    timestamp: String(timestamp),
    voice_format: "1",
    voice_id: voiceId
  };
  if (hotwordId !== null && hotwordId.length > 0) params.hotword_id = hotwordId;
  const query = buildSortedQuery(params);
  const path = `${LIVE_PATH_PREFIX}${creds.appId}`;
  const signaturePlain = `${TENCENT_HOST}${path}?${query}`;
  const signature = hmacSha1Base64(creds.secretKey, signaturePlain);
  return `wss://${TENCENT_HOST}${path}?${query}&signature=${urlEncode(signature)}`;
}
function extractApiError(body) {
  if (body.trim().length === 0) return null;
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return null;
    const code = toInt(parsed.code, 0);
    if (code === 0) {
      const response = isRecord(parsed.Response) ? parsed.Response : null;
      const error = response !== null && isRecord(response.Error) ? response.Error : null;
      if (error === null) return null;
      const errCode = readDirectText(error.Code).trim();
      const errMessage = readDirectText(error.Message).trim();
      const parts2 = [errCode, errMessage].filter((part) => part.length > 0);
      if (parts2.length === 0) return null;
      return { code: errCode.length > 0 ? errCode : "business_error", message: parts2.join(": ") };
    }
    const message = readDirectText(parsed.message).trim();
    const parts = [String(code), message].filter((part) => part.length > 0);
    return { code, message: parts.join(": ") };
  } catch (_) {
    return null;
  }
}
function parseFlashResult(body) {
  try {
    const parsed = JSON.parse(body);
    if (!isRecord(parsed)) return null;
    const results = parsed.flash_result;
    if (!Array.isArray(results) || results.length === 0) return null;
    const first = results[0];
    if (!isRecord(first)) return null;
    const text = readDirectText(first.text).trim();
    return text.length > 0 ? text : null;
  } catch (_) {
    return null;
  }
}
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
function classifyTencentFailure(rawCode, rawMessage, secrets, httpStatus) {
  const code = normalizeSyncErrorCode(
    rawCode,
    httpStatus !== void 0 ? `HTTP_${httpStatus}` : "API_ERROR"
  );
  const safeMessage = sanitizeText(rawMessage.trim(), secrets);
  const message = safeMessage.length > 0 ? `Tencent hotword sync failed: ${safeMessage}` : `Tencent hotword sync failed: ${code}`;
  if (httpStatus !== void 0) {
    return {
      ok: false,
      code,
      message,
      retryable: isRetryableSyncHttpStatus(httpStatus),
      authFailure: httpStatus === 401 || httpStatus === 403
    };
  }
  const lower = code.toLowerCase();
  return {
    ok: false,
    code,
    message,
    retryable: lower.startsWith("internalerror") || lower.startsWith("requestlimitexceeded"),
    authFailure: lower.startsWith("authfailure") || lower.startsWith("unauthorizedoperation")
  };
}
function mapTencentHostFailure(error) {
  const code = normalizeSyncErrorCode(readHostErrorCode(error), "HOST_ERROR");
  let message = "Tencent hotword sync request failed";
  if (code === "TIMEOUT") message = "Tencent hotword sync request timed out";
  else if (code === "NETWORK_ERROR") message = "Tencent hotword sync network request failed";
  else if (code === "DOMAIN_NOT_ALLOWED") message = "Request host is not allowed by plugin manifest";
  else if (code === "INVALID_URL") message = "Invalid HTTP(S) URL";
  else if (code === "CANCELED") message = "Tencent hotword sync request canceled";
  return {
    ok: false,
    code,
    message,
    retryable: code === "TIMEOUT" || code === "NETWORK_ERROR",
    authFailure: false
  };
}
function tencentApiFailureResult(failure) {
  return hotwordSyncError(failure.code, failure.message, failure.retryable);
}
function sha256Hex(value, bridge) {
  return bridge.crypto.hexEncode(bridge.crypto.sha256(value));
}
function buildTencentAuthorization(secretId, secretKey, timestamp, payload, bridge) {
  const date = new Date(timestamp * 1e3).toISOString().slice(0, 10);
  const canonicalRequest = [
    "POST",
    "/",
    "",
    `content-type:${TENCENT_API_CONTENT_TYPE}`,
    `host:${TENCENT_API_HOST}`,
    "",
    "content-type;host",
    sha256Hex(payload, bridge)
  ].join("\n");
  const credentialScope = `${date}/${TENCENT_API_SERVICE}/tc3_request`;
  const stringToSign = [
    "TC3-HMAC-SHA256",
    String(timestamp),
    credentialScope,
    sha256Hex(canonicalRequest, bridge)
  ].join("\n");
  const secretDate = bridge.crypto.hmacSha256("TC3" + secretKey, date);
  const secretService = bridge.crypto.hmacSha256(secretDate, TENCENT_API_SERVICE);
  const secretSigning = bridge.crypto.hmacSha256(secretService, "tc3_request");
  const signature = bridge.crypto.hexEncode(
    bridge.crypto.hmacSha256(secretSigning, stringToSign)
  );
  return `TC3-HMAC-SHA256 Credential=${secretId}/${credentialScope}, SignedHeaders=content-type;host, Signature=${signature}`;
}
async function callTencentAsrVocabApi(creds, action, payload, bridge) {
  const body = JSON.stringify(payload);
  let timestamp;
  let authorization;
  try {
    timestamp = Math.floor(Date.now() / 1e3);
    authorization = buildTencentAuthorization(
      creds.secretId,
      creds.secretKey,
      timestamp,
      body,
      bridge
    );
  } catch (_) {
    return {
      ok: false,
      code: "SIGN_FAILED",
      message: "Failed to sign Tencent Cloud request",
      retryable: false,
      authFailure: false
    };
  }
  let response;
  try {
    response = await bridge.http.request({
      url: `https://${TENCENT_API_HOST}/`,
      method: "POST",
      headers: {
        Authorization: authorization,
        "Content-Type": TENCENT_API_CONTENT_TYPE,
        "X-TC-Action": action,
        "X-TC-Timestamp": String(timestamp),
        "X-TC-Version": TENCENT_API_VERSION
      },
      textBody: body,
      timeoutMs: TENCENT_SYNC_REQUEST_TIMEOUT_MS,
      logModel: TENCENT_API_SERVICE,
      logRequestStructure: `action=${action}; json body (vocab payload omitted)`
    });
  } catch (error2) {
    return mapTencentHostFailure(error2);
  }
  const secrets = [creds.appId, creds.secretId, creds.secretKey];
  if (!response.ok) {
    let code = `HTTP_${response.status}`;
    let message = "";
    try {
      const parsedFailure = JSON.parse(response.text);
      if (isRecord(parsedFailure) && isRecord(parsedFailure.Response)) {
        const error2 = parsedFailure.Response.Error;
        if (isRecord(error2)) {
          code = readDirectText(error2.Code).trim() || code;
          message = readDirectText(error2.Message).trim();
        }
      }
    } catch (_) {
    }
    if (message.length === 0) {
      message = sanitizeText(response.text, secrets).trim() || `HTTP ${response.status}`;
    }
    return classifyTencentFailure(code, message, secrets, response.status);
  }
  let parsed;
  try {
    parsed = JSON.parse(response.text);
  } catch (_) {
    return {
      ok: false,
      code: "INVALID_RESPONSE",
      message: "Tencent Cloud returned invalid JSON",
      retryable: true,
      authFailure: false
    };
  }
  if (!isRecord(parsed) || !isRecord(parsed.Response)) {
    return {
      ok: false,
      code: "INVALID_RESPONSE",
      message: "Tencent Cloud returned an invalid response",
      retryable: true,
      authFailure: false
    };
  }
  const apiResponse = parsed.Response;
  const error = isRecord(apiResponse.Error) ? apiResponse.Error : null;
  if (error !== null) {
    const code = readDirectText(error.Code).trim() || "API_ERROR";
    const message = readDirectText(error.Message).trim() || "Tencent Cloud API error";
    try {
      bridge.http.markBusinessError(
        response.requestId,
        code,
        sanitizeText(message, secrets)
      );
    } catch (_) {
    }
    return classifyTencentFailure(code, message, secrets);
  }
  return { ok: true, response: apiResponse };
}
function normalizeTencentHotwordText(raw) {
  return readDirectText(raw).replace(/[\r\n]/g, " ").trim().replace(/\s+/g, " ");
}
function isValidTencentHotword(text) {
  if (text.length === 0) return false;
  for (let index = 0; index < text.length; index++) {
    if (text.charCodeAt(index) > 127) {
      return text.length <= TENCENT_MAX_CJK_CHARS;
    }
  }
  return text.length <= TENCENT_MAX_LATIN_CHARS;
}
function normalizeTencentWordWeights(items) {
  if (!Array.isArray(items) || items.length === 0) return [];
  const seen = /* @__PURE__ */ new Set();
  const result = [];
  for (const item of items) {
    if (!isRecord(item)) continue;
    const text = normalizeTencentHotwordText(item.word);
    if (!isValidTencentHotword(text)) continue;
    const key = text.toLowerCase();
    if (seen.has(key)) continue;
    let weight = TENCENT_DEFAULT_HOTWORD_WEIGHT;
    const rawWeight = item.weight;
    if (typeof rawWeight === "number" && Number.isFinite(rawWeight)) {
      weight = Math.trunc(rawWeight);
    }
    weight = Math.min(
      TENCENT_MAX_HOTWORD_WEIGHT,
      Math.max(TENCENT_MIN_HOTWORD_WEIGHT, weight)
    );
    seen.add(key);
    result.push({ Word: text, Weight: weight });
  }
  result.sort((left, right) => {
    const a = left.Word.toLowerCase();
    const b = right.Word.toLowerCase();
    return a < b ? -1 : a > b ? 1 : 0;
  });
  return result.slice(0, TENCENT_MAX_HOTWORDS);
}
function resolveTencentVocabPrefix(raw) {
  const trimmed = readDirectText(raw).trim();
  return trimmed.length > 0 ? trimmed : DEFAULT_TENCENT_VOCAB_PREFIX;
}
async function findTencentVocabIdByName(creds, name, bridge) {
  let offset = 0;
  for (let page = 0; page < TENCENT_VOCAB_LIST_MAX_PAGES; page++) {
    const listed = await callTencentAsrVocabApi(
      creds,
      "GetAsrVocabList",
      { Offset: offset, Limit: TENCENT_VOCAB_LIST_PAGE_SIZE },
      bridge
    );
    if (!listed.ok) return listed;
    const rawList = listed.response.VocabList;
    if (!Array.isArray(rawList)) return { ok: true, id: null };
    for (const item of rawList) {
      if (!isRecord(item)) continue;
      if (readDirectText(item.Name) !== name) continue;
      const vocabId = readDirectText(item.VocabId).trim();
      if (vocabId.length > 0) return { ok: true, id: vocabId };
    }
    offset += rawList.length;
    if (rawList.length < TENCENT_VOCAB_LIST_PAGE_SIZE || offset >= toInt(listed.response.TotalCount, 0)) {
      return { ok: true, id: null };
    }
  }
  return { ok: true, id: null };
}
async function syncTencentHotwords(ctx, bridge) {
  const creds = resolveCredentials(ctx.config);
  if (creds === null) {
    return { status: "not_applicable", vocabId: null };
  }
  try {
    const wordWeights = normalizeTencentWordWeights(ctx.hotwords);
    const previousVocabId = readDirectText(ctx.previousVocabId).trim();
    if (wordWeights.length === 0) {
      if (previousVocabId.length === 0) {
        return { status: "deleted", vocabId: null };
      }
      const deleted = await callTencentAsrVocabApi(
        creds,
        "DeleteAsrVocab",
        { VocabId: previousVocabId },
        bridge
      );
      if (!deleted.ok) return tencentApiFailureResult(deleted);
      return { status: "deleted", vocabId: null };
    }
    const prefix = resolveTencentVocabPrefix(ctx.vocabNamePrefix);
    const scopeKey = readDirectText(ctx.scopeKey).trim();
    const vocabName = `${prefix}_${scopeKey}`;
    if (previousVocabId.length > 0) {
      const updated = await callTencentAsrVocabApi(
        creds,
        "UpdateAsrVocab",
        { VocabId: previousVocabId, WordWeights: wordWeights },
        bridge
      );
      if (updated.ok) {
        return { status: "synced", vocabId: previousVocabId };
      }
      if (updated.retryable || updated.authFailure) {
        return tencentApiFailureResult(updated);
      }
    }
    const existing = await findTencentVocabIdByName(creds, vocabName, bridge);
    if (!existing.ok) return tencentApiFailureResult(existing);
    if (existing.id !== null) {
      const updated = await callTencentAsrVocabApi(
        creds,
        "UpdateAsrVocab",
        { VocabId: existing.id, WordWeights: wordWeights },
        bridge
      );
      if (!updated.ok) return tencentApiFailureResult(updated);
      return { status: "synced", vocabId: existing.id };
    }
    const created = await callTencentAsrVocabApi(
      creds,
      "CreateAsrVocab",
      {
        Name: vocabName,
        Description: "asrkb hotwords",
        WordWeights: wordWeights
      },
      bridge
    );
    if (!created.ok) return tencentApiFailureResult(created);
    const vocabId = readDirectText(created.response.VocabId).trim();
    if (vocabId.length === 0) {
      return hotwordSyncError(
        "INVALID_RESPONSE",
        "Tencent Cloud did not return a VocabId",
        true
      );
    }
    return { status: "synced", vocabId };
  } catch (error) {
    return tencentApiFailureResult(mapTencentHostFailure(error));
  }
}
var plugin = {
  manifest: {
    id: "tencent",
    name: localized("Tencent Cloud ASR", "腾讯云 ASR", "騰訊雲 ASR", "Tencent Cloud ASR", "Tencent Cloud ASR"),
    description: localized(
      "Tencent Cloud ASR (Flash file recognition and realtime WebSocket streaming).",
      "腾讯云 ASR（录音文件识别极速版与实时 WebSocket 流式）。",
      "騰訊雲 ASR（錄音檔辨識極速版與即時 WebSocket 串流）。",
      "Tencent Cloud ASR（音声ファイル認識高速版とリアルタイム WebSocket ストリーミング）。",
      "Tencent Cloud ASR (التعرف على الملفات الصوتية السريع وبث WebSocket الفوري)."
    ),
    version: "1.2.0",
    minApiVersion: 1,
    tags: ["online", "streaming", "non_streaming", "accurate"],
    capabilities: ["batch", "streaming", "backup_candidate", "hotwords", "precompiled_hotwords"],
    allowedDomains: [TENCENT_HOST, TENCENT_API_HOST],
    batchAudioFormat: "wav_16k_mono",
    streamSampleRate: 16e3,
    streamFrameMs: 200,
    logRedaction: {
      redactPath: true,
      sensitiveHeaders: ["authorization"]
    },
    recordedAudioReplay: {
      rules: [
        {
          when: { field: "engineType", equals: "Hy-ASR-3.0-preview" },
          mode: "replay_stream"
        },
        {
          when: {
            field: "engineCategory",
            in: ["hy_stream", "large_stream_2_0", "large_stream_1_0", "standard_stream"]
          },
          mode: "replay_stream"
        },
        {
          when: {
            field: "engineCategory",
            in: ["large_file", "standard_file"]
          },
          mode: "direct_file"
        },
        {
          when: { field: "engineType", equals: "16k_zh-PY" },
          mode: "direct_file"
        }
      ],
      defaultMode: "replay_stream"
    },
    hotwordSync: {
      scopeConfigKeys: ["appId", "secretId", "secretKey"],
      maxWords: 1e3
    },
    configSchema: [
      {
        key: "appId",
        type: "text",
        role: "credential",
        required: true,
        defaultValue: "",
        label: LABEL_APP_ID
      },
      {
        key: "secretId",
        type: "text",
        role: "credential",
        required: true,
        defaultValue: "",
        label: LABEL_SECRET_ID
      },
      {
        key: "secretKey",
        type: "secret",
        role: "credential",
        required: true,
        defaultValue: "",
        label: LABEL_SECRET_KEY
      },
      {
        key: "engineCategory",
        type: "select",
        role: "runtime_option",
        required: true,
        defaultValue: DEFAULT_CATEGORY_ID,
        options: CATEGORY_OPTIONS,
        label: LABEL_ENGINE_CATEGORY
      },
      {
        key: "engineType",
        type: "select",
        role: "model",
        required: true,
        defaultValue: DEFAULT_MODEL_ID,
        options: MODEL_OPTIONS,
        label: LABEL_ENGINE_LANGUAGE
      },
      {
        key: "vadEnabled",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        visibleWhen: { field: "engineCategory", in: VAD_CATEGORY_IDS },
        label: LABEL_VAD_ENABLED,
        explainer: {
          offDesc: localized(
            "Server does not split on silence. Audio exceeding 60s is force-split.",
            "服务端不按静音断句，超过60秒会被强制切分。",
            "伺服器不依靜音斷句，超過60秒會被強制切分。",
            "サーバーは無音で分割しません。60秒を超える音声は強制的に分割されます。",
            "لا يقسّم الخادم عند الصمت. يتم تقسيم الصوت الأطول من 60 ثانية قسريًا."
          ),
          onDesc: localized(
            "Server splits on silence. Each pause triggers a sentence break.",
            "服务端检测到静音时自动断句，一句话结束即切分。",
            "伺服器偵測到靜音時自動斷句，一句話結束即切分。",
            "サーバーが無音を検出すると自動で文を分割します。",
            "يقسّم الخادم عند اكتشاف الصمت، فتنتهي الجملة عند كل توقف."
          )
        }
      },
      {
        key: "tencent_get_key_guide",
        type: "action_link",
        url: {
          default: "https://bibi.brycewg.com/docs/en/getting-started/asr-providers#tencent-cloud-asr",
          "zh-CN": "https://bibi.brycewg.com/docs/getting-started/asr-providers#tencent-cloud-asr",
          "zh-TW": "https://bibi.brycewg.com/docs/getting-started/asr-providers#tencent-cloud-asr",
          zh: "https://bibi.brycewg.com/docs/getting-started/asr-providers#tencent-cloud-asr"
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
    return resolveSelection(ctx.config).category.streaming ? "streaming" : "batch";
  },
  resolveAudioSpec(_ctx) {
    return {
      batchFormat: "wav_16k_mono",
      streamSampleRate: 16e3
    };
  },
  async recognize(audio, ctx) {
    const creds = resolveCredentials(ctx.config);
    if (creds === null) {
      return {
        error: {
          code: "MISSING_CREDENTIALS",
          message: "Tencent Cloud AppId, SecretId, or SecretKey is not set",
          retryable: false
        }
      };
    }
    const selection = resolveSelection(ctx.config);
    const engineType = selection.model.id;
    const timestampSeconds = Math.floor(Date.now() / 1e3);
    let requestInfo;
    try {
      requestInfo = buildFlashRequest(
        creds,
        engineType,
        timestampSeconds,
        getPrecompiledTencentHotwordId(ctx)
      );
    } catch (_) {
      return {
        error: {
          code: "INVALID_REQUEST",
          message: "Failed to sign Tencent Cloud request",
          retryable: false
        }
      };
    }
    let response;
    try {
      response = await host.http.request({
        url: requestInfo.url,
        method: "POST",
        headers: {
          Authorization: requestInfo.authorization,
          "Content-Type": CONTENT_TYPE_OCTET_STREAM
        },
        rawAudioHandle: audio,
        logModel: engineType,
        logRequestStructure: "POST asr/flash/v1 binary wav body, query=engine_type,voice_format,timestamp,secretid,hotword_id?"
      });
    } catch (_) {
      return {
        error: {
          code: "NETWORK_ERROR",
          message: "Network request failed",
          retryable: true
        }
      };
    }
    const secrets = [creds.appId, creds.secretId, creds.secretKey];
    if (!response.ok) {
      const apiError2 = extractApiError(response.text);
      const detail = apiError2 !== null ? sanitizeText(apiError2.message, secrets) : sanitizeText(response.text, secrets).trim();
      const reason = detail.length > 0 ? `HTTP ${response.status}: ${detail}` : `HTTP ${response.status}`;
      return {
        error: {
          code: response.status,
          message: `Request failed: ${reason}`,
          retryable: response.status === 429 || response.status >= 500
        }
      };
    }
    const apiError = extractApiError(response.text);
    if (apiError !== null) {
      try {
        host.http.markBusinessError(response.requestId, apiError.code, "Tencent API error");
      } catch (_) {
      }
      return {
        error: {
          code: apiError.code,
          message: `Recognition failed: ${sanitizeText(apiError.message, secrets)}`,
          retryable: false
        }
      };
    }
    const text = parseFlashResult(response.text);
    return { text: text ?? "" };
  },
  createStreamSession(ctx, emitter) {
    const creds = resolveCredentials(ctx.config);
    const selection = resolveSelection(ctx.config);
    const vadEnabled = ctx.config.vadEnabled === true;
    let ws = null;
    let connecting = false;
    let terminal = false;
    let canceled = false;
    let finishing = false;
    let endSent = false;
    let finalReceived = false;
    let finalDelivered = false;
    let finishResolver = null;
    let finishPromise = null;
    let accumulatedText = "";
    let inboundFrames = 0;
    let inboundTextChars = 0;
    const inboundKeys = /* @__PURE__ */ new Set();
    const errorSecrets = creds === null ? [] : [creds.secretId, creds.secretKey, creds.appId];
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
    function emitPartial(text) {
      if (terminal || canceled) return;
      try {
        emitter.emitPartial(text);
      } catch (_) {
      }
    }
    function closeClient(code, reason) {
      const current = ws;
      ws = null;
      if (!current) return;
      try {
        current.close(code, reason.slice(0, 120));
      } catch (_) {
      }
    }
    function finishSuccess(text) {
      if (terminal || canceled) return;
      finalDelivered = true;
      emitFinalOnce(text);
      closeClient(1e3, "client close");
    }
    function finishFailure(message, code, closeReason) {
      if (terminal || canceled) return;
      emitErrorOnce(message, code);
      closeClient(1e3, closeReason);
    }
    function buildInboundSummary(obj, code, isFinal) {
      inboundFrames += 1;
      const result = isRecord(obj.result) ? obj.result : null;
      const sliceType = result !== null ? toInt(result.slice_type, -1) : -1;
      const voiceText = result !== null ? readDirectText(result.voice_text_str) : "";
      inboundTextChars += voiceText.length;
      for (const key of Object.keys(obj)) inboundKeys.add(key);
      let summary = `frames=${inboundFrames}; code=${code}; final=${isFinal ? 1 : 0}`;
      if (sliceType >= 0) summary += `; slice=${sliceType}`;
      summary += `; chars=${inboundTextChars}`;
      if (result !== null) {
        const resultKeys = Object.keys(result).sort().join(",");
        if (resultKeys.length > 0) summary += `; result_keys=${resultKeys}`;
      }
      summary += `; seen_keys=${Array.from(inboundKeys).sort().join(",")}`;
      return summary;
    }
    function handleSliceMessage(obj) {
      const result = isRecord(obj.result) ? obj.result : null;
      if (result === null) return;
      const voiceText = readDirectText(result.voice_text_str);
      const sliceType = toInt(result.slice_type, -1);
      if (sliceType === 0) return;
      if (sliceType === 1) {
        if (voiceText.length > 0) emitPartial(accumulatedText + voiceText);
        return;
      }
      if (sliceType === 2 && voiceText.length > 0) {
        accumulatedText += voiceText;
        emitPartial(accumulatedText);
      }
    }
    function noteParseError() {
      const current = ws;
      if (current === null) return;
      try {
        current.noteResponse("parse_error");
      } catch (_) {
      }
    }
    function handleTextMessage(text) {
      if (terminal || canceled) return;
      let parsedValue;
      try {
        parsedValue = JSON.parse(text);
      } catch (_) {
        noteParseError();
        return;
      }
      if (!isRecord(parsedValue)) {
        noteParseError();
        return;
      }
      const parsed = parsedValue;
      const code = toInt(parsed.code, 0);
      const isFinal = toInt(parsed.final, 0) === 1;
      const current = ws;
      if (current !== null) {
        try {
          current.noteResponse(buildInboundSummary(parsed, code, isFinal));
        } catch (_) {
        }
      }
      if (code !== 0) {
        const rawMessage = readDirectText(parsed.message);
        const safeMessage = sanitizeText(rawMessage.length > 0 ? rawMessage : "Unknown error", errorSecrets);
        finishFailure(`ASR Error: Tencent stream error ${code}: ${safeMessage}`, code, "server_error");
        return;
      }
      handleSliceMessage(parsed);
      if (isFinal) {
        finalReceived = true;
        const result = isRecord(parsed.result) ? parsed.result : null;
        const finalText = result !== null ? readDirectText(result.voice_text_str) : "";
        if (finalText.trim().length > 0) accumulatedText = finalText;
        if (!finalDelivered) {
          finishSuccess(accumulatedText);
        }
      }
    }
    function handleSocketError(message) {
      if (terminal || canceled) return;
      if (finalReceived || finalDelivered) return;
      const detail = sanitizeText(message.trim(), errorSecrets);
      finishFailure(
        detail.length > 0 ? `WebSocket connection failed: ${detail}` : "WebSocket connection failed",
        "WEBSOCKET_CONNECT_FAILED",
        "ws_error"
      );
    }
    function handleSocketClose(_code, reason) {
      if (terminal || canceled) return;
      ws = null;
      if (finalReceived || finalDelivered) return;
      const detail = sanitizeText(reason.trim(), errorSecrets);
      const suffix = detail.length > 0 ? `: ${detail}` : "";
      const phase = finishing ? " while finishing" : "";
      finishFailure(
        `WebSocket closed before final result${phase}${suffix}`,
        "closed_without_final",
        "closed_without_final"
      );
    }
    function sendEnd() {
      if (endSent || terminal || canceled) return;
      const current = ws;
      if (!current) {
        if (!connecting) finishSuccess(accumulatedText);
        return;
      }
      endSent = true;
      try {
        current.sendText(LIVE_END_MESSAGE);
      } catch (_) {
        finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "send_failed");
      }
    }
    return {
      async start() {
        if (terminal || canceled) return;
        if (creds === null) {
          emitErrorOnce("Tencent Cloud AppId, SecretId, or SecretKey is not set", "MISSING_CREDENTIALS");
          return;
        }
        let liveUrl;
        try {
          liveUrl = buildLiveWsUrl(
            selection,
            creds,
            vadEnabled,
            Date.now(),
            getPrecompiledTencentHotwordId(ctx)
          );
        } catch (_) {
          emitErrorOnce("Failed to sign Tencent Cloud WebSocket URL", "INVALID_URL");
          return;
        }
        let client;
        connecting = true;
        try {
          client = await host.ws.connect({
            url: liveUrl,
            audioTransport: { type: "raw_binary" },
            deferAudioUntilReady: true,
            logModel: selection.model.id,
            onTextMessage: (text) => handleTextMessage(text),
            onClose: (code, reason) => handleSocketClose(code, reason),
            onError: (message) => handleSocketError(message)
          });
        } catch (_) {
          connecting = false;
          emitErrorOnce("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED");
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
          client.setAudioReady(true);
        } catch (_) {
          finishFailure("WebSocket connection failed", "WEBSOCKET_CONNECT_FAILED", "config_error");
          return;
        }
        if (finishing) sendEnd();
      },
      finish() {
        if (terminal || canceled) return Promise.resolve();
        if (finishPromise) return finishPromise;
        finishing = true;
        finishPromise = new Promise((resolve) => {
          finishResolver = resolve;
        });
        if (ws !== null) {
          sendEnd();
        } else if (!connecting) {
          finishSuccess(accumulatedText);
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
  },
  syncHotwords(ctx, bridge) {
    return syncTencentHotwords(ctx, bridge);
  }
};
var index_default = plugin;
export {
  index_default as default
};
