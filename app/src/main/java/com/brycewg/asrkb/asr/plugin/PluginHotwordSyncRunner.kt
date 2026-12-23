// Background hotword synchronization hook runner for JS plugins; never invoked during recognition.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.asr.plugin.bridge.PluginHostLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpBridge
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginJsHostBridge
import com.brycewg.asrkb.asr.plugin.bridge.defaultPluginHttpClient
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.HotwordSyncSpec
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.asr.provider.matchesAll
import com.brycewg.asrkb.asr.provider.schemaFields
import com.brycewg.asrkb.asr.provider.withConfigDefaults
import com.brycewg.asrkb.plugin.core.AudioBufferLease
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.AudioHandleNotRegisteredException
import com.brycewg.asrkb.plugin.core.PluginAudioHandleAccess
import com.brycewg.asrkb.plugin.core.PluginCacheScope
import com.brycewg.asrkb.plugin.core.PluginSecretsScope
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import com.brycewg.asrkb.plugin.core.QuickJsRuntimeManager
import com.brycewg.asrkb.plugin.core.QuickJsSession
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val TAG = "PluginHotwordSync"
private const val HOTWORD_SYNC_AUDIO_SESSION = "hotword_sync"
private const val HOTWORD_SYNC_LOG_SOURCE = "hotword_sync"
private const val QUICK_JS_EVALUATION_TIMEOUT_MS = 500L
private const val QUICK_JS_MEMORY_LIMIT_BYTES = 64L * 1024L * 1024L
private const val HOTWORD_SYNC_TIMEOUT_MS = 60_000L
private const val SCOPE_KEY_LENGTH = 16
private const val HOTWORD_SYNC_LOAD_FILENAME = "plugin_hotword_sync_load.js"
private const val HOTWORD_SYNC_EVAL_FILENAME = "plugin_hotword_sync_eval.js"

private val STRICT_JSON = Json { isLenient = false }
private val HOTWORD_SYNC_STATUSES = setOf("synced", "deleted", "not_applicable")
private val RETRYABLE_HOST_ERROR_CODES = setOf("TIMEOUT", "NETWORK_ERROR")
private val KNOWN_HOST_ERROR_DESCRIPTIONS = mapOf(
    "DOMAIN_NOT_ALLOWED" to "Request host is not allowed by plugin manifest",
    "INVALID_URL" to "Invalid HTTP(S) URL",
    "INVALID_REQUEST" to "Invalid HTTP request options",
    "RESPONSE_TOO_LARGE" to "Response body exceeds the maximum allowed size",
    "CANCELED" to "HTTP request canceled",
    "INVALID_AUDIO_HANDLE" to "AudioHandle is not valid for this session",
    "SECRET_FIELD_NOT_ALLOWED" to "Secret field is not available in this session",
    "SECRET_KEY_NOT_ALLOWED" to "Secret key is not allowed",
    "NO_AVAILABLE_SECRET_KEY" to "No available API key",
    "GZIP_LIMIT_EXCEEDED" to "Gzip decompressed output exceeds the host limit",
    "CODEC_ERROR" to "Invalid compressed data",
    "TIMEOUT" to "Network request timed out",
    "NETWORK_ERROR" to "Network request failed",
    "INVALID_ARGUMENT" to "Invalid argument",
    "INVALID_JSON" to "Response body is not valid JSON",
    "HOST_ERROR" to "Plugin host operation failed"
)

internal data class HotwordSyncScope(
    val scopeKey: String,
    val maxWords: Int?
)

internal sealed interface PluginHotwordSyncOutcome {
    data class Synced(val vocabId: String, val scopeKey: String) : PluginHotwordSyncOutcome

    data class Deleted(val scopeKey: String) : PluginHotwordSyncOutcome

    data object NotApplicable : PluginHotwordSyncOutcome

    data class Failed(
        val code: String,
        val message: String,
        val retryable: Boolean
    ) : PluginHotwordSyncOutcome
}

/**
 * Executes declarative background hotword synchronization for installed JS ASR plugins.
 *
 * This runner is a host entry point for future background scheduling and must never be called
 * from recognition/recording flows. It creates one isolated QuickJS session per sync call with a
 * bounded timeout and no audio handles or WebSocket capability, and always releases QuickJS and
 * HTTP resources. Effective config is passed to plugins only for signing/auth and is never logged.
 */
