// Direct-microphone engine adapter for JS batch plugins: capture/VAD -> GenericPushFileAsrAdapter.
package com.brycewg.asrkb.asr.plugin.provider

import android.content.Context
import android.media.AudioFormat
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrCallLatencyProbe
import com.brycewg.asrkb.asr.AudioCaptureManager
import com.brycewg.asrkb.asr.AudioFrameSink
import com.brycewg.asrkb.asr.AudioFrameSinkOwner
import com.brycewg.asrkb.asr.CancelableAsrEngine
import com.brycewg.asrkb.asr.GenericPushFileAsrAdapter
import com.brycewg.asrkb.asr.NonStreamingChunkResultCollector
import com.brycewg.asrkb.asr.PcmCaptureEnd
import com.brycewg.asrkb.asr.ProgressiveRetryStatusOwner
import com.brycewg.asrkb.asr.RecordingDurationLimiter
import com.brycewg.asrkb.asr.SessionAudioSegmentStore
import com.brycewg.asrkb.asr.SessionAudioSourceOwner
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.VadDetector
import com.brycewg.asrkb.asr.VadProbabilityStream
import com.brycewg.asrkb.asr.isVadAutoStopEnabled
import com.brycewg.asrkb.store.Prefs
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val TAG = "JsBatchDirectEngine"
private const val SAMPLE_RATE = 16_000
private const val CHUNK_MILLIS = 200

/**
 * Owns microphone capture and dynamic VAD for a JS batch plugin, then feeds captured PCM into the
 * shared [GenericPushFileAsrAdapter]. The adapter owns segmentation/retry/result collection and
 * closes the plugin recognizer session when its recognition job ends.
 */
internal class JsBatchDirectMicrophoneEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val adapter: GenericPushFileAsrAdapter,
    private val progressiveResults: NonStreamingChunkResultCollector
) : StreamingAsrEngine,
    CancelableAsrEngine,
    AudioFrameSinkOwner,
    SessionAudioSourceOwner,
    ProgressiveRetryStatusOwner {
    private class CaptureSession(val end: PcmCaptureEnd) {
        val canceled = AtomicBoolean(false)
        val stoppedBeforeAttach = AtomicBoolean(false)
    }

    private val lifecycleLock = Any()
    private val running = AtomicBoolean(false)
    private val canceled = AtomicBoolean(false)

    @Volatile
    private var capture: CaptureSession? = null

    @Volatile
    private var captureJob: Job? = null

    override var audioFrameSink: AudioFrameSink? = null

    override val isRunning: Boolean
        get() = running.get()

    override val sessionAudioStore: SessionAudioSegmentStore?
        get() = adapter.sessionAudioStore

    override fun peekPendingRetryCount(): Int = adapter.peekPendingRetryCount()

    override fun start() {
        synchronized(lifecycleLock) {
            if (running.get()) return
            if (captureJob?.isCompleted == false) {
                Log.w(TAG, "start ignored while previous capture is still draining")
                return
            }
            running.set(true)
            canceled.set(false)
            AsrCallLatencyProbe.reset()
            adapter.start()
            if (!adapter.isRunning) {
                running.set(false)
                return
            }
            val session = CaptureSession(PcmCaptureEnd())
            capture = session
            val job = scope.launch(Dispatchers.IO) {
                captureAudio(session)
            }
            captureJob = job
            job.invokeOnCompletion {
                running.set(false)
                synchronized(lifecycleLock) {
                    if (capture === session) capture = null
                    if (!session.canceled.get() && !canceled.get()) {
                        adapter.stop()
                    }
                }
            }
        }
    }

    override fun stop() {
        AsrCallLatencyProbe.markStop(reason = "user_stop", path = "capture")
        if (!running.get()) return
        val session = capture
        if (session == null) {
            running.set(false)
            return
        }
        if (!session.end.requestStop { }) {
            session.stoppedBeforeAttach.set(true)
            running.set(false)
            try {
                captureJob?.cancel()
            } catch (t: Throwable) {
                Log.w(TAG, "cancel capture job on early stop failed", t)
            }
        }
    }

    override fun cancel() {
        canceled.set(true)
        try {
            captureJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel capture job failed", t)
        }
        synchronized(lifecycleLock) {
            val session = capture
            capture = null
            session?.canceled?.set(true)
            if (session != null && !session.end.requestStop { }) {
                session.stoppedBeforeAttach.set(true)
            }
            running.set(false)
            adapter.cancel()
        }
    }

    private suspend fun captureAudio(session: CaptureSession) {
        if (session.stoppedBeforeAttach.get() || session.canceled.get() || canceled.get()) return
        var probabilityStream: VadProbabilityStream? = null
        var vadDetector: VadDetector? = null
        try {
            val audioManager = AudioCaptureManager(
                context = context,
                sampleRate = SAMPLE_RATE,
                channelConfig = AudioFormat.CHANNEL_IN_MONO,
                audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                chunkMillis = CHUNK_MILLIS,
                audioFrameSinkProvider = { audioFrameSink }
            )
            if (!audioManager.hasPermission()) {
                Log.w(TAG, "Missing RECORD_AUDIO permission")
                progressiveResults.failSession(context.getString(R.string.error_record_permission_denied))
                return
            }
            val stream = VadProbabilityStream(context, SAMPLE_RATE)
            probabilityStream = stream
            val detector = if (isVadAutoStopEnabled(context, prefs)) {
                VadDetector(
                    context,
                    SAMPLE_RATE,
                    prefs.autoStopSilenceWindowMs,
                    prefs.autoStopSilenceSensitivity,
                    probabilityStream = stream
                )
            } else {
                null
            }
            vadDetector = detector
            val maxDurationLimiter = RecordingDurationLimiter.fromPrefs(prefs, SAMPLE_RATE)
            audioManager.startCapture(session.end).collect { audioChunk ->
                if (!running.get() || session.canceled.get() || canceled.get()) return@collect
                val probabilities = stream.append(audioChunk)
                adapter.appendPcm(audioChunk, SAMPLE_RATE, 1, probabilities)
                if (session.end.isStopping || session.canceled.get() || canceled.get()) return@collect
                val stopReason = when {
                    detector?.accept(probabilities) == true ->
                        "Silence detected, stopping recording"
                    maxDurationLimiter.acceptPcm(audioChunk.size) ->
                        "Max recording duration reached, stopping recording"
                    else -> null
                }
                if (stopReason != null) {
                    AsrCallLatencyProbe.markStop(reason = "auto_stop", path = "capture")
                    running.set(false)
                    session.end.requestStop { }
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Log.e(TAG, "Audio capture failed", t)
            try {
                progressiveResults.failSession(
                    context.getString(R.string.error_audio_error, t.message ?: "")
                )
            } catch (callbackError: Throwable) {
                Log.e(TAG, "Failed to notify audio error", callbackError)
            }
        } finally {
            try {
                vadDetector?.release()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to release VAD detector", t)
            }
            try {
                probabilityStream?.release()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to release probability stream", t)
            }
        }
    }
}
