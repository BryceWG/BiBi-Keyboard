// PcmBatchRecognizer seam over a single JsPluginExecutionSession for JS batch plugins.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.RetryablePcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.SuspendCloseablePcmBatchRecognizer
import com.brycewg.asrkb.asr.provider.AudioEncodingSpec
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.brycewg.asrkb.plugin.core.AudioHandle
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val TAG = "JsBatchAsrRecognizer"

/**
 * Real JS batch recognizer backed by [JsPluginExecutionSession].
 *
 * The same plugin execution session, plugin module instance, host facade, and audio session are
 * reused across `resolveMode`, `resolveAudioSpec`, `prepare`, and `recognize`. PCM is materialized
 * through [AsrPluginAudioSession] into a session-scoped [AudioHandle]; large audio bytes never
 * cross into JS. Each `recognizeFromPcm` call emits at most one terminal `onFinal`/`onError`
 * callback and preserves the existing `onRequestDuration` success callback semantics.
 *
 * Lifecycle cleanup is suspend-only ([closeSession]) so adapter cancel/stop paths never block a
 * main thread with a synchronous QuickJS close.
 */
internal class JsBatchAsrRecognizer(
    private val context: Context,
    val executionSession: JsPluginExecutionSession,
    private val listener: StreamingAsrEngine.Listener,
    private val onRequestDuration: ((Long) -> Unit)? = null,
    private val uploadAudioCompressionEnabled: Boolean = false,
    private val onMeasuredRequestDurationNanos: ((Long) -> Unit)? = null,
    private val forceBatch: Boolean = false
) : RetryablePcmBatchRecognizer,
    SuspendCloseablePcmBatchRecognizer {
    private val audioSession: AsrPluginAudioSession
        get() = executionSession.audioSession

    suspend fun resolveMode(): JsPluginModeResolution = executionSession.resolveMode()

    suspend fun resolveAudioSpec(): AudioEncodingSpec = executionSession.resolveAudioSpec()

    suspend fun resolveBatchPath(): JsPluginBatchPathResolution = executionSession.resolveBatchPath(uploadAudioCompressionEnabled)

    override suspend fun recognizeFromPcm(pcm: ByteArray) {
        recognizeFromPcmWithRetryable(pcm)
    }

    override suspend fun recognizeFromPcmWithRetryable(pcm: ByteArray): Boolean? {
        var handle: AudioHandle? = null
        var closeAudioAfterCancel = false

        fun releaseHandleOnce() {
            val current = handle ?: return
            handle = null
            audioSession.release(current)
        }

        try {
            val outcome: Outcome = try {
                currentCoroutineContext().ensureActive()
                val path = executionSession.resolveBatchPath(
                    uploadAudioCompressionEnabled = uploadAudioCompressionEnabled,
                    forceBatch = forceBatch
                )
                if (path !is JsPluginBatchPathResolution.Batch) {
                    throw JsPluginStreamingRequiredException()
                }
                val format: ProviderAudioFormat = path.effectiveBatchFormat
                val registered = try {
                    audioSession.registerBatchPcm(pcm, format)
                } catch (_: UnsupportedPluginAudioFormatException) {
                    throw JsPluginExecutionException(
                        "UNSUPPORTED_AUDIO_FORMAT",
                        "Plugin audio format is not supported"
                    )
                }
                handle = registered
                val requestStartedNs = System.nanoTime()
                val result = executionSession.recognize(registered)
                currentCoroutineContext().ensureActive()
                when (result) {
                    is JsPluginBatchResult.Success -> {
                        val elapsedNanos = (System.nanoTime() - requestStartedNs).coerceAtLeast(0L)
                        val durationMs = TimeUnit.NANOSECONDS.toMillis(elapsedNanos)
                        Outcome.Final(result.text, durationMs, elapsedNanos)
                    }
                    is JsPluginBatchResult.Failure -> Outcome.Error(mapBatchFailure(result), result.retryable)
                }
            } catch (e: CancellationException) {
                closeAudioAfterCancel = true
                throw e
            } catch (e: JsPluginStreamingRequiredException) {
                Outcome.Error(
                    context.getString(R.string.error_recognize_failed_with_reason, "streaming_required"),
                    retryable = false
                )
            } catch (e: JsPluginExecutionException) {
                Outcome.Error(
                    context.getString(
                        R.string.error_recognize_failed_with_reason,
                        e.message ?: "plugin_error"
                    ),
                    retryable = e.code == "TIMEOUT" || e.code == "NETWORK_ERROR"
                )
            } catch (_: Throwable) {
                Outcome.Error(
                    context.getString(R.string.error_recognize_failed_with_reason, "plugin_error"),
                    retryable = false
                )
            }
            return when (outcome) {
                is Outcome.Final -> {
                    try {
                        onMeasuredRequestDurationNanos?.invoke(outcome.elapsedNanos)
                    } catch (t: Throwable) {
                        safeLog("measured request duration callback failed", t)
                    }
                    try {
                        onRequestDuration?.invoke(outcome.durationMs)
                    } catch (t: Throwable) {
                        safeLog("request duration callback failed", t)
                    }
                    listener.onFinal(outcome.text)
                    null
                }
                is Outcome.Error -> {
                    listener.onError(outcome.message)
                    outcome.retryable
                }
            }
        } catch (e: CancellationException) {
            try {
                withContext(NonCancellable) {
                    try {
                        executionSession.closeSession()
                    } finally {
                        releaseHandleOnce()
                    }
                }
            } catch (t: Throwable) {
                safeLog("cancel cleanup failed", t)
            } finally {
                closeAudioAfterCancel = true
            }
            throw e
        } finally {
            releaseHandleOnce()
            if (closeAudioAfterCancel || executionSession.isClosed) {
                safeCloseAudioSession()
            }
        }
    }

    /** Closes the plugin execution session and always releases the audio session afterwards. */
    override suspend fun closeSession() {
        try {
            withContext(NonCancellable) {
                executionSession.closeSession()
            }
        } finally {
            safeCloseAudioSession()
        }
    }

    private fun mapBatchFailure(failure: JsPluginBatchResult.Failure): String {
        if (failure.emptyResult) return context.getString(R.string.error_asr_empty_result)
        val reason = failure.safeCode?.let { "plugin_error code=$it" } ?: "plugin_error"
        return context.getString(R.string.error_recognize_failed_with_reason, reason)
    }

    private fun safeCloseAudioSession() {
        try {
            audioSession.close()
        } catch (t: Throwable) {
            safeLog("audio session close failed", t)
        }
    }

    private fun safeLog(stage: String, t: Throwable) {
        Log.w(TAG, "Plugin recognizer $stage: ${t.javaClass.simpleName}")
    }

    private sealed interface Outcome {
        data class Final(val text: String, val durationMs: Long, val elapsedNanos: Long) : Outcome

        data class Error(val message: String, val retryable: Boolean?) : Outcome
    }
}
