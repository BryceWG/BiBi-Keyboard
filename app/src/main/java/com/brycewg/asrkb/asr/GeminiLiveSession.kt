// Gemini Live WebSocket protocol for recorded audio and streaming dictation.
package com.brycewg.asrkb.asr

import android.content.Context
import android.util.Base64
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

private const val LIVE_AUDIO_MIME = "audio/pcm;rate=16000"
private const val SETUP_TIMEOUT_MS = 15_000L
internal const val GEMINI_LIVE_FINAL_TIMEOUT_MS = 30_000L

internal sealed interface GeminiLiveOutcome {
    data class Success(val text: String) : GeminiLiveOutcome
    data class Failure(val message: String, val logReason: String) : GeminiLiveOutcome
}

internal class GeminiLiveSession(
    private val context: Context,
    private val http: OkHttpClient,
    private val apiKey: String,
    endpoint: String,
    private val model: String,
    private val languages: List<String>,
    smart: Boolean,
    private val sourceText: String? = null,
    private val onPartial: (String) -> Unit
) : WebSocketListener() {
    private val smart = smart || sourceText != null
    private val url = buildLiveUrl(endpoint, apiKey).toHttpUrlOrNull()
    private val meta: ApiLogMeta = ApiLogRecorder.meta(
        category = "ASR",
        vendor = "gemini",
        model = model,
        requestStructure = "WebSocket query=key redacted; setup keys=model,generationConfig.responseModalities,inputAudioTranscription,realtimeInputConfig; inputAudioTranscription sourceText omitted; realtimeInput keys=activityStart,audio,activityEnd; audio.data=base64 omitted",
        redactErrorBody = true
    )
    private var apiLog: ApiCallLogger.Session? = null
    private val socket = AtomicReference<WebSocket>()
    private val activityEnded = AtomicBoolean(false)
    private val setupDone = CompletableDeferred<Boolean>()
    private val terminal = CompletableDeferred<GeminiLiveOutcome>()
    private val completed = AtomicBoolean(false)
    private val transcript = StringBuilder()
    private val closed = AtomicBoolean(false)
    private val finalTranscriptReceived = AtomicBoolean(false)
    private var responseNoted = false

    suspend fun run(audio: Flow<ByteArray>): GeminiLiveOutcome = coroutineScope {
        if (url == null) {
            return@coroutineScope GeminiLiveOutcome.Failure(
                context.getString(R.string.asr_error_network_handshake),
                "invalid_url"
            )
        }
        val request = Request.Builder().url(url).build()
        apiLog = ApiCallLogger.startWebSocket(request, meta)
        val ws = http.newWebSocket(request, this@GeminiLiveSession)
        socket.set(ws)
        if (completed.get()) ws.cancel()

        val sender = launch {
            val ready = withTimeoutOrNull(SETUP_TIMEOUT_MS) { setupDone.await() }
            if (ready == null) {
                timeout()
                return@launch
            }
            if (!ready || !send(ws, buildActivityStartMessage())) return@launch
            audio.takeWhile { pcm -> send(ws, buildAudioMessage(pcm)) }.collect()
            if (completed.get()) return@launch
            activityEnded.set(true)
            if (!send(ws, buildActivityEndMessage())) return@launch
            if (sourceText != null && finalTranscriptReceived.get() && !completed.get()) {
                maybeCompleteTurn()
            }
            if (!completed.get() &&
                withTimeoutOrNull(GEMINI_LIVE_FINAL_TIMEOUT_MS) { terminal.await() } == null
            ) {
                timeout()
            }
        }
        try {
            terminal.await()
        } finally {
            sender.cancel()
            if (!completed.get()) cancel()
        }
    }

    private fun send(ws: WebSocket, message: String): Boolean {
        if (ws.send(message)) return true
        finishFailure(
            message = context.getString(R.string.asr_error_network_unavailable),
            logReason = "send_failed",
            logError = "send failed",
            closeReason = "send_failed"
        )
        return false
    }

    fun cancel() {
        val message = context.getString(R.string.error_recognize_failed_with_reason, "cancelled")
        finishFailure(
            message = message,
            logReason = "canceled",
            logError = "canceled",
            closeReason = "canceled"
        )
    }

    fun timeout() {
        val message = context.getString(R.string.error_asr_timeout)
        finishFailure(
            message = message,
            logReason = "timeout",
            logError = "timeout",
            closeReason = "timeout"
        )
    }

    fun abort(t: Throwable) {
        val detail = sanitizeLiveError(t.message.orEmpty(), apiKey)
        finishFailure(
            message = context.getString(R.string.error_recognize_failed_with_reason, detail),
            logReason = "aborted",
            logError = detail.ifBlank { "aborted" }.take(160),
            closeReason = "aborted"
        )
    }

    private fun closeSocket(reason: String, code: Int = 1000, forceCancel: Boolean = false) {
        if (!closed.compareAndSet(false, true)) return
        val ws = socket.getAndSet(null)
        if (ws == null) return
        try {
            if (forceCancel) {
                ws.cancel()
            } else {
                ws.close(code, reason.take(120))
            }
        } catch (_: Throwable) {}
    }

    private fun finishFailure(
        message: String,
        logReason: String,
        logError: String,
        closeReason: String,
        code: Int = 0
    ) {
        if (completed.compareAndSet(false, true)) {
            setupDone.complete(false)
            terminal.complete(GeminiLiveOutcome.Failure(message, logReason))
            apiLog?.failure(code = code, error = logError)
            closeSocket(closeReason, forceCancel = true)
        }
    }

    private fun finishSuccess(text: String) {
        if (!completed.compareAndSet(false, true)) return
        terminal.complete(GeminiLiveOutcome.Success(text.trim()))
        apiLog?.success()
        closeSocket("done")
    }

    private fun maybeCompleteTurn() {
        val text = synchronized(transcript) { transcript.toString().trim() }
        if (text.isEmpty() && sourceText == null) {
            finishFailure(
                message = context.getString(R.string.error_asr_empty_result),
                logReason = "empty_result",
                logError = "empty transcript",
                closeReason = "empty_result"
            )
            return
        }
        finishSuccess(text)
    }

    private fun noteResponseIfNeeded() {
        if (responseNoted) return
        responseNoted = true
        apiLog?.noteResponse(
            "response keys=setupComplete,serverContent; serverContent keys=inputTranscription,interimInputTranscription"
        )
    }

    private fun handleServerMessage(raw: String) {
        val json = try {
            JSONObject(raw)
        } catch (t: Throwable) {
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, "invalid_json"),
                logReason = "invalid_json",
                logError = "invalid json",
                closeReason = "invalid_json",
                code = 1007
            )
            return
        }
        noteResponseIfNeeded()
        if (json.has("setupComplete")) {
            setupDone.complete(true)
            return
        }
        json.optJSONObject("error")?.let { err ->
            val detail = sanitizeLiveError(err.optString("message"), apiKey).ifBlank { "server_error" }
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, detail),
                logReason = "server_error",
                logError = "server error",
                closeReason = "server_error",
                code = err.optInt("code", 0)
            )
            return
        }
        if (json.has("goAway")) {
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, "goAway"),
                logReason = "go_away",
                logError = "go away",
                closeReason = "go_away"
            )
            return
        }
        val serverContent = json.optJSONObject("serverContent") ?: return
        serverContent.optJSONObject("interimInputTranscription")?.let { interim ->
            val text = interim.optString("text")
            if (text.isNotBlank()) {
                onPartial(if (smart) text.trim() else (transcript.toString() + text).trim())
            }
        }
        serverContent.optJSONObject("inputTranscription")?.let { input ->
            if (smart) transcript.setLength(0)
            val chunk = if (input.isNull("text")) "" else input.optString("text", "")
            transcript.append(chunk)
            finalTranscriptReceived.set(true)
            if (activityEnded.get()) {
                maybeCompleteTurn()
            } else if (sourceText == null) {
                onPartial(transcript.toString().trim())
            }
        }
        if (sourceText != null &&
            activityEnded.get() &&
            (serverContent.optBoolean("turnComplete") || serverContent.optBoolean("generationComplete"))
        ) {
            completeNativeEditTurn()
        }
    }

    private fun completeNativeEditTurn() {
        if (completed.get()) return
        if (!finalTranscriptReceived.get()) {
            finishFailure(
                message = context.getString(R.string.error_asr_empty_result),
                logReason = "empty_result",
                logError = "empty transcript",
                closeReason = "empty_result"
            )
            return
        }
        maybeCompleteTurn()
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (completed.get()) return
        val setup = try {
            buildLiveSetupMessage(model, languages, smart, sourceText)
        } catch (t: Throwable) {
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, t.message.orEmpty()),
                logReason = "setup_build_failed",
                logError = "setup build failed",
                closeReason = "setup_build_failed"
            )
            return
        }
        if (!webSocket.send(setup)) {
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, "send setup failed"),
                logReason = "send_setup_failed",
                logError = "send setup failed",
                closeReason = "send_setup_failed"
            )
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (!completed.get()) handleServerMessage(text)
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        if (completed.get()) return
        try {
            handleServerMessage(bytes.utf8())
        } catch (_: Throwable) {
            finishFailure(
                message = context.getString(R.string.error_recognize_failed_with_reason, "invalid_json"),
                logReason = "invalid_json",
                logError = "invalid binary message",
                closeReason = "invalid_json",
                code = 1007
            )
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val code = response?.code ?: 0
        if (!completed.get()) {
            val sanitized = sanitizeLiveError(t.message.orEmpty(), apiKey)
            finishFailure(
                message = context.getString(
                    R.string.error_recognize_failed_with_reason,
                    sanitized
                ),
                logReason = "websocket_failure",
                logError = sanitizeLiveError(t.message.orEmpty(), apiKey).take(160),
                closeReason = "websocket_failure",
                code = code
            )
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        finishFailure(
            message = context.getString(R.string.error_recognize_failed_with_reason, "closed_$code"),
            logReason = "websocket_closed",
            logError = "closed_$code",
            closeReason = "websocket_closed",
            code = code
        )
    }
}

