package com.brycewg.asrkb.ime

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptSelectionStatus
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.store.debug.StreamingPreviewDiag
import com.brycewg.asrkb.util.AsrFinalFilters
import com.brycewg.asrkb.util.TextSanitizer
import com.brycewg.asrkb.util.TypewriterTextAnimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

internal class PostprocessPipeline(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val llmPostProcessor: LlmPostProcessor,
    private val logTag: String
) {
    data class Result(
        val finalText: String,
        val rawText: String,
        val postprocFailed: Boolean,
        val aiUsed: Boolean,
        val aiPostMs: Long,
        val aiPostStatus: AsrHistoryStore.AiPostStatus,
        val llmVendorId: String?,
        val promptSelection: PromptSelectionStatus?
    )

    suspend fun process(
        text: String,
        inputContext: LlmPostProcessor.InputFieldContext? = null,
        isCancelled: () -> Boolean,
        onStreamingText: (String) -> Unit,
        onFinalReady: () -> Unit,
        onPostprocFailed: () -> Unit,
        aiTimingObserver: AsrFinalFilters.AiPostprocessTimingObserver? = null,
        promptSelectionMode: AsrFinalFilters.PromptSelectionMode =
            AsrFinalFilters.PromptSelectionMode.DISABLED,
        onPolishPrompt: ((selecting: Boolean, title: String?) -> Unit)? = null,
        promptOverride: String? = null,
        forceAi: Boolean = false
    ): Result? {
        val rawText = try {
            if (AsrFinalFilters.shouldTrimTrailingPunctAndEmoji(prefs, text)) {
                TextSanitizer.trimTrailingPunctAndEmoji(
                    text
                )
            } else {
                text
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            text
        }

        val typewriterEnabled = try {
            prefs.postprocTypewriterEnabled
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            true
        }

        var committed = false
        val typewriter = if (typewriterEnabled) {
            TypewriterTextAnimator(
                scope = scope,
                onEmit = emit@{ typed ->
                    if (isCancelled() || committed) return@emit
                    onStreamingText(typed)
                }
            )
        } else {
            null
        }

        var lastStreamingText: String? = null
        val onStreamingUpdate: ((String) -> Unit)? = typewriter?.let { animator ->
            onStreamingUpdate@{ streamed ->
                if (isCancelled() || committed) return@onStreamingUpdate
                if (streamed.isEmpty() || streamed == lastStreamingText) return@onStreamingUpdate
                val prevStream = lastStreamingText
                lastStreamingText = streamed
                if (DebugLogManager.isRecording()) {
                    logDiag(
                        "ai_stream",
                        StreamingPreviewDiag.shape(prevStream, streamed) + mapOf("tw" to true)
                    )
                    StreamingPreviewDiag.maybeWarnDup("ime", "ai_stream", prevStream, streamed)
                }
                logTypewriterSubmit(animator, streamed, rush = false)
                animator.submit(streamed)
            }
        }

        val res: LlmPostProcessor.LlmProcessResult = try {
            AsrFinalFilters.applyWithAi(
                context,
                prefs,
                text,
                llmPostProcessor,
                inputContext = inputContext,
                onStreamingUpdate = onStreamingUpdate,
                promptOverride = promptOverride,
                forceAi = forceAi,
                aiTimingObserver = aiTimingObserver,
                promptSelectionMode = promptSelectionMode,
                isCancelled = isCancelled,
                onPolishPrompt = onPolishPrompt
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(logTag, "applyWithAi failed", t)
            // 统一回退到 applySimple，确保语音预设仍然生效
            val fallback = try {
                AsrFinalFilters.applySimple(context, prefs, text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                rawText
            }
            LlmPostProcessor.LlmProcessResult(
                ok = false,
                text = fallback,
                attempted = true,
                llmMs = 0L
            )
        }
        logTiming("ai_result_ready", timingData(aiUsed = res.usedAi && res.ok))

        if (isCancelled()) {
            committed = true
            typewriter?.cancel()
            return null
        }

        val postprocFailed = !res.ok
        if (postprocFailed) {
            onPostprocFailed()
        }

        val finalText = if (res.text.isBlank()) {
            // 若 AI 返回空文本，回退到简单后处理（包含正则/繁体），而非仅使用预修剪文本
            try {
                AsrFinalFilters.applySimple(context, prefs, text)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(logTag, "applySimple fallback after blank AI result failed", t)
                rawText
            }
        } else {
            res.text
        }

        val aiUsed = (res.usedAi && res.ok)
        val aiPostMs = if (res.attempted) res.llmMs else 0L
        val aiPostStatus = when {
            res.attempted && aiUsed -> AsrHistoryStore.AiPostStatus.SUCCESS
            res.attempted -> AsrHistoryStore.AiPostStatus.FAILED
            else -> AsrHistoryStore.AiPostStatus.NONE
        }

        if (isCancelled()) {
            committed = true
            typewriter?.cancel()
            return null
        }

        onFinalReady()

        if (isCancelled()) {
            committed = true
            typewriter?.cancel()
            return null
        }

        committed = true
        val twLen = typewriter?.currentText()?.length ?: -1
        typewriter?.cancel()
        logDiagBase(
            "ai_commit",
            mapOf(
                "fp" to StreamingPreviewDiag.fingerprint(finalText),
                "aiUsed" to aiUsed,
                "twLen" to twLen,
                "finalizedImmediately" to (typewriter != null && aiUsed),
                "streamed" to StreamingPreviewDiag.fingerprint(lastStreamingText)
            )
        )

        return Result(
            finalText = finalText,
            rawText = rawText,
            postprocFailed = postprocFailed,
            aiUsed = aiUsed,
            aiPostMs = aiPostMs,
            aiPostStatus = aiPostStatus,
            llmVendorId = res.llmVendorId,
            promptSelection = res.promptSelectionStatus
        )
    }

    private fun logTypewriterSubmit(
        typewriter: TypewriterTextAnimator,
        target: String,
        rush: Boolean
    ) {
        if (!DebugLogManager.isRecording()) return
        val current = typewriter.currentText()
        logDiag(
            "typewriter_submit",
            StreamingPreviewDiag.shape(current, target) + mapOf(
                "rush" to rush,
                "curLen" to current.length,
                "tgtLen" to target.length,
                "rewrite" to !target.startsWith(current)
            )
        )
    }

    private fun logDiag(event: String, data: Map<String, Any?> = emptyMap()) {
        try {
            DebugLogManager.log(category = "ime", event = event, data = data)
        } catch (_: Throwable) { }
    }

    private fun logDiagBase(event: String, data: Map<String, Any?> = emptyMap()) {
        try {
            DebugLogManager.logBase(category = "ime", event = event, data = data)
        } catch (_: Throwable) { }
    }

    private fun logTiming(event: String, data: Map<String, Any?> = emptyMap()) {
        logDiag("postprocess_timing_$event", data)
    }

    private fun timingData(
        aiUsed: Boolean,
        extra: Map<String, Any?> = emptyMap()
    ): Map<String, Any?> = mapOf("aiUsed" to aiUsed) + extra
}
