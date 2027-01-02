/**
 * 外部语音识别共享会话，供说点啥自有 AIDL 与 fxliang fcitx5 Provider AIDL 复用。
 *
 * 归属模块：api
 */
package com.brycewg.asrkb.api

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.analytics.AnalyticsManager
import com.brycewg.asrkb.asr.*
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderRequestSource
import com.brycewg.asrkb.asr.provider.buildProviderEngineRequest
import com.brycewg.asrkb.asr.provider.isAsrEntryRouteConfigured
import com.brycewg.asrkb.asr.provider.legacyVendorOrNull
import com.brycewg.asrkb.asr.provider.localProviderIdOrNull
import com.brycewg.asrkb.asr.provider.parseProviderIdOrNull
import com.brycewg.asrkb.asr.provider.providerIdOrNull
import com.brycewg.asrkb.asr.provider.recordVendorId
import com.brycewg.asrkb.asr.provider.resolveBackupAsrEntryRoute
import com.brycewg.asrkb.asr.provider.resolvePrimaryAsrEntryRoute
import com.brycewg.asrkb.asr.provider.resolvedFinalRequestDurationMsOr
import com.brycewg.asrkb.asr.provider.unavailableReasonOrNull
import com.brycewg.asrkb.store.AsrHistoryAudioCapture
import com.brycewg.asrkb.store.AsrHistoryAudioStore
import com.brycewg.asrkb.store.AsrHistoryFailureRecorder
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.AsrHistoryTimingOrigin
import com.brycewg.asrkb.store.AsrHistoryTimingRecorder
import com.brycewg.asrkb.store.AsrHistoryTimingStage
import com.brycewg.asrkb.store.AsrHistoryTimingTrace
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptSelectionStatus
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.store.debug.StreamingPreviewDiag
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import com.brycewg.asrkb.store.recordPrimaryAsrRuntimeRequestIfSuccessful
import com.brycewg.asrkb.util.TypewriterTextAnimator
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal interface ExternalSpeechCallbacks {
    fun onState(sessionId: Int, state: Int, message: String)
    fun onPartial(sessionId: Int, text: String)
    fun onFinal(sessionId: Int, text: String)
    fun onError(sessionId: Int, code: Int, message: String)
    fun onAmplitude(sessionId: Int, amplitude: Float)
    fun onSessionDone(sessionId: Int)

    fun onPartialWithStage(sessionId: Int, text: String, stage: String) = onPartial(sessionId, text)

    fun onFinalWithMetadata(
        sessionId: Int,
        text: String,
        rawText: String,
        polished: Boolean,
        durationMs: Long
    ) = onFinal(sessionId, text)
}

internal object ExternalSpeechSessionState {
    const val IDLE = 0
    const val RECORDING = 1
    const val PROCESSING = 2
    const val ERROR = 3
}

private const val TAG = "ExternalSpeechSession"
private const val STATE_IDLE = ExternalSpeechSessionState.IDLE
private const val STATE_RECORDING = ExternalSpeechSessionState.RECORDING
private const val STATE_PROCESSING = ExternalSpeechSessionState.PROCESSING
private const val STATE_ERROR = ExternalSpeechSessionState.ERROR
private const val LOCAL_MODEL_READY_WAIT_MAX_MS = 60_000L
private const val LOCAL_MODEL_READY_WAIT_CONSUMED = -1L
private const val EXTERNAL_CATALOG_WAIT_MAX_MS = 3_000L

private inline fun safe(block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        Log.w(TAG, "callback failed", t)
    }
}

