// Guarded WebSocket host bridge for ASR plugins (raw_binary/json_base64/binary_gzip_frame audio + API Log).
package com.brycewg.asrkb.asr.plugin.bridge

import android.util.Base64
import android.util.Log
import com.brycewg.asrkb.asr.ApiCallLogger
import com.brycewg.asrkb.asr.ApiLogMeta
import com.brycewg.asrkb.asr.ApiLogRecorder
import com.brycewg.asrkb.asr.appendPcmWindow
import com.brycewg.asrkb.asr.plugin.AsrPluginLogRedaction
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.resamplePcm16Mono
import com.brycewg.asrkb.plugin.core.PluginAudioHandleAccess
import com.brycewg.asrkb.plugin.core.PluginCodecBridge
import com.brycewg.asrkb.plugin.core.PluginHttpUrlPolicy
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

private const val TAG = "PluginWsBridge"
private const val SUPPORTED_TRANSPORT_RAW_BINARY = "raw_binary"
private const val SUPPORTED_TRANSPORT_JSON_BASE64 = "json_base64"
private const val SUPPORTED_TRANSPORT_BINARY_GZIP_FRAME = "binary_gzip_frame"
private const val BINARY_GZIP_HEADER_BYTES = 4
private const val BINARY_GZIP_LENGTH_BYTES = 4
private const val DEFAULT_JSON_BASE64_PLACEHOLDER = "{{base64}}"
private const val JSON_BASE64_EVENT_ID_PLACEHOLDER = "{{eventId}}"
private const val PREBUFFER_DURATION_MS = 2_000
private const val MAX_WS_REASON_CHARS = 120
private const val MAX_PLUGIN_SUMMARY_CHARS = 180
private const val MAX_WS_INBOUND_MESSAGE_BYTES = 1024 * 1024
private const val WS_CLOSE_MESSAGE_TOO_LARGE = 1009
private const val WS_CLOSE_POLICY_VIOLATION = 1008
private const val WS_ERROR_MESSAGE_TOO_LARGE = "message_too_large"
private const val WS_ERROR_EVENT_QUEUE_OVERFLOW = "event_queue_overflow"
private const val WS_ERROR_REMOTE_FAILURE = "remote_failure"
private const val WS_ERROR_REMOTE_CLOSED = "remote_closed"

private val WS_HEADER_NAME_REGEX = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
private val WS_CONNECTION_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")
private val FORBIDDEN_WS_HEADERS = setOf(
    "host",
    "content-length",
    "transfer-encoding",
    "connection",
    "keep-alive",
    "proxy-connection",
    "proxy-authorization",
    "proxy-authenticate",
    "te",
    "trailer",
    "upgrade",
    "http2-settings",
    "expect",
    "sec-websocket-key",
    "sec-websocket-version",
    "sec-websocket-extensions",
    "sec-websocket-protocol",
    "sec-websocket-accept"
)

internal class PluginWsValidationException(message: String) : IllegalArgumentException(message)

internal class PluginWsUnsupportedTransportException : Exception("Audio transport is not supported")

internal class PluginWsConnectException : IOException("WebSocket connection failed")

internal class PluginWsSessionCanceledException : CancellationException("Plugin WebSocket session is canceled")

internal data class PluginWsConnectOptions(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val audioTransport: String = SUPPORTED_TRANSPORT_RAW_BINARY,
    val templateJson: String? = null,
    val placeholder: String? = null,
    val gzipFrameHeader: ByteArray? = null,
    val deferAudioUntilReady: Boolean = false,
    val logModel: String? = null,
    /** Optional JS-generated id used to register callbacks before the socket receives frames. */
    val connectionToken: String? = null
)

/**
 * Ordered event queue consumed by the JS streaming runner.
 *
 * Only one pump awaits [next]; offers from OkHttp/capture threads are serialized. Closing wakes any
 * pending waiter with a shutdown event so QuickJS evaluation can finish during session teardown.
 */
