// Unified JS plugin streaming engine plus same-session batch fallback for dual-mode providers.
package com.brycewg.asrkb.asr.plugin.provider

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.ApiLogRecorder
import com.brycewg.asrkb.asr.AsrCallLatencyProbe
import com.brycewg.asrkb.asr.AudioCaptureManager
import com.brycewg.asrkb.asr.AudioFrameSink
import com.brycewg.asrkb.asr.AudioFrameSinkOwner
import com.brycewg.asrkb.asr.CancelableAsrEngine
import com.brycewg.asrkb.asr.ExternalPcmConsumer
import com.brycewg.asrkb.asr.GenericPushFileAsrAdapter
import com.brycewg.asrkb.asr.MeasuredRequestDurationSource
import com.brycewg.asrkb.asr.PcmCaptureEnd
import com.brycewg.asrkb.asr.ProgressiveRetryStatusOwner
import com.brycewg.asrkb.asr.RecordingDurationLimiter
import com.brycewg.asrkb.asr.SessionAudioSegmentStore
import com.brycewg.asrkb.asr.SessionAudioSourceOwner
import com.brycewg.asrkb.asr.SessionEmptyAudioConsumer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.VadDetector
import com.brycewg.asrkb.asr.VadInputLevelerBranch
import com.brycewg.asrkb.asr.VadProbabilityStream
import com.brycewg.asrkb.asr.createNonStreamingChunkResultCollector
import com.brycewg.asrkb.asr.isVadAutoStopEnabled
import com.brycewg.asrkb.asr.plugin.AsrPluginAudioSession
import com.brycewg.asrkb.asr.plugin.JsBatchAsrRecognizer
import com.brycewg.asrkb.asr.plugin.JsPluginBatchPathResolution
import com.brycewg.asrkb.asr.plugin.JsPluginExecutionException
import com.brycewg.asrkb.asr.plugin.JsPluginExecutionSession
import com.brycewg.asrkb.asr.plugin.JsPluginModeResolution
import com.brycewg.asrkb.asr.plugin.JsPluginStreamRunResult
import com.brycewg.asrkb.asr.plugin.JsPluginStreamingRequiredException
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.plugin.bridge.PluginJsHostBridge
import com.brycewg.asrkb.asr.plugin.bridge.PluginStreamCallbacks
import com.brycewg.asrkb.asr.plugin.buildAsrSessionContext
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "JsStreamingAsrEngine"
private const val SAMPLE_RATE = 16_000
private const val CHANNELS = 1

private val HOST_ERROR_DESCRIPTIONS = mapOf(
    "WEBSOCKET_CONNECT_FAILED" to "WebSocket connection failed",
    "UNSUPPORTED_AUDIO_TRANSPORT" to "Audio transport is not supported yet",
    "DOMAIN_NOT_ALLOWED" to "Request host is not allowed by plugin manifest",
    "INVALID_URL" to "Invalid WebSocket URL",
    "INVALID_REQUEST" to "Invalid WebSocket request options",
    "NOT_SUPPORTED" to "WebSocket sendBinaryParts is not supported",
    "INVALID_ARGUMENT" to "Invalid argument",
    "HOST_ERROR" to "Plugin host operation failed",
    "CANCELED" to "WebSocket connection canceled",
    "PLUGIN_CALLBACK_FAILED" to "Plugin callback failed",
    "PLUGIN_EXECUTION_FAILED" to "Plugin execution failed",
    "INVALID_RESPONSE" to "Invalid plugin response",
    "UNSUPPORTED_CAPABILITY" to "Plugin capability is not supported",
    "PLUGIN_TIMEOUT" to "Plugin operation timed out",
    "MODE_NOT_SUPPORTED" to "Plugin resolved mode is not supported by its manifest",
    "INVALID_AUDIO_SPEC" to "Plugin returned an invalid audio spec",
    "TIMEOUT" to "Network request timed out",
    "NETWORK_ERROR" to "Network request failed",
    "INVALID_JSON" to "Response body is not valid JSON"
)

