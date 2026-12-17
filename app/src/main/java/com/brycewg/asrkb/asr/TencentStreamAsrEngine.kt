package com.brycewg.asrkb.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import java.net.URLEncoder
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString

/**
 * 腾讯云 ASR 实时流式识别引擎（WebSocket + HMAC-SHA1 签名）。
 *
 * 归属模块：asr
 *
 * 文档：https://cloud.tencent.com/document/product/1093/48982
 */
internal class TencentStreamAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    httpClient: OkHttpClient? = null,
    private val externalPcmMode: Boolean = false
) : StreamingAsrEngine,
    CancelableAsrEngine,
    ExternalPcmConsumer,
    AudioFrameSinkOwner {

    private val running = AtomicBoolean(false)
    private var wssJob: Job? = null
    private var audioJob: Job? = null
    override var audioFrameSink: AudioFrameSink? = null
    private var audioChan: Channel<ByteArray>? = null
    private val wsReady = AtomicBoolean(false)
    private var currentVoiceId: String? = null

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val sampleRate = 16000
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val prebuffer = ArrayDeque<ByteArray>()
    private val prebufferLock = Any()
    private val externalVadInputLeveler = VadInputLevelerBranch(sampleRate = sampleRate)

    override val isRunning: Boolean get() = running.get()

    override fun start() {
        if (running.getAndSet(true)) return
        if (!externalPcmMode) {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                listener.onError(context.getString(R.string.error_record_permission_denied))
                running.set(false)
                return
            }
        }
        externalVadInputLeveler.reset()
        synchronized(prebufferLock) { prebuffer.clear() }
        audioChan = Channel(Channel.UNLIMITED)
        if (!externalPcmMode) startAudioStreaming()
        openWebSocket()
    }

    private val pcmCaptureEnd = PcmCaptureEnd()

    override fun cancel() {
        running.set(false)
        audioJob?.cancel()
        audioChan?.cancel()
        wssJob?.cancel()
        synchronized(prebufferLock) { prebuffer.clear() }
    }

    override fun stop() {
        if (!pcmCaptureEnd.requestStop(::finishStop)) finishStop()
    }

    private fun finishStop() {
        if (!running.get()) return
        running.set(false)
        audioJob?.cancel()
        audioJob = null
        // 只关闭音频通道，让发送协程把剩余帧刷完并自然退出，再由 runSession 收尾发送 end 帧、
        // 等待最终结果并回调 onFinal；直接 cancel(wssJob) 会把 end 帧和最终文本一起吞掉。
        synchronized(prebufferLock) {
            val channel = audioChan
            prebuffer.forEach { channel?.trySend(it) }
            prebuffer.clear()
            channel?.close()
        }
    }

    private fun openWebSocket() {
        val job = scope.launch(Dispatchers.IO) {
            runSession(listener)
        }
        wssJob = job
        job.invokeOnCompletion {
            if (wssJob === job) wssJob = null
        }
    }

    private fun startAudioStreaming() {
        audioJob?.cancel()
        audioJob = scope.launch(Dispatchers.IO) {
            val audioManager = AudioCaptureManager(
                context = context,
                sampleRate = sampleRate,
                channelConfig = channelConfig,
                audioFormat = audioFormat,
                chunkMillis = CHUNK_MILLIS,
                audioFrameSinkProvider = { audioFrameSink }
            )

            if (!audioManager.hasPermission()) {
                Log.e(TAG, "Missing RECORD_AUDIO permission")
                listener.onError(context.getString(R.string.error_record_permission_denied))
                running.set(false)
                return@launch
            }

            val vadDetector = if (isVadAutoStopEnabled(context, prefs)) {
                VadDetector(
                    context,
                    sampleRate,
                    prefs.autoStopSilenceWindowMs,
                    prefs.autoStopSilenceSensitivity
                )
            } else {
                null
            }
            val maxDurationLimiter = RecordingDurationLimiter.fromPrefs(
                prefs = prefs,
                sampleRate = sampleRate
            )
            val vadInputLeveler = VadInputLevelerBranch(sampleRate = sampleRate)

            try {
                audioManager.startCapture(pcmCaptureEnd).collect { audioChunk ->
                    if (!isActive || !running.get()) return@collect

                    val leveled = vadInputLeveler.process(audioChunk)

                    try {
                        listener.onAmplitude(leveled.stableAmplitude)
                    } catch (_: Throwable) { }

                    enqueuePcm(audioChunk)

                    if (!pcmCaptureEnd.isStopping && vadDetector?.shouldStop(audioChunk, audioChunk.size) == true) {
                        try {
                            listener.onStopped()
                        } catch (_: Throwable) { }
                        stop()
                        return@collect
                    }

                    if (!pcmCaptureEnd.isStopping && maxDurationLimiter.acceptPcm(audioChunk.size)) {
                        try {
                            listener.onStopped()
                        } catch (_: Throwable) { }
                        stop()
                        return@collect
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    Log.d(TAG, "Audio streaming cancelled: ${t.message}")
                } else {
                    Log.e(TAG, "Audio streaming failed: ${t.message}", t)
                    listener.onError(context.getString(R.string.error_audio_error, t.message ?: ""))
                }
            } finally {
                try {
                    vadDetector?.release()
                } catch (_: Throwable) { }
            }
        }
    }

    // ========== ExternalPcmConsumer（外部推流） ==========

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (!running.get()) return
        if (sampleRate != this.sampleRate || channels != 1) {
            Log.w(TAG, "ignore frame: sr=$sampleRate ch=$channels")
            return
        }
        val leveled = externalVadInputLeveler.process(pcm)
        try {
            listener.onAmplitude(leveled.stableAmplitude)
        } catch (_: Throwable) { }
        enqueuePcm(pcm.copyOf())
    }

    /**
     * 将一帧 PCM 送入发送队列；WebSocket 未就绪时先进入预缓冲，
     * 就绪后先冲刷预缓冲再发送当前帧（麦克风采集与外部推流共用）。
     */
    private fun enqueuePcm(chunk: ByteArray) {
        var flushed: Array<ByteArray>? = null
        synchronized(prebufferLock) {
            if (!wsReady.get()) {
                prebuffer.appendPcmWindow(chunk, sampleRate, 2_000)
                return
            }
            if (prebuffer.isNotEmpty()) {
                flushed = prebuffer.toTypedArray()
                prebuffer.clear()
            }
        }
        flushed?.forEach { b -> audioChan?.trySend(b) }
        audioChan?.trySend(chunk)
    }

    fun buildWsUrl(): String? {
        val appId = prefs.tencentAppId
        val secretId = prefs.tencentSecretId
        val secretKey = prefs.tencentSecretKey
        if (appId.isBlank() || secretId.isBlank() || secretKey.isBlank()) return null

        val voiceId = UUID.randomUUID().toString().replace("-", "")
        currentVoiceId = voiceId
        val selection = prefs.tencentSelection
        val engineType = selection.engineId
        val voiceFormat = 1
        val needvad = if (selection.category.supportsServerVad && prefs.tencentVadEnabled) 1 else 0
        val timestamp = System.currentTimeMillis() / 1000
        val expired = timestamp + 86400
        val nonce = (1000000..9999999).random()

        val params = sortedMapOf(
            "engine_model_type" to engineType,
            "expired" to expired.toString(),
            "needvad" to needvad.toString(),
            "nonce" to nonce.toString(),
            "secretid" to secretId,
            "timestamp" to timestamp.toString(),
            "voice_format" to voiceFormat.toString(),
            "voice_id" to voiceId
        )

        val queryString = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val signaturePlain = "asr.cloud.tencent.com/asr/v2/$appId?$queryString"
        val signature = hmacSha1Base64(signaturePlain, secretKey)
        val encodedSignature = URLEncoder.encode(signature, "UTF-8")
        return "wss://asr.cloud.tencent.com/asr/v2/$appId?$queryString&signature=$encodedSignature"
    }

    private suspend fun runSession(listener: StreamingAsrEngine.Listener) {
        val wsUrl = buildWsUrl() ?: run {
            listener.onError(context.getString(R.string.error_missing_tencent_key))
            running.set(false)
            return
        }

        val chan = audioChan ?: run {
            listener.onError("Audio channel not initialized")
            running.set(false)
            return
        }

        val wsClosed = AtomicBoolean(false)
        val connected = CompletableDeferred<Boolean>()
        val sessionContext = currentCoroutineContext()
        val accumulatedText = StringBuilder()
        val finalTextDelivered = AtomicBoolean(false)
        var inboundFrames = 0
        var inboundTextChars = 0
        val inboundKeys = sortedSetOf<String>()

        // 只记帧形态与业务码，不记识别文本；否则 API Log 的响应列对 WebSocket 永远是空的。
        // chars 与 seen_keys 用来判断“没出结果是服务端判定无语音，还是解析丢了文本”。
        fun describeInbound(obj: org.json.JSONObject, code: Int, isFinal: Boolean): String {
            inboundFrames += 1
            val resultObj = obj.optJSONObject("result")
            val sliceType = resultObj?.optInt("slice_type", -1) ?: -1
            inboundTextChars += resultObj?.optString("voice_text_str", "").orEmpty().length
            inboundKeys.addAll(obj.keys().asSequence().toList())
            val resultKeys = resultObj?.keys()?.asSequence()?.sorted()?.joinToString(",").orEmpty()
            return buildString {
                append("frames=").append(inboundFrames)
                append("; code=").append(code)
                append("; final=").append(if (isFinal) 1 else 0)
                if (sliceType >= 0) append("; slice=").append(sliceType)
                append("; chars=").append(inboundTextChars)
                if (resultKeys.isNotEmpty()) append("; result_keys=").append(resultKeys)
                append("; seen_keys=").append(inboundKeys.joinToString(","))
            }
        }

        // 各引擎统一走 result.slice_type 分片：0=开始，1=中间结果，2=本句确定结果。
        fun handleSliceMessage(obj: org.json.JSONObject) {
            val resultObj = obj.optJSONObject("result") ?: return
            val voiceText = resultObj.optString("voice_text_str", "")
            when (resultObj.optInt("slice_type", -1)) {
                0 -> { }
                1 -> if (voiceText.isNotEmpty()) {
                    listener.onPartial(accumulatedText.toString() + voiceText)
                }
                2 -> if (voiceText.isNotEmpty()) {
                    accumulatedText.append(voiceText)
                    listener.onPartial(accumulatedText.toString())
                }
            }
        }

        val meta = ApiCallLogger.meta(
            category = "ASR",
            vendor = "tencent",
            model = prefs.tencentSelection.engineId,
            requestStructure = "WebSocket wss://asr.cloud.tencent.com/asr/v2/<appid>?signed_query, binary PCM frames"
        )
        val request = Request.Builder()
            .url(wsUrl)
            .tag(ApiLogMeta::class.java, meta)
            .build()
        val apiLogSession = ApiCallLogger.startWebSocket(request, meta)

        val wsListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(prebufferLock) {
                    if (sessionContext.isActive) {
                        prebuffer.forEach { chan.trySend(it) }
                        prebuffer.clear()
                        wsReady.set(true)
                        connected.complete(true)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!sessionContext.isActive) return
                try {
                    val obj = org.json.JSONObject(text)
                    val code = obj.optInt("code", 0)
                    val isFinal = obj.optInt("final") == 1
                    apiLogSession.noteResponse(describeInbound(obj, code, isFinal))
                    if (code != 0) {
                        val msg = obj.optString("message", "Unknown error")
                        apiLogSession.complete(success = false, code = code, error = "$code: $msg")
                        listener.onError(
                            context.getString(
                                R.string.error_recognize_failed_with_reason,
                                "Tencent stream error $code: $msg"
                            )
                        )
                        wsClosed.set(true)
                        return
                    }
                    handleSliceMessage(obj)

                    if (isFinal) {
                        val finalText = obj.optJSONObject("result")
                            ?.optString("voice_text_str", "")
                            .orEmpty()
                        if (finalText.isNotBlank()) {
                            accumulatedText.setLength(0)
                            accumulatedText.append(finalText)
                        }
                        if (!finalTextDelivered.getAndSet(true)) {
                            val ft = accumulatedText.toString()
                            if (ft.isNotBlank()) {
                                listener.onFinal(ft)
                            }
                        }
                        wsClosed.set(true)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Parse error: ${e.message}")
                    apiLogSession.noteResponse("parse_error=${e.javaClass.simpleName}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                wsClosed.set(true)
                connected.complete(false)
                // 服务端收到 end 后主动断开属正常收尾：已收到 final=1 或已产出文本即算完成。
                // 只看 finalTextDelivered 会把“结果为空但服务端正常结束”的会话记成失败。
                val completed = finalTextDelivered.get() || accumulatedText.isNotBlank()
                apiLogSession.complete(
                    success = completed,
                    code = code,
                    error = reason.ifBlank { if (completed) "" else "closed before final result" }
                )
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                wsClosed.set(true)
                val completed = finalTextDelivered.get() || accumulatedText.isNotBlank()
                apiLogSession.complete(
                    success = completed,
                    code = code,
                    error = reason.ifBlank { if (completed) "" else "closed before final result" }
                )
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!sessionContext.isActive) return
                wsClosed.set(true)
                connected.complete(false)
                // 腾讯在 final=1 之后常常直接断开 TCP，OkHttp 会回调 onFailure（如 EOFException）；
                // 此时识别已完成，不能记成失败，也不该再弹错误。
                if (finalTextDelivered.get()) {
                    apiLogSession.complete(success = true, code = response?.code ?: 0)
                } else {
                    apiLogSession.failure(
                        code = response?.code ?: 0,
                        error = listOfNotNull(
                            response?.let { "HTTP ${it.code} ${it.message}".trim() },
                            t.message?.takeIf { it.isNotBlank() }
                        ).joinToString(": ").ifBlank { t.javaClass.simpleName }
                    )
                }
                running.set(false)
                audioJob?.cancel()
                audioJob = null
                if (finalTextDelivered.get()) return
                val ft = accumulatedText.toString()
                if (ft.isNotBlank()) {
                    // 已有部分结果时以最终文本收口，避免再弹错误造成双终态。
                    if (!finalTextDelivered.getAndSet(true)) listener.onFinal(ft)
                    return
                }
                listener.onError(
                    context.getString(R.string.error_recognize_failed_with_reason, t.message ?: "")
                )
            }
        }

        val ws = client.newWebSocket(request, wsListener)

        try {
            val sendJob = CoroutineScope(sessionContext).launch(Dispatchers.IO) {
                while (isActive && !wsClosed.get()) {
                    val pcm = try {
                        chan.receive()
                    } catch (_: Exception) {
                        break
                    }
                    if (wsClosed.get()) break
                    ws.send(pcm.toByteString())
                }
            }

            // 发送协程跟随录音生命周期：用户停止时音频通道关闭，协程自然退出；
            // 服务端先结束时立即中断。不能用固定超时在这里截断，否则会话会被强行在
            // SEND_DRAIN_TIMEOUT_MS 后结束（表现为录音约 5 秒后自动停止并打断）。
            while (!wsClosed.get() && !sendJob.isCompleted) {
                delay(50)
            }
            if (wsClosed.get()) {
                sendJob.cancel()
            } else {
                // 用户主动停止：给队列里的剩余帧留出排空时间。
                withTimeoutOrNull(SEND_DRAIN_TIMEOUT_MS) { sendJob.join() }
                sendJob.cancel()
            }

            // OkHttp 会按顺序发送握手期间已入队的 PCM，握手完成后再发送结束标记。
            val connectionReady = withTimeoutOrNull(SEND_DRAIN_TIMEOUT_MS) { connected.await() } == true
            if (connectionReady && !wsClosed.get()) {
                wsReady.set(false)
                try {
                    ws.send("{\"type\": \"end\"}")
                } catch (_: Exception) { }

                val finalWaitStart = System.currentTimeMillis()
                val finalTimeoutMs = 10_000L
                while (!wsClosed.get() && (System.currentTimeMillis() - finalWaitStart < finalTimeoutMs)) {
                    delay(100)
                }
            }

            // 先交付兜底文本再关闭连接，保证关闭回调记到的成功状态与实际交付一致。
            if (!finalTextDelivered.getAndSet(true)) {
                val ft = accumulatedText.toString()
                if (ft.isNotBlank()) {
                    listener.onFinal(ft)
                }
            }

            try {
                ws.close(1000, "client close")
            } catch (_: Exception) { }
            running.set(false)
        } finally {
            if (!sessionContext.isActive) ws.cancel()
        }
    }

    companion object {
        private const val TAG = "TencentStreamAsrEngine"
        private const val CHUNK_MILLIS = 200
        private const val SEND_DRAIN_TIMEOUT_MS = 5_000L

        fun hmacSha1Base64(plainText: String, secretKey: String): String {
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(secretKey.toByteArray(Charsets.UTF_8), "HmacSHA1"))
            return Base64.encodeToString(mac.doFinal(plainText.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }

        fun sortedMapOf(vararg pairs: Pair<String, String>): Map<String, String> = linkedMapOf(*pairs).toSortedMap()
    }
}
