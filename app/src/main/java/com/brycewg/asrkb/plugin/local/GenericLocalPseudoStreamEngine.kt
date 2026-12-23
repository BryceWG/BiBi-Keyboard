// Generic local_sherpa pseudo-stream engines for direct microphone and pushed PCM inputs.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LocalAsrCallLogger
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.LocalModelPseudoStreamAsrEngine
import com.brycewg.asrkb.asr.PushPcmPseudoStreamAsrEngine
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class GenericLocalPseudoStreamCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val listener: StreamingAsrEngine.Listener,
    private val runtime: LocalSherpaRuntime,
    private val localSpec: LocalSherpaSpec,
    private val onRequestDuration: ((Long) -> Unit)?,
    private val tag: String
) {
    private val previewMutex = Mutex()

    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var previewSegments = mutableListOf<String>()

    @Volatile
    private var previewJob: Job? = null

    fun onSessionStart(sessionId: Long) {
        previewJob?.cancel()
        previewJob = null
        activeSessionId = sessionId
        previewSegments = mutableListOf()
    }

    fun ensureReady(): Boolean {
        if (!SherpaCapabilityProbe.isFamilySupported(localSpec)) {
            try {
                listener.onError(context.getString(R.string.error_local_asr_not_ready))
            } catch (t: Throwable) {
                Log.e(tag, "Failed to send error callback", t)
            }
            return false
        }
        return true
    }

    fun onSegmentBoundary(sessionId: Long, pcmSegment: ByteArray) {
        previewJob?.cancel()
        previewJob = scope.launch(Dispatchers.IO) {
            if (sessionId != activeSessionId) return@launch
            val text = try {
                decodeOnce(pcmSegment, reportErrorToUser = false)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(tag, "Segment decode failed", t)
                null
            } ?: return@launch
            if (sessionId != activeSessionId) return@launch
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return@launch
            val normalizedSegment = runtime.previewText(trimmed)
            if (normalizedSegment.isEmpty()) return@launch
            try {
                previewMutex.withLock {
                    val segments = previewSegments
                    if (sessionId != activeSessionId) return@withLock
                    segments.add(normalizedSegment)
                    val merged = segments.joinToString(separator = "")
                    val previewOut = runtime.previewText(merged)
                    if (sessionId != activeSessionId) return@withLock
                    try {
                        listener.onPartial(previewOut)
                    } catch (t: Throwable) {
                        Log.e(tag, "Failed to notify partial", t)
                    }
                }
            } catch (t: Throwable) {
                Log.e(tag, "Failed to update preview segments", t)
            }
        }
    }

    suspend fun onSessionFinished(sessionId: Long, fullPcm: ByteArray) {
        val t0 = System.currentTimeMillis()
        val localLog = LocalAsrCallLogger.startProviderInference(
            prefs = prefs,
            context = runtime.loggerContext,
            source = "pseudo_stream_final",
            audioBytes = fullPcm.size,
            sampleRate = LOCAL_SHERPA_SAMPLE_RATE
        )
        try {
            if (sessionId != activeSessionId) return
            previewJob?.cancel()
            previewJob = null
            val text = decodeOnce(fullPcm, reportErrorToUser = true)
            val dt = System.currentTimeMillis() - t0
            if (sessionId != activeSessionId) return
            try {
                onRequestDuration?.invoke(dt)
            } catch (t: Throwable) {
                Log.e(tag, "Failed to invoke duration callback", t)
            }
            if (sessionId != activeSessionId) return
            if (text.isNullOrBlank()) {
                val msg = context.getString(R.string.error_asr_empty_result)
                localLog.failure(msg)
                try {
                    listener.onError(msg)
                } catch (t: Throwable) {
                    Log.e(tag, "Failed to notify empty result error", t)
                }
            } else {
                val finalText = runtime.finalizeText(text)
                if (sessionId != activeSessionId) return
                localLog.successWithText(finalText)
                try {
                    listener.onFinal(finalText)
                } catch (t: Throwable) {
                    Log.e(tag, "Failed to notify final result", t)
                }
            }
        } catch (e: CancellationException) {
            localLog.failure("cancelled")
            throw e
        } catch (t: Throwable) {
            Log.e(tag, "Final recognition failed", t)
            if (sessionId != activeSessionId) return
            val msg = context.getString(
                R.string.error_recognize_failed_with_reason,
                t.message ?: ""
            )
            localLog.failure(msg)
            try {
                listener.onError(msg)
            } catch (e: Throwable) {
                Log.e(tag, "Failed to notify final recognition error", e)
            }
        } finally {
            previewJob = null
            try {
                previewMutex.withLock {
                    val segments = previewSegments
                    if (sessionId == activeSessionId) segments.clear()
                }
            } catch (t: Throwable) {
                Log.e(tag, "Failed to reset preview segments after session", t)
            }
        }
    }

    fun cancelSession() {
        activeSessionId = 0L
        previewJob?.cancel()
        previewJob = null
    }

    private suspend fun decodeOnce(pcm: ByteArray, reportErrorToUser: Boolean): String? {
        if (!SherpaCapabilityProbe.isFamilySupported(localSpec)) {
            if (reportErrorToUser) {
                notifyError(R.string.error_local_asr_not_ready)
            } else {
                Log.w(tag, "Local sherpa family not available")
            }
            return null
        }
        val check = runtime.resolveModel()
        val resolved = (check as? LocalModelCheck.Ready)?.value
        if (resolved == null) {
            if (reportErrorToUser) {
                notifyErrorText(runtime.missingModelMessage(check))
            } else {
                Log.w(tag, "Local model directory missing")
            }
            return null
        }
        if (pcm.isEmpty()) {
            if (reportErrorToUser) notifyError(R.string.error_audio_empty)
            return null
        }
        val text = runtime.decodePcm(
            resolved = resolved,
            pcm = pcm,
            sourceForLoad = if (reportErrorToUser) {
                "pseudo_stream_final_load"
            } else {
                "pseudo_stream_preview_load"
            },
            notifyLoadUi = true
        )
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            if (reportErrorToUser) notifyError(R.string.error_asr_empty_result)
            return null
        }
        return trimmed
    }

    private fun notifyError(resId: Int) {
        notifyErrorText(context.getString(resId))
    }

    private fun notifyErrorText(message: String) {
        try {
            listener.onError(message)
        } catch (t: Throwable) {
            Log.e(tag, "Failed to notify error", t)
        }
    }
}

