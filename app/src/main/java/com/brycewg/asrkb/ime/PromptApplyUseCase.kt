package com.brycewg.asrkb.ime

import android.content.Context
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class PromptApplyUseCase(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val inputHelper: InputConnectionHelper,
    private val llmPostProcessor: LlmPostProcessor,
    private val uiListenerProvider: () -> KeyboardActionHandler.UiListener?,
    private val saveUndoSnapshot: (InputConnection) -> Unit,
    private val getLastAsrCommitText: () -> String?,
    private val updateSessionContext: ((KeyboardSessionContext) -> KeyboardSessionContext) -> Unit,
    private val getCurrentInputConnection: () -> InputConnection?,
    private val getCurrentEditorInfo: () -> EditorInfo?,
    private val logTag: String
) {
    private val applySeq = AtomicLong(0L)
    private var activeJob: Job? = null

    fun apply(ic: InputConnection?, promptOverride: String?, promptTitle: String? = null) {
        if (ic == null) return
        val seq = applySeq.incrementAndGet()
        val fieldSnapshot = getCurrentEditorInfo()?.let { info ->
            FieldSnapshot(info.packageName, info.fieldId, info.inputType)
        }
        activeJob?.cancel()
        activeJob = scope.launch {
            if (!prefs.hasLlmKeys()) {
                uiListenerProvider()?.onStatusMessage(
                    context.getString(R.string.hint_need_llm_keys)
                )
                return@launch
            }

            val target = resolveTargetText(ic) ?: return@launch
            val mode = target.mode.diagName
            uiListenerProvider()?.onStatusMessage(
                context.aiProcessingStatusText(resolvePromptTitle(promptOverride, promptTitle)),
                reportError = false
            )
            logDiagBase(
                "prompt_apply_start",
                mapOf(
                    "mode" to mode,
                    "targetLen" to target.text.length,
                    "seq" to seq
                )
            )

            val res = try {
                com.brycewg.asrkb.util.AsrFinalFilters.applyWithAi(
                    context,
                    prefs,
                    target.text,
                    llmPostProcessor,
                    promptOverride = promptOverride,
                    forceAi = true
                )
            } catch (e: CancellationException) {
                logDiagBase(
                    "prompt_apply_result",
                    mapOf(
                        "mode" to mode,
                        "ok" to false,
                        "targetLen" to target.text.length,
                        "outLen" to 0,
                        "reason" to "cancelled",
                        "seq" to seq
                    )
                )
                throw e
            } catch (t: Throwable) {
                Log.e(logTag, "apply prompt failed", t)
                null
            }

            if (seq != applySeq.get()) {
                logDiagBase(
                    "prompt_apply_result",
                    mapOf(
                        "mode" to mode,
                        "ok" to (res?.ok == true),
                        "targetLen" to target.text.length,
                        "outLen" to (res?.text?.length ?: 0),
                        "reason" to "superseded",
                        "seq" to seq
                    )
                )
                return@launch
            }

            val out = res?.text ?: target.text
            val ok = res?.ok == true
            logDiagBase(
                "prompt_apply_result",
                mapOf(
                    "mode" to mode,
                    "ok" to ok,
                    "targetLen" to target.text.length,
                    "outLen" to out.length,
                    "reason" to if (ok) "ok" else "llm_failed",
                    "seq" to seq
                )
            )

            if (!ok) {
                // LLM 失败时保持原文与选区不变，避免用原文覆盖选区或清空全文。
                uiListenerProvider()?.onVibrate()
                uiListenerProvider()?.onStatusMessage(
                    context.getString(R.string.status_llm_failed_used_raw)
                )
                return@launch
            }

            if (out == target.text) {
                updateSessionContext { prev ->
                    prev.copy(lastPostprocCommit = null, pendingCopyResult = null)
                }
                logDiagBase(
                    "prompt_apply_commit",
                    mapOf(
                        "mode" to mode,
                        "ok" to true,
                        "targetLen" to target.text.length,
                        "outLen" to out.length,
                        "reason" to "unchanged",
                        "icValid" to true,
                        "seq" to seq
                    )
                )
                uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_idle))
                return@launch
            }

            applyResult(seq, target, fieldSnapshot, out)
        }
    }

    private fun applyResult(
        seq: Long,
        target: Target,
        fieldSnapshot: FieldSnapshot?,
        out: String
    ) {
        val mode = target.mode.diagName
        if (seq != applySeq.get()) {
            logDiagBase(
                "prompt_apply_commit",
                mapOf(
                    "mode" to mode,
                    "ok" to false,
                    "targetLen" to target.text.length,
                    "outLen" to out.length,
                    "reason" to "superseded",
                    "icValid" to false,
                    "seq" to seq
                )
            )
            return
        }

        val freshIc = getCurrentInputConnection()
        val fieldChanged = fieldSnapshot != null &&
            !fieldSnapshot.matches(getCurrentEditorInfo())
        val icValid = isConnectionReadable(freshIc)
        if (freshIc == null || fieldChanged || !icValid) {
            val reason = when {
                freshIc == null -> "ic_null"
                fieldChanged -> "field_changed"
                else -> "ic_unreadable"
            }
            logDiagBase(
                "prompt_apply_commit",
                mapOf(
                    "mode" to mode,
                    "ok" to false,
                    "targetLen" to target.text.length,
                    "outLen" to out.length,
                    "reason" to reason,
                    "icValid" to icValid,
                    "seq" to seq
                )
            )
            offerCopyResult(out)
            return
        }

        val writeResult = writeResult(freshIc, target, out)
        logDiagBase(
            "prompt_apply_commit",
            mapOf(
                "mode" to mode,
                "ok" to writeResult.ok,
                "targetLen" to target.text.length,
                "outLen" to out.length,
                "reason" to writeResult.reason,
                "icValid" to true,
                "seq" to seq
            )
        )
        if (!writeResult.ok) {
            offerCopyResult(out)
            return
        }

        uiListenerProvider()?.onVibrate()
        updateSessionContext { prev ->
            prev.copy(
                pendingCopyResult = null,
                lastPostprocCommit = PostprocCommit(processed = out, raw = target.text)
            )
        }
        uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_idle))
    }

    private fun writeResult(
        freshIc: InputConnection,
        target: Target,
        out: String
    ): WriteResult = when (target.mode) {
        TargetMode.SELECTION -> {
            val selectedNow = try {
                inputHelper.getSelectedText(freshIc, 0)?.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            when {
                selectedNow == target.text -> {
                    saveUndoSnapshot(freshIc)
                    if (inputHelper.commitText(freshIc, out)) {
                        WriteResult(true, "committed")
                    } else {
                        WriteResult(false, "commit_failed")
                    }
                }
                selectedNow.isNullOrEmpty() -> {
                    // 选区已丢但原文仍在附近时尝试替换，避免直接插入导致重复。
                    saveUndoSnapshot(freshIc)
                    if (inputHelper.replaceText(freshIc, target.text, out)) {
                        WriteResult(true, "selection_restored")
                    } else {
                        WriteResult(false, "replace_failed")
                    }
                }
                else -> WriteResult(false, "selection_changed")
            }
        }
        TargetMode.LAST_ASR -> {
            saveUndoSnapshot(freshIc)
            if (inputHelper.replaceText(freshIc, target.text, out)) {
                updateSessionContext { prev -> prev.copy(lastAsrCommitText = out) }
                WriteResult(true, "committed")
            } else {
                WriteResult(false, "last_asr_not_found")
            }
        }
        TargetMode.ENTIRE -> {
            val before = inputHelper.getTextBeforeCursor(freshIc, 10000)?.toString()
            val after = inputHelper.getTextAfterCursor(freshIc, 10000)?.toString()
            if (before == null && after == null) {
                WriteResult(false, "ic_unreadable")
            } else if ((before ?: "") + (after ?: "") != target.text) {
                WriteResult(false, "target_changed")
            } else {
                saveUndoSnapshot(freshIc)
                val snapshot = inputHelper.captureUndoSnapshot(freshIc)
                if (!inputHelper.clearAllText(freshIc, snapshot)) {
                    WriteResult(false, "clear_failed")
                } else if (inputHelper.commitText(freshIc, out)) {
                    WriteResult(true, "committed")
                } else {
                    if (snapshot != null) {
                        inputHelper.restoreSnapshot(freshIc, snapshot)
                    }
                    WriteResult(false, "commit_failed")
                }
            }
        }
    }

    private fun offerCopyResult(text: String) {
        if (text.isEmpty()) return
        updateSessionContext { prev -> prev.copy(pendingCopyResult = text) }
        uiListenerProvider()?.onShowCopyResultChip(text)
    }

    private fun resolvePromptTitle(promptOverride: String?, promptTitle: String?): String? {
        promptTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (promptOverride.isNullOrBlank()) {
            return prefs.activePromptTitle.takeIf { it.isNotBlank() }
        }
        return prefs.getPromptPresets()
            .firstOrNull { it.content == promptOverride }
            ?.title
            ?.takeIf { it.isNotBlank() }
            ?: prefs.activePromptTitle.takeIf { it.isNotBlank() }
    }

    private fun isConnectionReadable(ic: InputConnection?): Boolean {
        if (ic == null) return false
        return try {
            ic.getTextBeforeCursor(1, 0) != null ||
                ic.getTextAfterCursor(1, 0) != null ||
                ic.getSelectedText(0) != null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    private fun logDiagBase(event: String, data: Map<String, Any?>) {
        try {
            DebugLogManager.logBase(category = "ime", event = event, data = data)
        } catch (_: Throwable) { }
    }

    private data class FieldSnapshot(
        val packageName: String?,
        val fieldId: Int,
        val inputType: Int
    ) {
        fun matches(info: EditorInfo?): Boolean = info != null &&
            info.packageName == packageName &&
            info.fieldId == fieldId &&
            info.inputType == inputType
    }

    private data class WriteResult(val ok: Boolean, val reason: String)

    private data class Target(val mode: TargetMode, val text: String)

    private enum class TargetMode(val diagName: String) {
        SELECTION("selection"),
        LAST_ASR("last_asr"),
        ENTIRE("entire")
    }

    private fun resolveTargetText(ic: InputConnection): Target? {
        val selected = try {
            inputHelper.getSelectedText(ic, 0)?.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (!selected.isNullOrEmpty()) return Target(TargetMode.SELECTION, selected)

        if (prefs.aiEditDefaultToLastAsr) {
            val last = getLastAsrCommitText()
            if (!last.isNullOrEmpty()) return Target(TargetMode.LAST_ASR, last)
        }

        val before = inputHelper.getTextBeforeCursor(ic, 10000)?.toString() ?: ""
        val after = inputHelper.getTextAfterCursor(ic, 10000)?.toString() ?: ""
        val all = before + after
        if (all.isEmpty()) {
            uiListenerProvider()?.onStatusMessage(context.getString(R.string.hint_cannot_read_text))
            return null
        }
        return Target(TargetMode.ENTIRE, all)
    }
}