internal class PluginStreamEventQueue(
    private val maxEvents: Int = DEFAULT_MAX_EVENTS,
    private val maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES
) {
    init {
        require(maxEvents > 0) { "maxEvents must be positive" }
        require(maxTotalBytes > 0) { "maxTotalBytes must be positive" }
    }

    private val lock = Any()
    private val pending = ArrayDeque<String>()
    private var pendingBytes = 0
    private var waiter: CompletableDeferred<String>? = null
    private var closed = false

    /** Enqueues [event] unless a queue limit is reached; returns false for an untrusted overflow. */
    fun offer(event: JsonObject): Boolean {
        val encoded = event.toString()
        val encodedBytes = utf8ByteLength(encoded)
        if (encodedBytes > maxTotalBytes) return false
        val terminalWsEvent = event.isTerminalWsEvent()
        var target: CompletableDeferred<String>? = null
        synchronized(lock) {
            if (closed) return false
            val currentWaiter = waiter
            if (currentWaiter != null && !currentWaiter.isCompleted) {
                waiter = null
                target = currentWaiter
            } else {
                if (pending.size >= maxEvents || pendingBytes + encodedBytes > maxTotalBytes) {
                    if (!terminalWsEvent) return false
                    while (pending.isNotEmpty() &&
                        (pending.size >= maxEvents || pendingBytes + encodedBytes > maxTotalBytes)
                    ) {
                        val removed = pending.removeFirst()
                        pendingBytes -= utf8ByteLength(removed)
                    }
                }
                pending.addLast(encoded)
                pendingBytes += encodedBytes
            }
        }
        target?.complete(encoded)
        return true
    }

    suspend fun next(): String {
        while (true) {
            var deferred: CompletableDeferred<String>? = null
            val immediate = synchronized(lock) {
                when {
                    pending.isNotEmpty() -> {
                        val removed = pending.removeFirst()
                        pendingBytes -= utf8ByteLength(removed)
                        removed
                    }
                    closed -> SHUTDOWN_EVENT
                    else -> {
                        val existing = waiter
                        if (existing != null && !existing.isCompleted) {
                            deferred = existing
                            null
                        } else {
                            val created = CompletableDeferred<String>()
                            waiter = created
                            deferred = created
                            null
                        }
                    }
                }
            }
            if (immediate != null) return immediate
            val current = deferred ?: continue
            try {
                return current.await()
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (waiter === current) waiter = null
                }
                throw e
            }
        }
    }

    fun close() {
        val target = synchronized(lock) {
            if (closed) return
            closed = true
            pending.clear()
            pendingBytes = 0
            val current = waiter
            waiter = null
            if (current != null && !current.isCompleted) current else null
        }
        target?.complete(SHUTDOWN_EVENT)
    }

    companion object {
        const val EVENT_KIND = "kind"
        const val SHUTDOWN_JSON = """{"kind":"shutdown"}"""
        const val DEFAULT_MAX_EVENTS = 256
        const val DEFAULT_MAX_TOTAL_BYTES = 4 * 1024 * 1024

        private val SHUTDOWN_EVENT: String = SHUTDOWN_JSON
    }
}

