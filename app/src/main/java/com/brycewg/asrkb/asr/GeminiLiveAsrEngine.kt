// Connects microphone capture and external PCM to Gemini streaming transcription.
package com.brycewg.asrkb.asr

import android.content.Context
import android.os.SystemClock
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal class GeminiLiveAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    private val externalPcm: Boolean = false,
    private val onRequestDuration: ((Long) -> Unit)? = null,
    private val nativeVoiceEditSourceText: String? = null
) : StreamingAsrEngine,
    ExternalPcmConsumer,
    CancelableAsrEngine,
    AudioFrameSinkOwner {

    private class Recording {
        val captureEnd = PcmCaptureEnd()
        val audio = Channel<ByteArray>(Channel.UNLIMITED)
        var capture: Job? = null
        var recognition: Job? = null
        val stopTimeMs = AtomicLong(-1)
    }

    private val http = AsrHttpClientProvider.newBuilder()
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var recording: Recording? = null

    override var audioFrameSink: AudioFrameSink? = null

    override val isRunning: Boolean
        get() = recording?.stopTimeMs?.get() == -1L

    @Synchronized
    override fun start() {
        if (recording != null) return
        val key = prefs.gemTranscribeApiKey.trim()
        val model = prefs.getEffectiveGemTranscribeModel()
        if (key.isBlank() || model.isBlank()) {
            val error = if (key.isBlank()) R.string.error_missing_gemini_key else R.string.error_missing_gemini_transcribe_model
            listener.onError(context.getString(error))
            return
        }
        val active = Recording()
        recording = active
        val session = GeminiLiveSession(
            context,
            http,
            key,
            prefs.gemTranscribeEndpoint,
            model,
            prefs.gemTranscribeLanguages.codes,
            prefs.gemTranscribeSmartEnabled,
            sourceText = nativeVoiceEditSourceText
        ) { text ->
            if (recording === active) listener.onPartial(text)
        }
        logDiag("gemini_live_started", mapOf("external_pcm" to externalPcm))
        if (!externalPcm) {
            active.capture = scope.launch(Dispatchers.IO) { capture(active) }
        }
        active.recognition = scope.launch(Dispatchers.IO) {
            val result = try {
                session.run(active.audio.receiveAsFlow())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = sanitizeLiveError(e.message.orEmpty(), key)
                GeminiLiveOutcome.Failure(context.getString(R.string.error_recognize_failed_with_reason, detail), "connection_error")
            }
            deliver(active, result)
        }
    }

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (externalPcm && sampleRate == 16_000 && channels == 1 && pcm.isNotEmpty()) {
            recording?.audio?.trySend(pcm.copyOf())
        }
    }

    override fun stop() {
        val active = recording ?: return
        if (!active.captureEnd.requestStop { finishInput(active) }) finishInput(active)
    }

    @Synchronized
    override fun cancel() {
        val active = recording ?: return
        recording = null
        active.audio.cancel()
        active.capture?.cancel()
        active.recognition?.cancel()
    }

    private fun finishInput(active: Recording) {
        if (recording !== active || !active.stopTimeMs.compareAndSet(-1, SystemClock.elapsedRealtime())) return
        listener.onStopped()
        active.audio.close()
    }

    @Synchronized
    private fun deliver(active: Recording, result: GeminiLiveOutcome) {
        if (recording !== active) return
        recording = null
        active.audio.cancel()
        active.capture?.cancel()
        when (result) {
            is GeminiLiveOutcome.Success -> {
                onRequestDuration?.invoke(SystemClock.elapsedRealtime() - active.stopTimeMs.get())
                logDiag("gemini_live_final", emptyMap())
                listener.onFinal(result.text)
            }
            is GeminiLiveOutcome.Failure -> {
                logDiag("gemini_live_error", mapOf("reason" to result.logReason))
                listener.onError(result.message)
            }
        }
    }

    private suspend fun capture(active: Recording) {
        val capture = AudioCaptureManager(
            context = context,
            sampleRate = ContinuousCaptureAudioSpec.SAMPLE_RATE,
            channelConfig = ContinuousCaptureAudioSpec.CHANNEL_CONFIG,
            audioFormat = ContinuousCaptureAudioSpec.AUDIO_FORMAT,
            chunkMillis = 100,
            audioFrameSinkProvider = { audioFrameSink }
        )
        if (!capture.hasPermission()) {
            captureFailed(active, R.string.error_record_permission_denied, "permission")
            return
        }
        val sampleRate = ContinuousCaptureAudioSpec.SAMPLE_RATE
        val vad = if (isVadAutoStopEnabled(context, prefs)) {
            VadDetector(context, sampleRate, prefs.autoStopSilenceWindowMs, prefs.autoStopSilenceSensitivity)
        } else {
            null
        }
        val limiter = RecordingDurationLimiter.fromPrefs(prefs, sampleRate)
        val leveler = VadInputLevelerBranch(sampleRate = sampleRate)
        try {
            capture.startCapture(active.captureEnd).collect { pcm ->
                if (recording !== active || active.stopTimeMs.get() >= 0) return@collect
                listener.onAmplitude(leveler.process(pcm).stableAmplitude)
                active.audio.trySend(pcm)
                if (!active.captureEnd.isStopping &&
                    (limiter.acceptPcm(pcm.size) || vad?.shouldStop(pcm, pcm.size) == true)
                ) {
                    stop()
                }
            }
            finishInput(active)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            captureFailed(active, R.string.error_audio_error, "capture", e.message.orEmpty())
        } finally {
            vad?.release()
        }
    }

    @Synchronized
    private fun captureFailed(active: Recording, messageRes: Int, reason: String, vararg args: Any) {
        if (recording !== active) return
        active.recognition?.cancel()
        deliver(active, GeminiLiveOutcome.Failure(context.getString(messageRes, *args), reason))
    }

    private fun logDiag(event: String, data: Map<String, Any?>) = DebugLogManager.logBase("asr", event, data)
}
