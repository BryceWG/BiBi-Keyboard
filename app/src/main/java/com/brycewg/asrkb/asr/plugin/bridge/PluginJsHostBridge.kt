// Assembles the SDK v1 global `host` object for one QuickJS ASR plugin session.
@file:OptIn(ExperimentalUnsignedTypes::class)

package com.brycewg.asrkb.asr.plugin.bridge

import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.AudioHandleMismatchException
import com.brycewg.asrkb.plugin.core.AudioHandleNotRegisteredException
import com.brycewg.asrkb.plugin.core.DomainNotAllowedException
import com.brycewg.asrkb.plugin.core.PluginAudioHandleAccess
import com.brycewg.asrkb.plugin.core.PluginCacheBridge
import com.brycewg.asrkb.plugin.core.PluginCacheScope
import com.brycewg.asrkb.plugin.core.PluginCodecBridge
import com.brycewg.asrkb.plugin.core.PluginCryptoBridge
import com.brycewg.asrkb.plugin.core.PluginGzipLimitExceededException
import com.brycewg.asrkb.plugin.core.PluginHttpUrlValidationException
import com.brycewg.asrkb.plugin.core.PluginJsHostAdapter
import com.brycewg.asrkb.plugin.core.PluginNoAvailableSecretKeyException
import com.brycewg.asrkb.plugin.core.PluginSecretFieldNotAllowedException
import com.brycewg.asrkb.plugin.core.PluginSecretKeyNotAllowedException
import com.brycewg.asrkb.plugin.core.PluginSecretsBridge
import com.brycewg.asrkb.plugin.core.PluginSecretsScope
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import com.dokar.quickjs.binding.JsObject
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.binding.toJsObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

private const val RAW_HOST_GLOBAL = "__bibi_plugin_host_raw__"
private const val HOST_BOOTSTRAP_FILENAME = "plugin_host_bootstrap.js"
private const val LONG_MIN_AS_DOUBLE = -9_223_372_036_854_775_808.0
private const val LONG_MAX_EXCLUSIVE_AS_DOUBLE = 9_223_372_036_854_775_808.0

internal enum class PluginHostLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

/**
 * Explicit destination for plugin `host.log` messages.
 *
 * The default [NONE] sink discards plugin-supplied free text and never writes it to logcat,
 * diagnostics files, or ApiLogStore. Trial/debug UI must inject its own in-memory sink explicitly.
 */
internal fun interface PluginHostLogSink {
    fun log(level: PluginHostLogLevel, message: String)

    companion object {
        val NONE: PluginHostLogSink = PluginHostLogSink { _, _ -> }
    }
}

/** Runtime callbacks for one active JS streaming session. */
internal interface PluginStreamCallbacks {
    fun onPartial(text: String)

    fun onFinal(text: String)

    fun onError(message: String, code: Any?)

    /** Invoked once after the plugin's `StreamSession.start()` Promise resolves. */
    fun onStarted() {}
}

/**
 * SDK v1 `host` bridge for one plugin QuickJS session.
 *
 * Assembles the existing HTTP, crypto, codec, cache, and secrets bridges and installs a
 * non-writable global `host` object. `host.http.request` returns a Promise of an SDK-shaped
 * response (`requestId/status/ok/headers/text/json()`); crypto/codec binary values cross the
 * boundary as `Uint8Array`, and `AudioHandle` objects are validated by metadata only before any
 * backing bytes are leased. Errors surfaced to JS are normalized to an `Error` with a stable
 * host `code` and fixed, non-sensitive `message`; low-level exception messages and user
 * credentials never cross into JS errors. `host.ws` exposes WebSocket connection/send/note methods
 * whose audio passthrough supports `raw_binary`, `json_base64` templates, and
 * `binary_gzip_frame` framing; `custom` stays unavailable until its host callback is added.
 * `host.sleep` suspends for a validated millisecond
 * delay and is canceled with the plugin session.
 *
 * Callers should pass process-lifetime shared [PluginCacheScope] and [PluginSecretsScope]
 * instances so provider namespaces and secret rotation state persist across sessions. Logging
 * uses explicit sinks: [httpLogSink] defaults to production API Log storage, while callers for
 * trial/debug runs must pass a non-production sink such as [PluginHttpLogSink.DISABLED] or an
 * in-memory debug sink; [hostLogSink] defaults to [PluginHostLogSink.NONE].
 */
