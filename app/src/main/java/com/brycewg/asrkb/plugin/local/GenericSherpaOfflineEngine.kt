// Generic local_sherpa batch/file engine backed by the plugin manifest and generic recognizer manager.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.BaseFileAsrEngine
import com.brycewg.asrkb.asr.LocalAsrCallLogger
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.joinNonStreamingChunkTexts
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.splitLocalOfflinePcm16WithVad
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

internal class GenericSherpaOfflineEngine(
    private val providerId: ProviderId,
    private val manifest: AsrPluginManifest,
    private val localSpec: LocalSherpaSpec,
    private val configValues: Map<String, ConfigValue>,
    private val hookRunner: LocalSherpaHookRunner?,
    context: Context,
    scope: CoroutineScope,
    prefs: Prefs,
    listener: StreamingAsrEngine.Listener,
    onRequestDuration: ((Long) -> Unit)? = null,
    hotwords: List<ProviderHotword> = emptyList()
) : BaseFileAsrEngine(context, scope, prefs, listener, onRequestDuration, progressiveChunkingEnabled = true),
    PcmBatchRecognizer {

    private val runtime = LocalSherpaRuntime(
        context = context,
        prefs = prefs,
        providerId = providerId,
        manifest = manifest,
        spec = localSpec,
        savedValues = configValues,
        hookRunner = hookRunner,
        listener = listener,
        onRequestDuration = onRequestDuration,
        tag = "GenericSherpaOfflineEngine[${providerId.value}]",
        hotwords = hotwords
    )

    override val localProgressiveChunking: Boolean = true
    override val progressiveLogContext: LocalAsrCallLogger.ProviderContext
        get() = runtime.loggerContext

    override fun ensureReady(): Boolean {
        if (!super.ensureReady()) return false
        if (!SherpaCapabilityProbe.isFamilySupported(localSpec)) {
            try {
                listener.onError(context.getString(R.string.error_local_asr_not_ready))
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to send not-ready error", t)
            }
            return false
        }
        return true
    }

    override suspend fun recognize(pcm: ByteArray) {
        val startedAt = System.currentTimeMillis()
        val localLog = if (isProgressiveChunkDecode) {
            null
        } else {
            LocalAsrCallLogger.startProviderInference(
                prefs = prefs,
                context = runtime.loggerContext,
                source = "file",
                audioBytes = pcm.size,
                sampleRate = sampleRate
            )
        }
        var durationReported = false
        fun reportDuration() {
            if (durationReported) return
            durationReported = true
            val dt = System.currentTimeMillis() - startedAt
            try {
                onRequestDuration?.invoke(dt)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to invoke duration callback", t)
            }
        }
        try {
            if (!SherpaCapabilityProbe.isFamilySupported(localSpec)) {
                reportDuration()
                val msg = context.getString(R.string.error_local_asr_not_ready)
                localLog?.failure(msg)
                listener.onError(msg)
                return
            }
            val check = runtime.resolveModel()
            val resolved = (check as? LocalModelCheck.Ready)?.value
            if (resolved == null) {
                reportDuration()
                val msg = runtime.missingModelMessage(check)
                localLog?.failure(msg)
                listener.onError(msg)
                return
            }
            val chunks = splitLocalOfflinePcm16WithVad(
                context = context,
                prefs = prefs,
                pcm = pcm,
                sampleRate = sampleRate,
                probabilities = recognitionVadProbabilities
            )
            if (chunks.isEmpty()) {
                reportDuration()
                val msg = context.getString(R.string.error_audio_empty)
                localLog?.failure(msg)
                listener.onError(msg)
                return
            }
            val texts = ArrayList<String>(chunks.size)
            for (chunk in chunks) {
                if (chunk.isEmpty()) continue
                val text = runtime.decodePcm(
                    resolved = resolved,
                    pcm = chunk,
                    sourceForLoad = "inference_load",
                    notifyLoadUi = true
                )
                val trimmed = text?.trim().orEmpty()
                if (trimmed.isNotEmpty()) texts += trimmed
            }
            val text = joinNonStreamingChunkTexts(texts)
            if (text.isBlank()) {
                reportDuration()
                val msg = context.getString(R.string.error_asr_empty_result)
                localLog?.failure(msg)
                listener.onError(msg)
            } else {
                val finalText = if (isProgressiveChunkDecode) {
                    text.trim()
                } else {
                    runtime.finalizeText(text)
                }
                reportDuration()
                localLog?.successWithText(finalText)
                listener.onFinal(finalText)
            }
        } catch (e: CancellationException) {
            localLog?.failure("cancelled")
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Recognition failed", t)
            reportDuration()
            val msg = context.getString(
                R.string.error_recognize_failed_with_reason,
                t.message ?: ""
            )
            localLog?.failure(msg)
            listener.onError(msg)
        } finally {
            reportDuration()
        }
    }

    override suspend fun recognizeFromPcm(pcm: ByteArray) {
        recognize(pcm)
    }

    override suspend fun finalizeCombinedProgressiveText(text: String): String {
        val useItn = runtime.params.chineseItnEnabled
        if (!useItn && !localSpec.finalizeText.offlinePunctuation) {
            return text.trim()
        }
        return runtime.finalizeText(text)
    }

    private companion object {
        const val TAG = "GenericSherpaOfflineEngine"
    }
}
