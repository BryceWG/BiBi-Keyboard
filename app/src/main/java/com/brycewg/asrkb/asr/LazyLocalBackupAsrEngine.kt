// Lazy local backup ASR wrapper; starts the primary engine first and defers local backup work.
package com.brycewg.asrkb.asr

import android.content.Context
import android.media.AudioFormat
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderRequestSource
import com.brycewg.asrkb.asr.provider.buildProviderEngineRequest
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal interface BackupAsrStatusListener {
    fun onBackupAsrLoading(backupVendor: AsrVendor) { /* default no-op */ }

    fun onBackupAsrRecognizing(backupVendor: AsrVendor) { /* default no-op */ }

    fun onBackupAsrLoadingForProvider(backupProviderId: ProviderId) {
        LegacyVendorIdMapper.legacyVendorFor(backupProviderId)?.let { onBackupAsrLoading(it) }
    }

    fun onBackupAsrRecognizingForProvider(backupProviderId: ProviderId) {
        LegacyVendorIdMapper.legacyVendorFor(backupProviderId)?.let { onBackupAsrRecognizing(it) }
    }
}

internal data class LazyLocalBackupAsrEngineHooks(
    val createPrimaryEngine: (StreamingAsrEngine.Listener) -> StreamingAsrEngine?,
    val createBackupEngine: (StreamingAsrEngine.Listener) -> StreamingAsrEngine?,
    val onBackupRequestDuration: ((Long) -> Unit)? = null,
    val preloadBackupVendor: (AsrLocalVendorPreloadRequest) -> Boolean,
    val isBackupReady: () -> Boolean,
    val processBufferedPcm: (ByteArray) -> RecordedAudioVoiceFilter.Result,
    val primaryNetworkGateEvent: () -> AsrBackupArbitrationEvent.PrimaryError? = { null },
    val backupSwitchPlan: (
        audioMs: Long,
        primaryStreaming: Boolean,
        pendingRetryCount: Int
    ) -> BackupSwitchPlan = { _, _, _ ->
        BackupSwitchPlan(
            switchDeadlineMs = 0L,
            usedStaticFallback = true,
            baselineMs = 0L,
            audioLengthAdjustmentMs = 0L,
            primaryModeAdjustmentMs = 0L,
            lazyBackupStartAtMs = 0L,
            lazyEstimatedBackupReadyMs = 0L,
            lazyResidencyFactor = 0.0,
            lazyMinPrimaryWindowMs = 0L
        )
    },
    val residencyManager: LocalBackupResidencyController = NoopLocalBackupResidencyController,
    val localBackupResidency: () -> BackupAsrLocalResidency = { BackupAsrLocalResidency.OnDemand }
)

