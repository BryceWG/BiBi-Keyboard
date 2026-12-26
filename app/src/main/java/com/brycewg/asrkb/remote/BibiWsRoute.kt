/**
 * 远程 ASR 服务的 BiBi 自有流式 WebSocket 路由（WS /v1/bibi/ws）。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import com.brycewg.asrkb.asr.mixPcm16ToMono
import com.brycewg.asrkb.asr.resamplePcm16Mono
import com.brycewg.asrkb.store.debug.DebugLogManager
import io.ktor.http.HttpHeaders
import io.ktor.server.routing.Route
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val PROTOCOL_BIBI_WS = "bibi_ws"
private const val START_TIMEOUT_MS = 10_000L
private const val IDLE_TIMEOUT_MS = 30_000L

private data class StartConfig(
    val sampleRate: Int,
    val channels: Int,
    val request: RemoteSessionStartRequest = RemoteSessionStartRequest()
)

private sealed interface StartHandshakeOutcome {
    data class Success(val config: StartConfig) : StartHandshakeOutcome

    data class Invalid(val message: String) : StartHandshakeOutcome

    data object Timeout : StartHandshakeOutcome

    data object Closed : StartHandshakeOutcome
}

private enum class WsControlAction {
    Stop,
    Cancel,
    Ignore
}

private enum class ReceiveLoopEnd {
    StopRequested,
    Cancelled,
    TimedOut,
    Closed
}

private sealed interface ReceiveOutcome {
    data class Received(val frame: Frame) : ReceiveOutcome

    data object Closed : ReceiveOutcome

    data object TimedOut : ReceiveOutcome
}

private class BibiWsLogState {
    @Volatile var pcmBytes: Long = 0L

    @Volatile var finalReceived: Boolean = false

    @Volatile var finalTextChars: Int = 0

    @Volatile var polished: Boolean = false

    @Volatile var errorCode: Int? = null

    @Volatile var receiveEnd: ReceiveLoopEnd? = null

    @Volatile var unexpectedErrorType: String? = null

    @Volatile var canceledByCoroutine: Boolean = false
}

internal fun Route.installBibiWsRoute(
    context: Context,
    authGuard: RemoteAuthGuard,
    coordinator: RemoteSessionCoordinator
) {
    webSocket("/v1/bibi/ws") {
        val session: WebSocketSession = this
        val connection = WsConnection(context, session)
        val apiLog =
            RemoteApiLogRecorder.begin(
                call = call,
                protocol = "WS",
                method = "WS",
                path = "/v1/bibi/ws",
                defaultVendor = "BiBi WS",
                defaultModel = PROTOCOL_BIBI_WS
            )
        var logVendor = "BiBi WS"
        var logModel = PROTOCOL_BIBI_WS
        var logClient: String? = null
        var logPostProcess: String? = null
        var hasContextText = false
        var hasApp = false
        fun finishEarly(
            statusCode: Int,
            code: String,
            canceled: Boolean = false
        ) {
            apiLog.finish(
                vendor = logVendor,
                model = logModel,
                requestSummary = bibiRequestSummary(logClient, logPostProcess, hasContextText, hasApp, 0L),
                requestStructure = "bibi_ws_v1",
                responseSummary = if (canceled) "canceled" else "errorCode=$code",
                httpCode = statusCode,
                success = false,
                canceled = canceled,
                errorSummary = code
            )
        }
        val authorization = call.request.headers[HttpHeaders.Authorization]
        val queryToken = call.request.queryParameters["token"]
        if (!authGuard.isAuthorized(authorization, queryToken)) {
            connection.sendError(401, "Unauthorized")
            connection.closeNormal("Unauthorized")
            finishEarly(401, "unauthorized")
            return@webSocket
        }

        val config =
            when (val startOutcome = awaitStartHandshake(session)) {
                is StartHandshakeOutcome.Success -> startOutcome.config
                is StartHandshakeOutcome.Invalid -> {
                    DebugLogManager.logBase(
                        context,
                        "remote",
                        "ws_start_invalid",
                        mapOf("protocol" to PROTOCOL_BIBI_WS)
                    )
                    connection.sendError(400, startOutcome.message)
                    connection.closeNormal("invalid start")
                    finishEarly(400, "invalid_start")
                    return@webSocket
                }
                StartHandshakeOutcome.Timeout -> {
                    connection.sendError(408, "Timed out waiting for start message")
                    connection.closeNormal("timeout")
                    finishEarly(408, "start_timeout")
                    return@webSocket
                }
                StartHandshakeOutcome.Closed -> {
                    finishEarly(0, "client_disconnected", canceled = true)
                    return@webSocket
                }
            }

        val clientName = config.request.client?.name?.trim().orEmpty()
        logClient = clientName.takeIf { it.isNotEmpty() }
        logClient?.let { logVendor = it }
        logPostProcess = config.request.options.postProcess.name.lowercase(Locale.ROOT)
        val contextText = config.request.context?.text
        hasContextText =
            contextText != null &&
            (
                !contextText.before.isNullOrBlank() ||
                    !contextText.after.isNullOrBlank() ||
                    !contextText.selected.isNullOrBlank()
                )
        hasApp = config.request.context?.app != null

        val acquireResult = coordinator.acquireAndStart(PROTOCOL_BIBI_WS, config.request)
        val lease =
            when (acquireResult) {
                is RemoteSessionAcquireResult.Acquired -> acquireResult.lease
                RemoteSessionAcquireResult.Busy -> {
                    DebugLogManager.logBase(
                        context,
                        "remote",
                        "ws_session_busy",
                        mapOf("protocol" to PROTOCOL_BIBI_WS)
                    )
                    connection.sendError(409, "Another recognition session is currently running")
                    connection.closeNormal("busy")
                    finishEarly(409, "session_busy")
                    return@webSocket
                }
                is RemoteSessionAcquireResult.Unavailable -> {
                    val code = acquireResult.code.toString()
                    val message = acquireResult.message
                    DebugLogManager.logWarning(
                        context,
                        "remote",
                        "ws_session_unavailable",
                        data =
                        mapOf(
                            "protocol" to PROTOCOL_BIBI_WS,
                            "code" to code
                        )
                    )
                    connection.sendError(503, message)
                    connection.closeNormal("unavailable")
                    finishEarly(503, code)
                    return@webSocket
                }
            }
        logModel = remoteApiLogModel(PROTOCOL_BIBI_WS, lease.vendorId)
        val logState = BibiWsLogState()

        try {
            connection.sendJson(
                buildJsonObject {
                    put("type", "ready")
                    put("sessionId", lease.publicSessionId)
                    put("vendor", lease.vendorId)
                    put(
                        "capabilities",
                        buildJsonArray {
                            RemoteProtocolSeams.advertisedCapabilities().forEach { add(it) }
                        }
                    )
                    put(
                        "effectiveOptions",
                        buildJsonObject {
                            put("postProcess", lease.effectivePostProcess)
                        }
                    )
                }
            )
            DebugLogManager.logBase(
                context,
                "remote",
                "ws_session_ready",
                mapOf(
                    "protocol" to PROTOCOL_BIBI_WS,
                    "sessionId" to lease.sessionId,
                    "vendor" to lease.vendorId
                )
            )

            coroutineScope {
                lateinit var receiveJob: Job
                val forwardJob =
                    launch {
                        try {
                            forwardEvents(connection, lease, logState)
                        } finally {
                            receiveJob.cancel()
                        }
                    }
                receiveJob =
                    launch {
                        var keepForwarder = false
                        try {
                            val loopEnd = receiveAudioLoop(connection, session, lease, config, logState)
                            logState.receiveEnd = loopEnd
                            when (loopEnd) {
                                ReceiveLoopEnd.StopRequested -> keepForwarder = true
                                ReceiveLoopEnd.Cancelled -> Unit
                                ReceiveLoopEnd.Closed -> Unit
                                ReceiveLoopEnd.TimedOut -> {
                                    forwardJob.cancel()
                                    connection.sendError(408, "No audio received for 30 seconds")
                                    try {
                                        lease.cancel()
                                    } finally {
                                        connection.closeNormal("timeout")
                                    }
                                }
                            }
                        } finally {
                            if (!keepForwarder) {
                                forwardJob.cancel()
                            }
                        }
                    }
                joinAll(forwardJob, receiveJob)
            }
        } catch (e: CancellationException) {
            logState.canceledByCoroutine = true
            throw e
        } catch (e: Exception) {
            logState.unexpectedErrorType = remoteApiLogErrorType(e)
            DebugLogManager.logWarning(
                context,
                "remote",
                "ws_session_failed",
                throwable = e,
                data = mapOf("sessionId" to lease.sessionId)
            )
            connection.sendError(500, "Internal server error")
        } finally {
            withContext(NonCancellable) {
                closeLeaseSafely(context, lease)
                connection.closeNormal("closed")
            }
            val outcome = classifyBibiWsOutcome(logState)
            apiLog.finish(
                vendor = logVendor,
                model = logModel,
                requestSummary = bibiRequestSummary(logClient, logPostProcess, hasContextText, hasApp, logState.pcmBytes),
                requestStructure = "bibi_ws_v1",
                responseSummary = outcome.responseSummary,
                httpCode = outcome.httpCode,
                success = outcome.success,
                canceled = outcome.canceled,
                errorSummary = outcome.errorSummary
            )
        }
    }
}

private data class BibiWsLogOutcome(
    val httpCode: Int,
    val success: Boolean,
    val canceled: Boolean,
    val responseSummary: String,
    val errorSummary: String
)

private fun classifyBibiWsOutcome(state: BibiWsLogState): BibiWsLogOutcome {
    state.unexpectedErrorType?.let { type ->
        return BibiWsLogOutcome(
            httpCode = 500,
            success = false,
            canceled = false,
            responseSummary = "errorCode=500",
            errorSummary = type
        )
    }
    state.errorCode?.let { code ->
        return BibiWsLogOutcome(
            httpCode = if (code > 0) code else 0,
            success = false,
            canceled = false,
            responseSummary = "errorCode=$code",
            errorSummary = "session_error"
        )
    }
    if (state.finalReceived) {
        return BibiWsLogOutcome(
            httpCode = 0,
            success = true,
            canceled = false,
            responseSummary = "textChars=${state.finalTextChars}; polished=${state.polished}",
            errorSummary = ""
        )
    }
    if (state.canceledByCoroutine) {
        return BibiWsLogOutcome(
            httpCode = 0,
            success = false,
            canceled = true,
            responseSummary = "canceled",
            errorSummary = "canceled"
        )
    }
    return when (state.receiveEnd) {
        ReceiveLoopEnd.Cancelled ->
            BibiWsLogOutcome(0, false, true, "canceled", "user_cancel")
        ReceiveLoopEnd.Closed ->
            BibiWsLogOutcome(0, false, true, "canceled", "client_disconnected")
        ReceiveLoopEnd.TimedOut ->
            BibiWsLogOutcome(408, false, false, "errorCode=408", "idle_timeout")
        ReceiveLoopEnd.StopRequested ->
            BibiWsLogOutcome(0, false, false, "errorCode=session_closed", "session_closed")
        null ->
            BibiWsLogOutcome(0, false, false, "errorCode=session_closed", "session_closed")
    }
}

private fun bibiRequestSummary(
    clientName: String?,
    postProcess: String?,
    hasContextText: Boolean,
    hasApp: Boolean,
    pcmBytes: Long
): String {
    val client =
        clientName
            ?.trim()
            ?.replace(';', ',')
            ?.take(48)
            ?.takeIf { it.isNotEmpty() }
            ?: "unknown"
    val postProcessLabel =
        postProcess
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "unknown"
    return "client=$client; postProcess=$postProcessLabel; hasContextText=$hasContextText; hasApp=$hasApp; pcmBytes=${pcmBytes.coerceAtLeast(0L)}"
}

private class WsConnection(
    private val context: Context,
    private val session: WebSocketSession
) {
    private val mutex = Mutex()
    private var closed = false

    suspend fun sendJson(element: JsonObject) {
        mutex.withLock {
            if (closed) return
            try {
                session.send(Frame.Text(element.toString()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closed = true
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "ws_send_failed",
                    data = mapOf("error" to (e::class.java.simpleName))
                )
            }
        }
    }

    suspend fun sendError(code: Int, message: String) {
        sendJson(
            buildJsonObject {
                put("type", "error")
                put("code", code)
                put("message", message)
            }
        )
    }

    suspend fun closeNormal(reason: String) {
        mutex.withLock {
            if (closed) return
            closed = true
            try {
                session.close(CloseReason(CloseReason.Codes.NORMAL, reason))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "ws_close_failed",
                    data = mapOf("error" to (e::class.java.simpleName))
                )
            }
        }
    }
}

private suspend fun awaitStartHandshake(session: WebSocketSession): StartHandshakeOutcome {
    val outcome =
        withTimeoutOrNull(START_TIMEOUT_MS) {
            var result: StartHandshakeOutcome? = null
            while (result == null) {
                val frame =
                    try {
                        session.incoming.receive()
                    } catch (e: ClosedReceiveChannelException) {
                        result = StartHandshakeOutcome.Closed
                        break
                    }
                result =
                    when (frame) {
                        is Frame.Text ->
                            parseStartConfig(frame.readText())
                        is Frame.Binary ->
                            StartHandshakeOutcome.Invalid("First frame must be a start text frame")
                        is Frame.Close -> StartHandshakeOutcome.Closed
                        else -> null
                    }
            }
            result ?: StartHandshakeOutcome.Closed
        }
    return outcome ?: StartHandshakeOutcome.Timeout
}

private fun parseStartConfig(text: String): StartHandshakeOutcome {
    val element =
        try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return StartHandshakeOutcome.Invalid("Invalid start JSON")
        }
    val obj = element as? JsonObject
        ?: return StartHandshakeOutcome.Invalid("Start message must be a JSON object")
    if (obj.stringField("type") != "start") {
        return StartHandshakeOutcome.Invalid("First message must have type \"start\"")
    }
    val version = obj.intField("version") ?: 1
    if (version != 1) {
        return StartHandshakeOutcome.Invalid("Unsupported protocol version")
    }
    val sampleRate = obj.intField("sampleRate") ?: 16000
    if (sampleRate !in 8000..192000) {
        return StartHandshakeOutcome.Invalid("sampleRate must be between 8000 and 192000")
    }
    val channels = obj.intField("channels") ?: 1
    if (channels !in 1..2) {
        return StartHandshakeOutcome.Invalid("channels must be 1 or 2")
    }
    val format = (obj.stringField("format") ?: "pcm_s16le").lowercase(Locale.ROOT)
    if (format != "pcm_s16le") {
        return StartHandshakeOutcome.Invalid("Unsupported audio format")
    }
    return StartHandshakeOutcome.Success(
        StartConfig(sampleRate, channels, parseStartRequest(obj))
    )
}

private fun parseStartRequest(obj: JsonObject): RemoteSessionStartRequest {
    val client = obj.objField("client")?.let { clientObj ->
        RemoteClientInfo(
            name = clientObj.stringField("name"),
            version = clientObj.stringField("version"),
            platform = clientObj.stringField("platform")
        )
    }
    val postProcess = when (
        obj.objField("options")?.stringField("postProcess")?.trim()?.lowercase(Locale.ROOT)
    ) {
        "none" -> RemotePostProcessOption.NONE
        else -> RemotePostProcessOption.SERVER_DEFAULT
    }
    val context = obj.objField("context")?.let { contextObj ->
        val app = contextObj.objField("app")?.let { appObj ->
            RemoteAppContext(
                id = appObj.stringField("id"),
                name = appObj.stringField("name")
            )
        }
        val text = contextObj.objField("text")?.let { textObj ->
            RemoteTextContext.sanitized(
                before = textObj.stringField("before"),
                after = textObj.stringField("after"),
                selected = textObj.stringField("selected")
            )
        }
        RemoteInputContext(app = app, text = text)
    }
    return RemoteSessionStartRequest(
        client = client,
        options = RemoteSessionOptions(postProcess = postProcess),
        context = context
    )
}

private fun JsonObject.objField(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.stringField(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

private suspend fun forwardEvents(
    connection: WsConnection,
    lease: RemoteSessionLease,
    logState: BibiWsLogState
) {
    for (event in lease.events) {
        when (event) {
            is RemoteSessionEvent.State -> {
                connection.sendJson(
                    buildJsonObject {
                        put("type", "state")
                        put("state", event.state)
                        put("message", event.message)
                    }
                )
            }
            is RemoteSessionEvent.Amplitude -> {
                connection.sendJson(
                    buildJsonObject {
                        put("type", "amplitude")
                        put("value", event.value)
                    }
                )
            }
            is RemoteSessionEvent.Partial -> {
                connection.sendJson(
                    buildJsonObject {
                        put("type", "partial")
                        put("text", event.text)
                        put("stage", event.stage)
                    }
                )
            }
            is RemoteSessionEvent.Final -> {
                connection.sendJson(
                    buildJsonObject {
                        put("type", "final")
                        put("text", event.text)
                        put("sessionId", lease.publicSessionId)
                        put("rawText", event.rawText)
                        put("polished", event.polished)
                        put("durationMs", event.durationMs)
                    }
                )
                logState.finalTextChars = event.text.length
                logState.polished = event.polished
                logState.finalReceived = true
                connection.closeNormal("final")
                return
            }
            is RemoteSessionEvent.Error -> {
                logState.errorCode = event.code
                connection.sendJson(
                    buildJsonObject {
                        put("type", "error")
                        put("code", event.code)
                        put("message", event.message)
                    }
                )
                connection.closeNormal("error")
                return
            }
            is RemoteSessionEvent.Done -> return
        }
    }
}

private suspend fun receiveAudioLoop(
    connection: WsConnection,
    session: WebSocketSession,
    lease: RemoteSessionLease,
    config: StartConfig,
    logState: BibiWsLogState
): ReceiveLoopEnd {
    var lastAudioAtMs = System.nanoTime() / 1_000_000L
    while (true) {
        val elapsedMs = System.nanoTime() / 1_000_000L - lastAudioAtMs
        val remainingMs = IDLE_TIMEOUT_MS - elapsedMs
        if (remainingMs <= 0L) return ReceiveLoopEnd.TimedOut
        val received =
            withTimeoutOrNull(remainingMs) {
                try {
                    ReceiveOutcome.Received(session.incoming.receive())
                } catch (e: ClosedReceiveChannelException) {
                    ReceiveOutcome.Closed
                }
            } ?: ReceiveOutcome.TimedOut
        when (received) {
            ReceiveOutcome.TimedOut -> return ReceiveLoopEnd.TimedOut
            ReceiveOutcome.Closed -> return ReceiveLoopEnd.Closed
            is ReceiveOutcome.Received -> {
                when (val frame = received.frame) {
                    is Frame.Binary -> {
                        val pcm = frame.readBytes()
                        logState.pcmBytes += pcm.size.toLong()
                        if (pcm.isNotEmpty()) {
                            val mono =
                                if (config.channels > 1) {
                                    mixPcm16ToMono(pcm, config.channels)
                                } else {
                                    pcm
                                }
                            val pcm16k =
                                if (config.sampleRate != 16000) {
                                    resamplePcm16Mono(mono, config.sampleRate, 16000)
                                } else {
                                    mono
                                }
                            lease.pushPcm(pcm16k, 16000, 1)
                            lastAudioAtMs = System.nanoTime() / 1_000_000L
                        }
                    }
                    is Frame.Text -> {
                        when (parseControlAction(frame.readText())) {
                            WsControlAction.Stop -> {
                                lease.stop()
                                return ReceiveLoopEnd.StopRequested
                            }
                            WsControlAction.Cancel -> {
                                lease.cancel()
                                return ReceiveLoopEnd.Cancelled
                            }
                            WsControlAction.Ignore -> Unit
                        }
                    }
                    is Frame.Close -> return ReceiveLoopEnd.Closed
                    else -> Unit
                }
            }
        }
    }
}

private fun parseControlAction(text: String): WsControlAction {
    val element =
        try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return WsControlAction.Ignore
        }
    val obj = element as? JsonObject ?: return WsControlAction.Ignore
    return when (obj.stringField("type")) {
        "stop" -> WsControlAction.Stop
        "cancel" -> WsControlAction.Cancel
        else -> WsControlAction.Ignore
    }
}

private suspend fun closeLeaseSafely(
    context: Context,
    lease: RemoteSessionLease
) {
    try {
        lease.close()
    } catch (e: Exception) {
        DebugLogManager.logWarning(
            context,
            "remote",
            "lease_close_failed",
            throwable = e,
            data = mapOf("sessionId" to lease.sessionId)
        )
    }
}