internal object PluginHotwordSyncRunner {
    private val cacheScope = PluginCacheScope()
    private val secretsScope = PluginSecretsScope()
    private val sharedHttpClient by lazy { defaultPluginHttpClient() }

    fun resolveScope(providerId: ProviderId, context: Context): HotwordSyncScope? = resolveRegisteredTarget(providerId, context)?.scope

    suspend fun sync(
        providerId: ProviderId,
        context: Context,
        hotwords: List<ProviderHotword>,
        previousVocabId: String?,
        vocabNamePrefix: String
    ): PluginHotwordSyncOutcome = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext ?: context
        val target = resolveRegisteredTarget(providerId, appContext)
            ?: return@withContext PluginHotwordSyncOutcome.NotApplicable
        val snapshot = try {
            PluginScriptRepository(appContext).readEffectiveSnapshot(target.providerId)
        } catch (e: PluginScriptRepositoryException) {
            return@withContext PluginHotwordSyncOutcome.Failed(
                code = e.code.name,
                message = "Plugin script is unavailable",
                retryable = false
            )
        } ?: return@withContext PluginHotwordSyncOutcome.Failed(
            code = "SCRIPT_MISSING",
            message = "Plugin script is not installed",
            retryable = false
        )
        val maxWords = target.spec.maxWords
        val effectiveHotwords = if (maxWords != null) hotwords.take(maxWords) else hotwords
        val contextJson = buildHotwordSyncContextJson(
            manifest = snapshot.manifest,
            savedConfigValues = target.rawConfigValues,
            hotwords = effectiveHotwords,
            previousVocabId = previousVocabId,
            vocabNamePrefix = vocabNamePrefix,
            scopeKey = target.scope.scopeKey,
            appLocale = LocaleHelper.locale(appContext).toLanguageTag().ifBlank { "default" }
        )
        try {
            withTimeoutOrNull(HOTWORD_SYNC_TIMEOUT_MS) {
                executeHotwordSync(
                    snapshot = snapshot,
                    savedConfigValues = target.rawConfigValues,
                    profileId = target.profileId,
                    contextJson = contextJson,
                    scopeKey = target.scope.scopeKey
                )
            } ?: PluginHotwordSyncOutcome.Failed(
                code = "PLUGIN_TIMEOUT",
                message = "Plugin hotword sync timed out",
                retryable = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: QuickJsInterruptedException) {
            PluginHotwordSyncOutcome.Failed(
                code = "PLUGIN_TIMEOUT",
                message = "Plugin hotword sync timed out",
                retryable = true
            )
        } catch (_: QuickJsException) {
            PluginHotwordSyncOutcome.Failed(
                code = "PLUGIN_EXECUTION_FAILED",
                message = "Plugin hotword sync failed",
                retryable = false
            )
        } catch (_: Throwable) {
            PluginHotwordSyncOutcome.Failed(
                code = "PLUGIN_EXECUTION_FAILED",
                message = "Plugin hotword sync failed",
                retryable = false
            )
        }
    }

    private data class ResolvedHotwordSyncTarget(
        val providerId: ProviderId,
        val spec: HotwordSyncSpec,
        val scope: HotwordSyncScope,
        val rawConfigValues: Map<String, ConfigValue>,
        val profileId: String
    )

    private fun resolveRegisteredTarget(
        providerId: ProviderId,
        context: Context
    ): ResolvedHotwordSyncTarget? {
        val canonicalId = AsrProviderRegistry.providerIdForLegacyId(providerId.value) ?: providerId
        val descriptor = AsrProviderRegistry.descriptorFor(canonicalId) ?: return null
        if (descriptor.isLocalSherpaProvider) return null
        val spec = descriptor.hotwordSync ?: return null
        val fields = descriptor.schemaFields
        val store = ProviderConfigStore(context)
        val rawValues = store.readActiveValues(canonicalId).orEmpty()
        val effectiveValues = fields.withConfigDefaults(rawValues)
        if (!spec.whenConditions.matchesAll(fields, effectiveValues)) return null
        val profileId = store.read(canonicalId)?.activeProfileId
            ?.takeIf { it.isNotBlank() }
            ?: ProviderConfigStore.DEFAULT_PROFILE_ID
        return ResolvedHotwordSyncTarget(
            providerId = canonicalId,
            spec = spec,
            scope = HotwordSyncScope(
                scopeKey = computeScopeKey(canonicalId, spec, fields, effectiveValues),
                maxWords = spec.maxWords
            ),
            rawConfigValues = rawValues,
            profileId = profileId
        )
    }

