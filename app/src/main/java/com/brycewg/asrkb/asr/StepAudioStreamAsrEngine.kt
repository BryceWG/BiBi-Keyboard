// StepAudio 双向流式识别，使用客户端停录和单次提交。
package com.brycewg.asrkb.asr

import android.content.Context
import android.media.AudioFormat
import android.util.Base64
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject

internal class StepAudioStreamAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    private val externalPcmMode: Boolean = false
) : StreamingAsrEngine,
    CancelableAsrEngine,
    ExternalPcmConsumer,
    AudioFrameSinkOwner {

    override var audioFrameSink: AudioFrameSink? = null
    private val active = AtomicReference<Session?>()
    override val isRunning: Boolean get() = active.get()?.stopped == false

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val PREBUFFER_MS = 2_000
        const val FINAL_TIMEOUT_MS = 10_000L
        val client = OkHttpClient.Builder()
            .addInterceptor(ApiLogInterceptor())
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    override fun start() {
        val endpoint = prefs.getEffectiveStepAudioAsrEndpoint()
        val key = prefs.stepAudioApiKey.trim()
        if (key.isEmpty()) {
            listener.onError(context.getString(R.string.error_missing_stepaudio_key))
            return
        }
        if (!endpoint.startsWith("wss://") || endpoint.replaceFirst("wss://", "https://").toHttpUrlOrNull() == null) {
            listener.onError(context.getString(R.string.asr_error_network_handshake))
            return
        }
        val session = Session()
        if (active.compareAndSet(null, session)) session.start(endpoint, key)
    }

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (channels == 1) active.get()?.append(resamplePcm16Mono(pcm, sampleRate, SAMPLE_RATE))
    }

    override fun stop() {
        active.get()?.stop()
    }

    override fun cancel() {
        active.get()?.cancel()
    }

    private fun event(type: String): JSONObject = JSONObject()
        .put("event_id", UUID.randomUUID().toString())
        .put("type", type)

    private fun stepAudioSession(): JSONObject {
        val format = JSONObject().apply {
            put("type", "pcm")
            put("codec", "pcm_s16le")
            put("rate", SAMPLE_RATE)
            put("bits", 16)
            put("channel", 1)
        }
        val transcription = JSONObject().apply {
            put("model", Prefs.STEPAUDIO_ASR_MODEL_STREAM)
            prefs.stepAudioLanguage.trim().takeIf { it.isNotEmpty() }?.let { put("language", it) }
            put("enable_itn", prefs.stepAudioUseItn)
            put("full_rerun_on_commit", true)
        }
        // 由客户端停录时提交，避免服务端按静音提前分段。
        val input = JSONObject().put("format", format).put("transcription", transcription)
        return JSONObject().put("audio", JSONObject().put("input", input))
    }

    private inner class Session : WebSocketListener() {
        private val captureEnd = PcmCaptureEnd()
        private val leveler = VadInputLevelerBranch(SAMPLE_RATE)
        private val pending = ArrayDeque<ByteArray>()
        private var ready = false

        @Volatile var stopped = false
            private set

        private var hasAudio = false
        private var committed = false
        private var captureJob: Job? = null
        private var timeout: Job? = null
        private lateinit var socket: WebSocket
        private lateinit var apiLog: ApiCallLogger.Session
        private val config = stepAudioSession()

        @Synchronized
        fun start(endpoint: String, key: String) {
            if (active.get() !== this) return
            val meta = ApiCallLogger.meta(
                category = "ASR",
                vendor = AsrVendor.StepAudio.id,
                model = Prefs.STEPAUDIO_ASR_MODEL_STREAM,
                requestStructure = "WebSocket session.update; input_audio_buffer.append/commit"
            )
            val request = Request.Builder().url(endpoint)
                .header("Authorization", "Bearer $key")
                .tag(ApiLogMeta::class.java, meta)
                .build()
            apiLog = ApiCallLogger.startWebSocket(request, meta)
            socket = client.newWebSocket(request, this)
            if (!externalPcmMode) captureJob = scope.launch(Dispatchers.IO) { capture() }
        }

        private suspend fun capture() {
            val manager = AudioCaptureManager(
                context = context,
                sampleRate = SAMPLE_RATE,
                channelConfig = AudioFormat.CHANNEL_IN_MONO,
                audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                chunkMillis = 100,
                audioFrameSinkProvider = { audioFrameSink }
            )
            if (!manager.hasPermission()) {
                fail(R.string.error_record_permission_denied, "permission")
                return
            }
            val vad = if (isVadAutoStopEnabled(context, prefs)) {
                VadDetector(context, SAMPLE_RATE, prefs.autoStopSilenceWindowMs, prefs.autoStopSilenceSensitivity)
            } else {
                null
            }
            val limit = RecordingDurationLimiter.fromPrefs(prefs, SAMPLE_RATE)
            try {
                manager.startCapture(captureEnd).collect { pcm ->
                    append(pcm)
                    if (!captureEnd.isStopping && (vad?.shouldStop(pcm, pcm.size) == true || limit.acceptPcm(pcm.size))) {
                        stop()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(R.string.error_audio_error, "capture_" + e.javaClass.simpleName)
            } finally {
                vad?.release()
            }
        }

        @Synchronized
        fun append(pcm: ByteArray) {
            if (active.get() !== this || stopped) return
            listener.onAmplitude(leveler.process(pcm).stableAmplitude)
            if (ready) {
                sendAudio(pcm)
            } else {
                pending.appendPcmWindow(pcm.copyOf(), SAMPLE_RATE, PREBUFFER_MS)
            }
        }

        private fun sendAudio(pcm: ByteArray) {
            val data = Base64.encodeToString(pcm, Base64.NO_WRAP)
            send(event("input_audio_buffer.append").put("audio", data))
            hasAudio = true
        }

        private fun send(payload: JSONObject) {
            if (!socket.send(payload.toString())) fail(R.string.asr_error_network_unavailable, "send")
        }

        fun stop() {
            if (!captureEnd.requestStop(::finishInput)) finishInput()
        }

        @Synchronized
        private fun finishInput() {
            if (active.get() !== this || stopped) return
            stopped = true
            captureJob?.cancel()
            listener.onStopped()
            timeout = scope.launch(Dispatchers.IO) {
                delay(FINAL_TIMEOUT_MS)
                fail(R.string.error_asr_timeout, "timeout")
            }
            if (ready) commit()
        }

        private fun commit() {
            if (!hasAudio) {
                fail(R.string.error_audio_empty, "empty_audio")
                return
            }
            committed = true
            send(event("input_audio_buffer.commit"))
        }

        @Synchronized
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (active.get() === this) send(event("session.update").put("session", config))
        }

        @Synchronized
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (active.get() !== this) return
            try {
                val message = JSONObject(text)
                when (message.getString("type")) {
                    "session.updated" -> {
                        ready = true
                        while (pending.isNotEmpty()) sendAudio(pending.removeFirst())
                        if (stopped && !committed) commit()
                    }
                    "conversation.item.input_audio_transcription.delta" -> {
                        val preview = message.optString("text") + message.optString("stash")
                        if (!stopped && preview.isNotBlank()) listener.onPartial(preview)
                    }
                    "conversation.item.input_audio_transcription.completed" -> {
                        // committed 是缓冲区 ID，completed 是转写 ID。单次提交只等待转写终稿。
                        if (committed) complete(message.getString("transcript").trim())
                    }
                    "error" -> {
                        val detail = message.getJSONObject("error").optString("message")
                        fail(R.string.error_recognize_failed_with_reason, "server_error", detail = detail)
                    }
                }
            } catch (e: JSONException) {
                fail(R.string.error_recognize_failed_with_reason, "invalid_event")
            }
        }

        private fun complete(text: String) {
            if (text.isEmpty()) {
                fail(R.string.error_asr_empty_result, "empty_result")
                return
            }
            if (!release()) return
            apiLog.noteResponse("transcription.completed")
            apiLog.success(1000)
            socket.close(1000, "final")
            listener.onFinal(text)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code ?: 0
            val error = if (code == 401 || code == 403) R.string.asr_error_auth_invalid else R.string.asr_error_network_unavailable
            fail(error, "network", code)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            fail(R.string.asr_error_network_unavailable, "closed_before_final", code)
        }

        @Synchronized
        private fun fail(error: Int, reason: String, code: Int = 0, detail: String = reason) {
            if (!release()) return
            apiLog.failure(code, reason)
            socket.cancel()
            val message = context.getString(error, detail)
            listener.onError(AsrErrorMessageMapper.map(context, message) ?: message)
        }

        @Synchronized
        fun cancel() {
            if (!release()) return
            if (::socket.isInitialized) {
                apiLog.failure(error = "cancelled")
                socket.cancel()
            }
        }

        private fun release(): Boolean {
            if (!active.compareAndSet(this, null)) return false
            captureJob?.cancel()
            timeout?.cancel()
            pending.clear()
            return true
        }
    }
}
