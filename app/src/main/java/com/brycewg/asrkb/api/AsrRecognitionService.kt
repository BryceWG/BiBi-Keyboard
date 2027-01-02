/**
 * Android 标准 `RecognitionService` 适配入口。
 *
 * 归属模块：api
 */
package com.brycewg.asrkb.api

import android.content.Context
import android.content.ContextParams
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.asr.*
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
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
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.store.debug.StreamingPreviewDiag
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import com.brycewg.asrkb.store.recordPrimaryAsrRuntimeRequestIfSuccessful
import com.brycewg.asrkb.util.TypewriterTextAnimator
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Android 标准语音识别服务实现
 */
internal fun recognitionServiceRmsFromAmplitude(amplitude: Float): Float = -2f + amplitude * 12f

class AsrRecognitionService : RecognitionService() {

    companion object {
        private const val TAG = "AsrRecognitionSvc"
        private const val EXTRA_USED_BACKUP_ASR = "com.brycewg.asrkb.extra.USED_BACKUP_ASR"
        private const val LOCAL_MODEL_READY_WAIT_CONSUMED = -1L
        private const val CATALOG_WAIT_MAX_MS = 3_000L
    }

    private val prefs by lazy { Prefs(this) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val parallelEngineFactory = AsrParallelEngineFactory()
    private val directMicrophoneEngineFactory = AsrDirectMicrophoneEngineFactory()

    // 当前活动会话与冷启等待任务
    private var currentSession: RecognitionSession? = null
    private var pendingStartJob: Job? = null

    override fun onDestroy() {
        super.onDestroy()
        try {
            pendingStartJob?.cancel()
            pendingStartJob = null
            currentSession?.cancel()
            currentSession = null
            serviceScope.cancel()
        } catch (t: Throwable) {
            Log.w(TAG, "onDestroy cleanup failed", t)
        }
    }

    override fun onStartListening(intent: Intent, callback: Callback) {
        Log.d(TAG, "onStartListening called")

        // 检查录音权限
        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            Log.w(TAG, "Recording permission not granted")
            callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }

        // 校验调用方录音权限（系统通常已做校验，但此处显式防御，避免成为权限代理录音入口）
        val callingHasPermission = checkCallingOrSelfPermission(
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!callingHasPermission) {
            Log.w(TAG, "Calling app missing RECORD_AUDIO permission")
            callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }

        // 检查是否有活动会话
        // 根据 SpeechRecognizer 文档，在上一次会话触发 onResults/onError 之前
        // 再次调用 startListening 应当直接返回 ERROR_RECOGNIZER_BUSY
        if (currentSession != null || pendingStartJob != null) {
            Log.w(TAG, "Recognizer busy - session already running")
            callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            return
        }

        // 冷启动时等待后台插件目录加载完成，避免直接因 INITIALIZING 报错
        if (AsrProviderRegistry.isPluginCatalogInitializing()) {
            val startMs = SystemClock.uptimeMillis()
            val waitJob = serviceScope.launch {
                val ready = JsPluginProviderRegistrar.awaitInFlightRegistration(CATALOG_WAIT_MAX_MS)
                val waitedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
                try {
                    DebugLogManager.logBase(
                        this@AsrRecognitionService,
                        "asr",
                        "speech_recognizer_catalog_wait",
                        mapOf("waitedMs" to waitedMs, "ready" to ready)
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to log speech recognizer catalog wait", t)
                }
                pendingStartJob = null
                startListeningWithCatalogReady(intent, callback)
            }
            pendingStartJob = waitJob
            waitJob.invokeOnCompletion {
                if (pendingStartJob === waitJob) pendingStartJob = null
            }
            return
        }

        startListeningWithCatalogReady(intent, callback)
    }

    private fun startListeningWithCatalogReady(intent: Intent, callback: Callback) {
        // 解析 RecognizerIntent 参数
        val config = parseRecognizerIntent(intent)
        Log.d(
            TAG,
            "Parsed external config: language=${config.language}, partialResults=${config.partialResults}"
        )
        // language 等参数仅用于日志/回调控制（如是否返回 partialResults），
        // 不会影响内部供应商选择、本地/云端模型或具体识别配置，相关行为完全由 Prefs 决定。

        // 创建会话（先创建以便作为 listener 传递给引擎）
        val session = RecognitionSession(
            callback = callback,
            config = config
        )

        // 构建引擎
        val engineContext = createEngineContext(callback)
        val route = resolvePrimaryAsrEntryRoute(prefs)
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        val engine = buildEngine(engineContext, session, route, backupRoute)
        if (engine == null) {
            Log.e(TAG, "Failed to build ASR engine")
            try {
                DebugLogManager.logBase(
                    this,
                    "asr",
                    "speech_recognizer_engine_unavailable",
                    mapOf(
                        "providerId" to route.providerId.value,
                        "reason" to (route.unavailableReasonOrNull()?.name?.lowercase() ?: "unavailable")
                    )
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to log unavailable speech recognizer engine", t)
            }
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }

        // 设置引擎并激活会话
        session.setEngine(engine, route, backupRoute)
        currentSession = session

        // 通知就绪
        try {
            callback.readyForSpeech(Bundle())
        } catch (t: Throwable) {
            Log.w(TAG, "readyForSpeech callback failed", t)
        }

        // 启动引擎
        session.start()
    }

    override fun onStopListening(callback: Callback) {
        Log.d(TAG, "onStopListening called")
        if (currentSession == null && pendingStartJob != null) {
            pendingStartJob?.cancel()
            pendingStartJob = null
            try {
                callback.error(SpeechRecognizer.ERROR_NO_MATCH)
            } catch (t: Throwable) {
                Log.w(TAG, "stopListening error callback failed during catalog wait", t)
            }
            return
        }
        currentSession?.stop()
    }

    override fun onCancel(callback: Callback) {
        Log.d(TAG, "onCancel called")
        pendingStartJob?.cancel()
        pendingStartJob = null
        currentSession?.cancel()
        currentSession = null
    }

    /**
     * 解析 RecognizerIntent 参数
     */
    private fun parseRecognizerIntent(intent: Intent): RecognitionConfig {
        // 语言选择优先级：EXTRA_LANGUAGE > EXTRA_LANGUAGE_PREFERENCE > 默认（null 表示走应用内配置/自动检测）
        val language = intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
            ?: intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE)
        val partialResults = intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        val maxResults = intent.getIntExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1).coerceAtLeast(1)
        return RecognitionConfig(
            language = language,
            partialResults = partialResults,
            maxResults = maxResults
        )
    }