private fun buildLiveSetupMessage(
    model: String,
    languages: List<String>,
    smart: Boolean,
    sourceText: String?
): String {
    val setup = JSONObject().apply {
        put("model", "models/${model.removeRepeatedGeminiModelPrefix()}")
        put(
            "generationConfig",
            JSONObject().apply {
                put("responseModalities", org.json.JSONArray().put("TEXT"))
            }
        )
        put(
            "inputAudioTranscription",
            JSONObject().apply {
                if (languages.isNotEmpty()) {
                    put("languageCodes", org.json.JSONArray(languages))
                }
                if (sourceText != null) {
                    put("mode", "SMART")
                    put("sourceText", sourceText)
                } else if (smart) {
                    put("mode", "SMART")
                }
            }
        )
        put(
            "realtimeInputConfig",
            JSONObject().apply {
                put(
                    "automaticActivityDetection",
                    JSONObject().put("disabled", true)
                )
            }
        )
    }
    return JSONObject().put("setup", setup).toString()
}

private fun buildAudioMessage(pcm: ByteArray): String {
    val audio = JSONObject().apply {
        put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
        put("mimeType", LIVE_AUDIO_MIME)
    }
    return JSONObject().put(
        "realtimeInput",
        JSONObject().put("audio", audio)
    ).toString()
}

