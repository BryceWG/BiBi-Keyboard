package com.brycewg.asrkb.ime

import android.content.Context
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.asr.fitsNativeVoiceEditSource
import com.brycewg.asrkb.asr.resolveNativeVoiceEditSpec
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.util.AsrFinalFilters
import com.brycewg.asrkb.util.TextSanitizer
import kotlinx.coroutines.CancellationException

internal class AiEditUseCase(
    private val context: Context,
    private val prefs: Prefs,
    private val asrManager: AsrSessionManager,
    private val inputHelper: InputConnectionHelper,
    private val llmPostProcessor: LlmPostProcessor,
    private val uiListenerProvider: () -> KeyboardActionHandler.UiListener?,
    private val currentStateProvider: () -> KeyboardState,
    private val getCurrentInputConnection: () -> InputConnection?,
    private val getCurrentEditorInfo: () -> EditorInfo?,
    private val isCancelled: (seq: Long) -> Boolean,
    private val getLastAsrCommitText: () -> String?,
    private val updateSessionContext: ((KeyboardSessionContext) -> KeyboardSessionContext) -> Unit,
    private val transitionToState: (KeyboardState) -> Unit,
    private val transitionToIdle: (keepMessage: Boolean) -> Unit,
    private val transitionToIdleWithTiming: (showBackupUsedHint: Boolean) -> Unit
) {
    fun handleClick(ic: InputConnection?) {
        if (ic == null) {
            uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_idle))
            return
        }

        val stateNow = currentStateProvider()

        if (stateNow is KeyboardState.AiEditListening) {
            asrManager.stopRecording()
            uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_recognizing))
            return
        }

        if (asrManager.isRunning()) return

        val selected = inputHelper.getSelectedText(ic, 0)
        val targetIsSelection = !selected.isNullOrEmpty()
        val targetText = if (targetIsSelection) {
            selected.toString()
        } else {
            if (prefs.aiEditDefaultToLastAsr) {
                val lastText = getLastAsrCommitText()
                if (lastText.isNullOrEmpty()) {
                    uiListenerProvider()?.onStatusMessage(
                        context.getString(R.string.status_last_asr_not_found)
                    )
                    return
                }
                lastText
            } else {
                val before = inputHelper.getTextBeforeCursor(ic, 10000)?.toString() ?: ""
                val after = inputHelper.getTextAfterCursor(ic, 10000)?.toString() ?: ""
                val all = before + after
                if (all.isEmpty()) {
                    uiListenerProvider()?.onStatusMessage(
                        context.getString(R.string.hint_cannot_read_text)
                    )
                    return
                }
                all
            }
        }

        val nativeVoiceEditSpec = resolveNativeVoiceEditSpec(context, prefs)
        val nativeVoiceEdit = nativeVoiceEditSpec != null
        if (nativeVoiceEditSpec != null &&
            !targetText.fitsNativeVoiceEditSource(nativeVoiceEditSpec.maxSourceBytes)
        ) {
            uiListenerProvider()?.onStatusMessage(
                context.getString(R.string.status_ai_edit_source_too_long)
            )
            return
        }

        val nextState = KeyboardState.AiEditListening(
            targetIsSelection,
            targetText,
            nativeVoiceEdit = nativeVoiceEdit
        )
        transitionToState(nextState)
        asrManager.startRecording(
            nextState,
            nativeVoiceEditSourceText = targetText.takeIf { nativeVoiceEdit }
        )
        uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_ai_edit_listening))
    }

    suspend fun handleFinal(text: String, state: KeyboardState.AiEditListening, seq: Long) {
        val fieldSnapshot = getCurrentEditorInfo()?.let { info ->
            FieldSnapshot(info.packageName, info.fieldId, info.inputType)
        }

        uiListenerProvider()?.onStatusMessage(context.getString(R.string.status_ai_editing))

        val original = state.targetText
        if (original.isBlank()) {
            uiListenerProvider()?.onStatusMessage(context.getString(R.string.hint_cannot_read_text))
            uiListenerProvider()?.onVibrate()
            transitionToIdleWithTiming(false)
            return
        }

        val nativeVoiceEdit = state.nativeVoiceEdit
        val (ok, edited) = if (nativeVoiceEdit) {
            true to text
        } else {
            val instruction = if (AsrFinalFilters.shouldTrimTrailingPunctAndEmoji(prefs, text)) {
                TextSanitizer.trimTrailingPunctAndEmoji(text)
            } else {
                text
            }
            try {
                val res = llmPostProcessor.editTextWithStatus(original, instruction, prefs)
                res.ok to res.text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "AI edit failed", e)
                false to ""
            }
        }

        if (isCancelled(seq)) return

        if (!ok) {
            uiListenerProvider()?.onVibrate()
            transitionToIdle(false)
            uiListenerProvider()?.onStatusMessage(
                context.getString(R.string.status_llm_edit_failed)
            )
            return
        }

        if (!nativeVoiceEdit && edited.isBlank()) {
            uiListenerProvider()?.onVibrate()
            transitionToIdle(false)
            uiListenerProvider()?.onStatusMessage(
                context.getString(R.string.status_llm_empty_result)
            )
            return
        }

        val editedFinal = if (nativeVoiceEdit) {
            edited
        } else {
            try {
                AsrFinalFilters.applySimple(context, prefs, edited)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "applySimple on AI-edited text failed", t)
                edited
            }
        }

        if (isCancelled(seq)) return

        val freshIc = getCurrentInputConnection()
        val fieldChanged = fieldSnapshot != null &&
            !fieldSnapshot.matches(getCurrentEditorInfo())
        if (freshIc == null || fieldChanged || !isConnectionReadable(freshIc)) {
            transitionToIdleWithTiming(false)
            offerCopyResult(editedFinal)
            return
        }

        if (state.targetIsSelection) {
            val selectedNow = try {
                inputHelper.getSelectedText(freshIc, 0)?.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            val writeOk = when {
                selectedNow == original -> inputHelper.commitText(freshIc, editedFinal)
                selectedNow.isNullOrEmpty() -> inputHelper.replaceText(freshIc, original, editedFinal)
                else -> false
            }
            if (!writeOk) {
                transitionToIdleWithTiming(false)
                offerCopyResult(editedFinal)
                return
            }
        } else {
            if (!inputHelper.replaceText(freshIc, original, editedFinal)) {
                transitionToIdleWithTiming(false)
                offerCopyResult(editedFinal)
                return
            }
            updateSessionContext { prev ->
                prev.copy(lastAsrCommitText = editedFinal)
            }
        }

        uiListenerProvider()?.onVibrate()

        updateSessionContext { prev ->
            prev.copy(lastPostprocCommit = null, pendingCopyResult = null)
        }

        if (asrManager.isRunning()) {
            transitionToState(KeyboardState.Listening())
        } else {
            transitionToIdleWithTiming(false)
        }
    }

    private fun offerCopyResult(text: String) {
        if (text.isEmpty()) return
        updateSessionContext { prev -> prev.copy(pendingCopyResult = text) }
        uiListenerProvider()?.onShowCopyResultChip(text)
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

    companion object {
        private const val TAG = "AiEditUseCase"
    }
}
