package com.brycewg.asrkb.asr

import android.content.Context
import android.media.AudioFormat
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderRequestSource
import com.brycewg.asrkb.asr.provider.buildProviderEngineRequest
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 并行主备 ASR 引擎：
 * - 录音只采集一次（AudioCaptureManager）
 * - 同步推送 PCM 给主用与备用两个引擎（均以 externalPcmMode/Push-PCM 方式构建）
 * - 以“主用是否在阈值内产生终止事件（onFinal/onError）”作为切换依据：
 *   - 主用先给出 onFinal：直接采用主用，即使结果为空
 *   - 主用超时或失败（onError）：尝试采用备用结果
 */
class ParallelAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    override val primaryVendor: AsrVendor?,
    override val backupVendor: AsrVendor?,
    private val onPrimaryRequestDuration: ((Long) -> Unit)? = null,
    private val onBackupRequestDuration: ((Long) -> Unit)? = null,
    private val externalPcmInput: Boolean = false
) : StreamingAsrEngine,
    BackupAwareAsrEngine,
    ExternalPcmConsumer,
    VadPcmConsumer,
    CancelableAsrEngine,
    AudioFrameSinkOwner,
    SessionAudioSourceOwner,
    ProgressiveRetryStatusOwner {

    private var primaryLegOverride: AsrParallelLeg? = null
    private var backupLegOverride: AsrParallelLeg? = null
    private var providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP
    private var providerLanguage: String? = null
    private var providerSessionId: String = UUID.randomUUID().toString()
    private var providerHotwords: List<ProviderHotword> = emptyList()
    private var providerInputContext: LlmPostProcessor.InputFieldContext? = null
    private var providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null

    internal constructor(
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        primaryLeg: AsrParallelLeg,
        backupLeg: AsrParallelLeg,
        onPrimaryRequestDuration: ((Long) -> Unit)?,
        onBackupRequestDuration: ((Long) -> Unit)?,
        externalPcmInput: Boolean,
        providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
        providerLanguage: String? = null,
        providerSessionId: String? = null,
        providerHotwords: List<ProviderHotword> = emptyList(),
        providerInputContext: LlmPostProcessor.InputFieldContext? = null,
        providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
    ) : this(
        context = context,
        scope = scope,
        prefs = prefs,
        listener = listener,
        primaryVendor = primaryLeg.vendor,
        backupVendor = backupLeg.vendor,
        onPrimaryRequestDuration = onPrimaryRequestDuration,
        onBackupRequestDuration = onBackupRequestDuration,
        externalPcmInput = externalPcmInput
    ) {
        this.primaryLegOverride = primaryLeg
        this.backupLegOverride = backupLeg
        this.providerRequestSource = providerRequestSource
        this.providerLanguage = providerLanguage
        if (providerSessionId != null) this.providerSessionId = providerSessionId
        this.providerHotwords = providerHotwords
        this.providerInputContext = providerInputContext
        this.providerDeferredInputContext = providerDeferredInputContext
    }

    override val primaryProviderId: String
        get() = resolvedPrimaryLeg().recordId

    override val backupProviderId: String
        get() = resolvedBackupLeg().recordId

    private fun resolvedPrimaryLeg(): AsrParallelLeg = primaryLegOverride
        ?: legacyParallelLeg(primaryVendor ?: error("Missing primary vendor for parallel engine"))

    private fun resolvedBackupLeg(): AsrParallelLeg = backupLegOverride
        ?: legacyParallelLeg(backupVendor ?: error("Missing backup vendor for parallel engine"))

    companion object {
        private const val TAG = "ParallelAsrEngine"
        private const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val CHUNK_MS = 200
    }

    private enum class Source { PRIMARY, BACKUP }

    private sealed class Terminal {
        data class Final(val text: String) : Terminal()
        data class Error(val message: String) : Terminal()
    }

    override val needsVadProbabilities: Boolean
        get() = (primaryConsumer as? VadPcmConsumer)?.needsVadProbabilities == true ||
            (backupConsumer as? VadPcmConsumer)?.needsVadProbabilities == true

    override val isRunning: Boolean
        get() = running.get()

    private val running = AtomicBoolean(false)
    private val probabilityBuffer = VadProbabilityStream(context, SAMPLE_RATE)
    override var audioFrameSink: AudioFrameSink? = null
    internal var modePreferencesOverride: AsrEngineModePreferences? = null
    internal var modelOverride: AsrRequestModelOverride = AsrRequestModelOverride()
    internal var forceProviderBatch: Boolean = false
    private val modePreferences: AsrEngineModePreferences
        get() = modePreferencesOverride ?: prefs.asrEngineModePreferencesSnapshot()
    private val stopRequested = AtomicBoolean(false)

    private val stateLock = Any()
    private var emptyAudioGate = SessionEmptyAudioGate(prefs)
    private val pendingTerminals = linkedMapOf<Source, Terminal>()

    private var audioJob: Job? = null
    private var emptyAudioCheckJob: Job? = null
    private var switchDeadlineJob: Job? = null

    @Volatile private var startUptimeMs: Long = 0L
    private val audioBytes = AtomicLong(0L)

    @Volatile private var stoppedNotified: Boolean = false

    private val terminalCoordinator = BackupAsrTerminalCoordinator(
        onFinal = ::deliverFinalFromCoordinator,
        onError = ::deliverErrorFromCoordinator
    )

    override val backupStrategy: AsrParallelEngineDecision =
        AsrParallelEngineDecision.UseParallel

    override val primaryStreamingForSwitchPlan: Boolean
        get() = isPrimaryNativeOrLocalStreamForSwitch()

    override fun wasLastResultFromBackup(): Boolean = terminalCoordinator.wasLastResultFromBackup()

    private val primaryListener = EngineListener(Source.PRIMARY, forwardLocalModelUi = true)
    private val backupListener = EngineListener(Source.BACKUP, forwardLocalModelUi = false)

    private var primaryEngine: StreamingAsrEngine? = null
    private var backupEngine: StreamingAsrEngine? = null

    @Volatile private var primaryRequestDurationMs: Long? = null

    @Volatile private var backupRequestDurationMs: Long? = null

    @Volatile private var lastFinalDurationMs: Long? = null

    @Volatile private var lastFinalProcessingMs: Long? = null

    override fun lastFinalRequestDurationMs(): Long? = lastFinalDurationMs

    override fun lastFinalProcessingDurationMs(): Long? = lastFinalProcessingMs

    private var primaryConsumer: ExternalPcmConsumer? = null
    private var backupConsumer: ExternalPcmConsumer? = null
    private val pushPcmEngineFactory = AsrPushPcmEngineFactory()
    private val externalVadInputLeveler = VadInputLevelerBranch(sampleRate = SAMPLE_RATE)

    override val sessionAudioStore: SessionAudioSegmentStore?
        get() = (primaryEngine as? SessionAudioSourceOwner)?.sessionAudioStore

    override fun peekPendingRetryCount(): Int = maxOf(
        (primaryEngine as? ProgressiveRetryStatusOwner)?.peekPendingRetryCount() ?: 0,
        (backupEngine as? ProgressiveRetryStatusOwner)?.peekPendingRetryCount() ?: 0
    )

    override fun start() {
        if (!running.compareAndSet(false, true)) return

        emptyAudioCheckJob?.cancel()
        emptyAudioCheckJob = null
        probabilityBuffer.reset()
        emptyAudioGate = SessionEmptyAudioGate(prefs)
        pendingTerminals.clear()
        stopRequested.set(false)
        stoppedNotified = false
        audioBytes.set(0L)
        primaryRequestDurationMs = null
        backupRequestDurationMs = null
        lastFinalDurationMs = null
        lastFinalProcessingMs = null
        externalVadInputLeveler.reset()
        switchDeadlineJob?.cancel()
        switchDeadlineJob = null

        startUptimeMs = try {
            SystemClock.uptimeMillis()
        } catch (_: Throwable) {
            0L
        }

        val primaryLeg = resolvedPrimaryLeg()
        val backupLeg = resolvedBackupLeg()
        val sessionId = providerSessionId
        val primaryNetworkGateEvent = AsrPrimaryNetworkGate.preflightEvent(
            primaryVendor = primaryLeg.vendor,
            networkAvailable = AsrPrimaryNetworkGate.isNetworkAvailable(context),
            message = context.getString(R.string.asr_error_network_unavailable),
            primaryIsLocal = primaryLeg.isLocalProvider
        )
        primaryEngine = if (primaryNetworkGateEvent == null) {
            buildPushPcmEngine(
                leg = primaryLeg,
                engineListener = primaryListener,
                invocationMode = AsrEngineInvocationMode.ParallelPrimary,
                onRequestDuration = { ms ->
                    if (!terminalCoordinator.terminalDelivered) {
                        primaryRequestDurationMs = ms
                        onPrimaryRequestDuration?.invoke(ms)
                    }
                },
                applyAudioPreprocess = true,
                sessionId = sessionId
            )
        } else {
            null
        }
        backupEngine = buildPushPcmEngine(
            leg = backupLeg,
            engineListener = backupListener,
            invocationMode = AsrEngineInvocationMode.ParallelBackup,
            onRequestDuration = { ms ->
                if (!terminalCoordinator.terminalDelivered) {
                    backupRequestDurationMs = ms
                }
            },
            applyAudioPreprocess = true,
            sessionId = sessionId
        )
        (primaryEngine as? SessionEmptyAudioConsumer)?.emptyAudioHandledBySession = true
        (backupEngine as? SessionEmptyAudioConsumer)?.emptyAudioHandledBySession = true
        primaryConsumer = primaryEngine as? ExternalPcmConsumer
        backupConsumer = backupEngine as? ExternalPcmConsumer
        terminalCoordinator.reset(
            hasPrimary = primaryEngine != null || primaryNetworkGateEvent != null,
            hasBackup = backupEngine != null
        )

        if (primaryEngine == null && backupEngine == null && primaryNetworkGateEvent == null) {
            running.set(false)
            try {
                listener.onError(
                    context.getString(
                        R.string.error_recognize_failed_with_reason,
                        "No engine available"
                    )
                )
            } catch (t: Throwable) {
                Log.w(TAG, "notify no engine available failed", t)
            }
            return
        }

        if (primaryNetworkGateEvent != null) {
            val deliveredByGate = synchronized(stateLock) {
                if (!terminalCoordinator.terminalDelivered) {
                    terminalCoordinator.dispatch(primaryNetworkGateEvent)
                }
                terminalCoordinator.terminalDelivered
            }
            if (deliveredByGate) {
                cleanupAfterTerminal()
                return
            }
        } else {
            try {
                primaryEngine?.start()
            } catch (t: Throwable) {
                Log.e(TAG, "primary start failed", t)
                onTerminal(Source.PRIMARY, Terminal.Error(t.message ?: "primary start failed"))
            }
        }
        try {
            backupEngine?.start()
        } catch (t: Throwable) {
            Log.e(TAG, "backup start failed", t)
            onTerminal(Source.BACKUP, Terminal.Error(t.message ?: "backup start failed"))
        }

        if (!externalPcmInput) {
            startAudioCapture()
        }
    }

    private val pcmCaptureEnd = PcmCaptureEnd()

    override fun stop() {
        if (!pcmCaptureEnd.requestStop(::stopAfterCapture)) stopAfterCapture()
    }

    private fun stopAfterCapture() {
        val gate = synchronized(stateLock) {
            if (stopRequested.getAndSet(true)) return
            running.set(false)
            emptyAudioGate
        }
        if (!terminalCoordinator.terminalDelivered) notifyStoppedIfNeeded()
        audioJob?.cancel()
        audioJob = null
        if (gate.awaitingDecision && !gate.hasUsableResult) {
            val (pcm, probabilities) = synchronized(stateLock) {
                gate.takeRecording() to probabilityBuffer.snapshot().takeIf { it.sampleCount > 0 }
            }
            emptyAudioCheckJob = scope.launch(Dispatchers.Default) {
                val skip = try {
                    gate.shouldSkip(context, pcm, probabilities)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    synchronized(stateLock) {
                        if (!isActive || gate !== emptyAudioGate || terminalCoordinator.terminalDelivered) return@launch
                        com.brycewg.asrkb.store.debug.DebugLogManager.logError(
                            category = "asr",
                            event = "session_empty_audio_check_failed",
                            data = mapOf("strategy" to backupStrategy.name, "errorType" to e.javaClass.simpleName)
                        )
                        terminalCoordinator.finishWithError(context.getString(R.string.error_audio_error, e.javaClass.simpleName))
                        cleanupAfterTerminal(discardAudio = true)
                    }
                    return@launch
                }
                synchronized(stateLock) {
                    if (!isActive || gate !== emptyAudioGate || terminalCoordinator.terminalDelivered) return@synchronized
                    if (skip && !gate.hasUsableResult) {
                        skipEmptySession()
                    } else {
                        gate.complete()
                        drainPendingTerminals()
                        finishStop()
                    }
                }
            }
        } else {
            synchronized(stateLock) {
                gate.complete()
                drainPendingTerminals()
                finishStop()
            }
        }
    }

    private fun finishStop() {
        if (terminalCoordinator.terminalDelivered) return
        if (externalPcmInput) probabilityBuffer.release()
        stopEngines()
        scheduleSwitchDeadlineIfNeeded()
    }

    private fun stopEngines() {
        try {
            primaryEngine?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "primary stop failed", t)
        }
        try {
            backupEngine?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "backup stop failed", t)
        }
    }

    override fun cancel() {
        emptyAudioCheckJob?.cancel()
        emptyAudioCheckJob = null
        stopRequested.set(true)
        running.set(false)
        synchronized(stateLock) {
            terminalCoordinator.markTerminalDelivered()
            emptyAudioGate.clear()
            pendingTerminals.clear()
        }
        if (externalPcmInput) probabilityBuffer.release()
        try {
            audioJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel audio job failed", t)
        } finally {
            audioJob = null
        }
        try {
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel switch deadline failed", t)
        } finally {
            switchDeadlineJob = null
        }
        cancelOrStopEngine(primaryEngine, "primary")
        cancelOrStopEngine(backupEngine, "backup")
        primaryEngine = null
        backupEngine = null
        primaryConsumer = null
        backupConsumer = null
    }

    private fun skipEmptySession() {
        synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) return
            stopRequested.set(true)
            running.set(false)
            notifyStoppedIfNeeded()
            com.brycewg.asrkb.store.debug.DebugLogManager.logBase(
                category = "asr",
                event = "backup_empty_audio_skipped",
                data = mapOf("strategy" to backupStrategy.name, "audioBytes" to audioBytes.get())
            )
            terminalCoordinator.finishWithError(context.getString(R.string.error_audio_empty_skipped))
        }
        cleanupAfterTerminal(discardAudio = true)
    }

    private fun cancelOrStopEngine(engine: StreamingAsrEngine?, label: String) {
        try {
            val cancelable = engine as? CancelableAsrEngine
            if (cancelable != null) {
                cancelable.cancel()
            } else {
                engine?.stop()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "$label cancel failed", t)
        }
    }

    override suspend fun awaitReady(timeoutMs: Long): Boolean {
        val primaryOk = primaryConsumer?.awaitReady(timeoutMs) ?: true
        val backupOk = backupConsumer?.awaitReady(timeoutMs) ?: true
        return primaryOk && backupOk
    }

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int) = appendExternalFrame(pcm, sampleRate, channels, null)

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int, probabilities: VadProbabilities) = appendExternalFrame(pcm, sampleRate, channels, probabilities)

    private fun appendExternalFrame(pcm: ByteArray, sampleRate: Int, channels: Int, probabilities: VadProbabilities?) {
        if (!externalPcmInput) return
        if (!running.get()) return
        if (terminalCoordinator.terminalDelivered) return
        if (sampleRate != SAMPLE_RATE || channels != CHANNELS) return

        audioBytes.addAndGet(pcm.size.toLong())
        val leveled = externalVadInputLeveler.process(pcm)
        try {
            listener.onAmplitude(leveled.stableAmplitude)
        } catch (t: Throwable) {
            Log.w(TAG, "notify amplitude failed (externalPcmInput)", t)
        }
        appendPcmToConsumers(pcm, sourceLabel = "externalPcmInput", probabilities)
    }

    private fun cleanupAfterTerminal(discardAudio: Boolean = false) {
        stopRequested.set(true)
        running.set(false)
        synchronized(stateLock) {
            emptyAudioGate.clear()
            pendingTerminals.clear()
        }
        if (externalPcmInput) probabilityBuffer.release()
        try {
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel switchDeadlineJob failed in cleanupAfterTerminal", t)
        } finally {
            switchDeadlineJob = null
        }
        try {
            audioJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel audio job failed in cleanupAfterTerminal", t)
        } finally {
            audioJob = null
        }
        if (discardAudio) {
            cancelOrStopEngine(primaryEngine, "primary")
            cancelOrStopEngine(backupEngine, "backup")
        } else {
            stopEngines()
        }
    }

    private fun startAudioCapture() {
        audioJob?.cancel()
        audioJob = scope.launch(Dispatchers.IO) {
            val audioManager = AudioCaptureManager(
                context = context,
                sampleRate = SAMPLE_RATE,
                channelConfig = AudioFormat.CHANNEL_IN_MONO,
                audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                chunkMillis = CHUNK_MS,
                audioFrameSinkProvider = { audioFrameSink }
            )

            if (!audioManager.hasPermission()) {
                Log.e(TAG, "Missing RECORD_AUDIO permission")
                fatalCaptureError(context.getString(R.string.error_record_permission_denied))
                return@launch
            }

            val vadDetector = if (isVadAutoStopEnabled(context, prefs)) {
                try {
                    VadDetector(
                        context,
                        SAMPLE_RATE,
                        prefs.autoStopSilenceWindowMs,
                        prefs.autoStopSilenceSensitivity
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to create VAD detector", t)
                    null
                }
            } else {
                null
            }
            val maxDurationLimiter = RecordingDurationLimiter.fromPrefs(
                prefs = prefs,
                sampleRate = SAMPLE_RATE
            )
            val vadInputLeveler = VadInputLevelerBranch(sampleRate = SAMPLE_RATE)

            try {
                audioManager.startCapture(pcmCaptureEnd).collect { chunk ->
                    if (!isActive || !running.get()) return@collect
                    if (terminalCoordinator.terminalDelivered) return@collect

                    val leveled = vadInputLeveler.process(chunk)

                    try {
                        listener.onAmplitude(leveled.stableAmplitude)
                    } catch (t: Throwable) {
                        Log.w(TAG, "notify amplitude failed", t)
                    }
                    audioBytes.addAndGet(chunk.size.toLong())

                    val probabilities = appendPcmToConsumers(chunk, sourceLabel = "capture")

                    if (!pcmCaptureEnd.isStopping && maxDurationLimiter.acceptPcm(chunk.size)) {
                        Log.d(TAG, "Max recording duration reached, stopping session")
                        notifyStoppedIfNeeded()
                        stop()
                        return@collect
                    }

                    if (!pcmCaptureEnd.isStopping && vadDetector?.accept(checkNotNull(probabilities)) == true) {
                        Log.d(TAG, "VAD silence detected, stopping session")
                        notifyStoppedIfNeeded()
                        stop()
                        return@collect
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) {
                    Log.d(TAG, "Audio capture cancelled: ${t.message}")
                } else {
                    Log.e(TAG, "Audio capture failed", t)
                    fatalCaptureError(
                        context.getString(R.string.error_audio_error, t.message ?: "")
                    )
                }
            } finally {
                try {
                    vadDetector?.release()
                    probabilityBuffer.release()
                } catch (t: Throwable) {
                    Log.w(TAG, "VAD release failed", t)
                }
            }
        }
    }

    private fun fatalCaptureError(message: String) {
        val shouldStopCapture = synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) return
            terminalCoordinator.dispatch(
                AsrBackupArbitrationEvent.PrimaryError(
                    message = message,
                    strategy = AsrPrimaryErrorStrategy.ImmediateFailover
                )
            )
            terminalCoordinator.dispatch(AsrBackupArbitrationEvent.BackupError(message))
            terminalCoordinator.terminalDelivered
        }
        if (shouldStopCapture) {
            cleanupAfterTerminal()
        }
    }

    private fun appendPcmToConsumers(pcm: ByteArray, sourceLabel: String, supplied: VadProbabilities? = null): VadProbabilities? = synchronized(stateLock) {
        if (!running.get() || stopRequested.get() || terminalCoordinator.terminalDelivered) return@synchronized null
        val needsStop = !externalPcmInput && isVadAutoStopEnabled(context, prefs)
        val probabilities = if (supplied != null || needsVadProbabilities || needsStop) probabilityBuffer.append(pcm, supplied) else null
        emptyAudioGate.record(pcm)
        try {
            primaryConsumer?.appendPcmWithVad(pcm, SAMPLE_RATE, CHANNELS, probabilities)
        } catch (t: Throwable) {
            Log.w(TAG, "primary appendPcm failed ($sourceLabel)", t)
        }
        try {
            backupConsumer?.appendPcmWithVad(pcm, SAMPLE_RATE, CHANNELS, probabilities)
        } catch (t: Throwable) {
            Log.w(TAG, "backup appendPcm failed ($sourceLabel)", t)
        }
        probabilities
    }

    private fun notifyStoppedIfNeeded() {
        if (stoppedNotified) return
        stoppedNotified = true
        try {
            listener.onStopped()
        } catch (t: Throwable) {
            Log.w(TAG, "notify onStopped failed", t)
        }
    }

    private fun scheduleSwitchDeadlineIfNeeded() {
        if (primaryEngine == null || backupEngine == null) return
        if (terminalCoordinator.terminalDelivered) return

        val bytesAudioMs = audioMsFromBytes(audioBytes.get())
        val audioMs = if (bytesAudioMs > 0L) {
            bytesAudioMs
        } else {
            val t0 = startUptimeMs
            val t1 = try {
                SystemClock.uptimeMillis()
            } catch (_: Throwable) {
                0L
            }
            if (t0 > 0L && t1 >= t0) (t1 - t0) else 0L
        }

        val sensitivityTier = try {
            prefs.backupAsrTimeoutSensitivity
        } catch (_: Throwable) {
            1
        }
        val primaryLeg = resolvedPrimaryLeg()
        val primaryStreaming = isPrimaryNativeOrLocalStreamForSwitch()
        val switchPlan = AsrTimeoutCalculator.calculateBackupSwitchPlan(
            audioMs = audioMs,
            primaryVendor = primaryLeg.vendor,
            primaryStreaming = primaryStreaming,
            sensitivityTier = sensitivityTier,
            primaryStatsSnapshot = prefs.getAsrRuntimeStatsSnapshotOrNull(
                primaryLeg.recordId,
                audioMs
            ),
            backupStrategy = AsrParallelEngineDecision.UseParallel,
            pendingRetryCount = (primaryEngine as? ProgressiveRetryStatusOwner)
                ?.peekPendingRetryCount() ?: 0,
            primaryProviderId = primaryLeg.providerId
        )
        val switchDeadlineMs = switchPlan.switchDeadlineMs

        try {
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel switchDeadlineJob failed", t)
        }
        switchDeadlineJob = scope.launch {
            val countdownStartMs = try {
                SystemClock.uptimeMillis()
            } catch (_: Throwable) {
                0L
            }
            val readyWaitBudgetMs = switchDeadlineMs.coerceAtMost(LOCAL_MODEL_READY_WAIT_MAX_MS)
            if (primaryLeg.isLocalProvider) {
                val ok = awaitLocalAsrReady(
                    prefs,
                    maxWaitMs = readyWaitBudgetMs,
                    providerId = primaryLeg.providerId
                )
                if (!ok) {
                    Log.w(
                        TAG,
                        "Local model readiness wait timed out; continue countdown within switch deadline"
                    )
                }
                if (terminalCoordinator.terminalDelivered) return@launch
            }
            val elapsedMs = if (countdownStartMs > 0L) {
                val now = try {
                    SystemClock.uptimeMillis()
                } catch (_: Throwable) {
                    countdownStartMs
                }
                if (now >= countdownStartMs) {
                    (now - countdownStartMs).coerceAtLeast(0L)
                } else {
                    0L
                }
            } else {
                0L
            }
            val remainingDelayMs = (switchDeadlineMs - elapsedMs).coerceAtLeast(0L)
            delay(remainingDelayMs)
            synchronized(stateLock) {
                if (terminalCoordinator.terminalDelivered) return@synchronized
                Log.w(
                    TAG,
                    "Switch deadline reached (audioMs=$audioMs, switchDeadlineMs=$switchDeadlineMs, elapsedMs=$elapsedMs)"
                )
                terminalCoordinator.dispatch(AsrBackupArbitrationEvent.SwitchDeadlineReached)
            }
        }
        Log.d(
            TAG,
            "Switch deadline scheduled: audioMs=$audioMs, switchDeadlineMs=$switchDeadlineMs, usedStaticFallback=${switchPlan.usedStaticFallback}, baselineMs=${switchPlan.baselineMs}, audioAdjustmentMs=${switchPlan.audioLengthAdjustmentMs}, modeAdjustmentMs=${switchPlan.primaryModeAdjustmentMs}"
        )
    }

    private fun audioMsFromBytes(bytes: Long): Long {
        if (bytes <= 0L) return 0L
        val denom = SAMPLE_RATE.toLong() * CHANNELS.toLong() * 2L
        if (denom <= 0L) return 0L
        return (bytes * 1000L / denom).coerceAtLeast(0L)
    }

    private fun isPrimaryNativeOrLocalStreamForSwitch(): Boolean = try {
        val vendor = resolvedPrimaryLeg().vendor ?: return false
        when (
            pushPcmEngineFactory.resolvePlan(
                vendor = vendor,
                invocationMode = AsrEngineInvocationMode.ParallelPrimary,
                preferences = modePreferences,
                source = AsrEngineConstructionSource.App
            ).family
        ) {
            AsrPushPcmEngineFamily.NativeStream,
            AsrPushPcmEngineFamily.LocalStream -> true
            AsrPushPcmEngineFamily.FileAdapter,
            AsrPushPcmEngineFamily.PseudoStream -> false
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to resolve primary stream mode for switch deadline", t)
        false
    }

    private fun onTerminal(source: Source, t: Terminal) {
        if (t is Terminal.Error &&
            AsrErrorMessageMapper.classify(context, t.message) == AsrFailReasonCodes.EMPTY_AUDIO_SKIPPED
        ) {
            skipEmptySession()
            return
        }
        val shouldStopCapture = synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) return
            if (t is Terminal.Final) emptyAudioGate.markResult(t.text)
            val event = t.toArbitrationEvent(source)
            if (emptyAudioGate.awaitingDecision && (t is Terminal.Final || event is AsrBackupArbitrationEvent.PrimaryFinal)) {
                pendingTerminals[source] = t
                return
            }
            terminalCoordinator.dispatch(event)
            if (!emptyAudioGate.awaitingDecision) drainPendingTerminals()
            terminalCoordinator.terminalDelivered
        }
        if (shouldStopCapture) {
            cleanupAfterTerminal()
        }
    }

    private fun drainPendingTerminals() {
        val terminals = synchronized(stateLock) { pendingTerminals.toMap().also { pendingTerminals.clear() } }
        terminals.forEach { (source, terminal) -> onTerminal(source, terminal) }
    }

    private fun Terminal.toArbitrationEvent(source: Source): AsrBackupArbitrationEvent = when (source) {
        Source.PRIMARY -> when (this) {
            is Terminal.Final -> AsrBackupArbitrationEvent.PrimaryFinal(text)
            is Terminal.Error ->
                if (AsrErrorMessageMapper.classify(context, message) != AsrFailReasonCodes.EMPTY_AUDIO_SKIPPED &&
                    AsrErrorMessageMapper.isEmptyResult(context, message)
                ) {
                    AsrBackupArbitrationEvent.PrimaryFinal("")
                } else {
                    AsrBackupArbitrationEvent.PrimaryError(message)
                }
        }
        Source.BACKUP -> when (this) {
            is Terminal.Final -> AsrBackupArbitrationEvent.BackupFinal(text)
            is Terminal.Error -> AsrBackupArbitrationEvent.BackupError(message)
        }
    }

    private fun deliverFinalFromCoordinator(
        text: String,
        source: AsrBackupArbitrationSource
    ) {
        val fromBackup = source == AsrBackupArbitrationSource.Backup
        val processingDurationMs = if (fromBackup) {
            backupRequestDurationMs
        } else {
            primaryRequestDurationMs
        }
        val sourceEngine = if (fromBackup) backupEngine else primaryEngine
        lastFinalProcessingMs = processingDurationMs
        lastFinalDurationMs = resolveMeasuredRequestDurationMsOrCallback(sourceEngine, processingDurationMs)
        if (fromBackup) {
            processingDurationMs?.let { onBackupRequestDuration?.invoke(it) }
        }
        try {
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel switchDeadlineJob failed on deliverFinal", t)
        } finally {
            switchDeadlineJob = null
        }
        try {
            listener.onFinal(text)
        } catch (t: Throwable) {
            Log.e(TAG, "notify final failed", t)
        }
    }

    private fun deliverErrorFromCoordinator(message: String) {
        try {
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel switchDeadlineJob failed on deliverError", t)
        } finally {
            switchDeadlineJob = null
        }
        try {
            listener.onError(message)
        } catch (t: Throwable) {
            Log.e(TAG, "notify error failed", t)
        }
    }

    private inner class EngineListener(
        private val source: Source,
        private val forwardLocalModelUi: Boolean
    ) : StreamingAsrEngine.Listener,
        LocalModelLoadUi {

        override fun onFinal(text: String) {
            onTerminal(source, Terminal.Final(text))
        }

        override fun onError(message: String) {
            onTerminal(source, Terminal.Error(message))
        }

        override fun onPartial(text: String) {
            synchronized(stateLock) {
                if (terminalCoordinator.terminalDelivered) return
                emptyAudioGate.markResult(text)
                if (!emptyAudioGate.awaitingDecision) drainPendingTerminals()
                if (terminalCoordinator.terminalDelivered) return
            }
            if (source != Source.PRIMARY) return
            try {
                listener.onPartial(text)
            } catch (t: Throwable) {
                Log.w(TAG, "notify partial failed", t)
            }
        }

        override fun onLocalModelLoadStart() {
            if (!forwardLocalModelUi) return
            val ui = listener as? LocalModelLoadUi ?: return
            try {
                ui.onLocalModelLoadStart()
            } catch (
                t: Throwable
            ) {
                Log.w(TAG, "forward loadStart failed", t)
            }
        }

        override fun onLocalModelLoadDone() {
            if (!forwardLocalModelUi) return
            val ui = listener as? LocalModelLoadUi ?: return
            try {
                ui.onLocalModelLoadDone()
            } catch (
                t: Throwable
            ) {
                Log.w(TAG, "forward loadDone failed", t)
            }
        }
    }

    private fun buildPushPcmEngine(
        leg: AsrParallelLeg,
        engineListener: StreamingAsrEngine.Listener,
        invocationMode: AsrEngineInvocationMode,
        onRequestDuration: ((Long) -> Unit)?,
        applyAudioPreprocess: Boolean,
        sessionId: String
    ): StreamingAsrEngine? {
        val vendor = leg.vendor
        if (vendor == null) {
            val provider = leg.provider ?: return null
            if (leg.providerId != provider.descriptor.id) return null
            val request = buildProviderEngineRequest(
                providerId = leg.providerId,
                context = context,
                scope = scope,
                listener = engineListener,
                source = providerRequestSource,
                sessionId = sessionId,
                language = providerLanguage,
                hotwords = providerHotwords,
                onRequestDuration = onRequestDuration,
                modelOverride = modelOverride.providerModelOverrideFor(leg.providerId),
                isBackup = invocationMode == AsrEngineInvocationMode.ParallelBackup,
                externalPcm = true,
                applyAudioPreprocess = applyAudioPreprocess,
                forceBatch = forceProviderBatch,
                inputContext = providerInputContext,
                deferredInputContext = providerDeferredInputContext
            )
            return try {
                pushPcmEngineFactory.createOrNull(request, provider)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to construct provider Push PCM leg ${leg.providerId}", t)
                null
            }
        }
        if (!hasRequiredVendorConfiguration(vendor, leg.siliconFlowServiceMode)) return null

        return pushPcmEngineFactory.create(
            context = context,
            scope = scope,
            prefs = prefs,
            listener = engineListener,
            vendor = vendor,
            invocationMode = invocationMode,
            preferences = modePreferences,
            source = AsrEngineConstructionSource.App,
            onRequestDuration = onRequestDuration,
            applyAudioPreprocess = applyAudioPreprocess,
            modelOverride = modelOverride,
            siliconFlowServiceModeOverride = leg.siliconFlowServiceMode
        )
    }

    private fun hasRequiredVendorConfiguration(
        vendor: AsrVendor,
        siliconFlowServiceMode: SiliconFlowServiceMode?
    ): Boolean = try {
        if (vendor == AsrVendor.SiliconFlow && siliconFlowServiceMode != null) {
            isSiliconFlowServiceModeConfigured(prefs, siliconFlowServiceMode)
        } else {
            isAsrVendorConfigured(context, prefs, vendor)
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to check vendor configuration for vendor=$vendor", t)
        false
    }
}
