/**
 * 远程 ASR 服务端会话协调器：统一管理单会话互斥、事件桥接与会话生命周期。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.api.ExternalSpeechCallbacks
import com.brycewg.asrkb.api.ExternalSpeechSession
import com.brycewg.asrkb.api.ExternalSpeechSessionState
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withContext

internal sealed interface RemoteSessionEvent {
    data class State(val state: String, val message: String) : RemoteSessionEvent
    data class Amplitude(val value: Float) : RemoteSessionEvent
    data class Partial(val text: String, val stage: String = "asr") : RemoteSessionEvent
    data class Final(
        val text: String,
        val rawText: String = text,
        val polished: Boolean = false,
        val durationMs: Long = 0L
    ) : RemoteSessionEvent
    data class Error(val code: Int, val message: String) : RemoteSessionEvent
    data object Done : RemoteSessionEvent
}

internal class RemoteSessionLease(
    val sessionId: Int,
    val publicSessionId: String,
    val vendorId: String,
    val effectivePostProcess: String,
    val events: ReceiveChannel<RemoteSessionEvent>,
    val pushPcm: (pcm16le: ByteArray, sampleRate: Int, channels: Int) -> Unit,
    val pushPcmSuspending: suspend (pcm16le: ByteArray, sampleRate: Int, channels: Int) -> Unit,
    val awaitReady: suspend (timeoutMs: Long) -> Boolean,
    val stop: suspend () -> Unit,
    val cancel: suspend () -> Unit,
    val close: suspend () -> Unit
)

internal sealed interface RemoteSessionAcquireResult {
    data class Acquired(val lease: RemoteSessionLease) : RemoteSessionAcquireResult
    data object Busy : RemoteSessionAcquireResult
    data class Unavailable(val code: Int, val message: String) : RemoteSessionAcquireResult
}

internal class RemoteSessionCoordinator(private val context: Context, private val prefs: Prefs) {
    private val lock = Any()
    private var nextSessionId = 1
    private var activeSession: ActiveSession? = null

    val isBusy: Boolean
        get() = synchronized(lock) { activeSession != null }

    suspend fun acquireAndStart(
        protocol: String,
        request: RemoteSessionStartRequest = RemoteSessionStartRequest()
    ): RemoteSessionAcquireResult {
        val (lifecycle, active) = synchronized(lock) {
            if (activeSession != null) return RemoteSessionAcquireResult.Busy
            val newLifecycle = SessionLifecycle(sessionId = nextSessionId++, protocol = protocol)
            val newActive = ActiveSession(newLifecycle)
            activeSession = newActive
            newLifecycle to newActive
        }
        val skipAiPostProcess = request.options.postProcess == RemotePostProcessOption.NONE
        val serverPostProcessFull = try {
            prefs.postProcessEnabled && prefs.hasLlmKeys()
        } catch (_: Throwable) {
            false
        }
        val effectivePostProcess =
            if (!skipAiPostProcess && serverPostProcessFull) "full" else "none"

        var session: ExternalSpeechSession? = null
        try {
            val created = ExternalSpeechSession(
                id = lifecycle.sessionId,
                context = context,
                prefs = prefs,
                callbacks = SessionCallbacks(lifecycle),
                callerControlsStop = true,
                sourceTag = SOURCE_TAG,
                skipAiPostProcess = skipAiPostProcess
            )
            session = created
            active.session = created

            if (active.cancelRequested) {
                cleanupFailedSession(lifecycle, active, created)
                return RemoteSessionAcquireResult.Unavailable(CODE_UNAVAILABLE, "canceled")
            }

            val asrInputEnabled = try {
                prefs.asrInputContextEnabled
            } catch (_: Throwable) {
                true
            }
            val postprocInputEnabled = try {
                prefs.postprocInputContextEnabled
            } catch (_: Throwable) {
                false
            }
            val rawInputContext = if (asrInputEnabled || postprocInputEnabled) {
                request.context?.text?.let { text ->
                    LlmPostProcessor.InputFieldContext(
                        beforeCursor = text.before.orEmpty(),
                        afterCursor = text.after.orEmpty(),
                        selectedText = text.selected.orEmpty()
                    ).takeIf { it.hasText() }
                }
            } else {
                null
            }

            val prepared = withContext(Dispatchers.Main) {
                created.preparePushPcm(rawInputContext.takeIf { asrInputEnabled })
            }
            if (!prepared) {
                logDiag(
                    "session_unavailable",
                    mapOf("sessionId" to lifecycle.sessionId, "protocol" to protocol)
                )
                cleanupFailedSession(lifecycle, active, created)
                return RemoteSessionAcquireResult.Unavailable(
                    CODE_UNAVAILABLE,
                    "ASR engine unavailable"
                )
            }

            if (active.cancelRequested) {
                cleanupFailedSession(lifecycle, active, created)
                return RemoteSessionAcquireResult.Unavailable(CODE_UNAVAILABLE, "canceled")
            }

            RemoteAsrServerRuntime.setActiveProtocol(protocol)
            withContext(Dispatchers.Main) { created.start() }
            request.context?.let { contextInput ->
                rawInputContext?.takeIf { postprocInputEnabled }?.let { created.setPostprocessInputContext(it) }
                contextInput.app?.let { app ->
                    created.setRemoteAppContext(app.id, app.name)
                }
                RemoteProtocolSeams.dispatchContext(lifecycle.publicSessionId, contextInput)
            }

            val vendorId = try {
                prefs.primaryProviderId.value
            } catch (_: Throwable) {
                ""
            }
            logDiag(
                "session_start",
                mapOf(
                    "sessionId" to lifecycle.sessionId,
                    "protocol" to protocol,
                    "vendorId" to vendorId,
                    "clientName" to request.client?.name.orEmpty(),
                    "clientPlatform" to request.client?.platform.orEmpty(),
                    "postProcess" to effectivePostProcess
                )
            )

            val close: suspend () -> Unit = close@{
                if (!lifecycle.closed.compareAndSet(false, true)) return@close
                try {
                    if (!lifecycle.terminated && !active.cancelRequested) {
                        logDiag(
                            "session_cancel",
                            mapOf(
                                "sessionId" to lifecycle.sessionId,
                                "protocol" to lifecycle.protocol,
                                "reason" to "lease_close"
                            )
                        )
                        withContext(NonCancellable + Dispatchers.Main) { created.cancel() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to cancel remote session on close", t)
                } finally {
                    lifecycle.events.close()
                    releaseActive(lifecycle)
                }
            }

            val lease = RemoteSessionLease(
                sessionId = lifecycle.sessionId,
                publicSessionId = lifecycle.publicSessionId,
                vendorId = vendorId,
                effectivePostProcess = effectivePostProcess,
                events = lifecycle.events,
                pushPcm = { pcm16le, sampleRate, channels ->
                    try {
                        created.onPcmFrame(pcm16le, sampleRate, channels)
                    } catch (t: Throwable) {
                        Log.w(TAG, "pushPcm failed for sid=${lifecycle.sessionId}", t)
                    }
                },
                pushPcmSuspending = { pcm16le, sampleRate, channels ->
                    created.sendPcmFrame(pcm16le, sampleRate, channels)
                },
                awaitReady = { timeoutMs ->
                    created.awaitReady(timeoutMs)
                },
                stop = { withContext(Dispatchers.Main) { created.stop() } },
                cancel = { withContext(Dispatchers.Main) { created.cancel() } },
                close = close
            )
            return RemoteSessionAcquireResult.Acquired(lease)
        } catch (e: CancellationException) {
            session?.let { cleanupFailedSession(lifecycle, active, it) }
            throw e
        } catch (t: Throwable) {
            logDiag(
                "session_start_failed",
                mapOf(
                    "sessionId" to lifecycle.sessionId,
                    "protocol" to protocol,
                    "errorType" to t.javaClass.simpleName
                )
            )
            session?.let { cleanupFailedSession(lifecycle, active, it) }
            return RemoteSessionAcquireResult.Unavailable(
                CODE_START_FAILED,
                t.message ?: "Failed to start ASR session"
            )
        }
    }

    suspend fun cancelActiveSession() {
        val current = synchronized(lock) { activeSession } ?: return
        current.cancelRequested = true
        if (!current.lifecycle.closed.compareAndSet(false, true)) return
        try {
            current.lifecycle.events.close()
            if (!current.lifecycle.terminated) {
                val session = current.session
                if (session != null) {
                    logDiag(
                        "session_cancel",
                        mapOf(
                            "sessionId" to current.lifecycle.sessionId,
                            "protocol" to current.lifecycle.protocol,
                            "reason" to "service_cancel"
                        )
                    )
                    try {
                        withContext(NonCancellable + Dispatchers.Main) { session.cancel() }
                    } catch (t: Throwable) {
                        Log.w(TAG, "Failed to cancel active remote session", t)
                    }
                }
            }
        } finally {
            releaseActive(current.lifecycle)
        }
    }

    private suspend fun cleanupFailedSession(
        lifecycle: SessionLifecycle,
        active: ActiveSession,
        session: ExternalSpeechSession
    ) {
        lifecycle.closed.set(true)
        lifecycle.events.close()
        try {
            withContext(NonCancellable + Dispatchers.Main) { session.cancel() }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to cancel failed remote session", t)
        } finally {
            releaseActive(lifecycle)
        }
    }

    private fun releaseActive(lifecycle: SessionLifecycle) {
        val removed = synchronized(lock) {
            if (activeSession?.lifecycle === lifecycle) {
                activeSession = null
                true
            } else {
                false
            }
        }
        if (removed) {
            RemoteAsrServerRuntime.setSessionPhase(RemoteAsrSessionPhase.IDLE)
            RemoteAsrServerRuntime.setActiveProtocol(null)
        }
    }

    private fun logDiag(event: String, data: Map<String, Any?>) {
        try {
            DebugLogManager.logBase(
                context = context,
                category = DIAG_CATEGORY,
                event = event,
                data = data
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to write remote session diagnostic log", t)
        }
    }

    private inner class SessionCallbacks(
        private val lifecycle: SessionLifecycle
    ) : ExternalSpeechCallbacks {
        override fun onState(sessionId: Int, state: Int, message: String) {
            val stateName = when (state) {
                ExternalSpeechSessionState.RECORDING -> "recording"
                ExternalSpeechSessionState.PROCESSING -> "processing"
                ExternalSpeechSessionState.ERROR -> "error"
                else -> "idle"
            }
            if (lifecycle.closed.get()) return
            when (state) {
                ExternalSpeechSessionState.RECORDING ->
                    RemoteAsrServerRuntime.setSessionPhase(RemoteAsrSessionPhase.RECORDING)
                ExternalSpeechSessionState.PROCESSING ->
                    RemoteAsrServerRuntime.setSessionPhase(RemoteAsrSessionPhase.PROCESSING)
                else ->
                    RemoteAsrServerRuntime.setSessionPhase(RemoteAsrSessionPhase.IDLE)
            }
            lifecycle.events.trySend(RemoteSessionEvent.State(stateName, message))
        }

        override fun onPartial(sessionId: Int, text: String) {
            if (!lifecycle.closed.get()) {
                lifecycle.events.trySend(RemoteSessionEvent.Partial(text, "asr"))
            }
        }

        override fun onPartialWithStage(sessionId: Int, text: String, stage: String) {
            if (!lifecycle.closed.get()) {
                lifecycle.events.trySend(RemoteSessionEvent.Partial(text, stage))
            }
        }

        override fun onFinal(sessionId: Int, text: String) {
            onFinalWithMetadata(sessionId, text, text, false, 0L)
        }

        override fun onFinalWithMetadata(
            sessionId: Int,
            text: String,
            rawText: String,
            polished: Boolean,
            durationMs: Long
        ) {
            lifecycle.terminated = true
            if (!lifecycle.closed.get()) {
                lifecycle.events.trySend(
                    RemoteSessionEvent.Final(text, rawText, polished, durationMs)
                )
            }
        }

        override fun onError(sessionId: Int, code: Int, message: String) {
            lifecycle.terminated = true
            logDiag(
                "session_error",
                mapOf(
                    "sessionId" to lifecycle.sessionId,
                    "protocol" to lifecycle.protocol,
                    "code" to code
                )
            )
            if (!lifecycle.closed.get()) {
                lifecycle.events.trySend(RemoteSessionEvent.Error(code, message))
            }
        }

        override fun onAmplitude(sessionId: Int, amplitude: Float) {
            if (lifecycle.closed.get()) return
            if (!lifecycle.shouldEmitAmplitude(SystemClock.elapsedRealtime())) return
            lifecycle.events.trySend(RemoteSessionEvent.Amplitude(amplitude))
        }

        override fun onSessionDone(sessionId: Int) {
            lifecycle.terminated = true
            if (!lifecycle.closed.get()) {
                lifecycle.events.trySend(RemoteSessionEvent.Done)
            }
            lifecycle.events.close()
            lifecycle.closed.set(true)
            logDiag(
                "session_done",
                mapOf(
                    "sessionId" to lifecycle.sessionId,
                    "protocol" to lifecycle.protocol,
                    "durationMs" to (SystemClock.elapsedRealtime() - lifecycle.startedAtMs)
                )
            )
            releaseActive(lifecycle)
        }
    }

    private class SessionLifecycle(
        val sessionId: Int,
        val protocol: String,
        val startedAtMs: Long = SystemClock.elapsedRealtime()
    ) {
        val publicSessionId: String = "sess_${System.currentTimeMillis() / 1000}_$sessionId"
        val events = Channel<RemoteSessionEvent>(Channel.UNLIMITED)
        val closed = AtomicBoolean(false)

        @Volatile var terminated: Boolean = false
        private val amplitudeLock = Any()
        private var lastAmplitudeEmitMs: Long = 0L

        fun shouldEmitAmplitude(nowMs: Long): Boolean {
            synchronized(amplitudeLock) {
                if (nowMs - lastAmplitudeEmitMs < AMPLITUDE_THROTTLE_MS) return false
                lastAmplitudeEmitMs = nowMs
                return true
            }
        }
    }

    private class ActiveSession(val lifecycle: SessionLifecycle) {
        @Volatile var session: ExternalSpeechSession? = null

        @Volatile var cancelRequested: Boolean = false
    }

    private companion object {
        const val TAG = "RemoteSessionCoordinator"
        const val DIAG_CATEGORY = "remote"
        const val SOURCE_TAG = "remote"
        const val CODE_UNAVAILABLE = 503
        const val CODE_START_FAILED = 500
        const val AMPLITUDE_THROTTLE_MS = 60L
    }
}