internal class ExternalSpeechSession(
    private val id: Int,
    private val context: Context,
    private val prefs: Prefs,
    private val callbacks: ExternalSpeechCallbacks,
    private val callerControlsStop: Boolean = true,
    private val sourceTag: String = "external",
    private val skipAiPostProcess: Boolean = false,
    private val expectsAsyncInputContext: Boolean = false
) : StreamingAsrEngine.Listener,
    BackupAsrStatusListener {
    var engine: StreamingAsrEngine? = null
    private var autoStopSuppression: AutoCloseable? = null

    // 统计：录音起止与耗时（用于历史记录展示）
    private var sessionStartUptimeMs: Long = 0L
    private var sessionStartTotalUptimeMs: Long = 0L
    private var lastAudioMsForStats: Long = 0L
    private var lastRequestDurationMs: Long? = null
    private var lastPostprocPreview: String? = null
    private var lastAsrPartial: String? = null
    private var vendor: AsrVendor? = null
    private var activeRoute: AsrEntryRoute? = null
    private var activeBackupRoute: AsrEntryRoute? = null
    private var processingStartUptimeMs: Long = 0L
    private var processingEndUptimeMs: Long = 0L
    private var localModelWaitStartUptimeMs: Long = 0L
    private val localModelReadyWaitMs = AtomicLong(0L)
    private var localModelReadyWaitJob: Job? = null
    private var pcmBytesForStats: Long = 0L
    private val sessionJob = SupervisorJob()
    private val sessionScope = CoroutineScope(sessionJob + Dispatchers.Default)
    private val processingTimeoutLock = Any()
    private val parallelEngineFactory = AsrParallelEngineFactory()
    private val directMicrophoneEngineFactory = AsrDirectMicrophoneEngineFactory()
    private val pushPcmEngineFactory = AsrPushPcmEngineFactory()
    private var historyRecordId: String = UUID.randomUUID().toString()
    private var historyAudioCapture: AsrHistoryAudioCapture? = null
    private var pushPcmInput: Boolean = false
    private data class PcmFrame(val bytes: ByteArray, val sampleRate: Int)

    @Volatile private var voxLockInput: Channel<PcmFrame>? = null
    private var voxLockJob: Job? = null
    private var historyTiming: AsrHistoryTimingRecorder? = null

    @Volatile private var processingTimeoutJob: Job? = null

    private val terminalGate = ExternalSpeechSessionTerminalGate()

    @Volatile private var postprocessInputContext: LlmPostProcessor.InputFieldContext? = null

    @Volatile private var inputContextDeferred: CompletableDeferred<LlmPostProcessor.InputFieldContext?>? = null

    @Volatile private var remoteAppId: String? = null

    @Volatile private var remoteAppName: String? = null

    private val allowLocalAppLookup: Boolean
        get() = sourceTag != "remote"

    @Volatile private var canceled: Boolean = false

    @Volatile private var hasAsrPartial: Boolean = false
    private var lastPartialText: String? = null

    private fun ensureAutoStopSuppressed() {
        if (autoStopSuppression != null) return
        autoStopSuppression = VadAutoStopGuard.acquire()
    }

    private fun releaseAutoStopSuppression() {
        val token = autoStopSuppression ?: return
        autoStopSuppression = null
        try {
            token.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to release auto-stop suppression", t)
        }
    }

    private fun cancelLocalModelReadyWait() {
        try {
            localModelReadyWaitJob?.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "Cancel local model wait job failed", t)
        } finally {
            localModelReadyWaitJob = null
        }
    }

    private fun cancelProcessingTimeout() {
        val job = synchronized(processingTimeoutLock) {
            val current = processingTimeoutJob
            processingTimeoutJob = null
            current
        }
        if (job != null) {
            try {
                job.cancel()
            } catch (t: Throwable) {
                Log.w(TAG, "Cancel processing timeout failed", t)
            }
        }
    }

    private fun markLocalModelProcessingStartIfNeeded() {
        val providerId = activeRoute?.localProviderIdOrNull() ?: return
        if (localModelWaitStartUptimeMs != 0L) return

        val startMs = if (processingStartUptimeMs >
            0L
        ) {
            processingStartUptimeMs
        } else {
            SystemClock.uptimeMillis()
        }
        localModelWaitStartUptimeMs = startMs
        localModelReadyWaitMs.set(0L)

        // 已就绪：无需等待
        if (isLocalAsrReady(prefs, providerId)) return

        cancelLocalModelReadyWait()
        localModelReadyWaitJob = sessionScope.launch {
            val ok =
                awaitLocalAsrReady(
                    prefs,
                    pollIntervalMs = 10L,
                    maxWaitMs = LOCAL_MODEL_READY_WAIT_MAX_MS,
                    providerId = providerId
                )
            if (!ok) return@launch
            if (canceled) return@launch
            val readyAt = SystemClock.uptimeMillis()
            if (readyAt >= startMs) {
                localModelReadyWaitMs.compareAndSet(0L, (readyAt - startMs).coerceAtLeast(0L))
            }
        }
    }

    private fun onRequestDuration(ms: Long) {
        val waitMs = localModelReadyWaitMs.getAndSet(LOCAL_MODEL_READY_WAIT_CONSUMED)
        val adjusted = if (waitMs > 0L && ms > waitMs) ms - waitMs else ms
        lastRequestDurationMs = adjusted
        // 仅对首次“等待模型就绪”的请求做一次扣减，避免后续分段请求被重复扣除
        cancelLocalModelReadyWait()
    }

    private fun computeProcMsForStats(): Long {
        historyTiming?.snapshot()
            ?.stageDurationMs(AsrHistoryTimingStage.RECOGNITION)
            ?.takeIf { it > 0L }
            ?.let { return it }
        val fromEngine = lastRequestDurationMs
        if (fromEngine != null) return fromEngine
        val start = processingStartUptimeMs
        val end = processingEndUptimeMs
        if (start <= 0L || end <= 0L || end < start) return 0L
        val total = (end - start).coerceAtLeast(0L)
        val wait = localModelReadyWaitMs.get().coerceAtLeast(0L)
        return (total - wait).coerceAtLeast(0L)
    }

    private fun popTotalElapsedMsForStats(): Long {
        val start = sessionStartTotalUptimeMs
        if (start <= 0L) return 0L
        val now = try {
            SystemClock.uptimeMillis()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read uptime for total elapsed ms", t)
            sessionStartTotalUptimeMs = 0L
            return 0L
        }
        val elapsed = if (now >= start) (now - start).coerceAtLeast(0L) else 0L
        sessionStartTotalUptimeMs = if (engine?.isRunning == true) now else 0L
        return elapsed
    }

    private fun resolveFinalVendorIdForRecord(): String {
        val e = engine
        if (e is BackupAwareAsrEngine) {
            val providerId = e.lastResultProviderId()
            if (providerId.isNotBlank()) return providerId
        }
        val routeForRecord = activeRoute
        if (routeForRecord != null) return routeForRecord.recordVendorId()
        return vendor?.id.orEmpty()
    }

    private fun scheduleProcessingTimeoutIfNeeded() {
        val audioMs = lastAudioMsForStats
        val backupEngine = engine as? BackupAwareAsrEngine
        val primaryVendor = backupEngine?.primaryVendor ?: vendor ?: activeRoute?.legacyVendorOrNull()
        val backupVendor = backupEngine?.backupVendor ?: activeBackupRoute?.legacyVendorOrNull()
        val primaryVendorId = backupEngine?.primaryProviderId?.takeIf { it.isNotBlank() }
            ?: activeRoute?.recordVendorId()?.takeIf { it.isNotBlank() }
            ?: primaryVendor?.id
        val backupVendorId = backupEngine?.backupProviderId?.takeIf { it.isNotBlank() }
            ?: activeBackupRoute?.recordVendorId()?.takeIf { it.isNotBlank() }
            ?: backupVendor?.id
        val primaryStatsSnapshot = primaryVendorId
            ?.takeIf { it.isNotBlank() }
            ?.let { prefs.getAsrRuntimeStatsSnapshotOrNull(it, audioMs) }
        val backupStatsSnapshot = backupVendorId
            ?.takeIf { it.isNotBlank() }
            ?.let { prefs.getAsrRuntimeStatsSnapshotOrNull(it, audioMs) }
        val primaryProviderId = backupEngine?.primaryProviderId
            ?.takeIf { it.isNotBlank() }
            ?.let(::parseProviderIdOrNull)
            ?: activeRoute?.providerIdOrNull()
        val backupProviderId = backupEngine?.backupProviderId
            ?.takeIf { it.isNotBlank() }
            ?.let(::parseProviderIdOrNull)
            ?: activeBackupRoute?.providerIdOrNull()
        val timeoutMs = AsrTimeoutCalculator.calculateBackupAwareProcessingTimeoutMs(
            audioMs = audioMs,
            primaryVendor = primaryVendor,
            primaryStatsSnapshot = primaryStatsSnapshot,
            backupStrategy = backupEngine?.backupStrategy,
            backupVendor = backupVendor,
            backupStatsSnapshot = backupStatsSnapshot,
            sensitivityTier = safeBackupSensitivityTier(),
            primaryStreaming = backupEngine?.primaryStreamingForSwitchPlan ?: true,
            pendingRetryCount = (engine as? ProgressiveRetryStatusOwner)
                ?.peekPendingRetryCount() ?: 0,
            extraAiBudgetMs = promptSelectionSessionSlackMs(prefs),
            primaryProviderId = primaryProviderId,
            backupProviderId = backupProviderId
        )
        val localProviderId = activeRoute?.localProviderIdOrNull()
            ?: primaryProviderId?.takeIf { isLocalAsrProvider(it) }
        synchronized(processingTimeoutLock) {
            if (processingTimeoutJob != null) return
            processingTimeoutJob = sessionScope.launch {
                val shouldDeferForLocalModel = backupEngine == null && localProviderId != null
                if (shouldDeferForLocalModel) {
                    // 本地模型：将超时计时起点推移到“模型加载完成”之后，避免首次加载期间误触发超时
                    val ok =
                        awaitLocalAsrReady(
                            prefs,
                            maxWaitMs = LOCAL_MODEL_READY_WAIT_MAX_MS,
                            providerId = localProviderId
                        )
                    if (!ok) {
                        Log.w(
                            TAG,
                            "awaitLocalAsrReady returned false, fallback to immediate timeout countdown"
                        )
                    }
                    if (canceled || terminalGate.isFinished) return@launch
                }
                delay(timeoutMs)
                if (canceled || !terminalGate.tryFinish()) return@launch

                val msg = try {
                    context.getString(R.string.error_asr_timeout)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to get timeout string", t)
                    "timeout"
                }
                Log.w(TAG, "Processing timeout fired (audioMs=$audioMs, timeoutMs=$timeoutMs)")
                resetPostprocessContext()
                archiveHistoryFailure(
                    status = AsrHistoryStore.AsrHistoryStatus.FAILED,
                    failStage = AsrHistoryStore.AsrHistoryFailStage.RECOGNITION,
                    failReasonCode = AsrFailReasonCodes.TIMEOUT
                )
                historyAudioCapture = null
                (engine as? AudioFrameSinkOwner)?.audioFrameSink = null
                try {
                    if (activeRoute is AsrEntryRoute.JsProvider ||
                        activeBackupRoute is AsrEntryRoute.JsProvider
                    ) {
                        engine?.cancelSession()
                    } else {
                        engine?.stop()
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Engine stop failed on processing timeout", t)
                }
                safe {
                    callbacks.onError(id, 408, msg)
                    callbacks.onState(id, STATE_ERROR, msg)
                }
                try {
                    callbacks.onSessionDone(id)
                } catch (t: Throwable) {
                    Log.w(TAG, "remove session on timeout failed", t)
                } finally {
                    try {
                        sessionJob.cancel()
                    } catch (t: Throwable) {
                        Log.w(TAG, "sessionJob.cancel failed on timeout", t)
                    }
                }
            }
        }
    }

    fun prepare(inputContext: LlmPostProcessor.InputFieldContext? = null): Boolean {
        resetPostprocessContext()
        val deferredInput = if (expectsAsyncInputContext && inputContext == null) {
            CompletableDeferred<LlmPostProcessor.InputFieldContext?>()
        } else {
            null
        }
        inputContextDeferred = deferredInput
        pushPcmInput = false
        activeRoute = null
        activeBackupRoute = null
        engine = null
        vendor = null
        awaitPluginCatalogReadyIfNeeded(mode = "direct")
        // 完全跟随应用内当前设置：主/备供应商由明确 ProviderId 决定
        val route = resolvePrimaryAsrEntryRoute(prefs)
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        activeRoute = route
        activeBackupRoute = backupRoute
        when (route) {
            is AsrEntryRoute.Legacy -> {
                val primaryVendor = route.vendor
                this.vendor = primaryVendor
                val providerSessionId = UUID.randomUUID().toString()
                engine = parallelEngineFactory.createOrNull(
                    context = context,
                    scope = CoroutineScope(sessionJob + Dispatchers.Main),
                    prefs = prefs,
                    listener = this,
                    primaryRoute = route,
                    backupRoute = backupRoute,
                    externalPcmInput = false,
                    onPrimaryRequestDuration = ::onRequestDuration,
                    onBackupRequestDuration = ::onRequestDuration,
                    providerRequestSource = ProviderRequestSource.EXTERNAL_INTEGRATION,
                    providerSessionId = providerSessionId,
                    providerInputContext = inputContext,
                    providerDeferredInputContext = deferredInput
                ) ?: directMicrophoneEngineFactory.createOrNull(
                    context = context,
                    scope = CoroutineScope(Dispatchers.Main),
                    prefs = prefs,
                    listener = this,
                    vendor = primaryVendor,
                    preferences = prefs.asrEngineModePreferencesSnapshot(),
                    source = AsrEngineConstructionSource.ExternalIntegration,
                    onRequestDuration = ::onRequestDuration,
                    siliconFlowServiceModeOverride = route.siliconFlowServiceMode
                )
            }

            is AsrEntryRoute.JsProvider -> {
                val provider = route.provider
                if (provider == null || !isAsrEntryRouteConfigured(context, prefs, route)) {
                    engine = null
                } else {
                    val providerSessionId = UUID.randomUUID().toString()
                    engine = parallelEngineFactory.createOrNull(
                        context = context,
                        scope = CoroutineScope(sessionJob + Dispatchers.Main),
                        prefs = prefs,
                        listener = this,
                        primaryRoute = route,
                        backupRoute = backupRoute,
                        externalPcmInput = false,
                        onPrimaryRequestDuration = ::onRequestDuration,
                        onBackupRequestDuration = ::onRequestDuration,
                        providerRequestSource = ProviderRequestSource.EXTERNAL_INTEGRATION,
                        providerSessionId = providerSessionId,
                        providerInputContext = inputContext,
                        providerDeferredInputContext = deferredInput
                    ) ?: directMicrophoneEngineFactory.createOrNull(
                        buildProviderEngineRequest(
                            providerId = route.providerId,
                            context = context,
                            scope = CoroutineScope(sessionJob + Dispatchers.Main),
                            listener = this,
                            source = ProviderRequestSource.EXTERNAL_INTEGRATION,
                            sessionId = providerSessionId,
                            onRequestDuration = ::onRequestDuration,
                            inputContext = inputContext,
                            deferredInputContext = deferredInput
                        ),
                        provider
                    )
                }
            }

            is AsrEntryRoute.Unavailable -> Unit
        }
        if (engine == null) {
            logEngineUnavailable(
                route.providerId,
                mode = "direct",
                reason = route.unavailableReasonOrNull()?.name?.lowercase() ?: "unavailable"
            )
        }
        return engine != null
    }

    fun preparePushPcm(inputContext: LlmPostProcessor.InputFieldContext? = null): Boolean {
        resetPostprocessContext()
        val deferredInput = if (expectsAsyncInputContext && inputContext == null) {
            CompletableDeferred<LlmPostProcessor.InputFieldContext?>()
        } else {
            null
        }
        inputContextDeferred = deferredInput
        pushPcmInput = true
        activeRoute = null
        activeBackupRoute = null
        engine = null
        vendor = null
        awaitPluginCatalogReadyIfNeeded(mode = "push_pcm")
        val route = resolvePrimaryAsrEntryRoute(prefs)
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        activeRoute = route
        activeBackupRoute = backupRoute
        when (route) {
            is AsrEntryRoute.Legacy -> {
                val primaryVendor = route.vendor
                this.vendor = primaryVendor
                val providerSessionId = UUID.randomUUID().toString()
                engine = parallelEngineFactory.createOrNull(
                    context = context,
                    scope = CoroutineScope(sessionJob + Dispatchers.Main),
                    prefs = prefs,
                    listener = this,
                    primaryRoute = route,
                    backupRoute = backupRoute,
                    externalPcmInput = true,
                    onPrimaryRequestDuration = ::onRequestDuration,
                    onBackupRequestDuration = ::onRequestDuration,
                    providerRequestSource = ProviderRequestSource.EXTERNAL_INTEGRATION,
                    providerSessionId = providerSessionId,
                    providerInputContext = inputContext,
                    providerDeferredInputContext = deferredInput
                ) ?: pushPcmEngineFactory.createOrNull(
                    context = context,
                    scope = CoroutineScope(Dispatchers.Main),
                    prefs = prefs,
                    listener = this,
                    vendor = primaryVendor,
                    invocationMode = AsrEngineInvocationMode.PushPcm,
                    preferences = prefs.asrEngineModePreferencesSnapshot(),
                    source = AsrEngineConstructionSource.ExternalIntegration,
                    onRequestDuration = ::onRequestDuration,
                    siliconFlowServiceModeOverride = route.siliconFlowServiceMode
                )
            }

            is AsrEntryRoute.JsProvider -> {
                val provider = route.provider
                if (provider == null || !isAsrEntryRouteConfigured(context, prefs, route)) {
                    engine = null
                } else {
                    val providerSessionId = UUID.randomUUID().toString()
                    engine = parallelEngineFactory.createOrNull(
                        context = context,
                        scope = CoroutineScope(sessionJob + Dispatchers.Main),
                        prefs = prefs,
                        listener = this,
                        primaryRoute = route,
                        backupRoute = backupRoute,
                        externalPcmInput = true,
                        onPrimaryRequestDuration = ::onRequestDuration,
                        onBackupRequestDuration = ::onRequestDuration,
                        providerRequestSource = ProviderRequestSource.EXTERNAL_INTEGRATION,
                        providerSessionId = providerSessionId,
                        providerInputContext = inputContext,
                        providerDeferredInputContext = deferredInput
                    ) ?: pushPcmEngineFactory.createOrNull(
                        buildProviderEngineRequest(
                            providerId = route.providerId,
                            context = context,
                            scope = CoroutineScope(sessionJob + Dispatchers.Main),
                            listener = this,
                            source = ProviderRequestSource.EXTERNAL_INTEGRATION,
                            sessionId = providerSessionId,
                            onRequestDuration = ::onRequestDuration,
                            externalPcm = true,
                            inputContext = inputContext,
                            deferredInputContext = deferredInput
                        ),
                        provider
                    )
                }
            }

            is AsrEntryRoute.Unavailable -> Unit
        }
        if (engine == null) {
            logEngineUnavailable(
                route.providerId,
                mode = "push_pcm",
                reason = route.unavailableReasonOrNull()?.name?.lowercase() ?: "unavailable"
            )
        }
        return engine != null
    }

    private fun awaitPluginCatalogReadyIfNeeded(mode: String) {
        if (!AsrProviderRegistry.isPluginCatalogInitializing()) return
        // Never block the main thread; main-thread callers suspend before invoking prepare().
        if (Looper.myLooper() == Looper.getMainLooper()) return
        val startMs = SystemClock.uptimeMillis()
        val ready = JsPluginProviderRegistrar.awaitInFlightRegistrationBlocking(
            EXTERNAL_CATALOG_WAIT_MAX_MS
        )
        val waitedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
        try {
            DebugLogManager.logBase(
                context = context,
                category = "asr",
                event = "external_catalog_wait",
                data = mapOf(
                    "mode" to mode,
                    "waitedMs" to waitedMs,
                    "ready" to ready
                )
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to log external catalog wait", t)
        }
    }

    private fun logEngineUnavailable(providerId: ProviderId, mode: String, reason: String? = null) {
        try {
            DebugLogManager.logBase(
                context = context,
                category = "asr",
                event = "external_engine_unavailable",
                data = buildMap {
                    put("providerId", providerId.value)
                    put("mode", mode)
                    reason?.let { put("reason", it) }
                }
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to log unavailable external engine", t)
        }
    }

    fun start() {
        safe { callbacks.onState(id, STATE_RECORDING, "recording") }
        try {
            sessionStartUptimeMs = SystemClock.uptimeMillis()
            sessionStartTotalUptimeMs = sessionStartUptimeMs
            // 新会话开始时重置上次请求耗时，避免串台（流式模式不会更新此值）
            lastRequestDurationMs = null
            lastAudioMsForStats = 0L
            lastPostprocPreview = null
            lastAsrPartial = null
            processingStartUptimeMs = 0L
            processingEndUptimeMs = 0L
            localModelWaitStartUptimeMs = 0L
            localModelReadyWaitMs.set(0L)
            pcmBytesForStats = 0L
            cancelLocalModelReadyWait()
            canceled = false
            hasAsrPartial = false
            lastPartialText = null
            terminalGate.reset()
            resetPostprocessContext()
            cancelProcessingTimeout()
            archiveHistoryFailure(
                status = AsrHistoryStore.AsrHistoryStatus.CANCELLED,
                failStage = AsrHistoryStore.AsrHistoryFailStage.RECORDING,
                failReasonCode = AsrFailReasonCodes.USER_CANCEL
            )
            historyAudioCapture = null
            historyRecordId = UUID.randomUUID().toString()
            historyAudioCapture = AsrHistoryAudioCapture.create(context, prefs, historyRecordId)
            historyTiming = AsrHistoryTimingRecorder(AsrHistoryTimingOrigin.ORIGINAL).also {
                it.begin(AsrHistoryTimingStage.AUDIO_INPUT)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to mark session start", t)
        }
        if (callerControlsStop) ensureAutoStopSuppressed()
        val isJsProviderRoute = activeRoute is AsrEntryRoute.JsProvider
        val localProviderId = activeRoute?.localProviderIdOrNull()
        engine?.let { startedEngine ->
            historyAudioCapture?.bind(startedEngine as? SessionAudioSourceOwner)
            (startedEngine as? AudioFrameSinkOwner)?.audioFrameSink =
                historyAudioCapture.takeUnless { pushPcmInput }
            if (!isJsProviderRoute) {
                AsrConnectionWarmer.warmForImmediateUse(context, prefs)
            }
            LlmConnectionWarmer.warmForImmediateUse(prefs)
            com.brycewg.asrkb.translation.TranslationPreload.onRecordingStarted(context, prefs)
            if (localProviderId != null) {
                preloadLocalAsrForImmediateUse(context, prefs, providerId = localProviderId)
            }
            startedEngine.start()
            if (pushPcmInput && prefs.audioQualityMode == AudioQualityMode.SpeakerExtraction) {
                startVoxLockInput(startedEngine as ExternalPcmConsumer)
            }
        }
    }

    private fun startVoxLockInput(consumer: ExternalPcmConsumer) {
        val model = prefs.voxLockModel
        val input = Channel<PcmFrame>(capacity = 128)
        voxLockInput = input
        voxLockJob = sessionScope.launch {
            try {
                input.receiveAsFlow()
                    .map { resamplePcm16Mono(it.bytes, it.sampleRate, VoxLock.SAMPLE_RATE) }
                    .extractSpeaker(context, prefs, model, VoxLock.SAMPLE_RATE)
                    .collect { consumer.appendPcm(it, VoxLock.SAMPLE_RATE, 1) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logError("audio", "voxlock_push_failed", data = mapOf("errorType" to e.javaClass.simpleName))
                reportVoxLockInputError(e.message.orEmpty())
            } finally {
                input.cancel()
            }
        }
    }

    private fun reportVoxLockInputError(reason: String) {
        sessionScope.launch(Dispatchers.Main) {
            if (canceled || terminalGate.isFinished) return@launch
            onError(context.getString(R.string.error_audio_error, reason))
            engine?.cancelSession()
        }
    }

    fun stop() {
        if (canceled || terminalGate.isFinished) return
        inputContextDeferred?.complete(null)
        releaseAutoStopSuppression()
        transitionAudioInputToRecognition()
        // 记录一次会话录音时长（用于超时与统计）；部分引擎 stop() 不会回调 onStopped（如外部推流的本地流式），因此这里也做一次兜底快照。
        if (sessionStartUptimeMs > 0L) {
            try {
                if (lastAudioMsForStats == 0L) {
                    val dur = (SystemClock.uptimeMillis() - sessionStartUptimeMs).coerceAtLeast(
                        0
                    )
                    lastAudioMsForStats = dur
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to compute audio duration on stop()", t)
            } finally {
                sessionStartUptimeMs = 0L
            }
        }
        if (processingStartUptimeMs == 0L) {
            processingStartUptimeMs = SystemClock.uptimeMillis()
        }
        markLocalModelProcessingStartIfNeeded()
        scheduleProcessingTimeoutIfNeeded()
        val input = voxLockInput
        if (input == null) {
            engine?.stop()
        } else if (input.close()) {
            sessionScope.launch(Dispatchers.Main) {
                voxLockJob?.join()
                if (!canceled && !terminalGate.isFinished) engine?.stop()
            }
        }
        safe { callbacks.onState(id, STATE_PROCESSING, "processing") }
    }

    fun cancel() {
        if (canceled) return
        canceled = true
        inputContextDeferred?.complete(null)
        voxLockJob?.cancel()
        terminalGate.markFinished()
        resetPostprocessContext()
        releaseAutoStopSuppression()
        cancelLocalModelReadyWait()
        cancelProcessingTimeout()
        archiveHistoryFailure(
            status = AsrHistoryStore.AsrHistoryStatus.CANCELLED,
            failStage = currentHistoryFailStage(),
            failReasonCode = AsrFailReasonCodes.USER_CANCEL
        )
        historyAudioCapture = null
        (engine as? AudioFrameSinkOwner)?.audioFrameSink = null
        try {
            engine?.cancelSession()
        } catch (t: Throwable) {
            Log.w(TAG, "Engine cancel failed", t)
        }
        safe { callbacks.onState(id, STATE_IDLE, "canceled") }
        try {
            sessionJob.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "sessionJob.cancel failed on cancel", t)
        }
    }

    suspend fun awaitReady(timeoutMs: Long = LOCAL_MODEL_READY_WAIT_MAX_MS): Boolean {
        if (canceled || terminalGate.isFinished) return false
        return (engine as? ExternalPcmConsumer)?.awaitReady(timeoutMs) ?: true
    }

    fun setPostprocessInputContext(inputContext: LlmPostProcessor.InputFieldContext?) {
        if (canceled || terminalGate.isFinished) return
        postprocessInputContext = inputContext
        inputContextDeferred?.complete(inputContext?.takeIf { it.hasText() })
    }

    fun setRemoteAppContext(appId: String?, appName: String?) {
        if (canceled || terminalGate.isFinished) return
        remoteAppId = appId?.trim()?.takeIf { it.isNotEmpty() }
        remoteAppName = appName?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun resetPostprocessContext() {
        postprocessInputContext = null
        remoteAppId = null
        remoteAppName = null
    }

    private fun currentPostprocessInputContext(): LlmPostProcessor.InputFieldContext? {
        val enabled = try {
            prefs.postprocInputContextEnabled && prefs.postProcessEnabled && prefs.hasLlmKeys()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read postprocess input-context settings", t)
            false
        }
        return postprocessInputContext.takeIf { enabled }
    }

    private fun recordPcmFrameStats(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (sampleRate > 0 && channels > 0 && pcm.isNotEmpty()) {
            historyAudioCapture?.onAudioFrame(pcm, sampleRate, channels)
            pcmBytesForStats += pcm.size.toLong()
            val denom = sampleRate.toLong() * channels.toLong() * 2L
            if (denom > 0L) {
                lastAudioMsForStats = (pcmBytesForStats * 1000L / denom).coerceAtLeast(0L)
            }
        }
    }

    fun onPcmFrame(pcm: ByteArray, sampleRate: Int, channels: Int) {
        inputContextDeferred?.complete(null)
        val e = engine
        if (e !is ExternalPcmConsumer) return

        recordPcmFrameStats(pcm, sampleRate, channels)
        val input = voxLockInput
        if (input != null) {
            if (sampleRate > 0 && channels == 1 && pcm.isNotEmpty()) {
                val sent = input.trySend(PcmFrame(pcm, sampleRate))
                if (sent.isFailure && !sent.isClosed) {
                    voxLockJob?.cancel()
                    reportVoxLockInputError(context.getString(R.string.voxlock_input_overload))
                }
            }
            return
        }
        try {
            e.appendPcm(pcm, sampleRate, channels)
        } catch (t: Throwable) {
            Log.w(TAG, "appendPcm failed for sid=$id", t)
        }
    }

    suspend fun sendPcmFrame(pcm: ByteArray, sampleRate: Int, channels: Int) {
        inputContextDeferred?.complete(null)
        val e = engine
        if (e !is ExternalPcmConsumer) return

        recordPcmFrameStats(pcm, sampleRate, channels)
        val input = voxLockInput
        if (input != null) {
            if (sampleRate > 0 && channels == 1 && pcm.isNotEmpty()) {
                try {
                    input.send(PcmFrame(pcm, sampleRate))
                } catch (_: ClosedSendChannelException) {
                    return
                }
            }
            return
        }
        try {
            e.appendPcm(pcm, sampleRate, channels)
        } catch (t: Throwable) {
            Log.w(TAG, "appendPcm failed for sid=$id", t)
        }
    }

    override fun onFinal(text: String) {
        if (canceled || !terminalGate.tryFinish()) return
        voxLockInput?.cancel()
        releaseAutoStopSuppression()
        transitionAudioInputToRecognition()
        historyTiming?.end(AsrHistoryTimingStage.RECOGNITION)
        historyTiming?.begin(AsrHistoryTimingStage.POSTPROCESS)
        cancelProcessingTimeout()
        processingEndUptimeMs = SystemClock.uptimeMillis()
        historyAudioCapture?.complete()
        historyAudioCapture = null
        (engine as? AudioFrameSinkOwner)?.audioFrameSink = null
        if (prefs.disableAsrHistory) AsrHistoryAudioStore(context).delete(historyRecordId)
        // 若尚未收到 onStopped，则以当前时间近似计算一次时长
        if (lastAudioMsForStats == 0L && sessionStartUptimeMs > 0L) {
            try {
                val dur = (SystemClock.uptimeMillis() - sessionStartUptimeMs).coerceAtLeast(0)
                lastAudioMsForStats = dur
                sessionStartUptimeMs = 0L
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to compute audio duration on final", t)
            }
        }
        lastRequestDurationMs = engine.resolvedFinalRequestDurationMsOr(lastRequestDurationMs)
        prefs.recordPrimaryAsrRuntimeRequestIfSuccessful(
            engine = engine,
            fallbackPrimaryVendorId = resolveFinalVendorIdForRecord(),
            audioMs = lastAudioMsForStats,
            requestMs = lastRequestDurationMs
        )
        val doAi = try {
            !skipAiPostProcess && prefs.postProcessEnabled && prefs.hasLlmKeys()
        } catch (
            _: Throwable
        ) {
            false
        }
        val doTranslate = try {
            prefs.translationEnabled
        } catch (
            _: Throwable
        ) {
            false
        }
        if (doAi) {
            if (!hasAsrPartial && text.isNotEmpty()) {
                hasAsrPartial = true
                safe { callbacks.onPartialWithStage(id, text, "asr") }
            }
            // 执行带 AI 的完整后处理链（IO 在线程内切换）
            sessionScope.launch(Dispatchers.Main) {
                if (canceled) return@launch
                val typewriterEnabled = try {
                    prefs.postprocTypewriterEnabled
                } catch (
                    _: Throwable
                ) {
                    true
                }
                var postprocCommitted = false
                var lastPostprocTarget: String? = null
                val typewriter = if (typewriterEnabled) {
                    TypewriterTextAnimator(
                        scope = this,
                        onEmit = emit@{ typed ->
                            if (canceled || postprocCommitted) return@emit
                            if (typed.isEmpty() || typed == lastPostprocPreview) return@emit
                            lastPostprocPreview = typed
                            safe { callbacks.onPartialWithStage(id, typed, "post_process") }
                        },
                        frameDelayMs = 35L,
                        idleStopDelayMs = 1200L,
                        normalTargetFrames = 18,
                        normalMaxStep = 6,
                        rushTargetFrames = 8,
                        rushMaxStep = 24
                    )
                } else {
                    null
                }
                val onStreamingUpdate: ((String) -> Unit)? = typewriter?.let { animator ->
                    onStreamingUpdate@{ streamed ->
                        if (canceled || postprocCommitted) return@onStreamingUpdate
                        if (streamed.isEmpty() ||
                            streamed == lastPostprocTarget
                        ) {
                            return@onStreamingUpdate
                        }
                        val prevStream = lastPostprocTarget
                        lastPostprocTarget = streamed
                        StreamingPreviewDiag.logVerbose(
                            category = "asr",
                            event = "ai_stream",
                            prev = prevStream,
                            next = streamed,
                            extra = mapOf("src" to sourceTag, "id" to id, "tw" to true)
                        )
                        val current = animator.currentText()
                        StreamingPreviewDiag.logVerbose(
                            category = "asr",
                            event = "typewriter_submit",
                            prev = current,
                            next = streamed,
                            extra = mapOf("src" to sourceTag, "rush" to false)
                        )
                        animator.submit(streamed)
                    }
                }
                var aiUsed = false
                var aiPostMs = 0L
                var aiPostStatus = com.brycewg.asrkb.store.AsrHistoryStore.AiPostStatus.NONE
                var llmVendorId: String? = null
                var promptSelection: com.brycewg.asrkb.store.PromptSelectionStatus? = null
                var translation: com.brycewg.asrkb.store.TranslationRecord? = null
                var out = try {
                    val res = com.brycewg.asrkb.util.AsrFinalFilters.applyWithAi(
                        context,
                        prefs,
                        text,
                        inputContext = currentPostprocessInputContext(),
                        onStreamingUpdate = onStreamingUpdate,
                        aiTimingObserver = object : com.brycewg.asrkb.util.AsrFinalFilters.AiPostprocessTimingObserver {
                            override fun onAiPostprocessStarted() {
                                historyTiming?.end(AsrHistoryTimingStage.POSTPROCESS)
                                historyTiming?.begin(AsrHistoryTimingStage.AI_POSTPROCESS)
                            }

                            override fun onAiPostprocessFinished() {
                                historyTiming?.end(AsrHistoryTimingStage.AI_POSTPROCESS)
                                historyTiming?.begin(AsrHistoryTimingStage.POSTPROCESS)
                            }

                            override fun onPromptSelectionStarted() {
                                historyTiming?.end(AsrHistoryTimingStage.POSTPROCESS)
                                historyTiming?.begin(AsrHistoryTimingStage.PROMPT_SELECTION)
                            }

                            override fun onPromptSelectionFinished() {
                                historyTiming?.end(AsrHistoryTimingStage.PROMPT_SELECTION)
                                historyTiming?.begin(AsrHistoryTimingStage.POSTPROCESS)
                            }
                        },
                        // 外部识别链路同样属于自动流程。
                        promptSelectionMode = com.brycewg.asrkb.util.AsrFinalFilters.PromptSelectionMode.AUTO_IF_ENABLED,
                        isCancelled = { canceled },
                        appIdOverride = remoteAppId,
                        appNameOverride = remoteAppName,
                        allowLocalAppLookup = allowLocalAppLookup
                    )
                    aiUsed = (res.usedAi && res.ok)
                    aiPostMs = if (res.attempted) res.llmMs else 0L
                    aiPostStatus = when {
                        res.attempted && aiUsed -> com.brycewg.asrkb.store.AsrHistoryStore.AiPostStatus.SUCCESS
                        res.attempted -> com.brycewg.asrkb.store.AsrHistoryStore.AiPostStatus.FAILED
                        else -> com.brycewg.asrkb.store.AsrHistoryStore.AiPostStatus.NONE
                    }
                    llmVendorId = res.llmVendorId
                    promptSelection = res.promptSelectionStatus

                    val processed = res.text
                    val finalOut = processed.ifBlank {
                        // AI 返回空：回退到简单后处理（包含正则/繁体）
                        try {
                            com.brycewg.asrkb.util.AsrFinalFilters.applySimple(
                                context,
                                prefs,
                                text
                            )
                        } catch (_: Throwable) {
                            text
                        }
                    }
                    if (typewriter != null && aiUsed && finalOut.isNotEmpty()) {
                        val current = typewriter.currentText()
                        StreamingPreviewDiag.logVerbose(
                            category = "asr",
                            event = "typewriter_submit",
                            prev = current,
                            next = finalOut,
                            extra = mapOf("src" to sourceTag, "rush" to true)
                        )
                        typewriter.submit(finalOut, rush = true)
                        val finalLen = finalOut.length
                        val t0 = SystemClock.uptimeMillis()
                        while (!canceled &&
                            (SystemClock.uptimeMillis() - t0) < 2_000L &&
                            typewriter.currentText().length != finalLen
                        ) {
                            delay(20)
                        }
                    }
                    val twLen = typewriter?.currentText()?.length ?: -1
                    try {
                        DebugLogManager.logBase(
                            category = "asr",
                            event = "ai_commit",
                            data = StreamingPreviewDiag.shape(lastAsrPartial, finalOut) + mapOf(
                                "src" to sourceTag,
                                "id" to id,
                                "aiUsed" to aiUsed,
                                "twLen" to twLen,
                                "timedOut" to (typewriter != null && aiUsed && twLen != finalOut.length)
                            )
                        )
                    } catch (_: Throwable) { }
                    finalOut
                } catch (t: Throwable) {
                    Log.w(TAG, "applyWithAi failed, fallback to simple", t)
                    aiUsed = false
                    aiPostMs = 0L
                    aiPostStatus = com.brycewg.asrkb.store.AsrHistoryStore.AiPostStatus.FAILED
                    try {
                        com.brycewg.asrkb.util.AsrFinalFilters.applySimple(context, prefs, text)
                    } catch (_: Throwable) {
                        text
                    }
                } finally {
                    postprocCommitted = true
                    typewriter?.cancel()
                }
                if (canceled) return@launch
                try {
                    out = com.brycewg.asrkb.translation.TranslationPipeline.translate(context, prefs, out, historyTiming) { translation = it }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    archiveHistoryFailure(
                        status = AsrHistoryStore.AsrHistoryStatus.FAILED,
                        failStage = AsrHistoryStore.AsrHistoryFailStage.TRANSLATION,
                        failReasonCode = "translation_failed",
                        rawText = text,
                        audioAlreadySaved = true
                    )
                    safe { callbacks.onError(id, 500, context.getString(com.brycewg.asrkb.R.string.translation_failed)) }
                    safe { callbacks.onState(id, STATE_IDLE, "translation_error") }
                    resetPostprocessContext()
                    callbacks.onSessionDone(id)
                    return@launch
                }
                if (canceled) return@launch
                transitionPostprocessToDelivery()
                // 记录使用统计与识别历史（来源标记为 external；尊重开关）
                try {
                    val commitTimestamp = System.currentTimeMillis()
                    val audioMs = lastAudioMsForStats
                    val totalElapsedMs = popTotalElapsedMsForStats()
                    val procMs = computeProcMsForStats()
                    val chars = try {
                        com.brycewg.asrkb.util.TextSanitizer.countEffectiveChars(out)
                    } catch (
                        _: Throwable
                    ) {
                        out.length
                    }
                    val vendorIdForRecord = resolveFinalVendorIdForRecord()
                    if (out.isNotBlank()) {
                        AnalyticsManager.recordAsrEvent(
                            context = context,
                            vendorId = vendorIdForRecord,
                            audioMs = audioMs,
                            procMs = procMs,
                            source = sourceTag,
                            aiProcessed = aiUsed,
                            charCount = chars
                        )
                        if (!prefs.disableUsageStats) {
                            prefs.recordUsageCommit(
                                sourceTag,
                                vendorIdForRecord,
                                audioMs,
                                chars,
                                procMs,
                                timestamp = commitTimestamp,
                                aiProcessed = aiUsed
                            )
                        }
                    }
                    if (!prefs.disableAsrHistory) {
                        if (out.isBlank()) {
                            archiveHistoryFailure(
                                status = AsrHistoryStore.AsrHistoryStatus.FAILED,
                                failStage = AsrHistoryStore.AsrHistoryFailStage.RECOGNITION,
                                failReasonCode = AsrFailReasonCodes.EMPTY_RESULT,
                                rawText = text.takeIf { it.isNotBlank() } ?: lastPartialText,
                                audioAlreadySaved = true
                            )
                        } else {
                            persistSuccessfulHistory(
                                text = out,
                                rawText = text,
                                audioMs = audioMs,
                                totalElapsedMs = totalElapsedMs,
                                procMs = procMs,
                                chars = chars,
                                vendorId = vendorIdForRecord,
                                aiProcessed = aiUsed,
                                aiPostMs = aiPostMs,
                                aiPostStatus = aiPostStatus,
                                llmVendorId = llmVendorId,
                                promptSelection = promptSelection,
                                translation = translation,
                                timestamp = commitTimestamp
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add ASR history ($sourceTag, ai)", e)
                }
                if (canceled) return@launch
                safe {
                    callbacks.onFinalWithMetadata(
                        id,
                        out,
                        rawText = text,
                        polished = aiUsed,
                        durationMs = lastAudioMsForStats
                    )
                }
                safe { callbacks.onState(id, STATE_IDLE, "final") }
                resetPostprocessContext()
                try {
                    callbacks.onSessionDone(id)
                } catch (
                    t: Throwable
                ) {
                    Log.w(TAG, "remove session on final failed", t)
                }
            }
        } else if (doTranslate) {
            sessionScope.launch(Dispatchers.Main) {
                if (canceled) return@launch
                var out = try {
                    com.brycewg.asrkb.util.AsrFinalFilters.applySimple(context, prefs, text)
                } catch (t: Throwable) {
                    Log.w(TAG, "applySimple failed, fallback to raw text", t)
                    text
                }
                var translation: com.brycewg.asrkb.store.TranslationRecord? = null
                try {
                    out = com.brycewg.asrkb.translation.TranslationPipeline.translate(
                        context,
                        prefs,
                        out,
                        historyTiming,
                        enabled = true
                    ) { translation = it }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    archiveHistoryFailure(
                        status = AsrHistoryStore.AsrHistoryStatus.FAILED,
                        failStage = AsrHistoryStore.AsrHistoryFailStage.TRANSLATION,
                        failReasonCode = "translation_failed",
                        rawText = text,
                        audioAlreadySaved = true
                    )
                    safe { callbacks.onError(id, 500, context.getString(com.brycewg.asrkb.R.string.translation_failed)) }
                    safe { callbacks.onState(id, STATE_IDLE, "translation_error") }
                    resetPostprocessContext()
                    callbacks.onSessionDone(id)
                    return@launch
                }
                if (canceled) return@launch
                completeSimpleFinal(text, out, translation)
            }
        } else {
            if (canceled) return
            val out = try {
                com.brycewg.asrkb.util.AsrFinalFilters.applySimple(context, prefs, text)
            } catch (t: Throwable) {
                Log.w(TAG, "applySimple failed, fallback to raw text", t)
                text
            }
            completeSimpleFinal(text, out, null)
        }
    }

    private fun completeSimpleFinal(
        rawText: String,
        out: String,
        translation: com.brycewg.asrkb.store.TranslationRecord?
    ) {
        try {
            DebugLogManager.logBase(
                category = "asr",
                event = "ai_commit",
                data = StreamingPreviewDiag.shape(lastAsrPartial, out) + mapOf(
                    "src" to sourceTag,
                    "id" to id,
                    "aiUsed" to false
                )
            )
        } catch (_: Throwable) { }
        transitionPostprocessToDelivery()
        // 记录使用统计与识别历史（来源标记为 external；尊重开关）
        try {
            val commitTimestamp = System.currentTimeMillis()
            val audioMs = lastAudioMsForStats
            val totalElapsedMs = popTotalElapsedMsForStats()
            val procMs = computeProcMsForStats()
            val chars = try {
                com.brycewg.asrkb.util.TextSanitizer.countEffectiveChars(out)
            } catch (
                _: Throwable
            ) {
                out.length
            }
            val vendorIdForRecord = resolveFinalVendorIdForRecord()
            if (out.isNotBlank()) {
                AnalyticsManager.recordAsrEvent(
                    context = context,
                    vendorId = vendorIdForRecord,
                    audioMs = audioMs,
                    procMs = procMs,
                    source = sourceTag,
                    aiProcessed = false,
                    charCount = chars
                )
                if (!prefs.disableUsageStats) {
                    prefs.recordUsageCommit(
                        sourceTag,
                        vendorIdForRecord,
                        audioMs,
                        chars,
                        procMs,
                        timestamp = commitTimestamp,
                        aiProcessed = false
                    )
                }
            }
            if (!prefs.disableAsrHistory) {
                if (out.isBlank()) {
                    archiveHistoryFailure(
                        status = AsrHistoryStore.AsrHistoryStatus.FAILED,
                        failStage = AsrHistoryStore.AsrHistoryFailStage.RECOGNITION,
                        failReasonCode = AsrFailReasonCodes.EMPTY_RESULT,
                        rawText = rawText.takeIf { it.isNotBlank() } ?: lastPartialText,
                        audioAlreadySaved = true
                    )
                } else {
                    persistSuccessfulHistory(
                        text = out,
                        rawText = rawText,
                        audioMs = audioMs,
                        totalElapsedMs = totalElapsedMs,
                        procMs = procMs,
                        chars = chars,
                        vendorId = vendorIdForRecord,
                        aiProcessed = false,
                        translation = translation,
                        timestamp = commitTimestamp
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add ASR history ($sourceTag, simple)", e)
        }
        safe {
            callbacks.onFinalWithMetadata(
                id,
                out,
                rawText = rawText,
                polished = false,
                durationMs = lastAudioMsForStats
            )
        }
        safe { callbacks.onState(id, STATE_IDLE, "final") }
        resetPostprocessContext()
        try {
            callbacks.onSessionDone(id)
        } catch (
            t: Throwable
        ) {
            Log.w(TAG, "remove session on final failed", t)
        }
    }

    override fun onError(message: String) {
        if (canceled || !terminalGate.tryFinish()) return
        voxLockInput?.cancel()
        resetPostprocessContext()
        releaseAutoStopSuppression()
        processingEndUptimeMs = SystemClock.uptimeMillis()
        cancelLocalModelReadyWait()
        cancelProcessingTimeout()
        archiveHistoryFailure(
            status = AsrHistoryStore.AsrHistoryStatus.FAILED,
            failStage = currentHistoryFailStage(),
            failReasonCode = AsrErrorMessageMapper.classify(context, message),
            rawText = lastPartialText
        )
        historyAudioCapture = null
        (engine as? AudioFrameSinkOwner)?.audioFrameSink = null
        safe {
            callbacks.onError(id, 500, message)
            callbacks.onState(id, STATE_ERROR, message)
        }
        resetPostprocessContext()
        try {
            callbacks.onSessionDone(id)
        } catch (
            t: Throwable
        ) {
            Log.w(TAG, "remove session on error failed", t)
        }
    }

    override fun onPartial(text: String) {
        if (canceled || terminalGate.isFinished) return
        if (text.isNotEmpty()) {
            if (text != lastAsrPartial) {
                StreamingPreviewDiag.logVerbose(
                    category = "asr",
                    event = "partial",
                    prev = lastAsrPartial,
                    next = text,
                    extra = mapOf("src" to sourceTag, "id" to id)
                )
                lastAsrPartial = text
            }
            hasAsrPartial = true
            lastPartialText = text
            safe { callbacks.onPartialWithStage(id, text, "asr") }
        }
    }

    override fun onStopped() {
        if (canceled || terminalGate.isFinished) return
        transitionAudioInputToRecognition()
        // 计算一次会话录音时长
        if (sessionStartUptimeMs > 0L) {
            try {
                val dur = (SystemClock.uptimeMillis() - sessionStartUptimeMs).coerceAtLeast(0)
                lastAudioMsForStats = dur
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to compute audio duration on stop", t)
            } finally {
                sessionStartUptimeMs = 0L
            }
        }
        if (processingStartUptimeMs == 0L) {
            processingStartUptimeMs = SystemClock.uptimeMillis()
        }
        markLocalModelProcessingStartIfNeeded()
        safe { callbacks.onState(id, STATE_PROCESSING, "processing") }
        scheduleProcessingTimeoutIfNeeded()
    }

    override fun onAmplitude(amplitude: Float) {
        if (canceled || terminalGate.isFinished) return
        safe { callbacks.onAmplitude(id, amplitude) }
    }

    override fun onBackupAsrLoading(backupVendor: AsrVendor) {
        if (canceled || terminalGate.isFinished) return
        safe { callbacks.onState(id, STATE_PROCESSING, context.getString(R.string.status_backup_asr_loading)) }
    }

    override fun onBackupAsrRecognizing(backupVendor: AsrVendor) {
        if (canceled || terminalGate.isFinished) return
        safe {
            callbacks.onState(
                id,
                STATE_PROCESSING,
                context.getString(R.string.status_backup_asr_recognizing)
            )
        }
    }

    private fun archiveHistoryFailure(
        status: AsrHistoryStore.AsrHistoryStatus,
        failStage: AsrHistoryStore.AsrHistoryFailStage,
        failReasonCode: String,
        rawText: String? = lastPartialText,
        audioAlreadySaved: Boolean = false
    ): Boolean {
        snapshotAudioDurationIfPossible()
        val timingTrace = historyTiming?.complete(completed = false)
        historyTiming = null
        return AsrHistoryFailureRecorder.archive(
            context = context,
            prefs = prefs,
            capture = historyAudioCapture,
            recordId = historyRecordId,
            source = sourceTag,
            vendorId = resolveFinalVendorIdForRecord(),
            audioMs = lastAudioMsForStats,
            totalElapsedMs = timingTrace?.totalElapsedMs ?: peekTotalElapsedMsForStats(),
            procMs = timingTrace
                ?.stageDurationMs(AsrHistoryTimingStage.RECOGNITION)
                ?.takeIf { it > 0L }
                ?: lastRequestDurationMs
                ?: 0L,
            rawText = rawText,
            status = status,
            failStage = failStage,
            failReasonCode = failReasonCode,
            timingTrace = timingTrace,
            audioAlreadySaved = audioAlreadySaved
        )
    }

    private fun transitionAudioInputToRecognition() {
        historyTiming?.apply {
            end(AsrHistoryTimingStage.AUDIO_INPUT)
            begin(AsrHistoryTimingStage.RECOGNITION)
        }
    }

    private fun transitionPostprocessToDelivery() {
        historyTiming?.apply {
            end(AsrHistoryTimingStage.POSTPROCESS)
            begin(AsrHistoryTimingStage.TEXT_DELIVERY)
        }
    }

    private fun persistSuccessfulHistory(
        text: String,
        rawText: String,
        audioMs: Long,
        totalElapsedMs: Long,
        procMs: Long,
        chars: Int,
        vendorId: String,
        aiProcessed: Boolean,
        aiPostMs: Long = 0L,
        aiPostStatus: AsrHistoryStore.AiPostStatus = AsrHistoryStore.AiPostStatus.NONE,
        llmVendorId: String? = null,
        promptSelection: PromptSelectionStatus? = null,
        translation: com.brycewg.asrkb.store.TranslationRecord? = null,
        timestamp: Long = System.currentTimeMillis()
    ) {
        val timingTrace = takeSuccessfulTimingTrace()
        val record = AsrHistoryStore.AsrHistoryRecord(
            id = historyRecordId,
            timestamp = timestamp,
            text = text,
            rawText = rawText,
            vendorId = vendorId,
            audioMs = audioMs,
            totalElapsedMs = timingTrace?.totalElapsedMs ?: totalElapsedMs,
            procMs = procMs,
            source = sourceTag,
            aiProcessed = aiProcessed,
            aiPostMs = aiPostMs,
            aiPostStatus = aiPostStatus,
            llmVendorId = llmVendorId,
            charCount = chars,
            timingTrace = timingTrace,
            promptSelection = promptSelection,
            translation = translation
        )
        val retention = prefs.audioHistoryRetentionCount
        sessionScope.launch(Dispatchers.IO) {
            try {
                val store = AsrHistoryStore(context)
                store.add(record)
                AsrHistoryAudioStore.pruneAsync(
                    context,
                    retention
                )
                timingTrace?.let { trace ->
                    com.brycewg.asrkb.store.AsrHistoryTimingDiagnostics.logSaved(sourceTag, trace)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add ASR history ($sourceTag)", e)
            }
        }
    }

    private fun takeSuccessfulTimingTrace(): AsrHistoryTimingTrace? {
        val timing = historyTiming ?: return null
        timing.end(AsrHistoryTimingStage.TEXT_DELIVERY)
        val trace = timing.complete()
        historyTiming = null
        return trace
    }

    private fun currentHistoryFailStage(): AsrHistoryStore.AsrHistoryFailStage = if (engine?.isRunning == true) {
        AsrHistoryStore.AsrHistoryFailStage.RECORDING
    } else {
        AsrHistoryStore.AsrHistoryFailStage.RECOGNITION
    }

    private fun snapshotAudioDurationIfPossible() {
        if (sessionStartUptimeMs == 0L || lastAudioMsForStats != 0L) return
        try {
            val now = SystemClock.uptimeMillis()
            if (now >= sessionStartUptimeMs) {
                lastAudioMsForStats = now - sessionStartUptimeMs
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to snapshot audio duration", t)
        }
    }

    private fun peekTotalElapsedMsForStats(): Long {
        val start = sessionStartTotalUptimeMs
        if (start <= 0L) return 0L
        val now = try {
            SystemClock.uptimeMillis()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to peek total elapsed ms", t)
            return 0L
        }
        return if (now >= start) (now - start).coerceAtLeast(0L) else 0L
    }

    private fun safeBackupSensitivityTier(): Int = try {
        prefs.backupAsrTimeoutSensitivity
    } catch (_: Throwable) {
        1
    }
}