    private fun createEngineContext(callback: Callback): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
        return try {
            Api31.createAttributionContext(this, callback)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to create attribution context; fallback to service context", t)
            this
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31 {
        fun createAttributionContext(service: Context, callback: Callback): Context {
            val params = ContextParams.Builder()
                .setNextAttributionSource(callback.callingAttributionSource)
                .build()
            return service.createContext(params)
        }
    }

    /**
     * 构建 ASR 引擎。
     */
    private fun buildEngine(
        engineContext: Context,
        listener: RecognitionSession,
        route: AsrEntryRoute,
        backupRoute: AsrEntryRoute
    ): StreamingAsrEngine? {
        val requestDurationCallback: (Long) -> Unit = { ms -> listener.onRequestDuration(ms) }
        return when (route) {
            is AsrEntryRoute.Legacy -> {
                val parallelEngine = parallelEngineFactory.createOrNull(
                    context = engineContext,
                    scope = serviceScope,
                    prefs = prefs,
                    listener = listener,
                    primaryRoute = route,
                    backupRoute = backupRoute,
                    externalPcmInput = false,
                    onPrimaryRequestDuration = requestDurationCallback,
                    onBackupRequestDuration = requestDurationCallback,
                    providerRequestSource = ProviderRequestSource.SPEECH_RECOGNIZER,
                    providerLanguage = listener.providerLanguage,
                    providerSessionId = listener.providerSessionId
                )
                if (parallelEngine != null) return parallelEngine
                directMicrophoneEngineFactory.createOrNull(
                    context = engineContext,
                    scope = serviceScope,
                    prefs = prefs,
                    listener = listener,
                    vendor = route.vendor,
                    preferences = prefs.asrEngineModePreferencesSnapshot(),
                    source = AsrEngineConstructionSource.SpeechRecognizer,
                    onRequestDuration = requestDurationCallback,
                    siliconFlowServiceModeOverride = route.siliconFlowServiceMode
                )
            }

            is AsrEntryRoute.JsProvider -> {
                if (!isAsrEntryRouteConfigured(engineContext, prefs, route)) return null
                val provider = route.provider ?: return null
                val parallelEngine = parallelEngineFactory.createOrNull(
                    context = engineContext,
                    scope = serviceScope,
                    prefs = prefs,
                    listener = listener,
                    primaryRoute = route,
                    backupRoute = backupRoute,
                    externalPcmInput = false,
                    onPrimaryRequestDuration = requestDurationCallback,
                    onBackupRequestDuration = requestDurationCallback,
                    providerRequestSource = ProviderRequestSource.SPEECH_RECOGNIZER,
                    providerLanguage = listener.providerLanguage,
                    providerSessionId = listener.providerSessionId
                )
                if (parallelEngine != null) return parallelEngine
                directMicrophoneEngineFactory.createOrNull(
                    buildProviderEngineRequest(
                        providerId = route.providerId,
                        context = engineContext,
                        scope = serviceScope,
                        listener = listener,
                        source = ProviderRequestSource.SPEECH_RECOGNIZER,
                        sessionId = listener.providerSessionId,
                        language = listener.providerLanguage,
                        onRequestDuration = requestDurationCallback
                    ),
                    provider
                )
            }

            is AsrEntryRoute.Unavailable -> null
        }
    }

    /**
     * 将内部错误消息映射到 SpeechRecognizer 标准错误码
     */
    private fun mapToSpeechRecognizerError(message: String): Int {
        if (AsrErrorMessageMapper.classify(this, message) in setOf(AsrFailReasonCodes.EMPTY_RESULT, AsrFailReasonCodes.EMPTY_AUDIO_SKIPPED)) {
            return SpeechRecognizer.ERROR_NO_MATCH
        }
        return when {
            message.contains("permission", ignoreCase = true) ->
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            message.contains("network", ignoreCase = true) ||
                message.contains("timeout", ignoreCase = true) ||
                message.contains("connect", ignoreCase = true) ->
                SpeechRecognizer.ERROR_NETWORK
            message.contains("audio", ignoreCase = true) ||
                message.contains("microphone", ignoreCase = true) ||
                message.contains("record", ignoreCase = true) ->
                SpeechRecognizer.ERROR_AUDIO
            message.contains("busy", ignoreCase = true) ->
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            message.contains("server", ignoreCase = true) ||
                message.contains("api", ignoreCase = true) ->
                SpeechRecognizer.ERROR_SERVER
            else -> SpeechRecognizer.ERROR_CLIENT
        }
    }

    /**
     * RecognizerIntent 配置
     */
    private data class RecognitionConfig(
        val language: String?,
        val partialResults: Boolean,
        val maxResults: Int
    )

    /**
     * 识别会话 - 桥接 StreamingAsrEngine.Listener 到 RecognitionService.Callback
     */
    private inner class RecognitionSession(
        private val callback: Callback,
        private val config: RecognitionConfig
    ) : StreamingAsrEngine.Listener {

        val providerSessionId: String = UUID.randomUUID().toString()
        val providerLanguage: String?
            get() = config.language

        private var engine: StreamingAsrEngine? = null
        private var activeRoute: AsrEntryRoute? = null
        private var activeBackupRoute: AsrEntryRoute? = null
        private var autoStopSuppression: AutoCloseable? = null
        private val recordingAudioFocusController = RecordingAudioFocusController(
            this@AsrRecognitionService
        ) { loss ->
            onRecordingAudioFocusLost(loss)
        }

        @Volatile
        var isActive: Boolean = false
            private set

        @Volatile
        private var canceled: Boolean = false

        @Volatile
        private var finished: Boolean = false

        @Volatile
        private var finalReceived: Boolean = false

        private var speechDetected = false
        private var endOfSpeechDelivered = false

        private var sessionStartUptimeMs: Long = 0L
        private var lastAudioMsForTimeout: Long = 0L
        private var lastRequestDurationMs: Long? = null
        private val localModelReadyWaitMs = AtomicLong(0L)
        private var processingTimeoutJob: Job? = null
        private var lastPostprocPreview: String? = null
        private var lastAsrPartial: String? = null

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

        fun setEngine(
            engine: StreamingAsrEngine,
            route: AsrEntryRoute,
            backupRoute: AsrEntryRoute
        ) {
            this.engine = engine
            this.activeRoute = route
            this.activeBackupRoute = backupRoute
        }

        fun start() {
            isActive = true
            canceled = false
            finished = false
            finalReceived = false
            speechDetected = false
            endOfSpeechDelivered = false
            sessionStartUptimeMs = SystemClock.uptimeMillis()
            lastAudioMsForTimeout = 0L
            lastRequestDurationMs = null
            localModelReadyWaitMs.set(0L)
            lastPostprocPreview = null
            lastAsrPartial = null
            cancelProcessingTimeout()
            ensureAutoStopSuppressed()
            if (prefs.duckMediaOnRecordEnabled) {
                recordingAudioFocusController.acquire()
            }
            val isJsProviderRoute = activeRoute is AsrEntryRoute.JsProvider
            val localProviderId = activeRoute?.localProviderIdOrNull()
            engine?.let { startedEngine ->
                if (!isJsProviderRoute) {
                    AsrConnectionWarmer.warmForImmediateUse(this@AsrRecognitionService, prefs)
                }
                LlmConnectionWarmer.warmForImmediateUse(prefs)
                com.brycewg.asrkb.translation.TranslationPreload.onRecordingStarted(this@AsrRecognitionService, prefs)
                if (localProviderId != null) {
                    preloadLocalAsrForImmediateUse(
                        this@AsrRecognitionService,
                        prefs,
                        providerId = localProviderId
                    )
                }
                startedEngine.start()
            }
        }

        fun stop() {
            // 停止录音阶段时标记会话为非活动，避免异常情况下卡在 BUSY 状态
            isActive = false
            releaseAutoStopSuppression()
            snapshotAudioMsForTimeoutIfNeeded()
            deliverEndOfSpeechIfNeeded()
            scheduleProcessingTimeoutIfNeeded()
            try {
                engine?.stop()
            } finally {
                recordingAudioFocusController.release()
            }
        }

        fun cancel() {
            isActive = false
            canceled = true
            finished = true
            releaseAutoStopSuppression()
            cancelProcessingTimeout()
            try {
                engine?.cancelSession()
            } catch (t: Throwable) {
                Log.w(TAG, "Engine cancel failed", t)
            } finally {
                recordingAudioFocusController.release()
            }
        }

        override fun onFinal(text: String) {
            if (canceled || finished || finalReceived) return
            Log.d(TAG, "onFinal: $text")
            isActive = false
            finalReceived = true
            recordingAudioFocusController.release()
            releaseAutoStopSuppression()
            cancelProcessingTimeout()
            snapshotAudioMsForTimeoutIfNeeded()

            val finalEngine = engine
            val usedBackupResult = (finalEngine as? BackupAwareAsrEngine)?.wasLastResultFromBackup() == true
            lastRequestDurationMs = finalEngine.resolvedFinalRequestDurationMsOr(lastRequestDurationMs)
            prefs.recordPrimaryAsrRuntimeRequestIfSuccessful(
                engine = finalEngine,
                fallbackPrimaryVendorId = resolvePrimaryVendorIdForRecord(),
                audioMs = lastAudioMsForTimeout,
                requestMs = lastRequestDurationMs
            )

            val doAi = try {
                prefs.postProcessEnabled && prefs.hasLlmKeys()
            } catch (_: Throwable) {
                false
            }

            serviceScope.launch {
                if (canceled || finished) return@launch
                var processedText = if (doAi) {
                    val allowPartial = config.partialResults
                    val typewriterEnabled =
                        allowPartial &&
                            (
                                try {
                                    prefs.postprocTypewriterEnabled
                                } catch (_: Throwable) {
                                    true
                                }
                                )
                    var postprocCommitted = false
                    var lastPostprocTarget: String? = null
                    val typewriter = if (typewriterEnabled) {
                        TypewriterTextAnimator(
                            scope = this,
                            onEmit = emit@{ typed ->
                                if (canceled || finished || postprocCommitted) return@emit
                                if (typed.isEmpty() || typed == lastPostprocPreview) return@emit
                                lastPostprocPreview = typed
                                deliverPartialResults(typed)
                            },
                            frameDelayMs = 20L,
                            idleStopDelayMs = 1200L
                        )
                    } else {
                        null
                    }
                    val onStreamingUpdate: ((String) -> Unit)? = typewriter?.let { animator ->
                        onStreamingUpdate@{ streamed ->
                            if (canceled || finished || postprocCommitted) return@onStreamingUpdate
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
                                extra = mapOf("src" to "speech", "tw" to true)
                            )
                            val current = animator.currentText()
                            StreamingPreviewDiag.logVerbose(
                                category = "asr",
                                event = "typewriter_submit",
                                prev = current,
                                next = streamed,
                                extra = mapOf("src" to "speech", "rush" to false)
                            )
                            animator.submit(streamed)
                        }
                    }
                    try {
                        val res = com.brycewg.asrkb.util.AsrFinalFilters.applyWithAi(
                            this@AsrRecognitionService,
                            prefs,
                            text,
                            onStreamingUpdate = onStreamingUpdate,
                            promptSelectionMode = com.brycewg.asrkb.util.AsrFinalFilters.PromptSelectionMode.AUTO_IF_ENABLED,
                            isCancelled = { canceled }
                        )
                        val aiUsed = (res.usedAi && res.ok)
                        val finalOut = res.text.ifBlank {
                            try {
                                com.brycewg.asrkb.util.AsrFinalFilters.applySimple(
                                    this@AsrRecognitionService,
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
                                extra = mapOf("src" to "speech", "rush" to true)
                            )
                            typewriter.submit(finalOut, rush = true)
                            val finalLen = finalOut.length
                            val t0 = SystemClock.uptimeMillis()
                            while (!canceled &&
                                !finished &&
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
                                    "src" to "speech",
                                    "aiUsed" to aiUsed,
                                    "twLen" to twLen,
                                    "timedOut" to (
                                        typewriter != null &&
                                            aiUsed &&
                                            twLen != finalOut.length
                                        )
                                )
                            )
                        } catch (_: Throwable) { }
                        finalOut
                    } catch (t: Throwable) {
                        Log.w(TAG, "applyWithAi failed, fallback to simple", t)
                        try {
                            com.brycewg.asrkb.util.AsrFinalFilters.applySimple(
                                this@AsrRecognitionService,
                                prefs,
                                text
                            )
                        } catch (_: Throwable) {
                            text
                        }
                    } finally {
                        postprocCommitted = true
                        typewriter?.cancel()
                    }
                } else {
                    try {
                        com.brycewg.asrkb.util.AsrFinalFilters.applySimple(
                            this@AsrRecognitionService,
                            prefs,
                            text
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "Post-processing failed", t)
                        text
                    }.also { simpleOut ->
                        try {
                            DebugLogManager.logBase(
                                category = "asr",
                                event = "ai_commit",
                                data = StreamingPreviewDiag.shape(lastAsrPartial, simpleOut) + mapOf(
                                    "src" to "speech",
                                    "aiUsed" to false
                                )
                            )
                        } catch (_: Throwable) { }
                    }
                }

                if (canceled || finished) return@launch
                try {
                    processedText = com.brycewg.asrkb.translation.TranslationPipeline.translate(this@AsrRecognitionService, prefs, processedText)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    callback.error(SpeechRecognizer.ERROR_CLIENT)
                    finished = true
                    if (currentSession === this@RecognitionSession) currentSession = null
                    return@launch
                }
                if (canceled || finished) return@launch

                // 构建结果 Bundle
                val results = Bundle().apply {
                    putStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION,
                        arrayListOf(processedText)
                    )
                    // 可选：添加置信度分数
                    putFloatArray(
                        SpeechRecognizer.CONFIDENCE_SCORES,
                        floatArrayOf(1.0f) // 单结果，置信度设为 1.0
                    )
                    putBoolean(EXTRA_USED_BACKUP_ASR, usedBackupResult)
                }

                try {
                    callback.results(results)
                } catch (t: Throwable) {
                    Log.w(TAG, "results callback failed", t)
                }

                finished = true
                // 清理会话
                if (currentSession === this@RecognitionSession) {
                    currentSession = null
                }
            }
        }