/**
 * Single-session execution engine for streaming and dual-mode JS plugins.
 *
 * The same locked plugin snapshot, active profile, QuickJS execution session, and audio session
 * serve both modes: dual-mode plugins resolve their mode inside that session, and a batch-resolved
 * session reuses it through [JsBatchAsrRecognizer] / [GenericPushFileAsrAdapter]. Direct
 * microphone capture feeds either the host-side raw_binary PCM passthrough (after the plugin's
 * WebSocket starts) or the batch adapter; externally pushed PCM goes through the same feed path.
 * `forceBatch` skips plugin `resolveMode` and requires the manifest's `batch` capability so history
 * file re-recognition can never accidentally start a realtime stream.
 */
internal class JsStreamingAsrEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    private val providerId: ProviderId,
    private val manifest: com.brycewg.asrkb.asr.plugin.AsrPluginManifest,
    private val snapshotLoader: suspend () -> PluginScriptSnapshot,
    private val profileLoader: suspend (Context, ProviderId) -> JsProviderActiveProfile,
    private val environment: JsPluginProviderEnvironment,
    private val request: ProviderEngineRequest,
    private val externalPcmMode: Boolean,
    private val uploadAudioCompressionEnabled: Boolean,
    private val applyAudioPreprocess: Boolean,
    private val forceBatch: Boolean,
    private val onRequestDuration: ((Long) -> Unit)?
) : StreamingAsrEngine,
    CancelableAsrEngine,
    ExternalPcmConsumer,
    AudioFrameSinkOwner,
    SessionAudioSourceOwner,
    ProgressiveRetryStatusOwner,
    MeasuredRequestDurationSource,
    SessionEmptyAudioConsumer {
    private enum class Route {
        Undecided,
        Streaming,
        Batch
    }

    private class SessionRun(val generation: Long) {
        val startedAtMs: Long = SystemClock.elapsedRealtime()
        val captureEnd = PcmCaptureEnd()
        val audioLock = Any()
        val earlyAudio = ArrayDeque<ByteArray>()
        val stopInitiated = AtomicBoolean(false)
        val stopRequested = AtomicBoolean(false)
        val stoppedBeforeAttach = AtomicBoolean(false)
        val canceled = AtomicBoolean(false)
        val terminalDelivered = AtomicBoolean(false)
        val stoppedDelivered = AtomicBoolean(false)
        val finishRequested = AtomicBoolean(false)
        val cleanupScheduled = AtomicBoolean(false)
        val resourcesCleanupStarted = AtomicBoolean(false)
        val audioBytes = AtomicLong(0L)
        val measuredBatchNanos = AtomicLong(0L)
        val stopTimeMs = AtomicLong(-1L)
        val inputLeveler = VadInputLevelerBranch(sampleRate = SAMPLE_RATE)
        val readySignal = CompletableDeferred<Boolean>()

        fun markReady() {
            readySignal.complete(true)
        }

        fun releaseReady() {
            readySignal.complete(false)
        }

        @Volatile
        var route: Route = Route.Undecided

        @Volatile
        var hostBridge: PluginJsHostBridge? = null

        @Volatile
        var executionSession: JsPluginExecutionSession? = null

        @Volatile
        var audioSession: AsrPluginAudioSession? = null

        @Volatile
        var batchAdapter: GenericPushFileAsrAdapter? = null

        @Volatile
        var batchRecognizer: JsBatchAsrRecognizer? = null

        @Volatile
        var captureJob: Job? = null

        @Volatile
        var initJob: Job? = null

        @Volatile
        var streamStarted: Boolean = false
    }

    private data class SessionInputs(
        val snapshot: PluginScriptSnapshot,
        val profile: JsProviderActiveProfile
    )

    private val lifecycleLock = Any()
    private val running = AtomicBoolean(false)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val supportsBatchMode: Boolean = ProviderCapability.BATCH in manifest.capabilities
    private val supportsStreamingMode: Boolean = ProviderCapability.STREAMING in manifest.capabilities

    @Volatile
    private var current: SessionRun? = null

    @Volatile
    private var lastFinalRequestDurationMs: Long? = null

    private var generationCounter: Long = 0L

    override var audioFrameSink: AudioFrameSink? = null

    override var emptyAudioHandledBySession: Boolean = false

    override val isRunning: Boolean
        get() = running.get()

    override val sessionAudioStore: SessionAudioSegmentStore?
        get() = current?.batchAdapter?.sessionAudioStore

    override fun peekPendingRetryCount(): Int = current?.batchAdapter?.peekPendingRetryCount() ?: 0

    override fun measuredRequestDurationMs(): Long? = lastFinalRequestDurationMs?.takeIf { it > 0L }

    override fun start() {
        val run: SessionRun
        synchronized(lifecycleLock) {
            if (running.get()) return
            if (forceBatch && !supportsBatchMode) {
                deliverStartupError(
                    context.getString(R.string.error_recognize_failed_with_reason, "streaming_required")
                )
                return
            }
            if (!externalPcmMode && !hasRecordPermission()) {
                deliverStartupError(context.getString(R.string.error_record_permission_denied))
                return
            }
            lastFinalRequestDurationMs = null
            run = SessionRun(++generationCounter)
            current = run
            running.set(true)
        }
        if (!externalPcmMode) startCapture(run)
        run.initJob = scope.launch(Dispatchers.IO) { initialize(run) }
    }

    override fun stop() {
        val run = current ?: return
        if (!running.get()) return
        AsrCallLatencyProbe.markStop(reason = "user_stop", path = "capture")
        requestStop(run)
    }

    override fun cancel() {
        val run = synchronized(lifecycleLock) {
            val active = current
            current = null
            running.set(false)
            active
        } ?: return
        run.canceled.set(true)
        run.releaseReady()
        run.inputLeveler.finishDebugSession("cancel")
        if (!externalPcmMode) {
            run.captureEnd.requestStop { }
            run.stoppedBeforeAttach.set(true)
        }
        try {
            run.captureJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cancel capture job failed", t)
        }
        try {
            run.executionSession?.requestStreamCancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Request stream cancel failed", t)
        }
        try {
            run.batchAdapter?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cancel batch adapter failed", t)
        }
        try {
            run.initJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cancel init job failed", t)
        }
        scheduleCleanup(run)
    }

    override fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int) {
        val run = current ?: return
        if (!running.get() || run.canceled.get() || pcm.isEmpty()) return
        if (sampleRate != SAMPLE_RATE || channels != CHANNELS) return
        val leveled = run.inputLeveler.process(pcm)
        try {
            listener.onAmplitude(leveled.stableAmplitude)
        } catch (t: Throwable) {
            Log.w(TAG, "Amplitude callback failed", t)
        }
        feedAudio(run, pcm)
    }

    override suspend fun awaitReady(timeoutMs: Long): Boolean {
        val run = current ?: return false
        if (run.canceled.get()) return false
        return try {
            withTimeoutOrNull(timeoutMs) { run.readySignal.await() } ?: false
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    private fun hasRecordPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    private fun deliverStartupError(message: String) {
        try {
            listener.onError(message)
        } catch (t: Throwable) {
            Log.w(TAG, "Startup error callback failed", t)
        }
    }

    private fun startCapture(run: SessionRun) {
        val job = scope.launch(Dispatchers.IO) {
            if (run.stoppedBeforeAttach.get() || run.canceled.get() || current !== run) return@launch
            var probabilityStream: VadProbabilityStream? = null
            var vadDetector: VadDetector? = null
            try {
                val audioManager = AudioCaptureManager(
                    context = context,
                    sampleRate = SAMPLE_RATE,
                    channelConfig = AudioFormat.CHANNEL_IN_MONO,
                    audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                    chunkMillis = manifest.streamFrameMs,
                    audioFrameSinkProvider = { audioFrameSink }
                )
                if (!audioManager.hasPermission()) {
                    deliverErrorMessage(
                        run,
                        context.getString(R.string.error_record_permission_denied),
                        "audio_permission"
                    )
                    return@launch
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
                audioManager.startCapture(run.captureEnd).collect { audioChunk ->
                    if (current !== run || run.canceled.get() || !running.get()) return@collect
                    val leveled = run.inputLeveler.process(audioChunk)
                    try {
                        listener.onAmplitude(leveled.stableAmplitude)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Amplitude callback failed", t)
                    }
                    feedAudio(run, audioChunk)
                    val probabilities = stream.append(audioChunk)
                    if (run.captureEnd.isStopping || run.stopRequested.get() || run.canceled.get() || current !== run) {
                        return@collect
                    }
                    val shouldStop = when {
                        detector?.accept(probabilities) == true -> true
                        maxDurationLimiter.acceptPcm(audioChunk.size) -> true
                        else -> false
                    }
                    if (shouldStop) {
                        AsrCallLatencyProbe.markStop(reason = "auto_stop", path = "capture")
                        requestStop(run)
                        return@collect
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                Log.e(TAG, "Audio capture failed", t)
                if (current === run && !run.canceled.get()) {
                    deliverErrorMessage(
                        run,
                        context.getString(R.string.error_audio_error, t.message ?: ""),
                        "audio_error"
                    )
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
        run.captureJob = job
        job.invokeOnCompletion {
            if (current === run && running.get() && !run.canceled.get() && !run.stopInitiated.get()) {
                finishStop(run)
            }
        }
    }

    private fun requestStop(run: SessionRun) {
        if (current !== run || run.canceled.get()) return
        run.stopRequested.set(true)
        run.stopTimeMs.compareAndSet(-1L, SystemClock.elapsedRealtime())
        if (externalPcmMode) {
            finishStop(run)
            return
        }
        val attached = run.captureEnd.requestStop { finishStop(run) }
        if (!attached) {
            run.stoppedBeforeAttach.set(true)
            try {
                run.captureJob?.cancel()
            } catch (t: Throwable) {
                Log.w(TAG, "Cancel unstarted capture job failed", t)
            }
            finishStop(run)
        }
    }

    private fun finishStop(run: SessionRun) {
        if (!run.stopInitiated.compareAndSet(false, true)) return
        run.releaseReady()
        if (current !== run) return
        run.stopRequested.set(true)
        running.set(false)
        run.stopTimeMs.compareAndSet(-1L, SystemClock.elapsedRealtime())
        run.inputLeveler.finishDebugSession("stop")
        notifyStoppedOnce(run)
        when (run.route) {
            Route.Undecided -> Unit
            Route.Streaming -> requestStreamFinishIfPossible(run)
            Route.Batch -> {
                try {
                    run.batchAdapter?.stop()
                } catch (t: Throwable) {
                    Log.w(TAG, "Batch adapter stop failed", t)
                }
            }
        }
    }

    private fun notifyStoppedOnce(run: SessionRun) {
        if (!run.stoppedDelivered.compareAndSet(false, true)) return
        if (current !== run || run.canceled.get()) return
        try {
            listener.onStopped()
        } catch (t: Throwable) {
            Log.w(TAG, "notify stopped failed", t)
        }
    }

    private fun requestStreamFinishIfPossible(run: SessionRun) {
        if (!run.finishRequested.get()) {
            val session = run.executionSession ?: return
            if (!session.requestStreamFinish()) return
            run.finishRequested.set(true)
        }
    }

    private suspend fun initialize(run: SessionRun) {
        try {
            if (run.canceled.get()) return
            val inputs = loadInputs(run)
            if (run.canceled.get()) return
            val snapshot = inputs.snapshot
            if (snapshot.providerId != providerId || snapshot.manifest != manifest) {
                throw IllegalArgumentException("Plugin snapshot does not match its registered metadata")
            }
            val rawValues = inputs.profile.rawValues
            val resolvedSession = request.resolveSession()
            if (run.canceled.get()) return
            val sessionContext = buildAsrSessionContext(
                manifest = snapshot.manifest,
                savedConfigValues = rawValues,
                modelOverride = request.modelOverride,
                session = resolvedSession,
                voiceEditSourceText = request.nativeVoiceEditSourceText
            )
            val createdAudio = AsrPluginAudioSession(context, sessionContext.sessionId)
            run.audioSession = createdAudio
            if (run.canceled.get()) throw CancellationException("Plugin session canceled")
            val createdExecution = JsPluginExecutionSession(
                snapshot = snapshot,
                sessionContext = sessionContext,
                savedConfigValues = rawValues,
                audioSession = createdAudio,
                environment = environment.newSessionEnvironment(inputs.profile.profileId)
            )
            run.executionSession = createdExecution
            if (run.canceled.get()) throw CancellationException("Plugin session canceled")
            val route = resolveRoute(createdExecution)
            if (run.canceled.get()) throw CancellationException("Plugin session canceled")
            when (route) {
                Route.Streaming -> runStreamingRoute(run, createdExecution)
                Route.Batch -> runBatchRoute(run, createdExecution)
                Route.Undecided -> error("Unresolved plugin execution route")
            }
        } catch (e: CancellationException) {
            run.releaseReady()
            scheduleCleanup(run)
            throw e
        } catch (t: Throwable) {
            run.releaseReady()
            Log.w(TAG, "Plugin session initialization failed: ${t.javaClass.simpleName}")
            if (current === run && !run.canceled.get() && !run.terminalDelivered.get()) {
                deliverFailureFromThrowable(run, t)
            }
            scheduleCleanup(run)
        } finally {
            if (run.canceled.get()) {
                run.releaseReady()
                scheduleCleanup(run)
            }
        }
    }

    private suspend fun loadInputs(run: SessionRun): SessionInputs {
        if (run.canceled.get()) throw CancellationException("Plugin session canceled")
        val snapshot = snapshotLoader()
        if (run.canceled.get()) throw CancellationException("Plugin session canceled")
        if (snapshot.providerId != providerId || snapshot.manifest != manifest) {
            throw IllegalArgumentException("Plugin snapshot does not match its registered metadata")
        }
        val profile = profileLoader(context, providerId)
        if (run.canceled.get()) throw CancellationException("Plugin session canceled")
        return SessionInputs(snapshot = snapshot, profile = profile)
    }

    private suspend fun resolveRoute(executionSession: JsPluginExecutionSession): Route {
        if (forceBatch) {
            if (!supportsBatchMode) throw JsPluginStreamingRequiredException()
            return Route.Batch
        }
        return when (executionSession.resolveMode()) {
            JsPluginModeResolution.Streaming -> {
                if (!supportsStreamingMode) {
                    throw JsPluginExecutionException(
                        "MODE_NOT_SUPPORTED",
                        "Plugin resolved mode is not supported by its manifest"
                    )
                }
                Route.Streaming
            }
            JsPluginModeResolution.Batch,
            JsPluginModeResolution.Undeclared -> {
                if (!supportsBatchMode) {
                    throw JsPluginExecutionException(
                        "MODE_NOT_SUPPORTED",
                        "Plugin resolved mode is not supported by its manifest"
                    )
                }
                Route.Batch
            }
        }
    }

    private suspend fun runStreamingRoute(
        run: SessionRun,
        executionSession: JsPluginExecutionSession
    ) {
        if (!supportsStreamingMode) {
            throw JsPluginExecutionException(
                "MODE_NOT_SUPPORTED",
                "Plugin resolved mode is not supported by its manifest"
            )
        }
        executionSession.resolveAudioSpec()
        if (run.canceled.get()) throw CancellationException("Plugin session canceled")
        val bridge = executionSession.activeHostBridgeOrNull()
            ?: throw JsPluginExecutionException("HOST_ERROR", "Plugin host operation failed")
        // Route audio into the bounded WebSocket prebuffer before prepare()/start() so a slow
        // plugin handshake cannot grow the engine-side early audio queue without limit.
        synchronized(run.audioLock) {
            run.hostBridge = bridge
            while (run.earlyAudio.isNotEmpty()) {
                bridge.sendStreamAudioPcm(run.earlyAudio.removeFirst())
            }
            run.route = Route.Streaming
        }
        bridge.setStreamAudioReadyListener {
            if (current === run && !run.canceled.get()) run.markReady()
        }
        executionSession.prepare()
        if (run.canceled.get()) throw CancellationException("Plugin session canceled")
        if (run.stopRequested.get()) requestStreamFinishIfPossible(run)
        val result = try {
            executionSession.runStreaming(RunStreamCallbacks(run))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (!run.canceled.get()) {
                Log.w(TAG, "Plugin stream run failed: ${t.javaClass.simpleName}")
            }
            if (current === run && !run.canceled.get() && !run.terminalDelivered.get()) {
                deliverFailureFromThrowable(run, t)
            }
            scheduleCleanup(run)
            return
        }
        if (current !== run || run.canceled.get()) {
            scheduleCleanup(run)
            return
        }
        if (!run.terminalDelivered.get()) {
            when (result) {
                JsPluginStreamRunResult.Finished -> deliverErrorMessage(
                    run,
                    context.getString(R.string.error_asr_empty_result),
                    "empty_result"
                )
                JsPluginStreamRunResult.Canceled -> Unit
                is JsPluginStreamRunResult.Failed -> deliverStreamCodeError(run, result.code)
            }
        }
        scheduleCleanup(run)
    }

    private suspend fun runBatchRoute(
        run: SessionRun,
        executionSession: JsPluginExecutionSession
    ) {
        if (!supportsBatchMode) throw JsPluginStreamingRequiredException()
        // Resolve the batch audio path up front so plugin configuration errors surface before
        // the adapter/collector starts its processing loop.
        val path = executionSession.resolveBatchPath(
            uploadAudioCompressionEnabled = uploadAudioCompressionEnabled,
            forceBatch = forceBatch
        )
        if (path !is JsPluginBatchPathResolution.Batch) {
            throw JsPluginStreamingRequiredException()
        }
        val batchListener = BatchListener(run)
        // Native voice edit sends the whole utterance with source_text, so it must stay
        // one-shot and may legitimately return an empty final (deleting the selection).
        val collector = if (request.nativeVoiceEditSourceText == null) {
            createNonStreamingChunkResultCollector(
                context = context,
                listener = batchListener,
                onRequestDuration = null
            )
        } else {
            null
        }
        val recognizer = JsBatchAsrRecognizer(
            context = context,
            executionSession = executionSession,
            listener = collector ?: batchListener,
            onRequestDuration = null,
            uploadAudioCompressionEnabled = uploadAudioCompressionEnabled,
            onMeasuredRequestDurationNanos = { nanos ->
                if (current === run && !run.canceled.get()) {
                    run.measuredBatchNanos.addAndGet(nanos)
                }
            },
            forceBatch = forceBatch
        )
        run.batchRecognizer = recognizer
        val adapter = GenericPushFileAsrAdapter(
            context = context,
            scope = scope,
            prefs = prefs,
            listener = batchListener,
            recognizer = recognizer,
            applyAudioPreprocess = applyAudioPreprocess,
            progressiveResults = collector
        )
        adapter.emptyAudioHandledBySession = emptyAudioHandledBySession
        run.batchAdapter = adapter
        adapter.start()
        if (!adapter.isRunning) {
            if (current === run && !run.canceled.get() && !run.terminalDelivered.get()) {
                deliverErrorMessage(
                    run,
                    context.getString(R.string.error_recognize_failed_with_reason, "plugin_error"),
                    "plugin_error"
                )
            }
            return
        }
        synchronized(run.audioLock) {
            while (run.earlyAudio.isNotEmpty()) {
                adapter.appendPcm(run.earlyAudio.removeFirst(), SAMPLE_RATE, CHANNELS)
            }
            run.route = Route.Batch
        }
        if (run.canceled.get()) {
            run.releaseReady()
            adapter.cancel()
            return
        }
        if (!run.stopRequested.get()) {
            run.markReady()
        }
        if (run.stopRequested.get()) {
            adapter.stop()
        }
    }

    private fun feedAudio(run: SessionRun, pcm: ByteArray) {
        if (pcm.isEmpty() || current !== run || run.canceled.get()) return
        run.audioBytes.addAndGet(pcm.size.toLong())
        var bridge: PluginJsHostBridge? = null
        var adapter: GenericPushFileAsrAdapter? = null
        synchronized(run.audioLock) {
            when (run.route) {
                Route.Streaming -> bridge = run.hostBridge
                Route.Batch -> adapter = run.batchAdapter
                Route.Undecided -> {
                    run.earlyAudio.addLast(pcm.copyOf())
                    return
                }
            }
        }
        if (bridge != null) {
            try {
                bridge.sendStreamAudioPcm(pcm)
            } catch (t: Throwable) {
                Log.w(TAG, "Stream audio send failed", t)
            }
        } else if (adapter != null) {
            adapter.appendPcm(pcm, SAMPLE_RATE, CHANNELS)
        }
    }

    private fun stopCaptureForTerminal(run: SessionRun) {
        if (externalPcmMode) return
        run.stopRequested.set(true)
        run.captureEnd.requestStop { }
        run.stoppedBeforeAttach.set(true)
        try {
            run.captureJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Stop capture on terminal failed", t)
        }
    }

    private fun deliverPartial(run: SessionRun, text: String) {
        if (current !== run || run.canceled.get() || !running.get() || run.terminalDelivered.get()) return
        try {
            listener.onPartial(text)
        } catch (t: Throwable) {
            Log.w(TAG, "Partial callback failed", t)
        }
    }

    private fun deliverFinal(run: SessionRun, rawText: String, deferCleanup: Boolean = false) {
        if (current !== run || run.canceled.get()) return
        run.releaseReady()
        val text = rawText.trim()
        if (text.isEmpty() && request.nativeVoiceEditSourceText == null) {
            deliverErrorMessage(
                run,
                context.getString(R.string.error_asr_empty_result),
                "empty_result",
                deferCleanup = deferCleanup
            )
            return
        }
        if (!run.terminalDelivered.compareAndSet(false, true)) return
        running.set(false)
        stopCaptureForTerminal(run)
        run.inputLeveler.finishDebugSession("final")
        val durationMs = computeRequestDurationMs(run)
        lastFinalRequestDurationMs = durationMs.takeIf { it > 0L }
        if (run.route == Route.Streaming) {
            run.executionSession?.noteStreamTerminalOutcome(success = true, code = 0, error = "")
        }
        if (durationMs > 0L) {
            try {
                onRequestDuration?.invoke(durationMs)
            } catch (t: Throwable) {
                Log.w(TAG, "Request duration callback failed", t)
            }
        }
        try {
            listener.onFinal(text)
        } catch (t: Throwable) {
            Log.w(TAG, "Final callback failed", t)
        }
        if (!deferCleanup) scheduleCleanup(run)
    }

    private fun deliverErrorMessage(
        run: SessionRun,
        message: String,
        apiLogError: String,
        deferCleanup: Boolean = false
    ) {
        deliverError(run, message, apiLogError, deferCleanup)
    }

    private fun deliverError(
        run: SessionRun,
        message: String,
        apiLogError: String,
        deferCleanup: Boolean = false
    ) {
        if (current !== run || run.canceled.get()) return
        run.releaseReady()
        if (!run.terminalDelivered.compareAndSet(false, true)) return
        running.set(false)
        stopCaptureForTerminal(run)
        run.inputLeveler.finishDebugSession("error")
        run.executionSession?.noteStreamTerminalOutcome(
            success = false,
            code = 0,
            error = apiLogError.take(120)
        )
        try {
            listener.onError(message)
        } catch (t: Throwable) {
            Log.w(TAG, "Error callback failed", t)
        }
        if (!deferCleanup) scheduleCleanup(run)
    }

    private fun deliverStreamCodeError(run: SessionRun, rawCode: Any?) {
        val reason = reasonForStreamCode(rawCode)
        val display = context.getString(R.string.error_recognize_failed_with_reason, reason)
        deliverError(run, display, apiLogErrorSummary(rawCode))
    }

    private fun deliverFailureFromThrowable(run: SessionRun, t: Throwable) {
        val rawCode: Any? = when (t) {
            is JsPluginExecutionException -> t.code
            is JsPluginStreamingRequiredException -> "streaming_required"
            else -> null
        }
        val reason = reasonForStreamCode(rawCode)
        val display = context.getString(R.string.error_recognize_failed_with_reason, reason)
        deliverError(run, display, apiLogErrorSummary(rawCode))
    }

    private fun reasonForStreamCode(rawCode: Any?): String {
        val rawString = when (rawCode) {
            is String -> rawCode.trim()
            is Number -> rawCode.toString()
            else -> null
        }
        if (rawString != null) {
            if (rawString.equals("streaming_required", ignoreCase = true)) return "streaming_required"
            HOST_ERROR_DESCRIPTIONS[rawString]?.let { return it }
        }
        val safeCode = ApiLogRecorder.sanitizePluginBusinessCode(
            code = rawCode,
            redactErrorBody = manifest.logRedaction.redactErrorBody
        ) ?: return "plugin_error"
        if (safeCode.equals("streaming_required", ignoreCase = true)) return "streaming_required"
        return HOST_ERROR_DESCRIPTIONS[safeCode] ?: "plugin_error code=$safeCode"
    }

    private fun apiLogErrorSummary(rawCode: Any?): String {
        val rawString = when (rawCode) {
            is String -> rawCode.trim()
            is Number -> rawCode.toString()
            else -> ""
        }
        if (rawString.equals("streaming_required", ignoreCase = true)) return "streaming_required"
        val safeCode = ApiLogRecorder.sanitizePluginBusinessCode(
            code = rawCode,
            redactErrorBody = manifest.logRedaction.redactErrorBody
        ) ?: return "plugin_error"
        return if (safeCode.equals("streaming_required", ignoreCase = true)) {
            "streaming_required"
        } else {
            "plugin_error code=$safeCode"
        }
    }

    private fun computeRequestDurationMs(run: SessionRun): Long {
        if (run.route == Route.Batch) {
            val batchNanos = run.measuredBatchNanos.get()
            if (batchNanos > 0L) {
                return TimeUnit.NANOSECONDS.toMillis(batchNanos).coerceAtLeast(1L)
            }
        }
        val stopTime = run.stopTimeMs.get()
        val baseline = if (stopTime > 0L) stopTime else run.startedAtMs
        return (SystemClock.elapsedRealtime() - baseline).coerceAtLeast(0L)
    }

    private fun scheduleCleanup(run: SessionRun) {
        if (!run.cleanupScheduled.compareAndSet(false, true)) return
        cleanupScope.launch { cleanupRun(run) }
    }

    private suspend fun cleanupRun(run: SessionRun) {
        run.releaseReady()
        if (!run.resourcesCleanupStarted.compareAndSet(false, true)) {
            synchronized(lifecycleLock) {
                if (current === run) current = null
            }
            return
        }
        if (!externalPcmMode) {
            try {
                run.captureEnd.requestStop { }
            } catch (_: Throwable) {
            }
        }
        try {
            run.captureJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cleanup capture job failed", t)
        }
        try {
            run.initJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cleanup init job failed", t)
        }
        try {
            run.hostBridge?.setStreamAudioReadyListener(null)
        } catch (t: Throwable) {
            Log.w(TAG, "Clear stream ready listener failed", t)
        }
        val session = run.executionSession
        if (session != null) {
            try {
                session.closeSession()
            } catch (t: Throwable) {
                Log.w(TAG, "Close plugin execution session failed", t)
            }
        }
        val audio = run.audioSession
        if (audio != null) {
            try {
                audio.close()
            } catch (t: Throwable) {
                Log.w(TAG, "Close plugin audio session failed", t)
            }
        }
        run.hostBridge = null
        run.batchAdapter = null
        run.batchRecognizer = null
        run.executionSession = null
        run.audioSession = null
        synchronized(lifecycleLock) {
            if (current === run) {
                current = null
                running.set(false)
            }
        }
    }

    private inner class RunStreamCallbacks(private val run: SessionRun) : PluginStreamCallbacks {
        override fun onPartial(text: String) {
            deliverPartial(run, text)
        }

        override fun onFinal(text: String) {
            deliverFinal(run, text, deferCleanup = true)
        }

        override fun onError(message: String, code: Any?) {
            if (current !== run || run.canceled.get()) return
            val reason = reasonForStreamCode(code)
            val display = context.getString(R.string.error_recognize_failed_with_reason, reason)
            deliverError(run, display, apiLogErrorSummary(code), deferCleanup = true)
        }

        override fun onStarted() {
            if (current !== run || run.canceled.get()) return
            run.streamStarted = true
            if (run.stopRequested.get()) requestStreamFinishIfPossible(run)
        }
    }

    private inner class BatchListener(private val run: SessionRun) : StreamingAsrEngine.Listener {
        override fun onFinal(text: String) {
            deliverFinal(run, text)
        }

        override fun onError(message: String) {
            deliverErrorMessage(run, message, "plugin_error")
        }

        override fun onPartial(text: String) {
            deliverPartial(run, text)
        }

        override fun onStopped() {
            notifyStoppedOnce(run)
        }

        override fun onAmplitude(amplitude: Float) {
            // Capture/append paths already report amplitude once per PCM frame.
        }
    }
}