private fun buildActivityStartMessage(): String = JSONObject()
    .put("realtimeInput", JSONObject().put("activityStart", JSONObject()))
    .toString()

private fun buildActivityEndMessage(): String = JSONObject()
    .put("realtimeInput", JSONObject().put("activityEnd", JSONObject()))
    .toString()

private fun buildLiveUrl(endpoint: String, apiKey: String): String {
    val raw = endpoint.trim().ifBlank { Prefs.DEFAULT_GEM_ENDPOINT }
    val custom = raw.startsWith("ws://", ignoreCase = true) ||
        raw.startsWith("wss://", ignoreCase = true)
    val cleaned = raw.replaceFirst("wss://", "https://", ignoreCase = true)
        .replaceFirst("ws://", "http://", ignoreCase = true)
        .trimEnd('/')
    if (custom) {
        val separator = if (cleaned.contains("?")) "&" else "?"
        return "$cleaned${separator}key=$apiKey"
    }
    val base = cleaned.substringBefore("?").trimEnd('/')
    val versionMatch = Regex("/v(\\d+(beta)?)$", RegexOption.IGNORE_CASE).find(base)
    val version = versionMatch?.groupValues?.getOrNull(1)?.lowercase()?.let { "v$it" } ?: "v1beta"
    val root = if (versionMatch != null) {
        base.substring(0, versionMatch.range.first)
    } else {
        "$base/v1beta".substringBefore("/v1beta")
    }
    val query = raw.substringAfter("?", "").takeIf { it.isNotBlank() }
    val liveEndpoint = "$root/ws/google.ai.generativelanguage.$version.GenerativeService.BidiGenerateContent"
    return if (query == null) {
        "$liveEndpoint?key=$apiKey"
    } else {
        "$liveEndpoint?$query&key=$apiKey"
    }
}

internal fun sanitizeLiveError(raw: String, apiKey: String): String {
    var value = raw.replace(Regex("(?i)(key=)[^&\\s]+"), "$1***")
    if (apiKey.isNotBlank()) {
        value = value.replace(apiKey, "***")
    }
    return value.take(200)
}

internal fun String.removeRepeatedGeminiModelPrefix(): String {
    var value = trim()
    while (value.startsWith("models/", ignoreCase = true)) {
        value = value.substringAfter('/')
    }
    return value
}