private fun JsonObject.isTerminalWsEvent(): Boolean {
    val kind = (this["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val event = (this["event"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return kind == "ws" && (event == "error" || event == "close")
}

private fun utf8ByteLength(value: String): Int {
    var bytes = 0
    var index = 0
    while (index < value.length) {
        val ch = value[index]
        when {
            ch.code < 0x80 -> bytes += 1
            ch.code < 0x800 -> bytes += 2
            Character.isHighSurrogate(ch) &&
                index + 1 < value.length &&
                Character.isLowSurrogate(value[index + 1]) -> {
                bytes += 4
                index += 1
            }
            else -> bytes += 3
        }
        index += 1
    }
    return bytes
}

/**
 * WebSocket bridge for one plugin session.
 *
 * `raw_binary` writes PCM frames directly to the OkHttp WebSocket. `json_base64` encodes each PCM
 * frame with Base64 and substitutes it into the plugin-provided JSON template before sending text;
 * the plugin can send a separate end message through `ws.sendText`. `binary_gzip_frame` prefixes
 * each gzip-compressed PCM frame with its 4-byte header and a 4-byte big-endian compressed length;
 * the plugin sends its own full/end control frames through `ws.sendBinary`. All transports share
 * the optional 2 second prebuffer flushed either when `deferAudioUntilReady` is set and the plugin
 * calls `ws.setAudioReady(true)`, or right after the plugin's `start()` resolves. `custom` is
 * rejected with a stable `UNSUPPORTED_AUDIO_TRANSPORT` error until its host callback is added.
 *
 * URL hosts are authorized with the same manifest allowlist as `host.http`. API Log entries are
 * owned by the host: each connection records one `WebSocket` attempt through [ApiCallLogger],
 * counts tx/rx frames, and publishes a controlled summary plus an optional plugin response note.
 */
internal class PluginWsBridge(
    private val urlPolicy: PluginHttpUrlPolicy,
    private val audioHandles: PluginAudioHandleAccess,
    private val connectionTracker: PluginSessionConnectionTracker,
    private val baseClient: OkHttpClient = defaultPluginHttpClient(),
    private val providerId: String = "",
    private val logRedaction: AsrPluginLogRedaction = AsrPluginLogRedaction(),
    private val defaultModel: String = "",
    private val logSource: String = "",
    private val streamSampleRateProvider: () -> Int = { 16_000 },
    private val codecBridge: PluginCodecBridge = PluginCodecBridge(),
    private val eventSink: (JsonObject) -> Any? = {}
) : AutoCloseable {
    constructor(
        manifest: AsrPluginManifest,
        savedConfigValues: Map<String, ConfigValue>,
        audioHandles: PluginAudioHandleAccess,
        connectionTracker: PluginSessionConnectionTracker,
        baseClient: OkHttpClient = defaultPluginHttpClient(),
        logSource: String = "",
        streamSampleRateProvider: () -> Int = { manifest.streamSampleRate },
        codecBridge: PluginCodecBridge = PluginCodecBridge(),
        eventSink: (JsonObject) -> Any? = {}
    ) : this(
        urlPolicy = PluginHttpUrlPolicy(
            allowedDomains = manifest.allowedDomains,
            allowUserConfiguredEndpointHost = manifest.allowUserConfiguredEndpointHost,
            schema = manifest.configSchema,
            savedConfigValues = savedConfigValues
        ),
        audioHandles = audioHandles,
        connectionTracker = connectionTracker,
        baseClient = baseClient,
        providerId = manifest.id.value,
        logRedaction = manifest.logRedaction,
        defaultModel = resolveDefaultWsModel(manifest.configSchema, savedConfigValues),
        logSource = logSource,
        streamSampleRateProvider = streamSampleRateProvider,
        codecBridge = codecBridge,
        eventSink = eventSink
    )

    private val stateLock = Any()
    private val connections = LinkedHashMap<String, PluginWsConnection>()
    private val orphanAudio = ArrayDeque<ByteArray>()
    private var activeAudioConnection: PluginWsConnection? = null
    private var audioReadyListener: (() -> Unit)? = null

    suspend fun connect(options: PluginWsConnectOptions): String {
        currentCoroutineContext().ensureActive()
        if (connectionTracker.isCanceled) throw PluginWsSessionCanceledException()
        var jsonBase64Template: JsonBase64Template? = null
        var binaryGzipFrameHeader: ByteArray? = null
        when (options.audioTransport) {
            SUPPORTED_TRANSPORT_RAW_BINARY -> Unit
            SUPPORTED_TRANSPORT_JSON_BASE64 -> {
                jsonBase64Template = resolveJsonBase64Template(options)
            }
            SUPPORTED_TRANSPORT_BINARY_GZIP_FRAME -> {
                binaryGzipFrameHeader = resolveBinaryGzipFrameHeader(options)
            }
            "custom" -> throw PluginWsUnsupportedTransportException()
            else -> throw PluginWsValidationException("Unsupported audioTransport type")
        }
        val url = resolveWsUrl(options.url)
        validateHeaders(options.headers)
        if (connectionTracker.isCanceled) throw PluginWsSessionCanceledException()

        val connectionId = resolveConnectionId(options.connectionToken)
        val meta = buildApiLogMeta(options)
        val request = buildRequest(url, options.headers, meta)
        val logSession = ApiCallLogger.startWebSocket(request, meta)
        val connection = PluginWsConnection(
            connectionId = connectionId,
            deferredAudio = options.deferAudioUntilReady,
            sampleRateProvider = streamSampleRateProvider,
            jsonBase64Template = jsonBase64Template,
            binaryGzipFrameHeader = binaryGzipFrameHeader,
            codecBridge = codecBridge,
            connectionTracker = connectionTracker,
            logSession = logSession,
            eventSink = eventSink,
            onTerminated = { terminated -> unregisterConnection(terminated) },
            onAudioReady = { readyConnection -> notifyAudioReady(readyConnection) },
            redactErrorBody = logRedaction.redactErrorBody
        )
        // Register before starting the socket so late frames and terminal callbacks always see
        // a stable connection/audio route, even if OkHttp delivers onOpen synchronously.
        registerConnection(connection)
        val webSocket = try {
            baseClient.newWebSocket(request, connection.listener)
        } catch (_: Throwable) {
            connection.markTerminalOutcome(success = false, code = 0, error = "connect_failed")
            connection.cancelByHost()
            throw PluginWsConnectException()
        }
        connection.attachSocket(webSocket)
        if (!connectionTracker.track(webSocket)) {
            connection.markTerminalOutcome(success = false, code = 0, error = "canceled")
            connection.cancelByHost()
            throw PluginWsSessionCanceledException()
        }
        try {
            currentCoroutineContext().ensureActive()
            if (connectionTracker.isCanceled) throw PluginWsSessionCanceledException()
            connection.awaitOpen()
            return connectionId
        } catch (e: CancellationException) {
            connection.markTerminalOutcome(success = false, code = 0, error = "canceled")
            connection.cancelByHost()
            throw e
        } catch (t: Throwable) {
            connection.markTerminalOutcome(success = false, code = 0, error = "connect_failed")
            connection.cancelByHost()
            if (connectionTracker.isCanceled) throw PluginWsSessionCanceledException()
            throw t
        }
    }

    /**
     * Direct PCM passthrough for the latest raw_binary connection (or a bounded pre-connect buffer).
     *
     * Host audio is always 16 kHz mono PCM16LE; when the plugin resolved a 24 kHz stream rate the
     * frame is resampled here before buffering/sending, keeping audio data out of QuickJS.
     */
    fun sendAudioPcm(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val targetRate = resolvedSampleRate()
        val frame = if (targetRate == 16_000) pcm else resamplePcm16Mono(pcm, 16_000, targetRate)
        if (frame.isEmpty()) return
        synchronized(stateLock) {
            if (connectionTracker.isCanceled) return
            val connection = activeAudioConnection
            if (connection != null) {
                connection.enqueueAudioPcm(frame)
            } else {
                orphanAudio.appendPcmWindow(frame.copyOf(), targetRate, PREBUFFER_DURATION_MS)
            }
        }
    }

    fun sendText(connectionId: String, text: String) {
        requireConnection(connectionId).sendText(text)
    }

    fun sendBinary(connectionId: String, bytes: ByteArray) {
        requireConnection(connectionId).sendBinary(bytes)
    }

    fun setAudioReady(connectionId: String, ready: Boolean) {
        requireConnection(connectionId).setAudioReady(ready)
    }

    fun setAudioReadyListener(listener: (() -> Unit)?) {
        val notifyNow = synchronized(stateLock) {
            audioReadyListener = listener
            listener != null && activeAudioConnection?.acceptsAudio() == true
        }
        if (notifyNow) listener?.invoke()
    }

    fun noteResponse(connectionId: String, summary: String) {
        requireConnection(connectionId).noteResponse(summary)
    }

    fun closeConnection(connectionId: String, code: Int?, reason: String?) {
        requireConnection(connectionId).close(code, reason)
    }

    fun onPluginStreamStarted() {
        val snapshot = synchronized(stateLock) { connections.values.toList() }
        snapshot.forEach { it.onPluginStreamStarted() }
    }

    fun markTerminalOutcome(success: Boolean, code: Int = 0, error: String = "") {
        val snapshot = synchronized(stateLock) { connections.values.toList() }
        snapshot.forEach { it.markTerminalOutcome(success, code, error) }
    }

    fun cancelAll() {
        connectionTracker.cancelAll()
        val snapshot = synchronized(stateLock) {
            orphanAudio.clear()
            activeAudioConnection = null
            audioReadyListener = null
            connections.values.toList()
        }
        snapshot.forEach { it.cancelByHost() }
        synchronized(stateLock) {
            connections.clear()
        }
    }

    override fun close() = cancelAll()

    private fun requireConnection(connectionId: String): PluginWsConnection {
        if (connectionId.isBlank()) throw PluginWsValidationException("connectionId must not be blank")
        return synchronized(stateLock) { connections[connectionId] }
            ?: throw PluginWsValidationException("Unknown WebSocket connection")
    }

    private fun registerConnection(connection: PluginWsConnection) {
        synchronized(stateLock) {
            connections[connection.connectionId] = connection
            activeAudioConnection = connection
            while (orphanAudio.isNotEmpty()) {
                connection.enqueueAudioPcm(orphanAudio.removeFirst())
            }
        }
    }

    private fun unregisterConnection(connection: PluginWsConnection) {
        synchronized(stateLock) {
            // Keep terminated connections registered until cancelAll so a terminal plugin
            // outcome can still commit the deferred API Log exactly once.
            if (activeAudioConnection === connection) {
                activeAudioConnection = null
            }
        }
    }

    private fun notifyAudioReady(connection: PluginWsConnection) {
        val listener = synchronized(stateLock) {
            if (activeAudioConnection === connection) audioReadyListener else null
        }
        if (listener != null) listener()
    }

    private fun resolvedSampleRate(): Int = streamSampleRateProvider().let { rate ->
        if (rate == 16_000 || rate == 24_000) rate else 16_000
    }

    private fun resolveConnectionId(token: String?): String {
        val raw = token?.trim().orEmpty()
        if (raw.isEmpty()) return UUID.randomUUID().toString()
        if (raw.length > 64 || !WS_CONNECTION_ID_REGEX.matches(raw)) {
            failWsValidation("Invalid WebSocket connection token")
        }
        synchronized(stateLock) {
            if (connections.containsKey(raw)) failWsValidation("Duplicate WebSocket connection token")
        }
        return raw
    }

    private fun resolveJsonBase64Template(options: PluginWsConnectOptions): JsonBase64Template {
        val templateJson = options.templateJson
        if (templateJson.isNullOrBlank()) failWsValidation("json_base64 requires audioTransport.templateJson")
        val placeholder = options.placeholder ?: DEFAULT_JSON_BASE64_PLACEHOLDER
        if (placeholder.isBlank()) failWsValidation("audioTransport.placeholder must not be blank")
        if (!templateJson.contains(placeholder)) {
            failWsValidation("audioTransport.templateJson must contain the placeholder")
        }
        // Template JSON syntax is validated strictly by the JS facade using native JSON.parse
        // before the raw wsConnect binding is invoked, so no second lenient parser is needed here.
        return JsonBase64Template(templateJson, placeholder)
    }

    private fun resolveBinaryGzipFrameHeader(options: PluginWsConnectOptions): ByteArray {
        val header = options.gzipFrameHeader
            ?: failWsValidation("binary_gzip_frame requires audioTransport.header")
        if (header.size != BINARY_GZIP_HEADER_BYTES) {
            failWsValidation("audioTransport.header must contain exactly 4 bytes")
        }
        return header.copyOf()
    }

    private fun resolveWsUrl(rawUrl: String): HttpUrl = urlPolicy.resolveAllowedWsUrl(rawUrl)

    private fun validateHeaders(headers: Map<String, String>) {
        headers.forEach { (name, value) ->
            if (!WS_HEADER_NAME_REGEX.matches(name) || hasHeaderControl(value)) {
                failWsValidation("Invalid WebSocket header")
            }
            if (name.lowercase(Locale.ROOT) in FORBIDDEN_WS_HEADERS) {
                failWsValidation("Header '$name' cannot be set by plugins")
            }
            try {
                Headers.Builder().add(name, value)
            } catch (_: IllegalArgumentException) {
                failWsValidation("Invalid WebSocket header")
            }
        }
    }

    private fun hasHeaderControl(value: String): Boolean = value.any { ch ->
        ch == '\r' || ch == '\n' || ch == '\u0000' || ch == '\u007F' || (ch.code < 0x20 && ch != '\t')
    }

    private fun buildRequest(url: HttpUrl, headers: Map<String, String>, meta: ApiLogMeta): Request {
        val builder = Request.Builder().url(url).tag(ApiLogMeta::class.java, meta)
        headers.forEach { (name, value) -> builder.header(name, value) }
        return builder.build()
    }

    private fun buildApiLogMeta(options: PluginWsConnectOptions): ApiLogMeta {
        val structure = buildString {
            append("WebSocket transport=")
            append(options.audioTransport)
            if (options.deferAudioUntilReady) append("; deferAudioUntilReady=true")
            if (!options.logModel.isNullOrBlank()) append("; logModel=custom")
        }
        return ApiLogMeta(
            category = "ASR",
            vendor = providerId,
            model = ApiLogRecorder.sanitizePluginLogModel(defaultModel),
            source = logSource,
            requestStructure = structure,
            redactPath = logRedaction.redactPath,
            redactErrorBody = logRedaction.redactErrorBody,
            sensitiveHeaders = logRedaction.sensitiveHeaders
        )
    }
}

/**
 * One tracked OkHttp WebSocket plus its prebuffer, audio-ready state, and API Log lifecycle.
 */
internal class PluginWsConnection(
    val connectionId: String,
    deferredAudio: Boolean,
    private val sampleRateProvider: () -> Int,
    private val jsonBase64Template: JsonBase64Template?,
    private val binaryGzipFrameHeader: ByteArray?,
    private val codecBridge: PluginCodecBridge,
    private val connectionTracker: PluginSessionConnectionTracker,
    private val logSession: ApiCallLogger.Session,
    private val eventSink: (JsonObject) -> Any?,
    private val onTerminated: (PluginWsConnection) -> Unit,
    private val onAudioReady: (PluginWsConnection) -> Unit = {},
    private val redactErrorBody: Boolean = false
) {
    private val lock = Any()
    private val openDeferred = CompletableDeferred<Unit>()
    private val prebuffer = ArrayDeque<ByteArray>()
    private val terminated = AtomicBoolean(false)
    private val logCommitted = AtomicBoolean(false)

    @Volatile
    private var socket: WebSocket? = null

    private var open = false
    private var deferred = deferredAudio
    private var audioReady = false
    private var pluginStarted = false
    private var cancelRequested = false
    private var txText = 0
    private var txBinary = 0
    private var rxText = 0
    private var rxBinary = 0
    private var pluginSummary: String = ""
    private var terminalOutcome: Boolean? = null
    private var terminalCode: Int = 0
    private var terminalError: String = ""
    private var terminatedByRemote = false
    private var remoteClosedCode = 0
    private var remoteFailureText = ""

    val listener: WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (terminated.get()) {
                runCatching { webSocket.cancel() }.let { }
                return
            }
            val readyNow = synchronized(lock) {
                socket = webSocket
                open = true
                if (audioReady) {
                    flushPrebufferLocked()
                }
                !terminated.get() && !cancelRequested && open && audioReady
            }
            openDeferred.complete(Unit)
            if (readyNow) onAudioReady(this@PluginWsConnection)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (terminated.get()) return
            if (utf8ByteLength(text) > MAX_WS_INBOUND_MESSAGE_BYTES) {
                failForInboundLimit(
                    errorCode = WS_ERROR_MESSAGE_TOO_LARGE,
                    closeCode = WS_CLOSE_MESSAGE_TOO_LARGE,
                    eventMessage = "WebSocket message exceeds size limit"
                )
                return
            }
            val count = synchronized(lock) {
                rxText += 1
                rxText
            }
            if (count <= 0) return
            val delivered = emitEvent(
                buildJsonObject {
                    put("kind", "ws")
                    put("connId", connectionId)
                    put("event", "text")
                    put("text", text)
                }
            )
            if (!delivered) {
                failForInboundLimit(
                    errorCode = WS_ERROR_EVENT_QUEUE_OVERFLOW,
                    closeCode = WS_CLOSE_POLICY_VIOLATION,
                    eventMessage = "WebSocket event queue limit exceeded"
                )
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (terminated.get()) return
            if (bytes.size > MAX_WS_INBOUND_MESSAGE_BYTES) {
                failForInboundLimit(
                    errorCode = WS_ERROR_MESSAGE_TOO_LARGE,
                    closeCode = WS_CLOSE_MESSAGE_TOO_LARGE,
                    eventMessage = "WebSocket message exceeds size limit"
                )
                return
            }
            synchronized(lock) { rxBinary += 1 }
            val encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
            val delivered = emitEvent(
                buildJsonObject {
                    put("kind", "ws")
                    put("connId", connectionId)
                    put("event", "binary")
                    put("base64", encoded)
                }
            )
            if (!delivered) {
                failForInboundLimit(
                    errorCode = WS_ERROR_EVENT_QUEUE_OVERFLOW,
                    closeCode = WS_CLOSE_POLICY_VIOLATION,
                    eventMessage = "WebSocket event queue limit exceeded"
                )
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { webSocket.close(code, reason) }.let { }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finishFromRemote(closedCode = code, reason = reason, failure = null, response = null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!openDeferred.isCompleted) {
                openDeferred.completeExceptionally(PluginWsConnectException())
            }
            finishFromRemote(
                closedCode = response?.code ?: 0,
                reason = t.message.orEmpty(),
                failure = t,
                response = response
            )
        }
    }

    fun attachSocket(webSocket: WebSocket) {
        synchronized(lock) { socket = webSocket }
    }

    suspend fun awaitOpen() {
        openDeferred.await()
    }

    fun enqueueAudioPcm(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (terminated.get() || cancelRequested) return
            if (open && audioReady) {
                if (!sendAudioFrameLocked(pcm)) {
                    Log.w(
                        TAG,
                        "sendAudioFrameLocked failed for connId=$connectionId bytes=${pcm.size}"
                    )
                }
            } else {
                prebuffer.appendPcmWindow(
                    pcm.copyOf(),
                    resolvedSampleRateLocked(),
                    PREBUFFER_DURATION_MS
                )
            }
        }
    }

    fun sendText(text: String) {
        synchronized(lock) {
            if (terminated.get()) throw PluginWsValidationException("WebSocket connection is closed")
            val ws = socket ?: throw PluginWsValidationException("WebSocket is not connected")
            val sent = ws.send(text)
            if (sent) txText += 1
        }
    }

    fun sendBinary(bytes: ByteArray) {
        synchronized(lock) {
            if (terminated.get()) throw PluginWsValidationException("WebSocket connection is closed")
            sendBinaryLocked(bytes)
        }
    }

    fun acceptsAudio(): Boolean = synchronized(lock) {
        !terminated.get() && !cancelRequested && open && audioReady
    }

    fun setAudioReady(ready: Boolean) {
        val readyNow = synchronized(lock) {
            if (terminated.get()) return
            audioReady = ready
            if (ready) {
                flushPrebufferLocked()
            }
            !terminated.get() && !cancelRequested && open && audioReady
        }
        if (readyNow) onAudioReady(this)
    }

    fun onPluginStreamStarted() {
        val readyNow = synchronized(lock) {
            if (terminated.get()) return
            pluginStarted = true
            if (!deferred) {
                audioReady = true
                flushPrebufferLocked()
            }
            !terminated.get() && !cancelRequested && open && audioReady
        }
        if (readyNow) onAudioReady(this)
    }

    fun noteResponse(summary: String) {
        if (redactErrorBody) return
        val normalized = summary
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_PLUGIN_SUMMARY_CHARS)
        if (normalized.isEmpty()) return
        synchronized(lock) { pluginSummary = normalized }
    }

    fun close(code: Int?, reason: String?) {
        val resolvedCode = code ?: 1000
        val safeReason = (reason ?: "").take(MAX_WS_REASON_CHARS)
        val ws = synchronized(lock) {
            if (terminated.get()) return
            socket
        } ?: return
        val closed = runCatching { ws.close(resolvedCode, safeReason) }.getOrDefault(false)
        if (!closed) {
            runCatching { ws.cancel() }.let { }
        }
    }

    fun markTerminalOutcome(success: Boolean, code: Int = 0, error: String = "") {
        // The plugin still runs synchronous post-final code (for example noteResponse/close)
        // after emitFinal returns, and cleanup may race a remote close. Store the outcome here
        // and let the close/cleanup path commit exactly once. If the remote already closed,
        // commit immediately instead of waiting for QuickJS to finish and cleanup to run.
        var commitClosedCode = 0
        var commitReason = ""
        var commitNow = false
        synchronized(lock) {
            if (terminalOutcome == null) {
                terminalOutcome = success
                terminalCode = code
                terminalError = if (redactErrorBody) {
                    ApiLogRecorder.redactWebSocketError(error)
                } else {
                    error.take(120)
                }
            }
            if (terminatedByRemote) {
                commitNow = true
                commitClosedCode = remoteClosedCode
                commitReason = remoteFailureText
            }
        }
        if (commitNow) {
            completeLogFromOutcome(
                canceledByHost = false,
                closedCode = commitClosedCode,
                reason = commitReason
            )
        }
    }

    fun cancelByHost() {
        if (!openDeferred.isCompleted) {
            openDeferred.completeExceptionally(PluginWsSessionCanceledException())
        }
        terminated.compareAndSet(false, true)
        val snapshot = synchronized(lock) {
            cancelRequested = true
            val current = socket
            socket = null
            TerminatedSnapshot(
                socket = current,
                wasRemoteTerminated = terminatedByRemote,
                closedCode = remoteClosedCode,
                logReason = remoteFailureText
            )
        }
        val ws = snapshot.socket
        val wasRemoteTerminated = snapshot.wasRemoteTerminated
        val closedCode = snapshot.closedCode
        val logReason = snapshot.logReason
        if (ws != null) {
            connectionTracker.untrack(ws)
            runCatching { ws.cancel() }.let { }
        }
        onTerminated(this)
        if (wasRemoteTerminated) {
            completeLogFromOutcome(
                canceledByHost = false,
                closedCode = closedCode,
                reason = logReason
            )
        } else {
            completeLogFromOutcome(canceledByHost = true, closedCode = 0, reason = "")
        }
    }

    private fun finishFromRemote(
        closedCode: Int,
        reason: String,
        failure: Throwable?,
        response: Response?
    ) {
        if (!terminated.compareAndSet(false, true)) return
        val failureText = response?.message ?: failure?.message.orEmpty()
        val rawLogReason = failureText.ifBlank { reason }
        val logReason = if (redactErrorBody) {
            when {
                failure != null || (response != null && !response.isSuccessful) -> WS_ERROR_REMOTE_FAILURE
                closedCode == 1000 || (closedCode == 0 && reason.isBlank()) -> ""
                else -> WS_ERROR_REMOTE_CLOSED
            }
        } else {
            rawLogReason
        }
        val (wasOpen, ws) = synchronized(lock) {
            val wasOpen = open
            open = false
            terminatedByRemote = true
            remoteClosedCode = closedCode
            remoteFailureText = logReason
            val currentSocket = socket
            socket = null
            wasOpen to currentSocket
        }
        if (ws != null) connectionTracker.untrack(ws)
        onTerminated(this)
        if (wasOpen) {
            if (failure != null) {
                emitEvent(
                    buildJsonObject {
                        put("kind", "ws")
                        put("connId", connectionId)
                        put("event", "error")
                        put("message", "WebSocket connection failed")
                    }
                )
            } else {
                emitEvent(
                    buildJsonObject {
                        put("kind", "ws")
                        put("connId", connectionId)
                        put("event", "close")
                        put("code", closedCode)
                        put("reason", reason.take(MAX_WS_REASON_CHARS))
                    }
                )
            }
        }
        // If the plugin already emitted a terminal result before this remote close, commit now;
        // otherwise keep the log deferred until the runner reports a terminal outcome or cleanup
        // cancels the connection, avoiding a close-vs-final-message ordering race.
        val hasTerminalOutcome = synchronized(lock) { terminalOutcome != null }
        if (hasTerminalOutcome) {
            completeLogFromOutcome(
                canceledByHost = false,
                closedCode = closedCode,
                reason = logReason
            )
        }
    }

    private fun failForInboundLimit(errorCode: String, closeCode: Int, eventMessage: String) {
        if (!terminated.compareAndSet(false, true)) return
        if (!openDeferred.isCompleted) {
            openDeferred.completeExceptionally(PluginWsConnectException())
        }
        val (wasOpen, ws) = synchronized(lock) {
            val currentSocket = socket
            val wasOpenNow = open
            socket = null
            open = false
            terminalOutcome = false
            terminalCode = closeCode
            terminalError = errorCode
            wasOpenNow to currentSocket
        }
        if (ws != null) {
            connectionTracker.untrack(ws)
            try {
                ws.cancel()
            } catch (_: Throwable) {
                // The connection is already marked terminal; socket cancellation is best-effort.
            }
        }
        onTerminated(this)
        if (wasOpen) {
            emitEvent(
                buildJsonObject {
                    put("kind", "ws")
                    put("connId", connectionId)
                    put("event", "error")
                    put("message", eventMessage)
                }
            )
        }
        completeLogFromOutcome(
            canceledByHost = false,
            closedCode = closeCode,
            reason = errorCode
        )
    }

    private fun emitEvent(event: JsonObject): Boolean = try {
        val result = eventSink(event)
        result !is Boolean || result
    } catch (t: Throwable) {
        Log.w(TAG, "Plugin WebSocket event sink failed: ${t.javaClass.simpleName}")
        false
    }

    private fun completeLogFromOutcome(canceledByHost: Boolean, closedCode: Int, reason: String) {
        val (success, error, code) = synchronized(lock) {
            val outcome = terminalOutcome
            val resolvedSuccess = when {
                outcome != null -> outcome
                canceledByHost -> false
                closedCode == 1000 -> true
                else -> closedCode == 0 && reason.isBlank()
            }
            val rawError = when {
                resolvedSuccess -> ""
                outcome != null && terminalError.isNotBlank() -> terminalError
                canceledByHost -> "canceled"
                reason.isNotBlank() -> reason.take(120)
                else -> "closed_without_final"
            }
            val resolvedError = if (redactErrorBody) {
                ApiLogRecorder.redactWebSocketError(rawError)
            } else {
                rawError
            }
            val resolvedCode = if (outcome != null && terminalCode != 0) terminalCode else closedCode
            Triple(resolvedSuccess, resolvedError, resolvedCode)
        }
        val summary = buildSummary()
        if (!logCommitted.compareAndSet(false, true)) return
        try {
            logSession.noteResponse(summary)
            if (success) {
                logSession.success(code = code)
            } else {
                logSession.failure(code = code, error = error)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Plugin WebSocket API log commit failed: ${t.javaClass.simpleName}")
        }
    }

    private fun buildSummary(): String {
        val snapshot = synchronized(lock) {
            WsSummarySnapshot(txText, txBinary, rxText, rxBinary, pluginSummary)
        }
        val counters = "txText=${snapshot.txText},txBin=${snapshot.txBinary}," +
            "rxText=${snapshot.rxText},rxBin=${snapshot.rxBinary}"
        return if (redactErrorBody || snapshot.pluginSummary.isBlank()) {
            counters
        } else {
            "${snapshot.pluginSummary}; $counters"
        }
    }

    private fun sendBinaryLocked(bytes: ByteArray) {
        val ws = socket ?: throw PluginWsValidationException("WebSocket is not connected")
        val sent = ws.send(ByteString.of(*bytes))
        if (sent) txBinary += 1
    }

    private fun sendAudioFrameLocked(frame: ByteArray): Boolean {
        val ws = socket ?: return false
        val template = jsonBase64Template
        val gzipHeader = binaryGzipFrameHeader
        val sent = when {
            gzipHeader != null -> ws.send(
                ByteString.of(*encodeBinaryGzipFrame(gzipHeader, frame, codecBridge))
            )
            template == null -> ws.send(ByteString.of(*frame))
            else -> ws.send(template.render(frame))
        }
        if (!sent) return false
        if (template == null) {
            txBinary += 1
        } else {
            txText += 1
        }
        return true
    }

    private fun flushPrebufferLocked() {
        if (!open || !audioReady) return
        while (prebuffer.isNotEmpty()) {
            val frame = prebuffer.first()
            if (!sendAudioFrameLocked(frame)) break
            prebuffer.removeFirst()
        }
    }

    private fun resolvedSampleRateLocked(): Int = sampleRateProvider().let { rate ->
        if (rate == 16_000 || rate == 24_000) rate else 16_000
    }
}

internal class JsonBase64Template(
    private val templateJson: String,
    private val placeholder: String
) {
    /** Fills the optional fixed `{{eventId}}` token with a fresh UUID per frame, then audio Base64. */
    fun render(pcm: ByteArray): String {
        val withEventId = if (templateJson.contains(JSON_BASE64_EVENT_ID_PLACEHOLDER)) {
            templateJson.replace(JSON_BASE64_EVENT_ID_PLACEHOLDER, UUID.randomUUID().toString())
        } else {
            templateJson
        }
        return withEventId.replace(
            placeholder,
            Base64.encodeToString(pcm, Base64.NO_WRAP)
        )
    }
}

private fun encodeBinaryGzipFrame(
    header: ByteArray,
    pcm: ByteArray,
    codecBridge: PluginCodecBridge
): ByteArray {
    val compressed = codecBridge.gzipCompress(pcm)
    val payload = ByteArray(BINARY_GZIP_HEADER_BYTES + BINARY_GZIP_LENGTH_BYTES + compressed.size)
    header.copyInto(payload, destinationOffset = 0)
    val length = compressed.size
    payload[4] = (length ushr 24).toByte()
    payload[5] = (length ushr 16).toByte()
    payload[6] = (length ushr 8).toByte()
    payload[7] = length.toByte()
    compressed.copyInto(payload, destinationOffset = BINARY_GZIP_HEADER_BYTES + BINARY_GZIP_LENGTH_BYTES)
    return payload
}

private data class TerminatedSnapshot(
    val socket: WebSocket?,
    val wasRemoteTerminated: Boolean,
    val closedCode: Int,
    val logReason: String
)

private data class WsSummarySnapshot(
    val txText: Int,
    val txBinary: Int,
    val rxText: Int,
    val rxBinary: Int,
    val pluginSummary: String
)

private fun resolveDefaultWsModel(
    schema: List<ConfigFieldSpec>,
    savedConfigValues: Map<String, ConfigValue>
): String {
    val field = schema.firstOrNull { it.role == ConfigFieldRole.MODEL } ?: return ""
    val saved = (savedConfigValues[field.key] as? ConfigValue.StringValue)?.value
        ?.let(ApiLogRecorder::sanitizePluginLogModel)
        .orEmpty()
    if (saved.isNotEmpty()) return saved
    return (field.defaultValue as? ConfigValue.StringValue)?.value
        ?.let(ApiLogRecorder::sanitizePluginLogModel)
        .orEmpty()
}

private fun failWsValidation(message: String): Nothing = throw PluginWsValidationException(message)