        override fun onPartial(text: String) {
            if (canceled || finished || finalReceived) return
            if (text.isEmpty()) return
            if (text != lastAsrPartial) {
                StreamingPreviewDiag.logVerbose(
                    category = "asr",
                    event = "partial",
                    prev = lastAsrPartial,
                    next = text,
                    extra = mapOf("src" to "speech")
                )
                lastAsrPartial = text
            }
            Log.d(TAG, "onPartial: $text")

            // 首次检测到语音时通知
            if (!speechDetected) {
                speechDetected = true
                try {
                    callback.beginningOfSpeech()
                } catch (t: Throwable) {
                    Log.w(TAG, "beginningOfSpeech callback failed", t)
                }
            }

            // 仅当请求了部分结果时才回调
            deliverPartialResults(text)
        }

        override fun onError(message: String) {
            if (canceled || finished || finalReceived) return
            Log.e(TAG, "onError: $message")
            isActive = false
            finished = true
            recordingAudioFocusController.release()
            releaseAutoStopSuppression()
            cancelProcessingTimeout()

            val errorCode = mapToSpeechRecognizerError(message)
            try {
                callback.error(errorCode)
            } catch (t: Throwable) {
                Log.w(TAG, "error callback failed", t)
            }

            // 清理会话
            if (currentSession === this) {
                currentSession = null
            }
        }