    private fun computeScopeKey(
        providerId: ProviderId,
        spec: HotwordSyncSpec,
        schema: List<ConfigFieldSpec>,
        effectiveValues: Map<String, ConfigValue>
    ): String {
        val fieldsByKey = schema.associateBy { it.key }
        val material = buildString {
            append(providerId.value)
            for (key in spec.scopeConfigKeys) {
                val value = effectiveValues[key] ?: fieldsByKey[key]?.defaultValue
                append('\u0000')
                append(scopeConfigValueString(value))
            }
        }
        return sha256Hex(material.toByteArray(Charsets.UTF_8)).take(SCOPE_KEY_LENGTH)
    }

    private fun scopeConfigValueString(value: ConfigValue?): String = when (value) {
        null -> ""
        is ConfigValue.StringValue -> value.value
        is ConfigValue.StringListValue -> value.value.joinToString("\u001f")
        is ConfigValue.IntValue -> value.value.toString()
        is ConfigValue.DecimalValue -> value.value.toString()
        is ConfigValue.BooleanValue -> value.value.toString()
    }

    private suspend fun executeHotwordSync(
        snapshot: PluginScriptSnapshot,
        savedConfigValues: Map<String, ConfigValue>,
        profileId: String,
        contextJson: String,
        scopeKey: String
    ): PluginHotwordSyncOutcome {
        val connectionTracker = PluginSessionConnectionTracker()
        var hostBridge: PluginJsHostBridge? = null
        var quickJsSession: QuickJsSession? = null
        try {
            val bridge = PluginJsHostBridge(
                manifest = snapshot.manifest,
                savedConfigValues = savedConfigValues,
                audioHandles = NoAudioHandleAccess,
                cacheScope = cacheScope,
                secretsScope = secretsScope,
                profileId = profileId,
                connectionTracker = connectionTracker,
                maxResponseBytes = PluginHttpBridge.DEFAULT_MAX_RESPONSE_BYTES,
                baseClient = sharedHttpClient,
                logSource = HOTWORD_SYNC_LOG_SOURCE,
                httpLogSink = PluginHttpLogSink.PRODUCTION,
                hostLogSink = PluginHostLogSink.NONE,
                initiallyActive = false,
                enableWebSocket = false
            )
            hostBridge = bridge
            val manager = QuickJsRuntimeManager(
                evaluationTimeoutMillis = QUICK_JS_EVALUATION_TIMEOUT_MS,
                memoryLimitBytes = QUICK_JS_MEMORY_LIMIT_BYTES,
                configureSandbox = { quickJs -> bridge.install(quickJs) },
                createModuleLoader = { asrPluginModuleLoader(snapshot.scriptSource) }
            )
            val session = manager.borrow(
                providerId = snapshot.manifest.id.value,
                pluginVersion = snapshot.version,
                onCancel = { bridge.cancelAll() }
            )
            quickJsSession = session
            val loadRaw = session.evaluate<String>(
                code = LOAD_HOTWORD_SYNC_PLUGIN_SCRIPT,
                filename = HOTWORD_SYNC_LOAD_FILENAME,
                asModule = false
            )
            val loadObject = parseJsonObject(loadRaw)
                ?: return PluginHotwordSyncOutcome.Failed(
                    code = "PLUGIN_LOAD_FAILED",
                    message = "Plugin failed to load",
                    retryable = false
                )
            val loadOk = loadObject.strictBoolean("ok")
                ?: return PluginHotwordSyncOutcome.Failed(
                    code = "PLUGIN_LOAD_FAILED",
                    message = "Plugin failed to load",
                    retryable = false
                )
            if (!loadOk) {
                return loadFailure(loadObject.strictString("code"))
            }
            bridge.activate()
            val resultRaw = session.evaluate<String>(
                code = buildSyncHotwordsScript(contextJson),
                filename = HOTWORD_SYNC_EVAL_FILENAME,
                asModule = false
            )
            return parseHotwordSyncOutcome(resultRaw, scopeKey)
        } finally {
            withContext(NonCancellable) {
                try {
                    quickJsSession?.close()
                } catch (t: Throwable) {
                    logCleanupFailure("QuickJS session", t)
                }
                try {
                    hostBridge?.close()
                } catch (t: Throwable) {
                    logCleanupFailure("plugin host", t)
                }
                try {
                    connectionTracker.close()
                } catch (t: Throwable) {
                    logCleanupFailure("connection tracker", t)
                }
            }
        }
    }

