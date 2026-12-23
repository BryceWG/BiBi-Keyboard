package com.brycewg.asrkb.asr

import android.content.Context
import android.media.AudioFormat
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 基础的文件识别 ASR 引擎，封装了麦克风采集、静音判停等通用逻辑，
 * 子类只需实现具体的识别请求即可。
 */
abstract class BaseFileAsrEngine(
    protected val context: Context,
    private val scope: CoroutineScope,
    protected val prefs: Prefs,
    listener: StreamingAsrEngine.Listener,
    onRequestDuration: ((Long) -> Unit)? = null,
    private val progressiveChunkingEnabled: Boolean = true
) : StreamingAsrEngine,
    CancelableAsrEngine,
    AudioFrameSinkOwner,
    SessionAudioSourceOwner,
    ProgressiveRetryStatusOwner {

    companion object {
        private const val TAG = "BaseFileAsrEngine"

        // 编码队列的帧数上限；满队列时采集侧挂起等待，退化为背压而不是静默丢帧。
        private const val ENCODE_QUEUE_CAPACITY = 16

        // 会话结束后未晋升的临时段文件保留时长（供"重试最近一次识别"使用），到期清理。
        private const val RETRY_SOURCE_RETENTION_MS = 10 * 60 * 1000L
    }

    private val running = AtomicBoolean(false)
    private val attemptLock = Any()
    private var attemptStartedNanos = 0L
    private var attemptFinalRecorded = false
    private val measuredRequestDurationNanos = AtomicLong(0L)
    private val chunkResults = createNonStreamingChunkResultCollector(
        context = context,
        listener = listener,
        onRequestDuration = onRequestDuration
    )

    // 在识别回调到达时先登记真实成功耗时，再转发给结果收口器，确保下游读取时已可见。
    protected val listener: StreamingAsrEngine.Listener = object : StreamingAsrEngine.Listener {
        override fun onFinal(text: String) {
            recordAttemptSuccess()
            chunkResults.onFinal(text)
        }

        override fun onError(message: String) {
            chunkResults.onError(message)
        }

        override fun onPartial(text: String) {
            chunkResults.onPartial(text)
        }

        override fun onStopped() {
            chunkResults.onStopped()
        }

        override fun onAmplitude(amplitude: Float) {
            chunkResults.onAmplitude(amplitude)
        }
    }
    protected val onRequestDuration: ((Long) -> Unit)? = if (progressiveChunkingEnabled) {
        { _ -> }
    } else {
        onRequestDuration
    }
    protected open val progressiveVendor: AsrVendor? = null
    protected open val localProgressiveChunking: Boolean = false
    internal open val progressiveLogContext: LocalAsrCallLogger.ProviderContext? = null
    internal val progressiveChunkWindow: NonStreamingChunkWindow
        get() = NonStreamingChunkWindow.forLocalFile(progressiveVendor != null || localProgressiveChunking)
    protected val isProgressiveChunkDecode: Boolean
        get() = progressiveChunkDecode

    @Volatile private var progressiveChunkDecode = false

    @Volatile private var progressiveStoppedAtMs = 0L
    override var audioFrameSink: AudioFrameSink? = null

    @Volatile private var stopRequested: Boolean = false

    @Volatile private var stoppedDelivered: Boolean = false
    private var audioJob: Job? = null
    private var processingJob: Job? = null
    private var segmentChan: Channel<RecordedSegment>? = null

    // 当前会话的段级落盘存储；会话结束后转存为 retrySourceStore 供重试使用。
    @Volatile private var currentStore: SessionAudioSegmentStore? = null
    private var retrySourceStore: SessionAudioSegmentStore? = null
    private var lastNonProgressiveSegmentForRetry: RecordedSegment? = null
    private var retryScheduler: ProgressiveSegmentRetryScheduler? = null
    private val pendingRetrySegments = AtomicInteger(0)
    private var progressiveAudioBytes = 0

    override val sessionAudioStore: SessionAudioSegmentStore?
        get() = currentStore

    override fun peekPendingRetryCount(): Int = pendingRetrySegments.get()

    @Volatile private var discardOnStop: Boolean = false

    @Volatile private var capturePath: String = "pcm"

    protected open val sampleRate: Int = 16000
    protected open val channelConfig: Int = AudioFormat.CHANNEL_IN_MONO
    protected open val audioFormat: Int = AudioFormat.ENCODING_PCM_16BIT
    protected open val chunkMillis: Int = 200
    protected open val uploadAudioEncodingSpec: UploadAudioEncodingSpec? = null

    private val bytesPerSample = 2 // 16bit mono

    override val isRunning: Boolean
        get() = running.get()

    override fun start() {
        if (running.get()) return
        if (audioJob?.isCompleted == false || processingJob?.isCompleted == false) {
            Log.w(TAG, "start ignored while previous file recognition is still draining")
            return
        }
        if (!ensureReady()) return
        running.set(true)
        stopRequested = false
        stoppedDelivered = false
        discardOnStop = false
        capturePath = "pcm"
        AsrCallLatencyProbe.reset()
        measuredRequestDurationNanos.set(0L)
        if (progressiveChunkingEnabled) {
            chunkResults.start()
            retrySourceStore?.closeAndDelete()
            retrySourceStore = null
            currentStore = SessionAudioSegmentStore(context)
            progressiveAudioBytes = 0
            pendingRetrySegments.set(0)
            progressiveStoppedAtMs = 0L
        }
        // 使用有界队列并在溢出时丢弃最旧的数据，避免内存溢出
        val chan: Channel<RecordedSegment> = if (progressiveChunkingEnabled) {
            Channel(Channel.UNLIMITED)
        } else {
            Channel(
                capacity = 10,
                onBufferOverflow = BufferOverflow.DROP_OLDEST
            )
        }
        segmentChan = chan
        retryScheduler = if (progressiveChunkingEnabled) {
            ProgressiveSegmentRetryScheduler(
                scope = scope,
                onRetryDue = { segmentIndex -> enqueueSegmentRetry(chan, segmentIndex) }
            )
        } else {
            null
        }
        // 顺序消费识别请求，确保结果按段落顺序提交
        processingJob = scope.launch(Dispatchers.IO) {
            try {
                for (seg in chan) {
                    try {
                        if (discardOnStop) {
                            continue
                        }
                        logCallLatency(
                            "t_segment_dequeued",
                            mapOf("bytes" to segmentBytes(seg))
                        )
                        when (seg) {
                            is RecordedSegment.Pcm -> {
                                if (seg.attempt > 0) {
                                    pendingRetrySegments.updateAndGet { (it - 1).coerceAtLeast(0) }
                                }
                                chunkResults.beginSegment(seg.segmentIndex)
                                val preprocessStartedAt = SystemClock.elapsedRealtime()
                                val processed = processPcmForRecognition(seg.pcm, seg.probabilities) ?: continue
                                val preprocessMs =
                                    (SystemClock.elapsedRealtime() - preprocessStartedAt).coerceAtLeast(0L)
                                if (!progressiveChunkingEnabled) {
                                    lastNonProgressiveSegmentForRetry = RecordedSegment.Pcm(processed.pcm, probabilities = processed.probabilities)
                                }
                                logCallLatency(
                                    "t_recognize_enter",
                                    mapOf(
                                        "bytes" to processed.pcm.size,
                                        "preprocess_ms" to preprocessMs,
                                        "attempt" to seg.attempt
                                    )
                                )
                                recognizeWithVad(processed.pcm, processed.probabilities, progressive = true)
                                handleSegmentRecognitionOutcome(seg)
                            }
                            is RecordedSegment.Encoded -> {
                                lastNonProgressiveSegmentForRetry = seg
                                logCallLatency(
                                    "t_recognize_enter",
                                    mapOf(
                                        "bytes" to seg.audio.bytes.size,
                                        "finish_ms" to seg.audio.finishElapsedMs,
                                        "encode_ms" to seg.audio.encodeElapsedMs
                                    )
                                )
                                measureRecognizeAttempt { recognizeEncoded(seg.audio) }
                            }
                        }
                    } catch (t: kotlinx.coroutines.CancellationException) {
                        throw t
                    } catch (t: Throwable) {
                        Log.e(TAG, "Recognition failed for segment", t)
                        try {
                            // 崩溃路径按会话级错误收口，保持既有语义
                            chunkResults.failSession(
                                context.getString(
                                    R.string.error_recognize_failed_with_reason,
                                    t.message ?: ""
                                )
                            )
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to notify recognition error", e)
                        }
                    }
                    if (progressiveChunkingEnabled && chunkResults.hasFatalError) {
                        running.set(false)
                        if (!stoppedDelivered) {
                            markProgressiveStopped()
                            listener.onStopped()
                            stoppedDelivered = true
                        }
                        chan.cancel()
                        audioJob?.cancelAndJoin()
                        break
                    }
                }
            } finally {
                try {
                    if (progressiveChunkingEnabled) {
                        retryScheduler?.cancel()
                        retryScheduler = null
                        val store = currentStore
                        if (discardOnStop) {
                            store?.closeAndDelete()
                            retrySourceStore?.closeAndDelete()
                            retrySourceStore = null
                            chunkResults.cancel()
                            currentStore = null
                        } else {
                            try {
                                finishProgressiveResults(chunkResults, progressiveAudioBytes)
                            } finally {
                                // 终态回调期间保持 currentStore 可见，供历史捕获晋升或丢弃；
                                // 回调后仅保留仍有音频的来源，未晋升临时文件到期清理。
                                retrySourceStore = store?.takeIf { it.hasAudio }
                                if (store != null && store.hasAudio && !store.isTransferred) {
                                    scheduleRetrySourceCleanup(store)
                                } else if (store != null && !store.hasAudio) {
                                    store.closeAndDelete()
                                }
                                currentStore = null
                            }
                        }
                    }
                } finally {
                    processingJob = null
                    segmentChan = null
                }
            }
        }
        // 持续录音：渐进切段在采集侧完成，编码上传在每段 recognize() 内进行
        audioJob = scope.launch(Dispatchers.IO) {
            try {
                val needsPcmVoiceProcessing =
                    prefs.autoCancelEmptyAudioInputEnabled ||
                        prefs.autoFilterSilentAudioSegmentsEnabled
                val encodingSpec =
                    if (
                        !progressiveChunkingEnabled &&
                        prefs.uploadAudioCompressionEnabled &&
                        !needsPcmVoiceProcessing
                    ) {
                        uploadAudioEncodingSpec
                    } else {
                        null
                    }
                if (encodingSpec == null) {
                    capturePath = "pcm"
                    recordAndEnqueueSegments(chan)
                } else {
                    capturePath = "encoded"
                    recordEncodeAndEnqueueSegments(chan, encodingSpec)
                }
            } finally {
                running.set(false)
                try {
                    DebugLogManager.log("asr", "engine_run_end", mapOf("reason" to "audio_job_end"))
                } catch (
                    _: Throwable
                ) { }
                // 若录音流意外结束且未显式通知 onStopped，则补发一次，确保上层释放音频焦点与路由。
                if (!stoppedDelivered) {
                    try {
                        DebugLogManager.log("asr", "engine_stop_implied")
                    } catch (_: Throwable) { }
                    try {
                        markProgressiveStopped()
                        listener.onStopped()
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to notify implied onStopped", t)
                    } finally {
                        stoppedDelivered = true
                    }
                }
                // 录音结束（用户停止/静音判停/时长上限/采集异常）统一在这里冲刷未到期的段重试，
                // 保证处理循环在通道关闭前收到重试段并完成收口。
                val scheduler = retryScheduler
                if (scheduler != null && scheduler.pendingRetryCount() > 0) {
                    DebugLogManager.logBase(
                        context,
                        "asr",
                        "segment_retry_flushed",
                        mapOf("count" to scheduler.pendingRetryCount())
                    )
                }
                scheduler?.flushNow()
                try {
                    chan.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to close channel", t)
                }
                audioJob = null
            }
        }
    }

    private val pcmCaptureEnd = PcmCaptureEnd()

    override fun cancel() {
        markDiscardOnStop()
        running.set(false)
        audioJob?.cancel()
    }

    override fun stop() {
        AsrCallLatencyProbe.markStop(reason = "user_stop", path = capturePath)
        if (!running.get()) return
        if (!pcmCaptureEnd.requestStop(::finishStop)) {
            finishStop()
            audioJob?.cancel()
        }
    }

    private fun finishStop() {
        val wasRunning = running.getAndSet(false)
        stopRequested = true
        markProgressiveStopped()
        // 通知 UI 录音已结束（与静音判停一致），便于及时切换到“识别中”
        if (wasRunning) {
            try {
                listener.onStopped()
                stoppedDelivered = true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to notify onStopped on stop", t)
            }
        }
    }

    /**
     * 识别前的准备校验，可在子类中扩展，如检查 API Key 是否配置。
     *
     * 注意：权限检查已由 AudioCaptureManager 处理，此处保留是为了向后兼容。
     */
    protected open fun ensureReady(): Boolean = true

    /**
     * 连续录音并将片段依次投递到 [chan]。
     *
     * 使用 AudioCaptureManager 封装音频采集逻辑，简化代码并提高可维护性。
     * - 段间不停止/重建 AudioRecord，尽量保证采集连续
     * - 仅在静音判停或用户停止时回调 onStopped()，切段不打断 UI 的"正在聆听"
     * - 开启渐进切段时按句间静音在窗口内切开，边录边识别
     */
    private suspend fun recordAndEnqueueSegments(chan: Channel<RecordedSegment>) {
        val audioManager = AudioCaptureManager(
            context = context,
            sampleRate = sampleRate,
            channelConfig = channelConfig,
            audioFormat = audioFormat,
            chunkMillis = chunkMillis,
            audioFrameSinkProvider = { audioFrameSink }
        )

        // 权限检查
        if (!audioManager.hasPermission()) {
            Log.w(TAG, "Missing RECORD_AUDIO permission")
            try {
                // 会话级错误走 failSession，避免误记到当前段槽
                chunkResults.failSession(context.getString(R.string.error_record_permission_denied))
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to notify permission error", t)
            }
            return
        }

        val probabilityStream = VadProbabilityStream(context, sampleRate)
        val needsProbabilities = progressiveChunkingEnabled || RecordedAudioVoiceFilter.isEnabled(prefs)
        // VAD 检测器（如果启用）。长按说话模式下由用户松手决定停止，绕过 VAD 自动判停
        val vadDetector = if (isVadAutoStopEnabled(context, prefs)) {
            VadDetector(
                context,
                sampleRate,
                prefs.autoStopSilenceWindowMs,
                prefs.autoStopSilenceSensitivity,
                probabilityStream = probabilityStream
            )
        } else {
            null
        }
        val maxDurationLimiter = RecordingDurationLimiter.fromPrefs(
            prefs = prefs,
            sampleRate = sampleRate,
            bytesPerSample = bytesPerSample
        )
        val vadInputLeveler = VadInputLevelerBranch(sampleRate = sampleRate)
        var vadLevelerFinishReason = "capture_end"
        val progressiveChunker = if (progressiveChunkingEnabled) {
            NonStreamingPcmChunker(
                sampleRate,
                minChunkMs = progressiveChunkWindow.minChunkMs,
                maxChunkMs = progressiveChunkWindow.maxChunkMs
            )
        } else {
            null
        }
        val sentenceClassifier = VadSpeechClassifier(VadTuning.SentenceBoundary)
        var enqueuedBytes = 0L

        val currentSeg = ByteArrayOutputStream()

        fun enqueuePcm(pcm: ByteArray) {
            if (discardOnStop || pcm.isEmpty()) return
            progressiveAudioBytes += pcm.size
            val probabilities = if (needsProbabilities) probabilityStream.snapshot(enqueuedBytes, enqueuedBytes + pcm.size) else null
            val segmentIndex = currentStore?.appendSegment(pcm, probabilities) ?: -1
            logUncompressedUploadSegment(pcm)
            enqueuedBytes += pcm.size
            chan.trySend(RecordedSegment.Pcm(pcm, segmentIndex, probabilities = probabilities))
        }

        try {
            audioManager.startCapture(pcmCaptureEnd).collect { audioChunk ->
                if (!running.get()) return@collect

                val leveled = vadInputLeveler.process(audioChunk)

                // 计算并发送音频振幅（用于波形动画）
                try {
                    listener.onAmplitude(leveled.stableAmplitude)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to calculate amplitude", t)
                }

                val probabilities = if (needsProbabilities) probabilityStream.append(audioChunk) else null
                if (progressiveChunker == null) {
                    currentSeg.write(audioChunk)
                } else {
                    // 句间 VAD 与分段器按 ≤100ms 子帧推进，300ms 静音阈值不被 200ms 采集帧放大
                    forEachSentenceVadSubFrame(audioChunk, sampleRate) { offset, end ->
                        val isSpeech = sentenceClassifier.accept(checkNotNull(probabilities).slice(offset.toLong(), end.toLong()))
                        val subPcm = if (offset == 0 && end == audioChunk.size) audioChunk else audioChunk.copyOfRange(offset, end)
                        progressiveChunker.append(subPcm, isSpeech).forEach(::enqueuePcm)
                    }
                }

                val stopReason = when {
                    pcmCaptureEnd.isStopping -> null
                    vadDetector?.accept(checkNotNull(probabilities)) == true ->
                        "Silence detected, stopping recording"
                    maxDurationLimiter.acceptPcm(audioChunk.size) ->
                        "Max recording duration reached, stopping recording"
                    else -> null
                }

                if (stopReason != null) {
                    AsrCallLatencyProbe.markStop(reason = "auto_stop", path = capturePath)
                    vadLevelerFinishReason = stopReason
                    pcmCaptureEnd.requestStop(::finishStop)
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                vadLevelerFinishReason = "capture_cancelled"
                Log.d(TAG, "Audio capture cancelled: ${t.message}")
            } else {
                vadLevelerFinishReason = "capture_error"
                Log.e(TAG, "Audio capture failed", t)
                try {
                    // 会话级错误走 failSession，避免误记到当前段槽
                    chunkResults.failSession(context.getString(R.string.error_audio_error, t.message ?: ""))
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to notify audio error", e)
                }
            }
        } finally {
            vadInputLeveler.finishDebugSession(vadLevelerFinishReason)
            logCallLatency("t_capture_exit")
            // 录音结束后，推送缓冲里的尾段
            val tail = progressiveChunker?.finish() ?: currentSeg.toByteArray()
            if (tail.isNotEmpty()) {
                try {
                    enqueuePcm(tail)
                    Log.d(TAG, "Final buffer sent (${tail.size} bytes)")
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to send final buffer during cleanup", t)
                }
            }

            // 释放 VAD 资源
            try {
                vadDetector?.release()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to release VAD detector", t)
            }
            try {
                probabilityStream.release()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to release probability stream", t)
            }
        }
    }

    /**
     * 录音过程中增量编码上传音频，录音结束或切段时直接投递压缩后的文件数据。
     */
    private suspend fun recordEncodeAndEnqueueSegments(
        chan: Channel<RecordedSegment>,
        encodingSpec: UploadAudioEncodingSpec
    ) {
        val audioManager = AudioCaptureManager(
            context = context,
            sampleRate = sampleRate,
            channelConfig = channelConfig,
            audioFormat = audioFormat,
            chunkMillis = chunkMillis,
            audioFrameSinkProvider = { audioFrameSink }
        )

        if (!audioManager.hasPermission()) {
            Log.w(TAG, "Missing RECORD_AUDIO permission")
            try {
                listener.onError(context.getString(R.string.error_record_permission_denied))
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to notify permission error", t)
            }
            return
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
            sampleRate = sampleRate,
            bytesPerSample = bytesPerSample
        )
        val vadInputLeveler = VadInputLevelerBranch(sampleRate = sampleRate)
        var vadLevelerFinishReason = "capture_end"

        // 首个编码器仍在采集启动前创建，让不支持的容器格式沿用既有的向上抛出路径。
        val initialEncoder = createUploadAudioEncodingSession(
            context = context,
            sampleRate = sampleRate,
            spec = encodingSpec
        )
        // MediaCodec 编码放到独立协程，避免阻塞 AudioRecord 读取。
        // 该协程挂在引擎 scope 而非采集 Job 之下，以便 stop() 取消采集后仍能冲刷并收尾最后一段。
        val encodeChan = Channel<EncodeRequest>(capacity = ENCODE_QUEUE_CAPACITY)
        val encodeJob = scope.launch(Dispatchers.Default) {
            runEncodeWorker(
                chan = chan,
                encodeChan = encodeChan,
                initialEncoder = initialEncoder
            )
        }

        try {
            audioManager.startCapture(pcmCaptureEnd).collect { audioChunk ->
                if (!running.get()) return@collect

                val leveled = vadInputLeveler.process(audioChunk)

                try {
                    listener.onAmplitude(leveled.stableAmplitude)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to calculate amplitude", t)
                }

                encodeChan.send(EncodeRequest(audioChunk))

                val stopReason = when {
                    pcmCaptureEnd.isStopping -> null
                    vadDetector?.shouldStop(audioChunk, audioChunk.size) == true ->
                        "Silence detected, stopping recording"
                    maxDurationLimiter.acceptPcm(audioChunk.size) ->
                        "Max recording duration reached, stopping recording"
                    else -> null
                }

                if (stopReason != null) {
                    AsrCallLatencyProbe.markStop(reason = "auto_stop", path = capturePath)
                    vadLevelerFinishReason = stopReason
                    pcmCaptureEnd.requestStop(::finishStop)
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                vadLevelerFinishReason = "capture_cancelled"
                Log.d(TAG, "Audio capture cancelled: ${t.message}")
            } else {
                vadLevelerFinishReason = "capture_error"
                Log.e(TAG, "Audio capture failed", t)
                try {
                    listener.onError(context.getString(R.string.error_audio_error, t.message ?: ""))
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to notify audio error", e)
                }
            }
        } finally {
            vadInputLeveler.finishDebugSession(vadLevelerFinishReason)
            logCallLatency("t_capture_exit")
            Log.d(TAG, "Cleaning up encoded capture")
            // 关闭后 worker 会把队列里剩余帧编码完并冲刷尾段；join 必须不可取消，否则尾段丢失。
            if (discardOnStop) {
                encodeChan.cancel()
                encodeJob.cancel()
            } else {
                encodeChan.close()
            }
            val drainStartedAt = System.nanoTime()
            withContext(NonCancellable) { encodeJob.join() }
            val drainMs = (System.nanoTime() - drainStartedAt) / 1_000_000
            // drainMs 反映编码是否跟不上采集：明显大于 chunkMillis 说明队列积压。
            logCallLatency(
                "upload_encode_drained",
                mapOf("drain_ms" to drainMs)
            )
            try {
                vadDetector?.release()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to release VAD detector", t)
            }
        }
    }

    /**
     * 消费采集协程投递的 PCM 帧，在录音结束后投递编码结果。
     *
     * 编码器与待投递队列都由本协程独占，避免与采集协程竞争同一 [UploadAudioEncodingSession]。
     */
    private suspend fun runEncodeWorker(
        chan: Channel<RecordedSegment>,
        encodeChan: Channel<EncodeRequest>,
        initialEncoder: UploadAudioEncodingSession
    ) {
        val pendingList = java.util.ArrayDeque<RecordedSegment>()
        val encoder: UploadAudioEncodingSession = initialEncoder
        var encodedBytes = 0

        fun flushPending() {
            while (!pendingList.isEmpty()) {
                val head = pendingList.peekFirst() ?: break
                if (chan.trySend(head).isSuccess) {
                    pendingList.removeFirst()
                } else {
                    break
                }
            }
        }

        fun cutSegment() {
            if (encodedBytes <= 0) return
            val audio = encoder.finish()
            logUploadAudioCompression(
                compressed = true,
                sourceBytes = audio.sourceBytes,
                outputBytes = audio.bytes.size,
                durationMs = audio.durationMs,
                elapsedMs = audio.encodeElapsedMs,
                feedElapsedMs = audio.feedElapsedMs,
                finishElapsedMs = audio.finishElapsedMs,
                format = audio.format
            )
            encoder.close()
            encodedBytes = 0
            val segment = RecordedSegment.Encoded(audio)
            flushPending()
            if (!chan.trySend(segment).isSuccess) {
                pendingList.addLast(segment)
            }
        }

        try {
            for (request in encodeChan) {
                encoder.writePcm(request.pcm)
                encodedBytes += request.pcm.size
                flushPending()
            }
            cutSegment()
            flushPending()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // 编码器已不可用：主动废弃队列，让采集侧的 send 立即失败并结束会话。
            encodeChan.cancel()
            running.set(false)
            Log.e(TAG, "Upload audio encoding failed", t)
            DebugLogManager.logError(context, "asr", "upload_encode_failed", t)
            try {
                listener.onError(context.getString(R.string.error_audio_error, t.message ?: ""))
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to notify upload encoding error", e)
            }
            try {
                audioJob?.cancel()
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to cancel audio job after encoding failure", e)
            }
        } finally {
            try {
                encoder.close()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to close upload audio encoder", t)
            }
        }
    }

    private class EncodeRequest(val pcm: ByteArray)

    /**
     * 将 PCM 格式音频转换为 WAV 格式
     *
     * @param pcm PCM 音频数据
     * @return WAV 格式音频数据
     */
    protected fun pcmToWav(pcm: ByteArray): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val headerSize = 44
        val dataSize = pcm.size
        val totalDataLen = dataSize + 36
        val out = ByteArrayOutputStream(headerSize + dataSize)
        out.write("RIFF".toByteArray())
        out.write(intToBytesLE(totalDataLen))
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.write(intToBytesLE(16))
        out.write(shortToBytesLE(1))
        out.write(shortToBytesLE(channels))
        out.write(intToBytesLE(sampleRate))
        out.write(intToBytesLE(byteRate))
        out.write(shortToBytesLE((channels * bitsPerSample / 8)))
        out.write(shortToBytesLE(bitsPerSample))
        out.write("data".toByteArray())
        out.write(intToBytesLE(dataSize))
        out.write(pcm)
        return out.toByteArray()
    }

    protected fun pcmToWavUploadAudio(pcm: ByteArray): UploadAudioData = UploadAudioData(
        bytes = pcmToWav(pcm),
        container = UploadAudioContainer.WAV,
        sampleRate = sampleRate,
        channels = 1,
        sourceBytes = pcm.size,
        durationMs = pcm.size / bytesPerSample * 1_000L / sampleRate,
        encodeElapsedMs = 0L,
        feedElapsedMs = 0L,
        finishElapsedMs = 0L
    )

    /**
     * 将整数转换为小端序字节数组（4字节）
     */
    private fun intToBytesLE(v: Int): ByteArray {
        val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(v)
        return bb.array()
    }

    /**
     * 将短整数转换为小端序字节数组（2字节）
     */
    private fun shortToBytesLE(v: Int): ByteArray {
        val bb = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(v.toShort())
        return bb.array()
    }

    /**
     * 交由子类实现具体的识别流程，如上传音频并解析结果。
     *
     * @param pcm PCM 格式音频数据
     */
    protected abstract suspend fun recognize(pcm: ByteArray)

    /**
     * 子类可覆盖此方法直接上传编码后的音频。
     */
    protected open suspend fun recognizeEncoded(audio: UploadAudioData): Unit = throw UnsupportedOperationException("Encoded upload audio is not supported by this ASR engine")

    private fun processPcmForRecognition(pcm: ByteArray, probabilities: VadProbabilities? = null): RecordedAudioVoiceFilter.Result? {
        val result = RecordedAudioVoiceFilter.processIfEnabled(
            context = context,
            prefs = prefs,
            pcm = pcm,
            sampleRate = sampleRate,
            chunkMillis = chunkMillis,
            probabilities = probabilities
        )
        if (result.droppedAsEmptyAudio) {
            Log.d(
                TAG,
                "Dropped empty audio before recognition (${result.originalDurationMs}ms)"
            )
            try {
                listener.onError(context.getString(R.string.error_audio_empty_skipped))
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to notify empty audio", t)
            }
            return null
        }
        if (result.pcm.size != pcm.size) {
            Log.d(
                TAG,
                "Filtered silent audio: ${result.originalDurationMs}ms -> ${result.outputDurationMs}ms"
            )
        }
        return result
    }

    private fun logUncompressedUploadSegment(pcm: ByteArray) {
        logUploadAudioCompression(
            compressed = false,
            sourceBytes = pcm.size,
            outputBytes = pcm.size,
            durationMs = pcm.size / bytesPerSample * 1_000L / sampleRate,
            elapsedMs = 0L,
            feedElapsedMs = 0L,
            finishElapsedMs = 0L,
            format = "pcm"
        )
    }

    /**
     * 标记当前会话在停止时丢弃所有待处理片段，避免上传/识别。
     */
    fun markDiscardOnStop() {
        discardOnStop = true
        retryScheduler?.cancel()
        pendingRetrySegments.set(0)
        currentStore?.closeAndDelete()
        currentStore = null
        retrySourceStore?.closeAndDelete()
        retrySourceStore = null
        lastNonProgressiveSegmentForRetry = null
        if (progressiveChunkingEnabled) chunkResults.cancel()
        try {
            processingJob?.cancel()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to cancel processing job on discard", t)
        }
    }

    /**
     * 是否存在可用于重试的会话音频
     */
    fun hasRetryableSegment(): Boolean = if (progressiveChunkingEnabled) {
        retrySourceStore?.hasAudio == true
    } else {
        lastNonProgressiveSegmentForRetry != null
    }

    /**
     * 对最近一次会话音频发起重新识别（不重新录音）。
     * 该操作不会修改 running 状态；仅触发一次识别请求。
     */
    fun retryLastSegment() {
        if (!progressiveChunkingEnabled) {
            retryLastNonProgressiveSegment()
            return
        }
        val store = retrySourceStore
        if (store == null || !store.hasAudio) {
            Log.w(TAG, "retryLastSegment: no session audio available")
            return
        }
        scope.launch(Dispatchers.IO) {
            val pcm = store.readAll()
            if (pcm == null || pcm.isEmpty()) {
                Log.w(TAG, "retryLastSegment: session audio unavailable")
                return@launch
            }
            measuredRequestDurationNanos.set(0L)
            if (progressiveChunkingEnabled) {
                chunkResults.start()
                chunkResults.onStopped()
                progressiveStoppedAtMs = SystemClock.uptimeMillis()
            }
            try {
                val needsProbabilities = RecordedAudioVoiceFilter.isEnabled(prefs) ||
                    localOfflinePcmNeedsChunking(pcm, sampleRate, progressiveChunkWindow.maxChunkMs)
                val probabilities = if (needsProbabilities) checkNotNull(store.readProbabilities()) else null
                val chunks = if (progressiveChunkingEnabled) {
                    splitLocalOfflinePcm16WithVad(
                        context = context,
                        prefs = prefs,
                        pcm = pcm,
                        sampleRate = sampleRate,
                        window = progressiveChunkWindow,
                        probabilities = probabilities
                    )
                } else {
                    listOf(pcm)
                }
                var offset = 0L
                for (chunk in chunks) {
                    val analysis = probabilities?.slice(offset, offset + chunk.size)
                    offset += chunk.size
                    val processed = processPcmForRecognition(chunk, analysis) ?: continue
                    recognizeWithVad(processed.pcm, processed.probabilities, progressive = true)
                    if (progressiveChunkingEnabled && chunkResults.hasFatalError) break
                }
            } catch (t: Throwable) {
                Log.e(TAG, "retryLastSegment recognize failed", t)
                try {
                    listener.onError(
                        context.getString(
                            R.string.error_recognize_failed_with_reason,
                            t.message ?: ""
                        )
                    )
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to notify recognition error (retry)", e)
                }
            } finally {
                if (progressiveChunkingEnabled) {
                    finishProgressiveResults(chunkResults, pcm.size)
                }
            }
        }
    }

    private fun retryLastNonProgressiveSegment() {
        val segment = lastNonProgressiveSegmentForRetry
        if (segment == null) {
            Log.w(TAG, "retryLastSegment: no segment available")
            return
        }
        scope.launch(Dispatchers.IO) {
            measuredRequestDurationNanos.set(0L)
            try {
                when (segment) {
                    is RecordedSegment.Pcm -> recognizeWithVad(segment.pcm, segment.probabilities, progressive = true)
                    is RecordedSegment.Encoded -> measureRecognizeAttempt { recognizeEncoded(segment.audio) }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "retryLastSegment recognize failed", t)
                try {
                    listener.onError(
                        context.getString(
                            R.string.error_recognize_failed_with_reason,
                            t.message ?: ""
                        )
                    )
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to notify recognition error (retry)", e)
                }
            }
        }
    }

    protected var recognitionVadProbabilities: VadProbabilities? = null
        private set

    internal suspend fun recognizeWithVad(pcm: ByteArray, probabilities: VadProbabilities?, progressive: Boolean) {
        recognitionVadProbabilities = probabilities
        try {
            measureRecognizeAttempt {
                if (progressive) recognizeProgressiveChunk(pcm) else recognize(pcm)
            }
        } finally {
            recognitionVadProbabilities = null
        }
    }

    internal suspend fun recognizeProgressiveChunk(pcm: ByteArray) {
        progressiveChunkDecode = true
        try {
            recognize(pcm)
        } finally {
            progressiveChunkDecode = false
        }
    }

    private suspend fun measureRecognizeAttempt(block: suspend () -> Unit) {
        synchronized(attemptLock) {
            attemptStartedNanos = System.nanoTime()
            attemptFinalRecorded = false
        }
        try {
            block()
        } finally {
            synchronized(attemptLock) {
                attemptStartedNanos = 0L
                attemptFinalRecorded = false
            }
        }
    }

    private fun recordAttemptSuccess() {
        val elapsedNanos = synchronized(attemptLock) {
            val startedNanos = attemptStartedNanos
            if (startedNanos == 0L || attemptFinalRecorded) return
            attemptFinalRecorded = true
            (System.nanoTime() - startedNanos).coerceAtLeast(0L)
        }
        measuredRequestDurationNanos.addAndGet(elapsedNanos)
    }

    internal fun measuredRequestDurationMs(): Long? {
        val nanos = measuredRequestDurationNanos.get()
        if (nanos <= 0L) return null
        return TimeUnit.NANOSECONDS.toMillis(nanos).takeIf { it > 0L }
    }

    /** 段识别返回后的失败处置：首次失败调度 10s 重试，重试耗尽升级为会话级错误。 */
    private fun handleSegmentRecognitionOutcome(seg: RecordedSegment.Pcm) {
        if (!chunkResults.segmentFailed(seg.segmentIndex)) return
        if (seg.attempt == 0 && seg.segmentIndex >= 0) {
            pendingRetrySegments.incrementAndGet()
            retryScheduler?.scheduleRetry(seg.segmentIndex)
            DebugLogManager.logBase(
                context,
                "asr",
                "segment_retry_scheduled",
                mapOf("segment" to seg.segmentIndex)
            )
        } else {
            chunkResults.failSegment(seg.segmentIndex)
            DebugLogManager.logBase(
                context,
                "asr",
                "segment_retry_exhausted",
                mapOf("segment" to seg.segmentIndex)
            )
        }
    }

    private fun enqueueSegmentRetry(chan: Channel<RecordedSegment>, segmentIndex: Int) {
        if (discardOnStop) return
        val pcm = currentStore?.readSegment(segmentIndex)
        if (pcm == null || !chan.trySend(RecordedSegment.Pcm(pcm, segmentIndex, attempt = 1, probabilities = currentStore?.readSegmentProbabilities(segmentIndex))).isSuccess) {
            // 读取失败或通道已收尾：该段重试丢失，按失败收口
            pendingRetrySegments.updateAndGet { (it - 1).coerceAtLeast(0) }
            chunkResults.failSegment(segmentIndex)
        }
    }

    private fun scheduleRetrySourceCleanup(store: SessionAudioSegmentStore) {
        scope.launch(Dispatchers.IO) {
            delay(RETRY_SOURCE_RETENTION_MS)
            store.closeAndDelete()
        }
    }

    internal fun markProgressiveStopped() {
        if (progressiveChunkingEnabled && progressiveStoppedAtMs == 0L) {
            progressiveStoppedAtMs = SystemClock.uptimeMillis()
        }
    }

    internal fun beginExternalProgressiveSession() {
        progressiveStoppedAtMs = 0L
        measuredRequestDurationNanos.set(0L)
    }

    internal suspend fun finalizeProgressiveResult(text: String): String = try {
        finalizeCombinedProgressiveText(text)
    } catch (t: Throwable) {
        Log.e(TAG, "Failed to finalize combined progressive result", t)
        text
    }

    internal suspend fun finishProgressiveResults(
        results: NonStreamingChunkResultCollector,
        audioBytes: Int
    ) {
        results.finish(
            transformFinal = { finalizeProgressiveResult(it) },
            onFinalized = { logProgressiveSuccess(it, audioBytes) },
            onError = { logProgressiveFailure(it, audioBytes) }
        )
    }

    internal fun logProgressiveSuccess(text: String, audioBytes: Int) {
        progressiveLog(audioBytes)?.successWithText(text)
    }

    internal fun logProgressiveFailure(message: String, audioBytes: Int) {
        progressiveLog(audioBytes)?.failure(message)
    }

    protected open suspend fun finalizeCombinedProgressiveText(text: String): String = text

    private fun progressiveLog(audioBytes: Int): LocalAsrCallLogger.Session? {
        val startedAt = progressiveStoppedAtMs.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
        val vendor = progressiveVendor
        if (vendor != null) {
            return LocalAsrCallLogger.startInference(
                prefs = prefs,
                vendor = vendor,
                source = "file",
                audioBytes = audioBytes,
                sampleRate = sampleRate,
                startedMs = startedAt
            )
        }
        val context = progressiveLogContext ?: return null
        return LocalAsrCallLogger.startProviderInference(
            prefs = prefs,
            context = context,
            source = "file",
            audioBytes = audioBytes,
            sampleRate = sampleRate,
            startedMs = startedAt
        )
    }

    private fun segmentBytes(segment: RecordedSegment): Int = when (segment) {
        is RecordedSegment.Pcm -> segment.pcm.size
        is RecordedSegment.Encoded -> segment.audio.bytes.size
    }

    private fun logCallLatency(event: String, data: Map<String, Any?> = emptyMap()) {
        AsrCallLatencyProbe.log(event, data)
    }

    private sealed interface RecordedSegment {
        data class Pcm(
            val pcm: ByteArray,
            val segmentIndex: Int = -1,
            val attempt: Int = 0,
            val probabilities: VadProbabilities? = null
        ) : RecordedSegment

        data class Encoded(val audio: UploadAudioData) : RecordedSegment
    }
}