        override fun onStopped() {
            if (canceled || finished || finalReceived) return
            Log.d(TAG, "onStopped")
            // 保底将会话标记为非活动，避免仅收到 onStopped 时长期占用 BUSY 状态
            isActive = false
            recordingAudioFocusController.release()
            releaseAutoStopSuppression()
            snapshotAudioMsForTimeoutIfNeeded()
            deliverEndOfSpeechIfNeeded()
            scheduleProcessingTimeoutIfNeeded()
        }

        override fun onAmplitude(amplitude: Float) {
            if (canceled || finished) return
            // 将 0.0-1.0 映射到 Android 惯例的 RMS 范围 (-2.0 to 10.0)
            val rms = recognitionServiceRmsFromAmplitude(amplitude)
            try {
                callback.rmsChanged(rms)
            } catch (t: Throwable) {
                // RMS 回调失败通常不需要记录
            }
        }

        fun onRequestDuration(ms: Long) {
            if (canceled || finished || finalReceived) return
            if (ms <= 0L) return
            val waitMs = localModelReadyWaitMs.getAndSet(LOCAL_MODEL_READY_WAIT_CONSUMED)
            lastRequestDurationMs = if (waitMs > 0L && ms > waitMs) ms - waitMs else ms
        }

        private fun onRecordingAudioFocusLost(loss: RecordingAudioFocusLoss) {
            Log.w(TAG, "Recognition service audio focus lost: $loss")
            if (!isActive || canceled || finished) return
            stop()
        }