    private fun loadFailure(code: String?): PluginHotwordSyncOutcome.Failed {
        val safeCode = code?.takeIf { it.isNotBlank() }?.take(64)
        return when (safeCode) {
            "UNSUPPORTED_CAPABILITY" -> PluginHotwordSyncOutcome.Failed(
                code = "UNSUPPORTED_CAPABILITY",
                message = "Plugin does not export syncHotwords",
                retryable = false
            )
            "INVALID_EXPORT", "INVALID_HOOK" -> PluginHotwordSyncOutcome.Failed(
                code = safeCode,
                message = "Plugin export is invalid",
                retryable = false
            )
            "LOAD_FAILED" -> PluginHotwordSyncOutcome.Failed(
                code = "PLUGIN_LOAD_FAILED",
                message = "Plugin failed to load",
                retryable = false
            )
            else -> PluginHotwordSyncOutcome.Failed(
                code = safeCode ?: "PLUGIN_LOAD_FAILED",
                message = "Plugin failed to load",
                retryable = false
            )
        }
    }

    private fun parseHotwordSyncOutcome(
        raw: String,
        scopeKey: String
    ): PluginHotwordSyncOutcome {
        val envelope = parseJsonObject(raw) ?: return invalidHotwordSyncResponse()
        val ok = envelope.strictBoolean("ok") ?: return invalidHotwordSyncResponse()
        if (!ok) {
            val code = envelope.strictString("code")?.takeIf { it.isNotBlank() }?.take(64)
            if (envelope.strictBoolean("thrown") == true) {
                return thrownHotwordSyncFailure(code)
            }
            return if (code == "INVALID_RESPONSE") {
                invalidHotwordSyncResponse()
            } else {
                PluginHotwordSyncOutcome.Failed(
                    code = code ?: "PLUGIN_EXECUTION_FAILED",
                    message = "Plugin hotword sync failed",
                    retryable = false
                )
            }
        }
        val result = envelope["result"] as? JsonObject ?: return invalidHotwordSyncResponse()
        val status = result.strictString("status") ?: return invalidHotwordSyncResponse()
        if (status !in HOTWORD_SYNC_STATUSES) return invalidHotwordSyncResponse()
        val vocabElement = result["vocabId"] ?: return invalidHotwordSyncResponse()
        val vocabId = when {
            vocabElement === JsonNull -> null
            vocabElement is JsonPrimitive && vocabElement.isString -> vocabElement.content
            else -> return invalidHotwordSyncResponse()
        }
        if (status == "synced" && vocabId.isNullOrBlank()) return invalidHotwordSyncResponse()
        val errorElement = result["error"]
        if (errorElement != null && errorElement !== JsonNull) {
            val errorObject = errorElement as? JsonObject ?: return invalidHotwordSyncResponse()
            val errorCode = errorObject.strictString("code") ?: return invalidHotwordSyncResponse()
            val errorMessage = errorObject.strictString("message") ?: return invalidHotwordSyncResponse()
            val retryable = errorObject.strictBoolean("retryable") ?: return invalidHotwordSyncResponse()
            return PluginHotwordSyncOutcome.Failed(
                code = errorCode,
                message = errorMessage,
                retryable = retryable
            )
        }
        return when (status) {
            "synced" -> PluginHotwordSyncOutcome.Synced(
                vocabId = vocabId ?: return invalidHotwordSyncResponse(),
                scopeKey = scopeKey
            )
            "deleted" -> PluginHotwordSyncOutcome.Deleted(scopeKey)
            "not_applicable" -> PluginHotwordSyncOutcome.NotApplicable
            else -> invalidHotwordSyncResponse()
        }
    }