internal class GenericLocalPseudoStreamEngine(
    providerId: ProviderId,
    manifest: AsrPluginManifest,
    localSpec: LocalSherpaSpec,
    configValues: Map<String, ConfigValue>,
    hookRunner: LocalSherpaHookRunner?,
    context: Context,
    scope: CoroutineScope,
    prefs: Prefs,
    listener: StreamingAsrEngine.Listener,
    onRequestDuration: ((Long) -> Unit)? = null,
    hotwords: List<ProviderHotword> = emptyList()
) : LocalModelPseudoStreamAsrEngine(context, scope, prefs, listener, onRequestDuration) {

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
        tag = "GenericLocalPseudoStreamEngine[${providerId.value}]",
        hotwords = hotwords
    )
    private val coordinator = GenericLocalPseudoStreamCoordinator(
        context = context,
        scope = scope,
        prefs = prefs,
        listener = listener,
        runtime = runtime,
        localSpec = localSpec,
        onRequestDuration = onRequestDuration,
        tag = "GenericLocalPseudoStreamEngine"
    )

    override val sampleRate: Int = LOCAL_SHERPA_SAMPLE_RATE

    override fun ensureReady(): Boolean = coordinator.ensureReady()

    override fun onSessionStart(sessionId: Long) {
        coordinator.onSessionStart(sessionId)
    }

    override fun onSegmentBoundary(sessionId: Long, pcmSegment: ByteArray) {
        coordinator.onSegmentBoundary(sessionId, pcmSegment)
    }

    override suspend fun onSessionFinished(sessionId: Long, fullPcm: ByteArray) {
        coordinator.onSessionFinished(sessionId, fullPcm)
    }
}

internal class GenericLocalPushPcmPseudoStreamEngine(
    providerId: ProviderId,
    manifest: AsrPluginManifest,
    localSpec: LocalSherpaSpec,
    configValues: Map<String, ConfigValue>,
    hookRunner: LocalSherpaHookRunner?,
    context: Context,
    scope: CoroutineScope,
    prefs: Prefs,
    listener: StreamingAsrEngine.Listener,
    onRequestDuration: ((Long) -> Unit)? = null,
    hotwords: List<ProviderHotword> = emptyList()
) : PushPcmPseudoStreamAsrEngine(context, scope, prefs, listener, onRequestDuration) {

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
        tag = "GenericLocalPushPcmPseudoStreamEngine[${providerId.value}]",
        hotwords = hotwords
    )
    private val coordinator = GenericLocalPseudoStreamCoordinator(
        context = context,
        scope = scope,
        prefs = prefs,
        listener = listener,
        runtime = runtime,
        localSpec = localSpec,
        onRequestDuration = onRequestDuration,
        tag = "GenericLocalPushPcmPseudoStreamEngine"
    )
    private val sessionCounter = AtomicLong(0L)

    @Volatile
    private var activeSessionId: Long = 0L

    override val sampleRate: Int = LOCAL_SHERPA_SAMPLE_RATE

    override fun ensureReady(): Boolean = coordinator.ensureReady()

    override fun start() {
        val nextSessionId = sessionCounter.incrementAndGet()
        activeSessionId = nextSessionId
        coordinator.onSessionStart(nextSessionId)
        super.start()
    }

    override fun onSegmentBoundary(pcmSegment: ByteArray) {
        val sessionId = activeSessionId
        if (sessionId != 0L) coordinator.onSegmentBoundary(sessionId, pcmSegment)
    }

    override suspend fun onSessionFinished(fullPcm: ByteArray) {
        coordinator.onSessionFinished(activeSessionId, fullPcm)
    }

    override fun cancel() {
        super.cancel()
        coordinator.cancelSession()
    }
}