internal class LazyLocalBackupAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    override val primaryVendor: AsrVendor?,
    override val backupVendor: AsrVendor?,
    private val onPrimaryRequestDuration: ((Long) -> Unit)? = null,
    private val onBackupRequestDuration: ((Long) -> Unit)? = null,
    private val backupRequestDurationHolder: AtomicReference<Long?> = AtomicReference(null),
    private val externalPcmInput: Boolean = false,
    private val modePreferences: AsrEngineModePreferences = prefs.asrEngineModePreferencesSnapshot(),
    private val modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
    private val maxBufferedPcmBytes: Int = defaultMaxBufferedPcmBytes(),
    private val probabilityBuffer: VadProbabilityStream = VadProbabilityStream(context, SAMPLE_RATE),
    private val primarySiliconFlowServiceMode: SiliconFlowServiceMode? = null,
    private val primaryLeg: AsrParallelLeg? = null,
    private val backupLeg: AsrParallelLeg? = null,
    private val providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
    private val providerLanguage: String? = null,
    private val providerSessionId: String? = null,
    private val providerHotwords: List<ProviderHotword> = emptyList(),
    private val providerInputContext: LlmPostProcessor.InputFieldContext? = null,
    private val providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null,
    hooks: LazyLocalBackupAsrEngineHooks? = null
) : BackupAwareAsrEngine,
    ExternalPcmConsumer,
    VadPcmConsumer,
    CancelableAsrEngine,
    AudioFrameSinkOwner,
    SessionAudioSourceOwner,
    ProgressiveRetryStatusOwner {

    private enum class Source { PRIMARY, BACKUP }

    private sealed class Terminal {
        data class Final(val text: String) : Terminal()
        data class Error(val message: String) : Terminal()
    }

    override val backupStrategy: AsrParallelEngineDecision =
        AsrParallelEngineDecision.UseLazyLocalBackup

    private val resolvedPrimaryLeg: AsrParallelLeg = primaryLeg
        ?: legacyParallelLeg(
            primaryVendor ?: error("Missing primary vendor for lazy backup engine"),
            primarySiliconFlowServiceMode
        )

    private val resolvedBackupLeg: AsrParallelLeg = backupLeg
        ?: backupVendor?.let { legacyParallelLeg(it) }
        ?: error("Lazy local backup engine requires a backup leg")

    override val primaryProviderId: String
        get() = resolvedPrimaryLeg.recordId

    override val backupProviderId: String
        get() = resolvedBackupLeg.recordId

    private val providerSessionIdValue: String = providerSessionId ?: UUID.randomUUID().toString()

    internal var forceProviderBatch: Boolean = false

    override val primaryStreamingForSwitchPlan: Boolean
        get() = isPrimaryStreamingForSwitchPlan()

    // 延迟备选在停录后消费整段音频，须保留同一条原始概率记录。
    override val needsVadProbabilities: Boolean = true

    override val isRunning: Boolean
        get() = running.get()

    private val running = AtomicBoolean(false)
    override var audioFrameSink: AudioFrameSink? = null
    private val stopRequested = AtomicBoolean(false)
    private val backupTriggered = AtomicBoolean(false)
    private val backupFed = AtomicBoolean(false)
    private val residencySessionFinished = AtomicBoolean(true)
    private val stateLock = Any()
    private var emptyAudioGate = SessionEmptyAudioGate(prefs)
    private val pendingTerminals = linkedMapOf<Source, Terminal>()
    private val audioBytes = AtomicLong(0L)
    private val pcmLock = Any()
    private val pcmBuffer = ByteArrayOutputStream()
    private val externalVadInputLeveler = VadInputLevelerBranch(sampleRate = SAMPLE_RATE)

    @Volatile private var stoppedNotified: Boolean = false

    @Volatile private var startUptimeMs: Long = 0L

    @Volatile private var lastBackupStatus: String? = null

    private val terminalCoordinator = BackupAsrTerminalCoordinator(
        onFinal = ::deliverFinalFromCoordinator,
        onError = ::deliverErrorFromCoordinator
    )

    @Volatile private var primaryRequestDurationMs: Long? = null

    @Volatile private var lastFinalDurationMs: Long? = null

    @Volatile private var lastFinalProcessingMs: Long? = null

    private val resolvedHooks: LazyLocalBackupAsrEngineHooks = hooks ?: buildRealHooks()

    override fun lastFinalRequestDurationMs(): Long? = lastFinalDurationMs

    override fun lastFinalProcessingDurationMs(): Long? = lastFinalProcessingMs

    private var audioJob: Job? = null
    private var emptyAudioCheckJob: Job? = null
    private var backupStartJob: Job? = null
    private var switchDeadlineJob: Job? = null
    private var primaryEngine: StreamingAsrEngine? = null
    private var backupEngine: StreamingAsrEngine? = null
    private var primaryConsumer: ExternalPcmConsumer? = null
    private var backupConsumer: ExternalPcmConsumer? = null

    override val sessionAudioStore: SessionAudioSegmentStore?
        get() = (primaryEngine as? SessionAudioSourceOwner)?.sessionAudioStore

    override fun peekPendingRetryCount(): Int = maxOf(
        (primaryEngine as? ProgressiveRetryStatusOwner)?.peekPendingRetryCount() ?: 0,
        (backupEngine as? ProgressiveRetryStatusOwner)?.peekPendingRetryCount() ?: 0
    )

    private val primaryListener = EngineListener(Source.PRIMARY)
    private val backupListener = EngineListener(Source.BACKUP)

    override fun wasLastResultFromBackup(): Boolean = terminalCoordinator.wasLastResultFromBackup()

    override fun start() {
        if (!running.compareAndSet(false, true)) return

        emptyAudioCheckJob?.cancel()
        emptyAudioCheckJob = null
        probabilityBuffer.reset()
        emptyAudioGate = SessionEmptyAudioGate(prefs)
        pendingTerminals.clear()
        stopRequested.set(false)
        backupTriggered.set(false)
        backupFed.set(false)
        residencySessionFinished.set(false)
        resolvedHooks.residencyManager.onSessionStarted()
        stoppedNotified = false
        lastBackupStatus = null
        audioBytes.set(0L)
        primaryRequestDurationMs = null
        backupRequestDurationHolder.set(null)
        lastFinalDurationMs = null
        lastFinalProcessingMs = null
        externalVadInputLeveler.reset()
        synchronized(pcmLock) {
            pcmBuffer.reset()
        }
        cancelBackupPlanJobs()

        startUptimeMs = try {
            SystemClock.uptimeMillis()
        } catch (_: Throwable) {
            0L
        }

        val networkGateEvent = resolvedHooks.primaryNetworkGateEvent()
        primaryEngine = if (networkGateEvent == null) {
            resolvedHooks.createPrimaryEngine(primaryListener)
        } else {
            null
        }
        (primaryEngine as? SessionEmptyAudioConsumer)?.emptyAudioHandledBySession = true
        primaryConsumer = primaryEngine as? ExternalPcmConsumer
        terminalCoordinator.reset(
            hasPrimary = primaryEngine != null || networkGateEvent != null,
            hasBackup = true
        )

        if (networkGateEvent != null) {
            onPrimarySuspicious(networkGateEvent)
        } else if (primaryEngine == null) {
            triggerBackup("primary_unavailable")
        } else {
            try {
                primaryEngine?.start()
            } catch (t: Throwable) {
                Log.e(TAG, "primary start failed", t)
                onPrimaryImmediateFailure(t.message ?: "primary start failed", "primary_start_failed")
            }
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
                        cleanupAfterTerminal()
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
        stopPrimaryEngine()
        scheduleBackupSwitchPlan()
        maybeFeedBackupIfReady()
    }

    private fun stopPrimaryEngine() {
        try {
            primaryEngine?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "primary stop failed", t)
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
        cancelBackupPlanJobs()
        synchronized(pcmLock) {
            pcmBuffer.reset()
        }
        cancelOrStopEngine(primaryEngine, "primary")
        cancelOrStopEngine(backupEngine, "backup")
        primaryEngine = null
        backupEngine = null
        primaryConsumer = null
        backupConsumer = null
        finishResidencySession()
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
        synchronized(stateLock) {
            if (!running.get() || stopRequested.get() || terminalCoordinator.terminalDelivered) return
            val analysis = probabilityBuffer.append(pcm, probabilities)
            if (appendPcmToPrimaryAndBuffer(pcm, sourceLabel = "externalPcmInput", analysis)) {
                notifyStoppedIfNeeded()
                stop()
            }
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
                val message = context.getString(R.string.error_record_permission_denied)
                fatalCaptureError(message)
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
                    val (probabilities, capReached) = synchronized(stateLock) {
                        if (!running.get() || stopRequested.get() || terminalCoordinator.terminalDelivered) return@collect
                        val probabilities = probabilityBuffer.append(chunk)
                        probabilities to appendPcmToPrimaryAndBuffer(chunk, sourceLabel = "capture", probabilities)
                    }
                    if (capReached) {
                        notifyStoppedIfNeeded()
                        stop()
                        return@collect
                    }

                    if (!pcmCaptureEnd.isStopping && maxDurationLimiter.acceptPcm(chunk.size)) {
                        notifyStoppedIfNeeded()
                        stop()
                        return@collect
                    }

                    if (!pcmCaptureEnd.isStopping && vadDetector?.accept(probabilities) == true) {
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
                    onTerminal(
                        Source.PRIMARY,
                        Terminal.Error(context.getString(R.string.error_audio_error, t.message ?: ""))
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

    private fun appendPcmToPrimaryAndBuffer(pcm: ByteArray, sourceLabel: String, probabilities: VadProbabilities): Boolean = synchronized(stateLock) {
        if (!running.get() || stopRequested.get() || terminalCoordinator.terminalDelivered) return@synchronized false
        try {
            synchronized(pcmLock) {
                val remaining = (maxBufferedPcmBytes - pcmBuffer.size()).coerceAtLeast(0)
                val allowed = minOf(pcm.size, remaining)
                if (allowed > 0) {
                    pcmBuffer.write(pcm, 0, allowed)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "buffer PCM failed ($sourceLabel)", t)
        }
        val capReached = maxBufferedPcmBytes > 0 &&
            synchronized(pcmLock) {
                pcmBuffer.size() >= maxBufferedPcmBytes
            }

        emptyAudioGate.record(pcm)
        try {
            primaryConsumer?.appendPcmWithVad(pcm, SAMPLE_RATE, CHANNELS, probabilities)
        } catch (t: Throwable) {
            Log.w(TAG, "primary appendPcm failed ($sourceLabel)", t)
        }
        capReached
    }

    private fun processedBufferedPcmOrError(): RecordedAudioVoiceFilter.Result? {
        val pcm = synchronized(pcmLock) {
            pcmBuffer.toByteArray()
        }
        if (pcm.isEmpty()) return null
        val processed = resolvedHooks.processBufferedPcm(pcm)
        if (processed.droppedAsEmptyAudio) {
            skipEmptySession()
            return null
        }
        return processed
    }

    private fun triggerBackup(reason: String) {
        val shouldStart = synchronized(stateLock) {
            !terminalCoordinator.terminalDelivered && backupTriggered.compareAndSet(false, true)
        }
        if (!shouldStart) return
        Log.d(
            TAG,
            "Trigger lazy local backup: reason=$reason provider=${resolvedBackupLeg.recordId} vendor=$backupVendor"
        )
        notifyBackupLoading()
        var backupLoadStartUptimeMs = 0L
        var backupLoadRecorded = false
        val request = AsrLocalVendorPreloadRequest.create(
            context = context,
            prefs = prefs,
            onLoadStart = {
                backupLoadStartUptimeMs = safeUptimeMillis()
                notifyBackupLoading()
            },
            onLoadDone = {
                if (!terminalCoordinator.terminalDelivered) {
                    if (!backupLoadRecorded) {
                        backupLoadRecorded = true
                        recordBackupLoadDuration(backupLoadStartUptimeMs)
                    }
                    notifyBackupRecognizing()
                    maybeFeedBackupIfReady(forceReady = true)
                }
            },
            suppressToastOnStart = true,
            forImmediateUse = true
        )
        val accepted = synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) {
                false
            } else {
                try {
                    resolvedHooks.preloadBackupVendor(request)
                } catch (t: Throwable) {
                    Log.e(TAG, "backup preload failed", t)
                    false
                }
            }
        }
        if (!accepted) {
            onTerminal(Source.BACKUP, Terminal.Error("backup preload failed"))
            return
        }
        resolvedHooks.residencyManager.onBackupUsed(
            primaryProviderId = resolvedPrimaryLeg.recordId,
            primaryVendor = primaryVendor,
            mode = resolvedHooks.localBackupResidency()
        )
        if (resolvedHooks.isBackupReady()) {
            if (!backupLoadRecorded) {
                backupLoadRecorded = true
                recordBackupLoadDuration(backupLoadStartUptimeMs)
            }
            notifyBackupRecognizing()
            maybeFeedBackupIfReady(forceReady = true)
        }
    }

    private fun recordBackupLoadDuration(startUptimeMs: Long) {
        if (startUptimeMs <= 0L) return
        val doneUptimeMs = safeUptimeMillis()
        if (doneUptimeMs < startUptimeMs) return
        try {
            prefs.recordAsrRuntimeLoad(
                vendorId = resolvedBackupLeg.recordId,
                loadMs = (doneUptimeMs - startUptimeMs).coerceAtLeast(1L)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "record backup load duration failed", t)
        }
    }

    private fun safeUptimeMillis(): Long = try {
        SystemClock.uptimeMillis()
    } catch (_: Throwable) {
        0L
    }

    private fun maybeFeedBackupIfReady(forceReady: Boolean = false) {
        if (terminalCoordinator.terminalDelivered) return
        if (!stopRequested.get()) return
        if (synchronized(stateLock) { emptyAudioGate.awaitingDecision }) return
        if (!backupTriggered.get()) return
        if (!backupFed.compareAndSet(false, true)) return
        val ready = forceReady || resolvedHooks.isBackupReady()
        if (!ready) {
            backupFed.set(false)
            return
        }

        val processed = processedBufferedPcmOrError()
        if (processed == null) {
            backupFed.set(false)
            return
        }
        val engine = try {
            resolvedHooks.createBackupEngine(backupListener)
        } catch (t: Throwable) {
            Log.e(TAG, "backup create failed", t)
            null
        }
        if (engine == null) {
            onTerminal(Source.BACKUP, Terminal.Error("backup engine unavailable"))
            return
        }
        (engine as? SessionEmptyAudioConsumer)?.emptyAudioHandledBySession = true
        backupEngine = engine
        backupConsumer = engine as? ExternalPcmConsumer
        notifyBackupRecognizing()
        try {
            engine.start()
            backupConsumer?.appendPcmWithVad(processed.pcm, SAMPLE_RATE, CHANNELS, processed.probabilities)
            engine.stop()
        } catch (t: Throwable) {
            Log.e(TAG, "backup recognize failed", t)
            onTerminal(Source.BACKUP, Terminal.Error(t.message ?: "backup recognize failed"))
        }
    }

    private fun scheduleBackupSwitchPlan() {
        if (terminalCoordinator.terminalDelivered) return
        cancelBackupPlanJobs()
        val plan = resolvedHooks.backupSwitchPlan(
            audioMsFromBytes(audioBytes.get()),
            isPrimaryStreamingForSwitchPlan(),
            (primaryEngine as? ProgressiveRetryStatusOwner)?.peekPendingRetryCount() ?: 0
        )
        val backupStartAtMs = plan.lazyBackupStartAtMs ?: plan.switchDeadlineMs
        if (!backupTriggered.get()) {
            backupStartJob = scope.launch {
                delay(backupStartAtMs.coerceAtLeast(0L))
                if (terminalCoordinator.terminalDelivered) return@launch
                triggerBackup("backup_start_plan")
            }
        }
        switchDeadlineJob = scope.launch {
            delay(plan.switchDeadlineMs.coerceAtLeast(0L))
            if (terminalCoordinator.terminalDelivered) return@launch
            synchronized(stateLock) {
                if (!terminalCoordinator.terminalDelivered) {
                    terminalCoordinator.dispatch(AsrBackupArbitrationEvent.SwitchDeadlineReached)
                }
            }
        }
    }

    private fun isPrimaryStreamingForSwitchPlan(): Boolean = primaryConsumer !is GenericPushFileAsrAdapter

    private fun onPrimarySuspicious(event: AsrBackupArbitrationEvent.PrimaryError) {
        synchronized(stateLock) {
            terminalCoordinator.dispatch(event)
        }
        triggerBackup("primary_immediate_error")
    }

    private fun onPrimaryImmediateFailure(message: String, reason: String) {
        val shouldStop = synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) return
            terminalCoordinator.dispatch(
                AsrBackupArbitrationEvent.PrimaryError(
                    message = message,
                    strategy = AsrPrimaryErrorStrategy.ImmediateFailover
                )
            )
            terminalCoordinator.terminalDelivered
        }
        triggerBackup(reason)
        if (shouldStop) cleanupAfterTerminal()
    }

    private fun fatalCaptureError(message: String) {
        val shouldStop = synchronized(stateLock) {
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
        if (shouldStop) cleanupAfterTerminal()
    }

    private fun onTerminal(source: Source, terminal: Terminal) {
        if (terminal is Terminal.Error &&
            AsrErrorMessageMapper.classify(context, terminal.message) == AsrFailReasonCodes.EMPTY_AUDIO_SKIPPED
        ) {
            skipEmptySession()
            return
        }
        val shouldStop = synchronized(stateLock) {
            if (terminalCoordinator.terminalDelivered) return
            if (terminal is Terminal.Final) emptyAudioGate.markResult(terminal.text)
            val event = terminal.toArbitrationEvent(source)
            if (emptyAudioGate.awaitingDecision && (terminal is Terminal.Final || event is AsrBackupArbitrationEvent.PrimaryFinal)) {
                pendingTerminals[source] = terminal
                return
            }
            terminalCoordinator.dispatch(event)
            if (!emptyAudioGate.awaitingDecision) drainPendingTerminals()
            if (source == Source.PRIMARY && terminal.shouldTriggerBackup()) {
                triggerBackup("primary_terminal")
            }
            terminalCoordinator.terminalDelivered
        }
        if (shouldStop) cleanupAfterTerminal()
    }

    private fun Terminal.shouldTriggerBackup(): Boolean = when (this) {
        is Terminal.Final -> false
        is Terminal.Error ->
            AsrPrimaryErrorClassifier.classifyMessage(message) ==
                AsrPrimaryErrorStrategy.ImmediateFailover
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
            backupRequestDurationHolder.get()
        } else {
            primaryRequestDurationMs
        }
        val sourceEngine = if (fromBackup) backupEngine else primaryEngine
        lastFinalProcessingMs = processingDurationMs
        lastFinalDurationMs = resolveMeasuredRequestDurationMsOrCallback(sourceEngine, processingDurationMs)
        if (fromBackup) {
            processingDurationMs?.let { onBackupRequestDuration?.invoke(it) }
        }
        cancelBackupPlanJobs()
        try {
            listener.onFinal(text)
        } catch (t: Throwable) {
            Log.e(TAG, "notify final failed", t)
        }
    }

    private fun deliverErrorFromCoordinator(message: String) {
        cancelBackupPlanJobs()
        notifyError(message)
    }

    private fun notifyError(message: String) {
        try {
            listener.onError(message)
        } catch (t: Throwable) {
            Log.e(TAG, "notify error failed", t)
        }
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

    private fun notifyBackupLoading() {
        if (lastBackupStatus == "loading") return
        lastBackupStatus = "loading"
        try {
            (listener as? BackupAsrStatusListener)?.onBackupAsrLoadingForProvider(resolvedBackupLeg.providerId)
        } catch (t: Throwable) {
            Log.w(TAG, "notify backup loading failed", t)
        }
    }

    private fun notifyBackupRecognizing() {
        if (lastBackupStatus == "recognizing") return
        lastBackupStatus = "recognizing"
        try {
            (listener as? BackupAsrStatusListener)?.onBackupAsrRecognizingForProvider(resolvedBackupLeg.providerId)
        } catch (t: Throwable) {
            Log.w(TAG, "notify backup recognizing failed", t)
        }
    }

    private fun cleanupAfterTerminal() {
        stopRequested.set(true)
        running.set(false)
        synchronized(stateLock) {
            emptyAudioGate.clear()
            pendingTerminals.clear()
        }
        if (externalPcmInput) probabilityBuffer.release()
        cancelBackupPlanJobs()
        try {
            audioJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel audio job failed in cleanupAfterTerminal", t)
        } finally {
            audioJob = null
        }
        cancelOrStopEngine(primaryEngine, "primary")
        cancelOrStopEngine(backupEngine, "backup")
        finishResidencySession()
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
        cleanupAfterTerminal()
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

    private fun cancelBackupPlanJobs() {
        try {
            backupStartJob?.cancel()
            switchDeadlineJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "cancel backup switch plan jobs failed", t)
        } finally {
            backupStartJob = null
            switchDeadlineJob = null
        }
    }

    private fun finishResidencySession() {
        if (!residencySessionFinished.compareAndSet(false, true)) return
        resolvedHooks.residencyManager.onSessionFinished(
            primaryProviderId = resolvedPrimaryLeg.recordId,
            primaryVendor = primaryVendor,
            mode = resolvedHooks.localBackupResidency()
        )
    }

    private fun audioMsFromBytes(bytes: Long): Long {
        if (bytes <= 0L) return 0L
        val denom = SAMPLE_RATE.toLong() * CHANNELS.toLong() * 2L
        if (denom <= 0L) return 0L
        return (bytes * 1000L / denom).coerceAtLeast(0L)
    }

    private inner class EngineListener(
        private val source: Source
    ) : StreamingAsrEngine.Listener {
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

        // 子引擎可能在分段失败时提前停止；整场录音的 onStopped 只由外层采集生命周期发出。
        override fun onAmplitude(amplitude: Float) {
            if (source != Source.PRIMARY) return
            try {
                listener.onAmplitude(amplitude)
            } catch (t: Throwable) {
                Log.w(TAG, "notify amplitude failed", t)
            }
        }
    }

    companion object {
        private const val TAG = "LazyLocalBackupAsr"
        private const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val BYTES_PER_SAMPLE = 2
        private const val CHUNK_MS = 200

        private fun defaultMaxBufferedPcmBytes(): Int {
            val bytes = SAMPLE_RATE.toLong() *
                CHANNELS.toLong() *
                BYTES_PER_SAMPLE.toLong() *
                Prefs.RECORDING_MAX_DURATION_MAX_MS.toLong() /
                1_000L
            return bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    private fun buildRealHooks(): LazyLocalBackupAsrEngineHooks {
        val pushPcmFactory = AsrPushPcmEngineFactory()
        val primaryDurationCallback: (Long) -> Unit = { ms ->
            if (!terminalCoordinator.terminalDelivered) {
                primaryRequestDurationMs = ms
                onPrimaryRequestDuration?.invoke(ms)
            }
        }
        return LazyLocalBackupAsrEngineHooks(
            onBackupRequestDuration = onBackupRequestDuration,
            createPrimaryEngine = primaryEngine@{ engineListener ->
                val leg = resolvedPrimaryLeg
                val vendor = leg.vendor
                if (vendor != null) {
                    return@primaryEngine pushPcmFactory.createOrNull(
                        context = context,
                        scope = scope,
                        prefs = prefs,
                        listener = engineListener,
                        vendor = vendor,
                        invocationMode = AsrEngineInvocationMode.ParallelPrimary,
                        preferences = modePreferences,
                        source = AsrEngineConstructionSource.App,
                        onRequestDuration = primaryDurationCallback,
                        applyAudioPreprocess = true,
                        modelOverride = modelOverride,
                        siliconFlowServiceModeOverride = leg.siliconFlowServiceMode
                    )
                }
                val provider = leg.provider ?: return@primaryEngine null
                if (leg.providerId != provider.descriptor.id) return@primaryEngine null
                val request = buildProviderEngineRequest(
                    providerId = leg.providerId,
                    context = context,
                    scope = scope,
                    listener = engineListener,
                    source = providerRequestSource,
                    sessionId = providerSessionIdValue,
                    language = providerLanguage,
                    hotwords = providerHotwords,
                    onRequestDuration = primaryDurationCallback,
                    modelOverride = modelOverride.providerModelOverrideFor(leg.providerId),
                    isBackup = false,
                    externalPcm = true,
                    applyAudioPreprocess = true,
                    forceBatch = forceProviderBatch,
                    inputContext = providerInputContext,
                    deferredInputContext = providerDeferredInputContext
                )
                try {
                    pushPcmFactory.createOrNull(request, provider)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to construct provider primary engine ${leg.providerId}", t)
                    null
                }
            },
            createBackupEngine = backupEngine@{ engineListener ->
                val leg = resolvedBackupLeg
                val vendor = leg.vendor
                if (vendor != null) {
                    return@backupEngine pushPcmFactory.createOrNull(
                        context = context,
                        scope = scope,
                        prefs = prefs,
                        listener = engineListener,
                        vendor = vendor,
                        invocationMode = AsrEngineInvocationMode.ParallelBackup,
                        preferences = modePreferences,
                        source = AsrEngineConstructionSource.App,
                        onRequestDuration = { ms ->
                            if (!terminalCoordinator.terminalDelivered) {
                                backupRequestDurationHolder.set(ms)
                            }
                        },
                        applyAudioPreprocess = false,
                        modelOverride = modelOverride
                    )
                }
                val provider = leg.provider ?: return@backupEngine null
                if (leg.providerId != provider.descriptor.id) return@backupEngine null
                val request = buildProviderEngineRequest(
                    providerId = leg.providerId,
                    context = context,
                    scope = scope,
                    listener = engineListener,
                    source = providerRequestSource,
                    sessionId = providerSessionIdValue,
                    language = providerLanguage,
                    hotwords = providerHotwords,
                    onRequestDuration = { ms ->
                        if (!terminalCoordinator.terminalDelivered) {
                            backupRequestDurationHolder.set(ms)
                        }
                    },
                    modelOverride = modelOverride.providerModelOverrideFor(leg.providerId),
                    isBackup = true,
                    externalPcm = true,
                    applyAudioPreprocess = false,
                    forceBatch = true,
                    inputContext = providerInputContext,
                    deferredInputContext = providerDeferredInputContext
                )
                try {
                    pushPcmFactory.createOrNull(request, provider)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to construct provider backup engine ${leg.providerId}", t)
                    null
                }
            },
            preloadBackupVendor = { request ->
                AsrLocalVendorLifecycles.preload(resolvedBackupLeg.providerId, request)
            },
            isBackupReady = {
                AsrLocalVendorLifecycles.isReady(resolvedBackupLeg.providerId)
            },
            processBufferedPcm = { pcm ->
                // 备用引擎在停录后一次性接收整段缓冲，人声过滤在这里完成。
                // backup adapter 以 applyAudioPreprocess=false 构造，避免重复处理。
                RecordedAudioVoiceFilter.processIfEnabled(
                    context = context,
                    prefs = prefs,
                    pcm = pcm,
                    sampleRate = SAMPLE_RATE,
                    chunkMillis = CHUNK_MS,
                    probabilities = probabilityBuffer.snapshot(0, pcm.size.toLong()),
                    emptyAudioHandledBySession = true
                )
            },
            primaryNetworkGateEvent = {
                AsrPrimaryNetworkGate.preflightEvent(
                    primaryVendor = primaryVendor,
                    networkAvailable = AsrPrimaryNetworkGate.isNetworkAvailable(context),
                    message = context.getString(R.string.asr_error_network_unavailable),
                    primaryIsLocal = resolvedPrimaryLeg.isLocalProvider
                )
            },
            backupSwitchPlan = { audioMs, primaryStreaming, pendingRetryCount ->
                val sensitivityTier = try {
                    prefs.backupAsrTimeoutSensitivity
                } catch (_: Throwable) {
                    1
                }
                AsrTimeoutCalculator.calculateBackupSwitchPlan(
                    audioMs = audioMs,
                    primaryVendor = primaryVendor,
                    primaryStreaming = primaryStreaming,
                    backupStrategy = AsrParallelEngineDecision.UseLazyLocalBackup,
                    primaryStatsSnapshot = prefs.getAsrRuntimeStatsSnapshotOrNull(
                        resolvedPrimaryLeg.recordId,
                        audioMs
                    ),
                    backupStatsSnapshot = prefs.getAsrRuntimeStatsSnapshotOrNull(
                        resolvedBackupLeg.recordId,
                        audioMs
                    ),
                    sensitivityTier = sensitivityTier,
                    pendingRetryCount = pendingRetryCount,
                    primaryProviderId = resolvedPrimaryLeg.providerId
                )
            },
            residencyManager = LocalBackupResidencyManagers.forProvider(resolvedBackupLeg.providerId),
            localBackupResidency = { prefs.backupAsrLocalResidency }
        )
    }
}

internal object NoopLocalBackupResidencyController : LocalBackupResidencyController {
    override fun onSessionStarted() = Unit

    override fun onBackupUsed(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency) = Unit

    override fun onSessionFinished(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency) = Unit
}