        private fun snapshotAudioMsForTimeoutIfNeeded() {
            if (lastAudioMsForTimeout != 0L) return
            val t0 = sessionStartUptimeMs
            if (t0 <= 0L) return
            lastAudioMsForTimeout = (SystemClock.uptimeMillis() - t0).coerceAtLeast(0L)
            sessionStartUptimeMs = 0L
        }

        private fun deliverEndOfSpeechIfNeeded() {
            if (endOfSpeechDelivered) return
            endOfSpeechDelivered = true
            try {
                callback.endOfSpeech()
            } catch (t: Throwable) {
                Log.w(TAG, "endOfSpeech callback failed", t)
            }
        }

        private fun cancelProcessingTimeout() {
            try {
                processingTimeoutJob?.cancel()
            } catch (t: Throwable) {
                Log.w(TAG, "Cancel processing timeout failed", t)
            } finally {
                processingTimeoutJob = null
            }
        }

        private fun resolvePrimaryVendorIdForRecord(): String {
            val routeForRecord = activeRoute ?: return ""
            return routeForRecord.recordVendorId()
        }

        private fun scheduleProcessingTimeoutIfNeeded() {
            // stop->processing 后必须最终回调 results/error；否则会卡住 currentSession，导致后续 startListening 永久 BUSY。
            cancelProcessingTimeout()
            val audioMs = lastAudioMsForTimeout
            val backupEngine = engine as? BackupAwareAsrEngine
            val primaryVendor = backupEngine?.primaryVendor ?: activeRoute?.legacyVendorOrNull()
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
            processingTimeoutJob = serviceScope.launch {
                val shouldDeferForLocalModel = backupEngine == null && localProviderId != null
                if (shouldDeferForLocalModel) {
                    // 本地模型：将超时计时起点推移到“模型加载完成”之后，避免首次加载期间误触发超时
                    val startMs = SystemClock.uptimeMillis()
                    val ok = awaitLocalAsrReady(
                        prefs,
                        maxWaitMs = LOCAL_MODEL_READY_WAIT_MAX_MS,
                        providerId = localProviderId
                    )
                    if (!ok) {
                        // 读取配置失败等异常场景：回退为原有策略（不阻塞、继续计时）
                        Log.w(
                            TAG,
                            "awaitLocalAsrReady returned false, fallback to immediate timeout countdown"
                        )
                    }
                    val readyAt = SystemClock.uptimeMillis()
                    if (ok && readyAt >= startMs) {
                        localModelReadyWaitMs.compareAndSet(0L, (readyAt - startMs).coerceAtLeast(0L))
                    }
                    if (canceled || finished) return@launch
                    if (currentSession !== this@RecognitionSession) return@launch
                }
                delay(timeoutMs)
                if (canceled || finished) return@launch
                if (currentSession !== this@RecognitionSession) return@launch

                Log.w(
                    TAG,
                    "Processing timeout fired (audioMs=$audioMs, timeoutMs=$timeoutMs), forcing session end"
                )
                finished = true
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
                try {
                    // 兜底：以标准错误结束会话，避免客户端永久等待。
                    callback.error(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                } catch (t: Throwable) {
                    Log.w(TAG, "error callback failed on processing timeout", t)
                } finally {
                    if (currentSession === this@RecognitionSession) {
                        currentSession = null
                    }
                }
            }
        }

        private fun safeBackupSensitivityTier(): Int = try {
            prefs.backupAsrTimeoutSensitivity
        } catch (_: Throwable) {
            1
        }

        private fun deliverPartialResults(text: String) {
            if (!config.partialResults) return
            val partialBundle = Bundle().apply {
                putStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION,
                    arrayListOf(text)
                )
            }
            try {
                callback.partialResults(partialBundle)
            } catch (t: Throwable) {
                Log.w(TAG, "partialResults callback failed", t)
            }
        }
    }
}