internal class PluginJsHostBridge(
    manifest: AsrPluginManifest,
    savedConfigValues: Map<String, ConfigValue>,
    audioHandles: PluginAudioHandleAccess,
    cacheScope: PluginCacheScope,
    secretsScope: PluginSecretsScope,
    profileId: String = ProviderConfigStore.DEFAULT_PROFILE_ID,
    private val connectionTracker: PluginSessionConnectionTracker = PluginSessionConnectionTracker(),
    maxResponseBytes: Int = PluginHttpBridge.DEFAULT_MAX_RESPONSE_BYTES,
    baseClient: OkHttpClient = defaultPluginHttpClient(),
    logSource: String = "",
    httpLogSink: PluginHttpLogSink = PluginHttpLogSink.PRODUCTION,
    private val hostLogSink: PluginHostLogSink = PluginHostLogSink.NONE,
    initiallyActive: Boolean = true,
    enableWebSocket: Boolean = true,
    streamSampleRateProvider: () -> Int = { 16_000 }
) : AutoCloseable {
    private val httpBridge = PluginHttpBridge(
        manifest = manifest,
        savedConfigValues = savedConfigValues,
        audioHandles = audioHandles,
        connectionTracker = connectionTracker,
        maxResponseBytes = maxResponseBytes,
        baseClient = baseClient,
        logSource = logSource,
        logSink = httpLogSink
    )
    private val streamEvents = PluginStreamEventQueue()
    private val sleepCancelSignal = CompletableDeferred<Unit>()
    private val codecBridge = PluginCodecBridge()
    private val wsBridge: PluginWsBridge? = if (enableWebSocket) {
        PluginWsBridge(
            manifest = manifest,
            savedConfigValues = savedConfigValues,
            audioHandles = audioHandles,
            connectionTracker = connectionTracker,
            baseClient = baseClient,
            logSource = logSource,
            streamSampleRateProvider = streamSampleRateProvider,
            codecBridge = codecBridge,
            eventSink = { event -> streamEvents.offer(event) }
        )
    } else {
        null
    }
    private val cryptoBridge = PluginCryptoBridge(audioHandles)
    private val cacheBridge: PluginCacheBridge = cacheScope.bridge(manifest.id.value)
    private val secretsBridge = PluginSecretsBridge(
        scope = secretsScope,
        providerId = manifest.id.value,
        profileId = profileId,
        schema = manifest.configSchema,
        config = savedConfigValues
    )
    private val installed = AtomicBoolean(false)
    private val active = AtomicBoolean(initiallyActive)

    @Volatile
    private var streamCallbacks: PluginStreamCallbacks? = null

    /**
     * Installs the raw bindings and SDK-shaped `host` facade into [quickJs]. Must be called once
     * per fresh session before plugin code is evaluated. Manifest validation never calls this.
     *
     * When constructed with `initiallyActive = false`, side-effecting host APIs (HTTP, cache,
     * secrets, and logging) reject calls with a fixed `HOST_ERROR` until [activate] is called.
     * Pure crypto/codec helpers remain available. This keeps plugin module loading free of
     * network or session-configuration side effects.
     */
    suspend fun install(quickJs: QuickJs) {
        check(installed.compareAndSet(false, true)) { "PluginJsHostBridge is already installed" }
        quickJs.define(RAW_HOST_GLOBAL) {
            asyncFunction("httpRequest", AsyncFunctionBinding { args -> httpRequest(args) })
            asyncFunction("sleep", AsyncFunctionBinding { args -> sleepAsync(args) })
            function("httpMarkBusinessError", FunctionBinding { args -> syncEnvelope { markBusinessError(args) } })
            function("cryptoHmacSha1", FunctionBinding { args -> syncEnvelope { cryptoHmacSha1(args) } })
            function("cryptoHmacSha256", FunctionBinding { args -> syncEnvelope { cryptoHmacSha256(args) } })
            function("cryptoSha256", FunctionBinding { args -> syncEnvelope { cryptoSha256(args) } })
            function("cryptoMd5", FunctionBinding { args -> syncEnvelope { cryptoMd5(args) } })
            function("cryptoBase64Encode", FunctionBinding { args -> syncEnvelope { cryptoBase64Encode(args) } })
            function("cryptoBase64Decode", FunctionBinding { args -> syncEnvelope { cryptoBase64Decode(args) } })
            function("cryptoHexEncode", FunctionBinding { args -> syncEnvelope { cryptoHexEncode(args) } })
            function("cryptoUuid", FunctionBinding { args -> syncEnvelope { cryptoUuid() } })
            function("codecGzipCompress", FunctionBinding { args -> syncEnvelope { codecGzipCompress(args) } })
            function("codecGzipDecompress", FunctionBinding { args -> syncEnvelope { codecGzipDecompress(args) } })
            function("codecUtf8Encode", FunctionBinding { args -> syncEnvelope { codecUtf8Encode(args) } })
            function("codecUtf8Decode", FunctionBinding { args -> syncEnvelope { codecUtf8Decode(args) } })
            function("cacheGet", FunctionBinding { args -> syncEnvelope { cacheGet(args) } })
            function("cacheSet", FunctionBinding { args -> syncEnvelope { cacheSet(args) } })
            function("cacheRemove", FunctionBinding { args -> syncEnvelope { cacheRemove(args) } })
            function("secretsNextKey", FunctionBinding { args -> syncEnvelope { secretsNextKey(args) } })
            function("secretsReportKeyFailed", FunctionBinding { args -> syncEnvelope { secretsReportKeyFailed(args) } })
            function("logDebug", FunctionBinding { args -> syncEnvelope { hostLog(PluginHostLogLevel.DEBUG, args) } })
            function("logInfo", FunctionBinding { args -> syncEnvelope { hostLog(PluginHostLogLevel.INFO, args) } })
            function("logWarn", FunctionBinding { args -> syncEnvelope { hostLog(PluginHostLogLevel.WARN, args) } })
            function("logError", FunctionBinding { args -> syncEnvelope { hostLog(PluginHostLogLevel.ERROR, args) } })
            if (wsBridge != null) {
                asyncFunction("wsConnect", AsyncFunctionBinding { args -> wsAsyncEnvelope { wsConnect(args) } })
                function("wsSendText", FunctionBinding { args -> wsSyncEnvelope { wsSendText(args) } })
                function("wsSendBinary", FunctionBinding { args -> wsSyncEnvelope { wsSendBinary(args) } })
                function("wsSendBinaryParts", FunctionBinding { args -> wsSyncEnvelope { wsSendBinaryParts(args) } })
                function("wsSetAudioReady", FunctionBinding { args -> wsSyncEnvelope { wsSetAudioReady(args) } })
                function("wsNoteResponse", FunctionBinding { args -> wsSyncEnvelope { wsNoteResponse(args) } })
                function("wsClose", FunctionBinding { args -> wsSyncEnvelope { wsClose(args) } })
            }
            asyncFunction("streamNextEvent", AsyncFunctionBinding { args -> asyncEnvelope { streamNextEvent() } })
            function("streamEmitPartial", FunctionBinding { args -> syncEnvelope { streamEmitPartial(args) } })
            function("streamEmitFinal", FunctionBinding { args -> syncEnvelope { streamEmitFinal(args) } })
            function("streamEmitError", FunctionBinding { args -> syncEnvelope { streamEmitError(args) } })
            function("streamStartComplete", FunctionBinding { args -> syncEnvelope { streamStartComplete() } })
            function("streamNotifyFinish", FunctionBinding { args -> syncEnvelope { streamNotifyFinish(args) } })
            function("streamWake", FunctionBinding { args -> syncEnvelope { streamWake() } })
        }
        quickJs.evaluate<String>(HOST_BOOTSTRAP_SCRIPT, HOST_BOOTSTRAP_FILENAME, asModule = false)
    }

    /** Enables side-effecting host APIs after the plugin module has finished loading. */
    internal fun activate() {
        check(installed.get()) { "PluginJsHostBridge is not installed" }
        active.set(true)
    }

    internal fun setStreamCallbacks(callbacks: PluginStreamCallbacks) {
        streamCallbacks = callbacks
    }

    internal fun clearStreamCallbacks() {
        streamCallbacks = null
    }

    internal fun sendStreamAudioPcm(pcm: ByteArray) {
        wsBridge?.sendAudioPcm(pcm)
    }

    internal fun setStreamAudioReadyListener(listener: (() -> Unit)?) {
        wsBridge?.setAudioReadyListener(listener)
    }

    internal fun offerStreamCommand(name: String) {
        streamEvents.offer(
            buildJsonObject {
                put("kind", "command")
                put("name", name)
            }
        )
    }

    internal fun noteWsTerminalOutcome(success: Boolean, code: Int = 0, error: String = "") {
        wsBridge?.markTerminalOutcome(success, code, error)
    }

    /** Cancels in-flight network transports without closing the stream event queue. */
    internal fun cancelNetwork() {
        cancelPendingSleeps()
        wsBridge?.setAudioReadyListener(null)
        httpBridge.cancelAll()
        wsBridge?.cancelAll()
    }

    /**
     * Fire-and-forget plugin timers stay attached to the QuickJS evaluation session. Once a
     * stream reports a terminal result or finish, cancelling them lets that evaluation return
     * immediately so cleanup is not delayed until a long timeout timer expires.
     */
    private fun cancelPendingSleeps() {
        sleepCancelSignal.complete(Unit)
    }

    internal fun cancelAll() {
        cancelNetwork()
        streamEvents.close()
        streamCallbacks = null
    }

    override fun close() {
        cancelAll()
    }

    private fun requireActive() {
        if (!active.get()) failHost("HOST_ERROR", "Plugin host is unavailable while loading")
    }

    private fun requireWsBridge(): PluginWsBridge = wsBridge
        ?: failHost("NOT_SUPPORTED", "WebSocket is not available in this session")

    private suspend fun wsConnect(args: Array<Any?>): Any? {
        requireActive()
        val options = parseWsConnectOptions(args.firstOrNull())
        return requireWsBridge().connect(options)
    }

    private fun wsSendText(args: Array<Any?>): Any? {
        requireActive()
        val connectionId = readRequiredString(args, 0, "connectionId")
        val text = readRequiredString(args, 1, "text")
        requireWsBridge().sendText(connectionId, text)
        return null
    }

    private fun wsSendBinary(args: Array<Any?>): Any? {
        requireActive()
        val connectionId = readRequiredString(args, 0, "connectionId")
        val bytes = try {
            PluginJsHostAdapter.readUint8Array(requiredArg(args, 1, "bytes"), "bytes")
        } catch (_: IllegalArgumentException) {
            failHost("INVALID_ARGUMENT", "bytes must be a Uint8Array")
        }
        requireWsBridge().sendBinary(connectionId, bytes)
        return null
    }

    private fun wsSendBinaryParts(args: Array<Any?>): Any? {
        requireActive()
        readRequiredString(args, 0, "connectionId")
        val parts = requiredArg(args, 1, "parts")
        if (parts !is List<*> || parts.isEmpty()) {
            failHost("INVALID_ARGUMENT", "parts must be a non-empty array")
        }
        failHost("NOT_SUPPORTED", "WebSocket sendBinaryParts is not supported")
    }

    private fun wsSetAudioReady(args: Array<Any?>): Any? {
        requireActive()
        val connectionId = readRequiredString(args, 0, "connectionId")
        val ready = requiredArg(args, 1, "ready") as? Boolean
            ?: failHost("INVALID_ARGUMENT", "ready must be a boolean")
        requireWsBridge().setAudioReady(connectionId, ready)
        return null
    }

    private fun wsNoteResponse(args: Array<Any?>): Any? {
        requireActive()
        val connectionId = readRequiredString(args, 0, "connectionId")
        val summary = readRequiredString(args, 1, "summary")
        requireWsBridge().noteResponse(connectionId, summary)
        return null
    }

    private fun wsClose(args: Array<Any?>): Any? {
        requireActive()
        val connectionId = readRequiredString(args, 0, "connectionId")
        val rawCode = if (args.size > 1) args[1] else null
        val code = if (rawCode == null || rawCode === Unit) {
            null
        } else {
            val asLong = readWholeLong(rawCode, "code")
            if (asLong !in 1000L..4999L) failHost("INVALID_ARGUMENT", "code is out of range")
            asLong.toInt()
        }
        val reason = readOptionalString(args, 2, "reason")
        requireWsBridge().closeConnection(connectionId, code, reason)
        return null
    }

    private suspend fun streamNextEvent(): Any = streamEvents.next()

    private fun streamEmitPartial(args: Array<Any?>): Any? {
        requireActive()
        val callbacks = streamCallbacks ?: failHost("HOST_ERROR", "Plugin stream is not active")
        callbacks.onPartial(readRequiredString(args, 0, "text"))
        return null
    }

    private fun streamEmitFinal(args: Array<Any?>): Any? {
        requireActive()
        val callbacks = streamCallbacks ?: failHost("HOST_ERROR", "Plugin stream is not active")
        val text = readRequiredString(args, 0, "text")
        try {
            callbacks.onFinal(text)
        } finally {
            cancelPendingSleeps()
        }
        return null
    }

    private fun streamEmitError(args: Array<Any?>): Any? {
        requireActive()
        val callbacks = streamCallbacks ?: failHost("HOST_ERROR", "Plugin stream is not active")
        val message = readRequiredString(args, 0, "message")
        val rawCode = if (args.size > 1) args[1] else null
        val code: Any? = when (rawCode) {
            null, Unit -> null
            is String, is Number -> rawCode
            else -> failHost("INVALID_ARGUMENT", "code must be a string or number")
        }
        try {
            callbacks.onError(message, code)
        } finally {
            cancelPendingSleeps()
        }
        return null
    }

    private fun streamStartComplete(): Any? {
        requireActive()
        requireWsBridge().onPluginStreamStarted()
        streamCallbacks?.onStarted()
        return null
    }

    private fun streamNotifyFinish(args: Array<Any?>): Any? {
        val rawCode = if (args.isNotEmpty()) args[0] else null
        val code = when (rawCode) {
            null, Unit -> null
            is String -> rawCode.takeIf { it.isNotBlank() }?.take(64)
            is Number -> rawCode.toString()
            else -> failHost("INVALID_ARGUMENT", "code must be a string or null")
        }
        cancelPendingSleeps()
        streamEvents.offer(
            buildJsonObject {
                put("kind", "finish_result")
                if (code != null) put("code", code)
            }
        )
        return null
    }

    private fun streamWake(): Any? {
        streamEvents.offer(
            buildJsonObject {
                put("kind", "shutdown")
            }
        )
        return null
    }

    private suspend fun wsAsyncEnvelope(block: suspend () -> Any?): JsObject = try {
        successEnvelope(block())
    } catch (t: CancellationException) {
        if (!currentCoroutineContext().isActive) throw t
        errorEnvelope(mapWsException(t))
    } catch (t: Throwable) {
        errorEnvelope(mapWsException(t))
    }

    private fun wsSyncEnvelope(block: () -> Any?): JsObject = try {
        successEnvelope(block())
    } catch (t: Throwable) {
        errorEnvelope(mapWsException(t))
    }

    private fun mapWsException(t: Throwable): PluginHostErrorPayload = when (t) {
        is PluginWsUnsupportedTransportException ->
            PluginHostErrorPayload("UNSUPPORTED_AUDIO_TRANSPORT", "Audio transport is not supported yet")
        is PluginWsConnectException ->
            PluginHostErrorPayload("WEBSOCKET_CONNECT_FAILED", "WebSocket connection failed")
        is PluginWsSessionCanceledException ->
            PluginHostErrorPayload("CANCELED", "WebSocket connection canceled")
        is DomainNotAllowedException ->
            PluginHostErrorPayload("DOMAIN_NOT_ALLOWED", "Request host is not allowed by plugin manifest")
        is PluginHttpUrlValidationException ->
            PluginHostErrorPayload("INVALID_URL", "Invalid WebSocket URL")
        is PluginWsValidationException ->
            PluginHostErrorPayload("INVALID_REQUEST", "Invalid WebSocket request options")
        is PluginHostException -> PluginHostErrorPayload(t.code, t.message.orEmpty().ifBlank { "Plugin host operation failed" })
        else -> mapHostException(t)
    }

    private suspend fun sleepAsync(args: Array<Any?>): JsObject = asyncEnvelope {
        requireActive()
        val ms = readWholeLong(requiredArg(args, 0, "ms"), "ms")
        if (ms < 0L) failHost("INVALID_ARGUMENT", "ms must be >= 0")
        if (connectionTracker.isCanceled) throw CancellationException("Plugin sleep canceled")
        val canceled = coroutineScope {
            val timer = async {
                delay(ms)
                false
            }
            try {
                select<Boolean> {
                    timer.onAwait { it }
                    sleepCancelSignal.onAwait { true }
                }
            } finally {
                timer.cancel()
            }
        }
        if (canceled || connectionTracker.isCanceled) throw CancellationException("Plugin sleep canceled")
        null
    }

    private suspend fun httpRequest(args: Array<Any?>): JsObject = asyncEnvelope {
        requireActive()
        val options = parseHttpRequestOptions(args.firstOrNull())
        val response = httpBridge.request(options)
        mapOf(
            "requestId" to response.requestId,
            "status" to response.status,
            "ok" to response.ok,
            "headers" to response.headers,
            "text" to response.text
        )
    }

    private fun markBusinessError(args: Array<Any?>): Any? {
        requireActive()
        val requestId = readRequiredString(args, 0, "requestId")
        val code = when (val value = requiredArg(args, 1, "code")) {
            is String, is Number -> value
            else -> failHost("INVALID_ARGUMENT", "code must be a string or number")
        }
        val summary = readOptionalString(args, 2, "summary").orEmpty()
        httpBridge.markBusinessError(requestId, code, summary)
        return null
    }

    private fun cryptoHmacSha1(args: Array<Any?>): Any? {
        val key = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 0, "key"), "key")
        val data = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 1, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(cryptoBridge.hmacSha1(key, data))
    }

    private fun cryptoHmacSha256(args: Array<Any?>): Any? {
        val key = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 0, "key"), "key")
        val data = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 1, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(cryptoBridge.hmacSha256(key, data))
    }

    private fun cryptoSha256(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 0, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(cryptoBridge.sha256(data))
    }

    private fun cryptoMd5(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readCryptoInput(requiredArg(args, 0, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(cryptoBridge.md5(data))
    }

    private fun cryptoBase64Encode(args: Array<Any?>): Any? {
        val input = PluginJsHostAdapter.readBase64Input(requiredArg(args, 0, "data"), "data")
        return cryptoBridge.base64Encode(input)
    }

    private fun cryptoBase64Decode(args: Array<Any?>): Any? {
        val str = PluginJsHostAdapter.readString(requiredArg(args, 0, "str"), "str")
        return PluginJsHostAdapter.toJsUint8Array(cryptoBridge.base64Decode(str))
    }

    private fun cryptoHexEncode(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readUint8Array(requiredArg(args, 0, "data"), "data")
        return cryptoBridge.hexEncode(data)
    }

    private fun cryptoUuid(): Any? = cryptoBridge.uuid()

    private fun codecGzipCompress(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readUint8Array(requiredArg(args, 0, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(codecBridge.gzipCompress(data))
    }

    private fun codecGzipDecompress(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readUint8Array(requiredArg(args, 0, "data"), "data")
        return PluginJsHostAdapter.toJsUint8Array(codecBridge.gzipDecompress(data))
    }

    private fun codecUtf8Encode(args: Array<Any?>): Any? {
        val str = PluginJsHostAdapter.readString(requiredArg(args, 0, "str"), "str")
        return PluginJsHostAdapter.toJsUint8Array(codecBridge.utf8Encode(str))
    }

    private fun codecUtf8Decode(args: Array<Any?>): Any? {
        val data = PluginJsHostAdapter.readUint8Array(requiredArg(args, 0, "data"), "data")
        return codecBridge.utf8Decode(data)
    }

    private fun cacheGet(args: Array<Any?>): Any? {
        requireActive()
        return cacheBridge.get(readRequiredString(args, 0, "key"))
    }

    private fun cacheSet(args: Array<Any?>): Any? {
        requireActive()
        val key = readRequiredString(args, 0, "key")
        val value = readRequiredString(args, 1, "value")
        val ttlSeconds = readOptionalFiniteNumber(args, 2, "ttlSeconds")
        cacheBridge.set(key, value, ttlSeconds)
        return null
    }

    private fun cacheRemove(args: Array<Any?>): Any? {
        requireActive()
        cacheBridge.remove(readRequiredString(args, 0, "key"))
        return null
    }

    private fun secretsNextKey(args: Array<Any?>): Any? {
        requireActive()
        return secretsBridge.nextKey(readRequiredString(args, 0, "fieldKey"))
    }

    private fun secretsReportKeyFailed(args: Array<Any?>): Any? {
        requireActive()
        val fieldKey = readRequiredString(args, 0, "fieldKey")
        val key = readRequiredString(args, 1, "key")
        val cooldownSeconds = readOptionalFiniteNumber(args, 2, "cooldownSec")
        secretsBridge.reportKeyFailed(fieldKey, key, cooldownSeconds)
        return null
    }

    private fun hostLog(level: PluginHostLogLevel, args: Array<Any?>): Any? {
        requireActive()
        val message = readRequiredString(args, 0, "msg")
        hostLogSink.log(level, message)
        return null
    }

    private fun parseHttpRequestOptions(value: Any?): PluginHttpRequest {
        val map = value as? Map<*, *> ?: failHost("INVALID_ARGUMENT", "options must be an object")
        val url = when (val raw = map["url"]) {
            is String -> raw
            else -> failHost("INVALID_ARGUMENT", "options.url must be a string")
        }
        val method = readOptionalString(map, "method") ?: "GET"
        val headers = parseHeaders(map["headers"])
        val timeoutMs = readOptionalPositiveLong(argsValue = map["timeoutMs"], name = "options.timeoutMs")
        val jsonBody = if (map.containsKey("jsonBody") && map["jsonBody"] != null) {
            toJsonElement(map["jsonBody"])
        } else {
            null
        }
        val textBody = readOptionalString(map, "textBody")
        val rawAudioHandle = readOptionalAudioHandle(map, "rawAudioHandle")
        val multipart = parseMultipart(map)
        val logModel = readOptionalString(map, "logModel")
        val logRequestStructure = readOptionalString(map, "logRequestStructure")
        return PluginHttpRequest(
            url = url,
            method = method,
            headers = headers,
            timeoutMs = timeoutMs,
            jsonBody = jsonBody,
            textBody = textBody,
            rawAudioHandle = rawAudioHandle,
            multipart = multipart,
            logModel = logModel,
            logRequestStructure = logRequestStructure
        )
    }

    private fun parseWsConnectOptions(value: Any?): PluginWsConnectOptions {
        val map = value as? Map<*, *> ?: failHost("INVALID_ARGUMENT", "options must be an object")
        val url = when (val raw = map["url"]) {
            is String -> raw
            else -> failHost("INVALID_ARGUMENT", "options.url must be a string")
        }
        val headers = parseHeaders(map["headers"])
        val rawTransport = map["audioTransport"]
        val transportType: String
        var templateJson: String? = null
        var placeholder: String? = null
        var gzipFrameHeader: ByteArray? = null
        if (rawTransport == null || rawTransport === Unit) {
            transportType = "raw_binary"
        } else {
            val transportMap = rawTransport as? Map<*, *>
                ?: failHost("INVALID_ARGUMENT", "options.audioTransport must be an object")
            transportType = readOptionalString(transportMap, "type")
                ?: failHost("INVALID_ARGUMENT", "options.audioTransport.type is required")
            templateJson = readOptionalString(transportMap, "templateJson")
            placeholder = readOptionalString(transportMap, "placeholder")
            if (transportType == "binary_gzip_frame") {
                gzipFrameHeader = parseBinaryGzipFrameHeader(transportMap["header"])
            }
        }
        val deferRaw = map["deferAudioUntilReady"]
        val defer = when (deferRaw) {
            null, Unit -> false
            is Boolean -> deferRaw
            else -> failHost("INVALID_ARGUMENT", "options.deferAudioUntilReady must be a boolean")
        }
        val logModel = readOptionalString(map, "logModel")
        val connectionToken = readOptionalString(map, "connectionToken")
        return PluginWsConnectOptions(
            url = url,
            headers = headers,
            audioTransport = transportType,
            templateJson = templateJson,
            placeholder = placeholder,
            gzipFrameHeader = gzipFrameHeader,
            deferAudioUntilReady = defer,
            logModel = logModel,
            connectionToken = connectionToken
        )
    }

    private fun parseHeaders(value: Any?): Map<String, String> {
        if (value == null || value === Unit) return emptyMap()
        val entries = value as? Map<*, *> ?: failHost("INVALID_ARGUMENT", "options.headers must be an object")
        val result = LinkedHashMap<String, String>(entries.size)
        for ((rawName, rawValue) in entries) {
            val name = rawName as? String ?: failHost("INVALID_ARGUMENT", "header names must be strings")
            val headerValue = rawValue as? String ?: failHost("INVALID_ARGUMENT", "header values must be strings")
            result[name] = headerValue
        }
        return result
    }

    private fun parseBinaryGzipFrameHeader(value: Any?): ByteArray {
        val items = value as? List<*>
            ?: throw PluginWsValidationException("binary_gzip_frame requires audioTransport.header")
        if (items.size != 4) {
            throw PluginWsValidationException("audioTransport.header must contain exactly 4 bytes")
        }
        return ByteArray(4) { index ->
            val whole = when (val item = items[index]) {
                is Int -> item.toLong()
                is Long -> item
                is Short -> item.toLong()
                is Byte -> item.toLong()
                is Float -> binaryGzipHeaderWholeByte(item.toDouble())
                is Double -> binaryGzipHeaderWholeByte(item)
                else -> throw PluginWsValidationException("audioTransport.header must contain bytes")
            }
            if (whole !in 0L..255L) {
                throw PluginWsValidationException("audioTransport.header bytes must be in 0..255")
            }
            whole.toByte()
        }
    }

    private fun binaryGzipHeaderWholeByte(value: Double): Long {
        if (!value.isFinite() || value % 1.0 != 0.0 || value < 0.0 || value > 255.0) {
            throw PluginWsValidationException("audioTransport.header bytes must be whole numbers in 0..255")
        }
        return value.toLong()
    }

    private fun parseMultipart(map: Map<*, *>): List<PluginHttpMultipartPart>? {
        if (!map.containsKey("multipart") || map["multipart"] == null) return null
        val raw = map["multipart"]
        val parts = raw as? List<*> ?: failHost("INVALID_ARGUMENT", "options.multipart must be an array")
        return parts.mapIndexed { index, item ->
            val part = item as? Map<*, *> ?: failHost("INVALID_ARGUMENT", "multipart[$index] must be an object")
            val name = part["name"] as? String ?: failHost("INVALID_ARGUMENT", "multipart[$index].name must be a string")
            val value = readOptionalString(part, "value")
            val audioHandle = readOptionalAudioHandle(part, "audioHandle")
            val fileName = readOptionalString(part, "fileName")
            val contentType = readOptionalString(part, "contentType")
            PluginHttpMultipartPart(
                name = name,
                value = value,
                audioHandle = audioHandle,
                fileName = fileName,
                contentType = contentType
            )
        }
    }

    private fun readOptionalAudioHandle(map: Map<*, *>, key: String): AudioHandle? {
        if (!map.containsKey(key) || map[key] == null) return null
        return try {
            PluginJsHostAdapter.readAudioHandle(map[key], key)
        } catch (_: IllegalArgumentException) {
            failHost("INVALID_AUDIO_HANDLE", "$key must be a valid AudioHandle")
        }
    }

    private suspend fun asyncEnvelope(block: suspend () -> Any?): JsObject = try {
        successEnvelope(block())
    } catch (t: CancellationException) {
        if (!currentCoroutineContext().isActive) throw t
        errorEnvelope(mapHostException(t))
    } catch (t: Throwable) {
        errorEnvelope(mapHostException(t))
    }

    private fun syncEnvelope(block: () -> Any?): JsObject = try {
        successEnvelope(block())
    } catch (t: Throwable) {
        errorEnvelope(mapHostException(t))
    }

    private fun successEnvelope(value: Any?): JsObject = mapOf("value" to toJsPlainValue(value)).toJsObject()

    private fun errorEnvelope(error: PluginHostErrorPayload): JsObject = mapOf(
        "error" to mapOf(
            "code" to error.code,
            "message" to error.message
        ).toJsObject()
    ).toJsObject()

    private fun toJsonElement(value: Any?): JsonElement = when (value) {
        null, Unit -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Byte, is Short, is Int, is Long, is Float, is Double -> {
            val number = value as Number
            val asDouble = number.toDouble()
            if (!asDouble.isFinite()) failHost("INVALID_ARGUMENT", "jsonBody numbers must be finite")
            JsonPrimitive(number)
        }

        is Map<*, *> -> buildJsonObject {
            value.forEach { (rawKey, rawValue) ->
                val key = rawKey as? String ?: failHost("INVALID_ARGUMENT", "jsonBody keys must be strings")
                put(key, toJsonElement(rawValue))
            }
        }

        is List<*> -> JsonArray(value.map(::toJsonElement))
        else -> failHost("INVALID_ARGUMENT", "jsonBody must contain JSON values only")
    }

    private fun mapHostException(t: Throwable): PluginHostErrorPayload = when (t) {
        is PluginHostException -> PluginHostErrorPayload(t.code, t.message.orEmpty().ifBlank { "Plugin host operation failed" })
        is DomainNotAllowedException -> PluginHostErrorPayload("DOMAIN_NOT_ALLOWED", "Request host is not allowed by plugin manifest")
        is PluginHttpUrlValidationException -> PluginHostErrorPayload("INVALID_URL", "Invalid HTTP(S) URL")
        is PluginHttpValidationException -> PluginHostErrorPayload("INVALID_REQUEST", "Invalid HTTP request options")
        is PluginHttpResponseTooLargeException -> PluginHostErrorPayload("RESPONSE_TOO_LARGE", "Response body exceeds the maximum allowed size")
        is PluginHttpSessionCanceledException -> PluginHostErrorPayload("CANCELED", "HTTP request canceled")
        is AudioHandleNotRegisteredException, is AudioHandleMismatchException ->
            PluginHostErrorPayload("INVALID_AUDIO_HANDLE", "AudioHandle is not valid for this session")

        is PluginSecretFieldNotAllowedException -> PluginHostErrorPayload("SECRET_FIELD_NOT_ALLOWED", "Secret field is not available in this session")
        is PluginSecretKeyNotAllowedException -> PluginHostErrorPayload("SECRET_KEY_NOT_ALLOWED", "Secret key is not allowed")
        is PluginNoAvailableSecretKeyException -> PluginHostErrorPayload("NO_AVAILABLE_SECRET_KEY", "No available API key")
        is PluginGzipLimitExceededException -> PluginHostErrorPayload("GZIP_LIMIT_EXCEEDED", "Gzip decompressed output exceeds the host limit")
        is ZipException -> PluginHostErrorPayload("CODEC_ERROR", "Invalid compressed data")
        is SocketTimeoutException, is InterruptedIOException -> PluginHostErrorPayload("TIMEOUT", "Network request timed out")
        is java.io.IOException -> PluginHostErrorPayload("NETWORK_ERROR", "Network request failed")
        is CancellationException -> PluginHostErrorPayload("CANCELED", "Request canceled")
        is IllegalArgumentException -> PluginHostErrorPayload("INVALID_ARGUMENT", "Invalid argument")
        else -> PluginHostErrorPayload("HOST_ERROR", "Plugin host operation failed")
    }
}

private data class PluginHostErrorPayload(
    val code: String,
    val message: String
)

private class PluginHostException(
    val code: String,
    message: String
) : Exception(message)

private fun failHost(code: String, message: String): Nothing = throw PluginHostException(code, message)

private fun requiredArg(args: Array<Any?>, index: Int, name: String): Any {
    if (args.size <= index) failHost("INVALID_ARGUMENT", "$name is required")
    val value = args[index]
    if (value == null || value === Unit) failHost("INVALID_ARGUMENT", "$name is required")
    return value
}

private fun readRequiredString(args: Array<Any?>, index: Int, name: String): String = requiredArg(args, index, name) as? String
    ?: failHost("INVALID_ARGUMENT", "$name must be a string")

private fun readOptionalString(args: Array<Any?>, index: Int, name: String): String? {
    if (args.size <= index) return null
    val value = args[index]
    if (value == null || value === Unit) return null
    return value as? String ?: failHost("INVALID_ARGUMENT", "$name must be a string")
}

private fun readOptionalString(map: Map<*, *>, key: String): String? {
    if (!map.containsKey(key)) return null
    val value = map[key]
    if (value == null || value === Unit) return null
    return value as? String ?: failHost("INVALID_ARGUMENT", "$key must be a string")
}

private fun readOptionalPositiveLong(argsValue: Any?, name: String): Long? {
    if (argsValue == null || argsValue === Unit) return null
    val value = readWholeLong(argsValue, name)
    if (value <= 0L) failHost("INVALID_ARGUMENT", "$name must be > 0")
    return value
}

private fun readOptionalFiniteNumber(args: Array<Any?>, index: Int, name: String): Number? {
    if (args.size <= index) return null
    val value = args[index]
    if (value == null || value === Unit) return null
    val number = value as? Number ?: failHost("INVALID_ARGUMENT", "$name must be a number")
    if (!number.toDouble().isFinite()) failHost("INVALID_ARGUMENT", "$name must be finite")
    return number
}

private fun readWholeLong(value: Any, name: String): Long = when (value) {
    is Int -> value.toLong()
    is Long -> value
    is Short -> value.toLong()
    is Byte -> value.toLong()
    is Float -> readWholeDouble(value.toDouble(), name)
    is Double -> readWholeDouble(value, name)
    else -> failHost("INVALID_ARGUMENT", "$name must be an integer")
}

private fun readWholeDouble(value: Double, name: String): Long {
    if (!value.isFinite() || value % 1.0 != 0.0 || value < LONG_MIN_AS_DOUBLE || value >= LONG_MAX_EXCLUSIVE_AS_DOUBLE) {
        failHost("INVALID_ARGUMENT", "$name must be an integer")
    }
    return value.toLong()
}

private fun toJsPlainValue(value: Any?): Any? = when (value) {
    is Map<*, *> -> value.entries.associate { (key, item) ->
        (key as? String ?: key.toString()) to toJsPlainValue(item)
    }.toJsObject()

    is List<*> -> value.map(::toJsPlainValue)
    else -> value
}

private const val HOST_BOOTSTRAP_SCRIPT = """
(function () {
  "use strict";
  const raw = globalThis.__bibi_plugin_host_raw__;
  const nativeJsonParse = JSON.parse;

  function makeError(code, message) {
    const safeCode = typeof code === "string" && code.length > 0 ? code : "HOST_ERROR";
    const safeMessage = typeof message === "string" && message.length > 0 ? message : "Plugin host operation failed";
    const error = new Error(safeCode + ": " + safeMessage);
    error.code = safeCode;
    return error;
  }

  function unwrap(payload) {
    if (payload && payload.error) {
      throw makeError(payload.error.code, payload.error.message);
    }
    return payload ? payload.value : undefined;
  }

  function callSync(fn, args) {
    let payload;
    try {
      payload = fn.apply(raw, args);
    } catch (_) {
      throw makeError("HOST_ERROR", "Plugin host call failed");
    }
    return unwrap(payload);
  }

  function deepFreeze(value) {
    if (value === null || typeof value !== "object") return value;
    Object.freeze(value);
    const keys = Object.keys(value);
    for (let index = 0; index < keys.length; index++) {
      deepFreeze(value[keys[index]]);
    }
    return value;
  }

  function makeResponse(payload) {
    const value = unwrap(payload);
    if (!value || typeof value !== "object") {
      throw makeError("HOST_ERROR", "Invalid HTTP response");
    }
    const headers = value.headers && typeof value.headers === "object" ? value.headers : {};
    Object.freeze(headers);
    const response = {
      requestId: value.requestId,
      status: value.status,
      ok: value.ok,
      headers: headers,
      text: value.text,
      json: function () {
        try {
          return JSON.parse(response.text);
        } catch (_) {
          throw makeError("INVALID_JSON", "Response body is not valid JSON");
        }
      }
    };
    return Object.freeze(response);
  }

  // ==================== host.ws + internal streaming runner ====================
  const wsCallbacks = new Map();
  let wsTokenSeq = 0;

  function makeWsToken() {
    wsTokenSeq += 1;
    let suffix;
    try {
      suffix = callSync(raw.cryptoUuid, []);
    } catch (_) {
      suffix = "c" + Date.now().toString(36) + "_" + Math.random().toString(36).slice(2, 12);
    }
    return "ws_" + wsTokenSeq + "_" + suffix;
  }

  function validateWsConnectOptions(options) {
    if (options === null || typeof options !== "object" || Array.isArray(options)) {
      throw makeError("INVALID_ARGUMENT", "options must be an object");
    }
  }

  function readWsCallbacks(options) {
    const names = ["onOpen", "onTextMessage", "onBinaryMessage", "onClose", "onError"];
    const callbacks = {};
    for (let index = 0; index < names.length; index++) {
      const name = names[index];
      if (Object.prototype.hasOwnProperty.call(options, name) && options[name] !== undefined && options[name] !== null) {
        if (typeof options[name] !== "function") {
          throw makeError("INVALID_ARGUMENT", name + " must be a function");
        }
        callbacks[name] = options[name];
      }
    }
    return callbacks;
  }

  function validateJsonBase64Template(options) {
    const transport = options.audioTransport;
    if (!transport || typeof transport !== "object" || Array.isArray(transport)) return;
    if (transport.type !== "json_base64") return;
    const templateJson = transport.templateJson;
    if (typeof templateJson !== "string" || templateJson.trim().length === 0) return;
    const rawPlaceholder = transport.placeholder;
    const placeholder = rawPlaceholder === undefined || rawPlaceholder === null
      ? "{{base64}}"
      : rawPlaceholder;
    if (typeof placeholder !== "string" || placeholder.length === 0 || templateJson.indexOf(placeholder) < 0) return;
    try {
      nativeJsonParse(templateJson.split(placeholder).join("AA=="));
    } catch (_) {
      throw makeError("INVALID_REQUEST", "Invalid WebSocket request options");
    }
  }

  function buildWsConnectPayload(options, connectionToken) {
    const payload = { connectionToken: connectionToken };
    if (Object.prototype.hasOwnProperty.call(options, "url") && options.url !== undefined) {
      payload.url = options.url;
    }
    if (Object.prototype.hasOwnProperty.call(options, "headers") && options.headers !== undefined) {
      payload.headers = options.headers;
    }
    if (Object.prototype.hasOwnProperty.call(options, "deferAudioUntilReady") && options.deferAudioUntilReady !== undefined) {
      payload.deferAudioUntilReady = options.deferAudioUntilReady;
    }
    if (Object.prototype.hasOwnProperty.call(options, "logModel") && options.logModel !== undefined) {
      payload.logModel = options.logModel;
    }
    if (Object.prototype.hasOwnProperty.call(options, "audioTransport") && options.audioTransport !== undefined) {
      const transport = options.audioTransport;
      if (transport === null || typeof transport !== "object" || Array.isArray(transport)) {
        payload.audioTransport = transport;
      } else {
        const copiedTransport = {};
        if (Object.prototype.hasOwnProperty.call(transport, "type") && transport.type !== undefined) {
          copiedTransport.type = transport.type;
        }
        if (Object.prototype.hasOwnProperty.call(transport, "templateJson") && transport.templateJson !== undefined) {
          copiedTransport.templateJson = transport.templateJson;
        }
        if (Object.prototype.hasOwnProperty.call(transport, "placeholder") && transport.placeholder !== undefined) {
          copiedTransport.placeholder = transport.placeholder;
        }
        if (Object.prototype.hasOwnProperty.call(transport, "header")) {
          const header = transport.header;
          if (header !== undefined) {
            copiedTransport.header = header;
          }
        }
        payload.audioTransport = copiedTransport;
      }
    }
    return payload;
  }

  async function wsConnectFacade(options) {
    validateWsConnectOptions(options);
    const callbacks = readWsCallbacks(options);
    const token = makeWsToken();
    const payload = buildWsConnectPayload(options, token);
    validateJsonBase64Template(payload);
    wsCallbacks.set(token, callbacks);
    let rawPayload;
    try {
      rawPayload = await raw.wsConnect(payload);
    } catch (_) {
      wsCallbacks.delete(token);
      throw makeError("HOST_ERROR", "Plugin host call failed");
    }
    let connectionId;
    try {
      connectionId = unwrap(rawPayload);
    } catch (error) {
      wsCallbacks.delete(token);
      throw error;
    }
    if (typeof connectionId !== "string" || connectionId.length === 0) {
      wsCallbacks.delete(token);
      throw makeError("HOST_ERROR", "Invalid WebSocket connection");
    }
    if (connectionId !== token) {
      wsCallbacks.delete(token);
      wsCallbacks.set(connectionId, callbacks);
    }
    if (callbacks.onOpen) {
      try {
        callbacks.onOpen();
      } catch (_) {
        wsCallbacks.delete(connectionId);
        try {
          callSync(raw.wsClose, [connectionId, 1000, "open_callback_failed"]);
        } catch (_) {
        }
        throw makeError("PLUGIN_CALLBACK_FAILED", "WebSocket open callback failed");
      }
    }
    const client = {
      sendText: function (text) {
        if (typeof text !== "string") {
          throw makeError("INVALID_ARGUMENT", "text must be a string");
        }
        callSync(raw.wsSendText, [connectionId, text]);
      },
      sendBinary: function (bytes) {
        callSync(raw.wsSendBinary, [connectionId, bytes]);
      },
      sendBinaryParts: function (parts) {
        callSync(raw.wsSendBinaryParts, [connectionId, parts]);
      },
      setAudioReady: function (ready) {
        callSync(raw.wsSetAudioReady, [connectionId, ready]);
      },
      noteResponse: function (summary) {
        callSync(raw.wsNoteResponse, [connectionId, summary]);
      },
      close: function (code, reason) {
        if (arguments.length === 0 || code === undefined) {
          callSync(raw.wsClose, [connectionId]);
        } else if (arguments.length < 2 || reason === undefined) {
          callSync(raw.wsClose, [connectionId, code]);
        } else {
          callSync(raw.wsClose, [connectionId, code, reason]);
        }
      }
    };
    return Object.freeze(client);
  }

  function dispatchWsEvent(event) {
    if (!event || typeof event !== "object") return;
    const connId = event.connId;
    if (typeof connId !== "string") return;
    const callbacks = wsCallbacks.get(connId);
    if (!callbacks) return;
    const eventName = event.event;
    if (eventName === "text") {
      const handler = callbacks.onTextMessage;
      if (typeof handler === "function") {
        handler.call(undefined, typeof event.text === "string" ? event.text : "");
      }
      return;
    }
    if (eventName === "binary") {
      const handler = callbacks.onBinaryMessage;
      if (typeof handler === "function") {
        const encoded = typeof event.base64 === "string" ? event.base64 : "";
        const bytes = callSync(raw.cryptoBase64Decode, [encoded]);
        handler.call(undefined, bytes);
      }
      return;
    }
    if (eventName === "close") {
      wsCallbacks.delete(connId);
      const handler = callbacks.onClose;
      if (typeof handler === "function") {
        handler.call(
          undefined,
          typeof event.code === "number" ? event.code : 0,
          typeof event.reason === "string" ? event.reason : ""
        );
      }
      return;
    }
    if (eventName === "error") {
      wsCallbacks.delete(connId);
      const handler = callbacks.onError;
      if (typeof handler === "function") {
        handler.call(
          undefined,
          typeof event.message === "string" ? event.message : "WebSocket connection failed"
        );
      }
    }
  }

  async function runPluginStreamSession(contextJson) {
    const exported = globalThis.__bibi_asr_plugin_export__;
    const jsonStringify = JSON.stringify;
    const jsonParse = JSON.parse;
    if (!exported || (typeof exported !== "object" && typeof exported !== "function") ||
      typeof exported.createStreamSession !== "function") {
      return jsonStringify({ ok: false, phase: "create", code: "UNSUPPORTED_CAPABILITY" });
    }
    function safeCode(error) {
      try {
        if (!error || typeof error !== "object") return null;
        const code = error.code;
        if (typeof code === "string") return code.slice(0, 64);
        if (typeof code === "number" && Number.isFinite(code)) return String(code);
      } catch (_) {
      }
      return null;
    }
    let ctx;
    try {
      ctx = deepFreeze(jsonParse(contextJson));
    } catch (_) {
      return jsonStringify({ ok: false, phase: "create", code: "INVALID_ARGUMENT" });
    }
    let terminalEmitted = false;
    function wakeTerminalPump() {
      terminalEmitted = true;
      try {
        callSync(raw.streamNotifyFinish, []);
      } catch (_) {
      }
    }
    const emitter = Object.freeze({
      emitPartial: function (text) {
        callSync(raw.streamEmitPartial, [text]);
      },
      emitFinal: function (text) {
        callSync(raw.streamEmitFinal, [text]);
        wakeTerminalPump();
      },
      emitError: function (message, code) {
        if (arguments.length >= 2 && code !== undefined) {
          callSync(raw.streamEmitError, [message, code]);
        } else {
          callSync(raw.streamEmitError, [message]);
        }
        wakeTerminalPump();
      }
    });
    let session;
    try {
      session = exported.createStreamSession.call(exported, ctx, emitter);
    } catch (error) {
      return jsonStringify({
        ok: false,
        phase: "create",
        code: safeCode(error) || "PLUGIN_EXECUTION_FAILED"
      });
    }
    if (session === null || typeof session !== "object" || typeof session.start !== "function") {
      return jsonStringify({ ok: false, phase: "create", code: "INVALID_RESPONSE" });
    }
    try {
      await session.start.call(session);
    } catch (error) {
      return jsonStringify({
        ok: false,
        phase: "start",
        code: safeCode(error) || "PLUGIN_EXECUTION_FAILED"
      });
    }
    try {
      callSync(raw.streamStartComplete, []);
    } catch (_) {
    }
    let stopped = false;
    let canceled = false;
    let failureCode = null;
    let finishStarted = false;
    let cancelStarted = false;
    async function runFinish() {
      if (finishStarted) return;
      finishStarted = true;
      let finishErrorCode = null;
      try {
        if (typeof session.finish === "function") {
          await session.finish.call(session);
        }
      } catch (error) {
        finishErrorCode = safeCode(error) || "PLUGIN_EXECUTION_FAILED";
      }
      try {
        if (finishErrorCode === null) {
          callSync(raw.streamNotifyFinish, []);
        } else {
          callSync(raw.streamNotifyFinish, [finishErrorCode]);
        }
      } catch (_) {
      }
    }
    while (!stopped && !terminalEmitted) {
      let rawEvent;
      try {
        rawEvent = unwrap(await raw.streamNextEvent([]));
      } catch (error) {
        failureCode = safeCode(error) || "HOST_ERROR";
        break;
      }
      if (typeof rawEvent !== "string") continue;
      let event;
      try {
        event = jsonParse(rawEvent);
      } catch (_) {
        continue;
      }
      if (!event || typeof event !== "object") continue;
      const kind = event.kind;
      if (kind === "shutdown") {
        canceled = true;
        stopped = true;
        break;
      }
      if (kind === "ws") {
        try {
          dispatchWsEvent(event);
        } catch (_) {
          try {
            callSync(raw.streamEmitError, ["Plugin callback failed", "PLUGIN_CALLBACK_FAILED"]);
          } catch (_) {
          }
          failureCode = "PLUGIN_CALLBACK_FAILED";
          stopped = true;
          break;
        }
        continue;
      }
      if (kind === "command") {
        if (event.name === "finish") {
          runFinish();
        } else if (event.name === "cancel") {
          canceled = true;
          stopped = true;
          if (!cancelStarted) {
            cancelStarted = true;
            try {
              if (typeof session.cancel === "function") {
                await session.cancel.call(session);
              }
            } catch (_) {
            }
          }
          break;
        }
        continue;
      }
      if (kind === "finish_result") {
        if (typeof event.code === "string" && event.code.length > 0) {
          failureCode = event.code;
        }
        stopped = true;
        break;
      }
    }
    if (failureCode !== null) {
      return jsonStringify({ ok: false, code: failureCode });
    }
    if (canceled) {
      return jsonStringify({ ok: true, canceled: true });
    }
    return jsonStringify({ ok: true });
  }

  Object.defineProperty(globalThis, "__bibi_plugin_stream_runner__", {
    value: Object.freeze({ run: runPluginStreamSession }),
    writable: false,
    enumerable: false,
    configurable: false
  });

  const host = {
    apiVersion: 1,
    http: {
      request: async function (options) {
        let payload;
        try {
          payload = await raw.httpRequest(options);
        } catch (_) {
          throw makeError("HOST_ERROR", "Plugin host call failed");
        }
        return makeResponse(payload);
      },
      markBusinessError: function (requestId, code, summary) {
        if (arguments.length >= 3) {
          callSync(raw.httpMarkBusinessError, [requestId, code, summary]);
        } else {
          callSync(raw.httpMarkBusinessError, [requestId, code]);
        }
      }
    },
    sleep: async function (ms) {
      let payload;
      try {
        payload = await raw.sleep(ms);
      } catch (_) {
        throw makeError("HOST_ERROR", "Plugin host call failed");
      }
      unwrap(payload);
    },
    crypto: {
      hmacSha1: function (key, data) {
        return callSync(raw.cryptoHmacSha1, [key, data]);
      },
      hmacSha256: function (key, data) {
        return callSync(raw.cryptoHmacSha256, [key, data]);
      },
      sha256: function (data) {
        return callSync(raw.cryptoSha256, [data]);
      },
      md5: function (data) {
        return callSync(raw.cryptoMd5, [data]);
      },
      base64Encode: function (data) {
        return callSync(raw.cryptoBase64Encode, [data]);
      },
      base64Decode: function (str) {
        return callSync(raw.cryptoBase64Decode, [str]);
      },
      hexEncode: function (data) {
        return callSync(raw.cryptoHexEncode, [data]);
      },
      uuid: function () {
        return callSync(raw.cryptoUuid, []);
      }
    },
    codec: {
      gzipCompress: function (data) {
        return callSync(raw.codecGzipCompress, [data]);
      },
      gzipDecompress: function (data) {
        return callSync(raw.codecGzipDecompress, [data]);
      },
      utf8Encode: function (str) {
        return callSync(raw.codecUtf8Encode, [str]);
      },
      utf8Decode: function (data) {
        return callSync(raw.codecUtf8Decode, [data]);
      }
    },
    cache: {
      get: function (key) {
        return callSync(raw.cacheGet, [key]);
      },
      set: function (key, value, ttlSeconds) {
        if (arguments.length >= 3) {
          callSync(raw.cacheSet, [key, value, ttlSeconds]);
        } else {
          callSync(raw.cacheSet, [key, value]);
        }
      },
      remove: function (key) {
        callSync(raw.cacheRemove, [key]);
      }
    },
    secrets: {
      nextKey: function (fieldKey) {
        return callSync(raw.secretsNextKey, [fieldKey]);
      },
      reportKeyFailed: function (fieldKey, key, cooldownSec) {
        if (arguments.length >= 3) {
          callSync(raw.secretsReportKeyFailed, [fieldKey, key, cooldownSec]);
        } else {
          callSync(raw.secretsReportKeyFailed, [fieldKey, key]);
        }
      }
    },
    log: {
      debug: function (msg) {
        callSync(raw.logDebug, [msg]);
      },
      info: function (msg) {
        callSync(raw.logInfo, [msg]);
      },
      warn: function (msg) {
        callSync(raw.logWarn, [msg]);
      },
      error: function (msg) {
        callSync(raw.logError, [msg]);
      }
    }
  };

  if (typeof raw.wsConnect === "function") {
    host.ws = {
      connect: function (options) {
        return wsConnectFacade(options);
      }
    };
    Object.freeze(host.ws);
  }
  Object.freeze(host.http);
  Object.freeze(host.crypto);
  Object.freeze(host.codec);
  Object.freeze(host.cache);
  Object.freeze(host.secrets);
  Object.freeze(host.log);
  Object.freeze(host);
  Object.defineProperty(globalThis, "host", {
    value: host,
    writable: false,
    enumerable: true,
    configurable: false
  });
  // The native binding stays callable through the closure even if QuickJS keeps the raw global
  // property non-configurable; raw methods enforce the same argument checks as this facade.
  try {
    globalThis.__bibi_plugin_host_raw__ = undefined;
  } catch (_) {
  }
  try {
    delete globalThis.__bibi_plugin_host_raw__;
  } catch (_) {
  }
})();
"ok"
"""
