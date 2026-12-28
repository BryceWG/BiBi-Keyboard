// Replays archived recognition audio and post-processing without creating usage events.
package com.brycewg.asrkb.ui.history

import android.content.Context
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.asr.AsrEngineConstructionSource
import com.brycewg.asrkb.asr.AsrEngineInvocationMode
import com.brycewg.asrkb.asr.AsrParallelEngineFactory
import com.brycewg.asrkb.asr.AsrPushPcmEngineFactory
import com.brycewg.asrkb.asr.AsrRecordedAudioRouteDecision
import com.brycewg.asrkb.asr.AsrRecordedAudioRouteKind
import com.brycewg.asrkb.asr.AsrRecordedAudioRouteResolver
import com.brycewg.asrkb.asr.AsrTimeoutCalculator
import com.brycewg.asrkb.asr.CancelableAsrEngine
import com.brycewg.asrkb.asr.ExternalPcmConsumer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.ProviderRequestSource
import com.brycewg.asrkb.asr.provider.buildProviderEngineRequest
import com.brycewg.asrkb.asr.provider.resolvedResultProviderIdOr
import com.brycewg.asrkb.asr.providerModelOverrideFor
import com.brycewg.asrkb.store.AsrHistoryAudioStore
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.AsrHistoryTimingDiagnostics
import com.brycewg.asrkb.store.AsrHistoryTimingOrigin
import com.brycewg.asrkb.store.AsrHistoryTimingRecorder
import com.brycewg.asrkb.store.AsrHistoryTimingStage
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptSelectionStatus
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import com.brycewg.asrkb.util.AsrFinalFilters
import com.brycewg.asrkb.util.TextSanitizer
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal class AsrHistoryRerunCoordinator(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val prefs = Prefs(appContext)
    private val store = AsrHistoryStore(appContext)
    private val audioStore = AsrHistoryAudioStore(appContext)

    @Suppress("UNUSED_PARAMETER")
    suspend fun preflight(record: AsrHistoryStore.AsrHistoryRecord): AsrRecordedAudioRouteDecision {
        val localizedContext = LocaleHelper.wrap(appContext)
        return withContext(Dispatchers.IO) {
            AsrRecordedAudioRouteResolver.resolve(localizedContext, prefs)
        }
    }

    suspend fun reRecognize(
        record: AsrHistoryStore.AsrHistoryRecord,
        fixedDecision: AsrRecordedAudioRouteDecision? = null
    ): AsrHistoryStore.AsrHistoryRecord {
        val timingRecorder = AsrHistoryTimingRecorder(AsrHistoryTimingOrigin.RERECOGNITION)
        val localizedContext = LocaleHelper.wrap(appContext)
        // 确认弹窗传入的固定决策优先；否则在读取音频前一次性解析路由并锁定 provider/模型/备选计划。
        val decision = fixedDecision ?: withContext(Dispatchers.IO) {
            AsrRecordedAudioRouteResolver.resolve(localizedContext, prefs)
        }
        logDiag(
            "history_rerun_route_decided",
            mapOf(
                "providerId" to decision.providerId.value,
                "vendor" to (decision.vendor?.id ?: decision.providerId.value),
                "currentModel" to decision.currentModelKey,
                "kind" to decision.kind.name,
                "fallbackModel" to decision.fallbackModelKey,
                "reason" to decision.reasonCode,
                "backup" to decision.backupPolicy.name
            )
        )
        if (!decision.canContinue) {
            logDiag(
                "history_rerun_blocked",
                mapOf(
                    "providerId" to decision.providerId.value,
                    "vendor" to (decision.vendor?.id ?: decision.providerId.value),
                    "reason" to decision.reasonCode
                )
            )
            error(decision.reasonCode)
        }
        timingRecorder.begin(AsrHistoryTimingStage.AUDIO_INPUT)
        val pcm = withContext(Dispatchers.IO) { audioStore.readAudio(record.id) }
            ?: error("audio_unavailable")
        var requestMs = 0L
        val finalText = CompletableDeferred<String>()
        val listener = object : StreamingAsrEngine.Listener {
            override fun onFinal(text: String) {
                finalText.complete(text)
            }
            override fun onError(message: String) {
                finalText.completeExceptionally(IllegalStateException(message))
            }
        }
        var engine: StreamingAsrEngine? = null
        try {
            val runningEngine = createEngine(
                context = localizedContext,
                listener = listener,
                decision = decision
            ) { ms -> requestMs = ms } ?: error("engine_unavailable")
            engine = runningEngine
            logDiag(
                "history_rerun_started",
                mapOf(
                    "providerId" to decision.providerId.value,
                    "vendor" to (decision.vendor?.id ?: decision.providerId.value),
                    "kind" to decision.kind.name,
                    "fileModel" to (decision.fallbackModelKey ?: decision.currentModelKey),
                    "reason" to decision.reasonCode
                )
            )
            runningEngine.start()
            val consumer = runningEngine as? ExternalPcmConsumer ?: error("engine_pcm_unsupported")
            if (!consumer.awaitReady()) error("engine_not_ready")
            pcm.asSequenceOfPcmChunks().forEach { chunk ->
                consumer.appendPcm(chunk, 16_000, 1)
            }
            runningEngine.stop()
            timingRecorder.end(AsrHistoryTimingStage.AUDIO_INPUT)
            timingRecorder.begin(AsrHistoryTimingStage.RECOGNITION)
            val raw = withTimeout(calculateRecognitionTimeoutMs(pcm.size, decision)) { finalText.await() }
            if (raw.isBlank()) error("empty_result")
            timingRecorder.end(AsrHistoryTimingStage.RECOGNITION)
            timingRecorder.begin(AsrHistoryTimingStage.POSTPROCESS)
            val processed = processNormal(raw, timingRecorder)
            timingRecorder.end(AsrHistoryTimingStage.POSTPROCESS)
            val actualProviderId = runningEngine
                .resolvedResultProviderIdOr(decision.providerId.value)
                .ifBlank { decision.providerId.value }
            timingRecorder.begin(AsrHistoryTimingStage.TEXT_DELIVERY)
            val updated = record.copy(
                rawText = raw,
                text = processed.text,
                vendorId = actualProviderId,
                procMs = requestMs,
                aiProcessed = processed.aiUsed,
                aiPostMs = processed.aiMs,
                aiPostStatus = processed.status,
                llmVendorId = processed.llmVendorId,
                promptSelection = processed.promptSelection,
                charCount = TextSanitizer.countEffectiveChars(processed.text),
                status = AsrHistoryStore.AsrHistoryStatus.SUCCESS,
                failStage = AsrHistoryStore.AsrHistoryFailStage.NONE,
                failReasonCode = null
            )
            withContext(Dispatchers.IO) {
                store.updateById(record.id) { updated } ?: error("record_missing")
            }
            timingRecorder.end(AsrHistoryTimingStage.TEXT_DELIVERY)
            val timingTrace = timingRecorder.complete()
            val saved = withContext(Dispatchers.IO) {
                store.updateById(record.id) {
                    it.copy(
                        totalElapsedMs = timingTrace.totalElapsedMs,
                        timingTrace = timingTrace
                    )
                } ?: error("record_missing")
            }
            logDiag(
                "history_rerun_finished",
                mapOf(
                    "providerId" to actualProviderId,
                    "vendor" to (decision.vendor?.id ?: actualProviderId),
                    "kind" to decision.kind.name,
                    "elapsedMs" to timingTrace.totalElapsedMs,
                    "reason" to decision.reasonCode
                )
            )
            AsrHistoryTimingDiagnostics.logSaved("rerecognition", timingTrace)
            return saved
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            logDiag(
                "history_rerun_failed",
                mapOf(
                    "providerId" to decision.providerId.value,
                    "vendor" to (decision.vendor?.id ?: decision.providerId.value),
                    "kind" to decision.kind.name,
                    "elapsedMs" to timingRecorder.snapshot().totalElapsedMs,
                    "reason" to stableFailReason(t)
                )
            )
            throw t
        } finally {
            val running = engine
            if (running != null) {
                val cancelable = running as? CancelableAsrEngine
                if (cancelable != null) {
                    cancelable.cancel()
                } else {
                    runCatching { running.stop() }.let { }
                }
            }
            if (!currentCoroutineContext().isActive) finalText.cancel()
        }
    }

    suspend fun reprocess(record: AsrHistoryStore.AsrHistoryRecord): AsrHistoryStore.AsrHistoryRecord {
        val timingRecorder = AsrHistoryTimingRecorder(AsrHistoryTimingOrigin.REPROCESS)
        timingRecorder.begin(AsrHistoryTimingStage.POSTPROCESS)
        val localizedContext = LocaleHelper.wrap(appContext)
        if (!prefs.hasLlmKeys()) error("llm_unavailable")
        val input = record.rawText?.takeIf { it.isNotBlank() } ?: record.text
        val result = AsrFinalFilters.applyWithAi(
            localizedContext,
            prefs,
            input,
            forceAi = true,
            aiTimingObserver = timingRecorder.asAiTimingObserver(),
            // 历史重新润色属于自动流程。
            promptSelectionMode = AsrFinalFilters.PromptSelectionMode.AUTO_IF_ENABLED
        )
        if (!result.ok || result.text.isBlank()) error(result.errorMessage ?: "postprocess_failed")
        timingRecorder.end(AsrHistoryTimingStage.POSTPROCESS)
        timingRecorder.begin(AsrHistoryTimingStage.TEXT_DELIVERY)
        val updated = record.copy(
            text = result.text,
            aiProcessed = result.usedAi,
            aiPostMs = if (result.attempted) result.llmMs else 0L,
            aiPostStatus = when {
                result.attempted && result.usedAi -> AsrHistoryStore.AiPostStatus.SUCCESS
                result.attempted -> AsrHistoryStore.AiPostStatus.FAILED
                else -> AsrHistoryStore.AiPostStatus.NONE
            },
            llmVendorId = result.llmVendorId,
            promptSelection = result.promptSelectionStatus,
            charCount = TextSanitizer.countEffectiveChars(result.text)
        )
        withContext(Dispatchers.IO) {
            store.updateById(record.id) { updated } ?: error("record_missing")
        }
        timingRecorder.end(AsrHistoryTimingStage.TEXT_DELIVERY)
        val timingTrace = timingRecorder.complete()
        val saved = withContext(Dispatchers.IO) {
            store.updateById(record.id) {
                it.copy(
                    totalElapsedMs = timingTrace.totalElapsedMs,
                    timingTrace = timingTrace
                )
            } ?: error("record_missing")
        }
        AsrHistoryTimingDiagnostics.logSaved("reprocess", timingTrace)
        return saved
    }

    private suspend fun processNormal(
        raw: String,
        timingRecorder: AsrHistoryTimingRecorder? = null
    ): ProcessedText {
        val localizedContext = LocaleHelper.wrap(appContext)
        val result = AsrFinalFilters.applyWithAi(
            localizedContext,
            prefs,
            raw,
            aiTimingObserver = timingRecorder?.asAiTimingObserver(),
            // 历史重新识别属于自动流程。
            promptSelectionMode = AsrFinalFilters.PromptSelectionMode.AUTO_IF_ENABLED
        )
        val text = result.text.ifBlank { AsrFinalFilters.applySimple(localizedContext, prefs, raw) }
        val aiUsed = result.ok && result.usedAi
        return ProcessedText(
            text = text,
            aiUsed = aiUsed,
            aiMs = if (result.attempted) result.llmMs else 0L,
            status = when {
                result.attempted && aiUsed -> AsrHistoryStore.AiPostStatus.SUCCESS
                result.attempted -> AsrHistoryStore.AiPostStatus.FAILED
                else -> AsrHistoryStore.AiPostStatus.NONE
            },
            llmVendorId = result.llmVendorId,
            promptSelection = result.promptSelectionStatus
        )
    }

    private data class ProcessedText(
        val text: String,
        val aiUsed: Boolean,
        val aiMs: Long,
        val status: AsrHistoryStore.AiPostStatus,
        val llmVendorId: String?,
        val promptSelection: PromptSelectionStatus?
    )

    private fun AsrHistoryTimingRecorder.asAiTimingObserver(): AsrFinalFilters.AiPostprocessTimingObserver = object : AsrFinalFilters.AiPostprocessTimingObserver {
        override fun onAiPostprocessStarted() {
            end(AsrHistoryTimingStage.POSTPROCESS)
            begin(AsrHistoryTimingStage.AI_POSTPROCESS)
        }

        override fun onAiPostprocessFinished() {
            end(AsrHistoryTimingStage.AI_POSTPROCESS)
            begin(AsrHistoryTimingStage.POSTPROCESS)
        }

        override fun onPromptSelectionStarted() {
            end(AsrHistoryTimingStage.POSTPROCESS)
            begin(AsrHistoryTimingStage.PROMPT_SELECTION)
        }

        override fun onPromptSelectionFinished() {
            end(AsrHistoryTimingStage.PROMPT_SELECTION)
            begin(AsrHistoryTimingStage.POSTPROCESS)
        }
    }

    private fun ByteArray.asSequenceOfPcmChunks(): Sequence<ByteArray> = sequence {
        val chunkBytes = 16_000 * 2 * 200 / 1_000
        var offset = 0
        while (offset < size) {
            val end = (offset + chunkBytes).coerceAtMost(size)
            yield(copyOfRange(offset, end))
            offset = end
        }
    }

    private fun createEngine(
        context: Context,
        listener: StreamingAsrEngine.Listener,
        decision: AsrRecordedAudioRouteDecision,
        onRequestDuration: (Long) -> Unit
    ): StreamingAsrEngine? {
        val forceBatch = decision.kind.requiresBatchReplay()
        val plan = decision.parallelPlan
        if (plan != null) {
            AsrParallelEngineFactory().createOrNull(
                plan = plan,
                context = context,
                scope = scope,
                prefs = prefs,
                listener = listener,
                modePreferences = decision.modePreferences,
                onPrimaryRequestDuration = onRequestDuration,
                modelOverride = decision.modelOverride,
                providerRequestSource = ProviderRequestSource.APP,
                forceBatch = forceBatch
            )?.let { return it }
        }
        return when (val primaryRoute = decision.primaryRoute) {
            is AsrEntryRoute.Legacy -> AsrPushPcmEngineFactory().createOrNull(
                context = context,
                scope = scope,
                prefs = prefs,
                listener = listener,
                vendor = primaryRoute.vendor,
                invocationMode = AsrEngineInvocationMode.PushPcm,
                preferences = decision.modePreferences,
                source = AsrEngineConstructionSource.App,
                onRequestDuration = onRequestDuration,
                modelOverride = decision.modelOverride,
                siliconFlowServiceModeOverride = primaryRoute.siliconFlowServiceMode
            )
            is AsrEntryRoute.JsProvider -> {
                val provider = primaryRoute.provider ?: return null
                val request = buildProviderEngineRequest(
                    providerId = primaryRoute.providerId,
                    context = context,
                    scope = scope,
                    listener = listener,
                    source = ProviderRequestSource.APP,
                    sessionId = UUID.randomUUID().toString(),
                    onRequestDuration = onRequestDuration,
                    modelOverride = decision.modelOverride.providerModelOverrideFor(primaryRoute.providerId),
                    externalPcm = true,
                    forceBatch = forceBatch
                )
                AsrPushPcmEngineFactory().createOrNull(request, provider)
            }
            is AsrEntryRoute.Unavailable -> null
        }
    }

    private fun calculateRecognitionTimeoutMs(
        pcmBytes: Int,
        decision: AsrRecordedAudioRouteDecision
    ): Long {
        val audioMs = pcmBytes.toLong() * 1_000L / PCM_BYTES_PER_SECOND
        val segmentCount = (audioMs + SEGMENT_ESTIMATE_MS - 1L) / SEGMENT_ESTIMATE_MS
        val perSegmentMs = prefs.getAsrRuntimeStatsSnapshotOrNull(
            vendorId = decision.providerId.value,
            targetAudioMs = SEGMENT_TIMEOUT_AUDIO_MS
        )?.p90RequestMs?.takeIf { it > 0L }
            ?: AsrTimeoutCalculator.calculateTimeoutMsForProvider(
                SEGMENT_TIMEOUT_AUDIO_MS,
                decision.vendor,
                decision.providerId
            )
        return maxOf(MIN_RECOGNITION_TIMEOUT_MS, segmentCount * perSegmentMs * SEGMENT_ATTEMPTS)
    }

    private fun stableFailReason(t: Throwable): String {
        val message = t.message?.trim().orEmpty()
        return if (message in STABLE_FAIL_REASONS) message else "recognize_failed"
    }

    private fun logDiag(event: String, data: Map<String, Any?> = emptyMap()) {
        DebugLogManager.logBase(category = "asr", event = event, data = data)
    }

    companion object {
        private const val PCM_BYTES_PER_SECOND = 16_000L * 2L
        private const val SEGMENT_ESTIMATE_MS = 45_000L
        private const val SEGMENT_TIMEOUT_AUDIO_MS = 60_000L
        private const val SEGMENT_ATTEMPTS = 2L
        private const val MIN_RECOGNITION_TIMEOUT_MS = 120_000L

        private val STABLE_FAIL_REASONS = setOf(
            "audio_unavailable",
            "engine_unavailable",
            "engine_pcm_unsupported",
            "engine_not_ready",
            "empty_result",
            "record_missing",
            AsrRecordedAudioRouteResolver.REASON_DIRECT_FILE,
            AsrRecordedAudioRouteResolver.REASON_MAPPED_FALLBACK,
            AsrRecordedAudioRouteResolver.REASON_REPLAY_STREAM,
            AsrRecordedAudioRouteResolver.REASON_UNSUPPORTED_OPENAI_STREAMING,
            AsrRecordedAudioRouteResolver.REASON_UNSUPPORTED_XASR,
            AsrRecordedAudioRouteResolver.REASON_UNSUPPORTED_UNKNOWN_MODEL,
            AsrRecordedAudioRouteResolver.REASON_UNSUPPORTED_NO_FILE_FALLBACK,
            AsrRecordedAudioRouteResolver.REASON_UNSUPPORTED_PROVIDER,
            AsrRecordedAudioRouteResolver.REASON_UNAVAILABLE_CREDENTIALS,
            AsrRecordedAudioRouteResolver.REASON_UNAVAILABLE_PROVIDER_MISSING,
            AsrRecordedAudioRouteResolver.REASON_UNAVAILABLE_PROVIDER_INITIALIZING
        )
    }
}

private fun AsrRecordedAudioRouteKind.requiresBatchReplay(): Boolean = when (this) {
    AsrRecordedAudioRouteKind.ReplayStream -> false
    AsrRecordedAudioRouteKind.DirectFile,
    AsrRecordedAudioRouteKind.MappedFallback -> true
    AsrRecordedAudioRouteKind.Unsupported,
    AsrRecordedAudioRouteKind.Unavailable -> true
}