    private fun thrownHotwordSyncFailure(code: String?): PluginHotwordSyncOutcome.Failed {
        val safeCode = code?.takeIf { it.isNotBlank() }?.take(64)
        val knownDescription = safeCode?.let(KNOWN_HOST_ERROR_DESCRIPTIONS::get)
        return if (safeCode != null && knownDescription != null) {
            PluginHotwordSyncOutcome.Failed(
                code = safeCode,
                message = knownDescription,
                retryable = safeCode in RETRYABLE_HOST_ERROR_CODES
            )
        } else {
            PluginHotwordSyncOutcome.Failed(
                code = safeCode ?: "PLUGIN_EXECUTION_FAILED",
                message = "Plugin hotword sync failed",
                retryable = false
            )
        }
    }

    private fun invalidHotwordSyncResponse(): PluginHotwordSyncOutcome.Failed = PluginHotwordSyncOutcome.Failed(
        code = "INVALID_RESPONSE",
        message = "Plugin returned an invalid hotword sync result",
        retryable = false
    )

    private fun parseJsonObject(raw: String): JsonObject? = try {
        STRICT_JSON.parseToJsonElement(raw) as? JsonObject
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.strictString(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun JsonObject.strictBoolean(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return when (primitive.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun buildHotwordSyncContextJson(
        manifest: AsrPluginManifest,
        savedConfigValues: Map<String, ConfigValue>,
        hotwords: List<ProviderHotword>,
        previousVocabId: String?,
        vocabNamePrefix: String,
        scopeKey: String,
        appLocale: String
    ): String = buildJsonObject {
        put(
            "config",
            buildAsrPluginEffectiveConfig(
                manifest = manifest,
                savedConfigValues = savedConfigValues
            ).toPluginJsJsonElement()
        )
        put(
            "hotwords",
            buildJsonArray {
                hotwords.forEach { hotword ->
                    add(
                        buildJsonObject {
                            put("word", hotword.word)
                            hotword.weight?.let { put("weight", it) }
                        }
                    )
                }
            }
        )
        if (previousVocabId == null) {
            put("previousVocabId", JsonNull)
        } else {
            put("previousVocabId", previousVocabId)
        }
        put("vocabNamePrefix", vocabNamePrefix)
        put("scopeKey", scopeKey)
        put("appLocale", appLocale)
    }.toString()

    private fun buildSyncHotwordsScript(contextJson: String): String = buildString {
        appendLine("await (async () => {")
        appendLine("  \"use strict\";")
        appendLine("  const __exported = globalThis.__bibi_asr_plugin_export__;")
        appendLine("  const __host = globalThis.host;")
        appendLine("  const __jsonStringify = JSON.stringify;")
        appendLine("  const __objectFreeze = Object.freeze;")
        appendLine("  const __objectKeys = Object.keys;")
        appendLine("  function __deepFreeze(__value) {")
        appendLine("    if (__value === null || typeof __value !== \"object\") return __value;")
        appendLine("    __objectFreeze(__value);")
        appendLine("    const __keys = __objectKeys(__value);")
        appendLine("    for (let __index = 0; __index < __keys.length; __index++) {")
        appendLine("      __deepFreeze(__value[__keys[__index]]);")
        appendLine("    }")
        appendLine("    return __value;")
        appendLine("  }")
        appendLine("  let __ctx;")
        appendLine("  try {")
        appendLine("    __ctx = JSON.parse(${JsonPrimitive(contextJson)});")
        appendLine("    __deepFreeze(__ctx);")
        appendLine("  } catch (_) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("  }")
        appendLine("  let __result;")
        appendLine("  try {")
        appendLine("    __result = await __exported.syncHotwords.call(__exported, __ctx, __host);")
        appendLine("  } catch (__error) {")
        appendLine("    let __code = null;")
        appendLine("    try {")
        appendLine("      if (__error && typeof __error === \"object\") {")
        appendLine("        if (typeof __error.code === \"string\") {")
        appendLine("          __code = __error.code.slice(0, 64);")
        appendLine("        } else if (typeof __error.code === \"number\" && Number.isFinite(__error.code)) {")
        appendLine("          __code = String(__error.code).slice(0, 64);")
        appendLine("        }")
        appendLine("      }")
        appendLine("    } catch (_) {}")
        appendLine("    return __jsonStringify({ ok: false, thrown: true, code: __code });")
        appendLine("  }")
        appendLine("  if (__result === null || typeof __result !== \"object\" || Array.isArray(__result)) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("  }")
        appendLine("  const __hasOwn = Object.prototype.hasOwnProperty;")
        appendLine("  function __safeResult() {")
        appendLine("    const __out = {};")
        appendLine("    if (!__hasOwn.call(__result, \"status\") || typeof __result.status !== \"string\") {")
        appendLine("      return null;")
        appendLine("    }")
        appendLine("    __out.status = __result.status;")
        appendLine("    if (!__hasOwn.call(__result, \"vocabId\")) {")
        appendLine("      return null;")
        appendLine("    }")
        appendLine("    if (__result.vocabId === null) {")
        appendLine("      __out.vocabId = null;")
        appendLine("    } else if (typeof __result.vocabId === \"string\") {")
        appendLine("      __out.vocabId = __result.vocabId;")
        appendLine("    } else {")
        appendLine("      return null;")
        appendLine("    }")
        appendLine("    if (__hasOwn.call(__result, \"error\") && __result.error !== undefined && __result.error !== null) {")
        appendLine("      const __error = __result.error;")
        appendLine("      if (__error === null || typeof __error !== \"object\" || Array.isArray(__error)) {")
        appendLine("        return null;")
        appendLine("      }")
        appendLine("      if (!__hasOwn.call(__error, \"code\") || typeof __error.code !== \"string\") {")
        appendLine("        return null;")
        appendLine("      }")
        appendLine("      if (!__hasOwn.call(__error, \"message\") || typeof __error.message !== \"string\") {")
        appendLine("        return null;")
        appendLine("      }")
        appendLine("      if (!__hasOwn.call(__error, \"retryable\") || typeof __error.retryable !== \"boolean\") {")
        appendLine("        return null;")
        appendLine("      }")
        appendLine("      __out.error = {")
        appendLine("        code: __error.code,")
        appendLine("        message: __error.message,")
        appendLine("        retryable: __error.retryable")
        appendLine("      };")
        appendLine("    }")
        appendLine("    return __out;")
        appendLine("  }")
        appendLine("  let __safe;")
        appendLine("  try {")
        appendLine("    __safe = __safeResult();")
        appendLine("  } catch (_) {")
        appendLine("    __safe = null;")
        appendLine("  }")
        appendLine("  if (__safe === null) {")
        appendLine("    return __jsonStringify({ ok: false, code: \"INVALID_RESPONSE\" });")
        appendLine("  }")
        appendLine("  return __jsonStringify({ ok: true, result: __safe });")
        appendLine("})()")
    }.trimEnd()

    private fun logCleanupFailure(stage: String, t: Throwable) {
        Log.w(TAG, "Hotword sync cleanup failed during $stage: ${t.javaClass.simpleName}")
    }
}

private object NoAudioHandleAccess : PluginAudioHandleAccess {
    override fun acquireReadable(handle: AudioHandle): AudioBufferLease = throw AudioHandleNotRegisteredException(HOTWORD_SYNC_AUDIO_SESSION, handle.handleId)
}

private val LOAD_HOTWORD_SYNC_PLUGIN_SCRIPT: String = """
await (async () => {
    ${ASR_PLUGIN_EXPORT_LOAD_SNIPPET}
    const __jsonStringify = JSON.stringify;
    const __exported = __bibiExported;
    if (__exported === null || (typeof __exported !== "object" && typeof __exported !== "function")) {
        return __jsonStringify({ ok: false, code: "INVALID_EXPORT" });
    }
    let __syncHotwords;
    try {
        __syncHotwords = __exported.syncHotwords;
    } catch (_) {
        return __jsonStringify({ ok: false, code: "INVALID_HOOK" });
    }
    if (typeof __syncHotwords !== "function") {
        return __jsonStringify({ ok: false, code: "UNSUPPORTED_CAPABILITY" });
    }
    try {
        Object.defineProperty(globalThis, "__bibi_asr_plugin_export__", {
            value: __exported,
            writable: false,
            enumerable: false,
            configurable: false
        });
    } catch (_) {
        return __jsonStringify({ ok: false, code: "LOAD_FAILED" });
    }
    return __jsonStringify({ ok: true });
})()
""".trimIndent()
