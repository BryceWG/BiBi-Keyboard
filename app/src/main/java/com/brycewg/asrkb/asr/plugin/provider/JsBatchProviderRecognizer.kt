// Lazy per-recording recognizer that builds one plugin execution/audio session on IO.
package com.brycewg.asrkb.asr.plugin.provider

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.MeasuredRequestDurationSource
import com.brycewg.asrkb.asr.RecordingStartAwarePcmBatchRecognizer
import com.brycewg.asrkb.asr.RetryablePcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.SuspendCloseablePcmBatchRecognizer
import com.brycewg.asrkb.asr.plugin.AsrPluginAudioSession
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.JsBatchAsrRecognizer
import com.brycewg.asrkb.asr.plugin.JsPluginExecutionSession
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.plugin.buildAsrSessionContext
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.asr.provider.ProviderId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "JsBatchProviderRecognizer"

/**
 * Provider-facing recognizer for one recording lifecycle.
 *
 * Recording start pins the verified script snapshot and active config profile off the main thread
 * (without creating QuickJS); file-direct requests pin them at the first non-empty request. The
 * execution session, audio registry, and plugin snapshot are created lazily on the first real
 * recognition and reused by all segments and retries of that recording. Closing the session clears
 * every pinned input and cancels in-flight initialization so a stale operation from the old
 * generation can never call back into a new session.
 */
internal class JsBatchProviderRecognizer(
    private val context: Context,
    private val providerId: ProviderId,
    private val manifest: AsrPluginManifest,
    private val snapshotLoader: suspend () -> PluginScriptSnapshot,
    private val request: ProviderEngineRequest,
    private val listener: StreamingAsrEngine.Listener,
    private val onRequestDuration: ((Long) -> Unit)?,
    private val environment: JsPluginProviderEnvironment,
    private val profileLoader: suspend (Context, ProviderId) -> JsProviderActiveProfile,
    private val uploadAudioCompressionEnabled: Boolean
) : RetryablePcmBatchRecognizer,
    SuspendCloseablePcmBatchRecognizer,
    RecordingStartAwarePcmBatchRecognizer,
    MeasuredRequestDurationSource {
    private val operationMutex = Mutex()
    private val stateLock = Any()
    private val preloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val measuredRequestDurationNanos = AtomicLong(0L)
    private var activeSession: ActiveSession? = null
    private var pendingInit: PendingInit? = null
    private var preloadState: PreloadState? = null
    private var generation: Long = 0L

    override fun onRecordingStart() {
        synchronized(stateLock) {
            if (activeSession != null || pendingInit != null) return
            measuredRequestDurationNanos.set(0L)
            val current = preloadState
            if (current != null && current.generation == generation) {
                if (current !is PreloadState.Loading || !current.canceled) return
            }
            preloadState = null
            startPreloadLocked()
        }
    }

    override fun measuredRequestDurationMs(): Long? {
        val nanos = measuredRequestDurationNanos.get()
        if (nanos <= 0L) return null
        return TimeUnit.NANOSECONDS.toMillis(nanos).takeIf { it > 0L }
    }

    override suspend fun recognizeFromPcm(pcm: ByteArray) {
        recognizeFromPcmWithRetryable(pcm)
    }

    override suspend fun recognizeFromPcmWithRetryable(pcm: ByteArray): Boolean? {
        if (pcm.isEmpty()) {
            listener.onError(context.getString(R.string.error_audio_empty))
            return false
        }
        return operationMutex.withLock {
            currentCoroutineContext().ensureActive()
            val attemptGeneration = synchronized(stateLock) { generation }
            val session = try {
                acquireSession(attemptGeneration)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                logCleanupFailure("load session inputs/session", t)
                if (isLifecycleCurrent(attemptGeneration)) {
                    listener.onError(
                        context.getString(R.string.error_recognize_failed_with_reason, "plugin_error")
                    )
                }
                return@withLock false
            }
            currentCoroutineContext().ensureActive()
            if (!isLifecycleCurrent(attemptGeneration)) {
                throw CancellationException("Plugin session closed")
            }
            session.recognizer.recognizeFromPcmWithRetryable(pcm)
        }
    }

    /**
     * Cancels the current generation, drops pinned inputs, closes its recognizer/session, and waits
     * for any in-flight initialization cleanup so a subsequent recording always starts from fresh
     * inputs. A canceled initialization can never publish or call back into the old generation.
     */
    override suspend fun closeSession() {
        val (session, pending) = synchronized(stateLock) {
            generation += 1
            val pendingInit = pendingInit?.also { it.canceled = true }
            (preloadState as? PreloadState.Loading)?.let { loading ->
                loading.canceled = true
                loading.job?.cancel()
                loading.deferred.cancel(CancellationException("Plugin session closed"))
            }
            preloadState = null
            val active = activeSession
            activeSession = null
            active to pendingInit
        }
        withContext(NonCancellable) {
            if (pending != null) {
                try {
                    pending.done.await()
                } catch (t: Throwable) {
                    logCleanupFailure("await session initialization", t)
                }
            }
            if (session != null) {
                try {
                    session.recognizer.closeSession()
                } catch (t: Throwable) {
                    logCleanupFailure("close recognizer session", t)
                }
            }
        }
    }

    private suspend fun acquireSession(sessionGeneration: Long): ActiveSession {
        val existing = synchronized(stateLock) { activeSession }
        if (existing != null) return existing
        val pending = PendingInit()
        val acceptedGeneration = synchronized(stateLock) {
            activeSession?.let { return it }
            if (generation != sessionGeneration) throw CancellationException("Plugin session closed")
            pendingInit = pending
            generation
        }
        var audioSession: AsrPluginAudioSession? = null
        var executionSession: JsPluginExecutionSession? = null
        var published = false
        try {
            val inputs = acquireInputs(pending, acceptedGeneration)
            if (pending.canceled) throw CancellationException("Plugin session closed")
            val snapshot = inputs.snapshot
            if (snapshot.providerId != providerId || snapshot.manifest != manifest) {
                throw IllegalArgumentException("Plugin snapshot does not match its registered metadata")
            }
            val rawValues = inputs.profile.rawValues
            val resolvedSession = request.resolveSession()
            if (pending.canceled) throw CancellationException("Plugin session closed")
            val sessionContext = buildAsrSessionContext(
                manifest = snapshot.manifest,
                savedConfigValues = rawValues,
                modelOverride = request.modelOverride,
                session = resolvedSession,
                voiceEditSourceText = request.nativeVoiceEditSourceText
            )
            val createdAudio = AsrPluginAudioSession(context, sessionContext.sessionId)
            audioSession = createdAudio
            val createdExecution = JsPluginExecutionSession(
                snapshot = snapshot,
                sessionContext = sessionContext,
                savedConfigValues = rawValues,
                audioSession = createdAudio,
                environment = environment.newSessionEnvironment(inputs.profile.profileId)
            )
            executionSession = createdExecution
            val guardedListener = GenerationListener(acceptedGeneration, listener)
            val guardedDurationCallback = onRequestDuration?.let { callback ->
                { ms: Long ->
                    if (isGenerationCurrent(acceptedGeneration)) callback(ms)
                }
            }
            val guardedMeasuredDurationCallback: (Long) -> Unit = { elapsedNanos ->
                if (isGenerationCurrent(acceptedGeneration)) {
                    measuredRequestDurationNanos.addAndGet(elapsedNanos)
                }
            }
            val createdRecognizer = JsBatchAsrRecognizer(
                context = context,
                executionSession = createdExecution,
                listener = guardedListener,
                onRequestDuration = guardedDurationCallback,
                uploadAudioCompressionEnabled = uploadAudioCompressionEnabled,
                onMeasuredRequestDurationNanos = guardedMeasuredDurationCallback,
                forceBatch = request.forceBatch
            )
            val active = ActiveSession(
                generation = acceptedGeneration,
                audioSession = createdAudio,
                executionSession = createdExecution,
                recognizer = createdRecognizer
            )
            val accepted = synchronized(stateLock) {
                if (pending.canceled || pendingInit !== pending || generation != acceptedGeneration) {
                    false
                } else {
                    activeSession = active
                    true
                }
            }
            if (!accepted) throw CancellationException("Plugin session closed")
            published = true
            return active
        } catch (t: Throwable) {
            if (!published) {
                withContext(NonCancellable) {
                    try {
                        executionSession?.closeSession()
                    } catch (closeError: Throwable) {
                        logCleanupFailure("close aborted execution session", closeError)
                    }
                    try {
                        audioSession?.close()
                    } catch (closeError: Throwable) {
                        logCleanupFailure("close aborted audio session", closeError)
                    }
                }
            }
            if (t is CancellationException) throw t
            if (pending.canceled) throw CancellationException("Plugin session closed")
            throw t
        } finally {
            synchronized(stateLock) {
                if (pendingInit === pending) pendingInit = null
            }
            pending.done.complete(Unit)
        }
    }

    private suspend fun acquireInputs(
        pending: PendingInit,
        sessionGeneration: Long
    ): SessionInputs {
        val action = synchronized(stateLock) {
            if (pending.canceled || generation != sessionGeneration) {
                throw CancellationException("Plugin session closed")
            }
            val current = preloadState
            when {
                current is PreloadState.Loaded && current.generation == sessionGeneration ->
                    AcquireInputs.Ready(current.inputs)
                current is PreloadState.Failed && current.generation == sessionGeneration ->
                    AcquireInputs.Failed(current.error)
                current is PreloadState.Loading &&
                    current.generation == sessionGeneration &&
                    !current.canceled -> AcquireInputs.Waiting(current)
                else -> {
                    preloadState = null
                    AcquireInputs.Waiting(startPreloadLocked())
                }
            }
        }
        return when (action) {
            is AcquireInputs.Ready -> action.inputs
            is AcquireInputs.Failed -> throw action.error
            is AcquireInputs.Waiting -> {
                val inputs = try {
                    action.loading.deferred.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (pending.canceled) throw CancellationException("Plugin session closed")
                    throw t
                }
                if (pending.canceled || !isLifecycleCurrent(sessionGeneration)) {
                    throw CancellationException("Plugin session closed")
                }
                inputs
            }
        }
    }

    private fun startPreloadLocked(): PreloadState.Loading {
        val startGeneration = generation
        val loading = PreloadState.Loading(startGeneration)
        preloadState = loading
        val job = preloadScope.launch {
            var loadedInputs: SessionInputs? = null
            var loadFailure: Throwable? = null
            try {
                val inputs = withContext(Dispatchers.IO) {
                    if (loading.canceled) throw CancellationException("Plugin session closed")
                    val snapshot = snapshotLoader()
                    if (loading.canceled) throw CancellationException("Plugin session closed")
                    if (snapshot.providerId != providerId || snapshot.manifest != manifest) {
                        throw IllegalArgumentException("Plugin snapshot does not match its registered metadata")
                    }
                    val profile = profileLoader(context, providerId)
                    SessionInputs(snapshot = snapshot, profile = profile)
                }
                if (loading.canceled) throw CancellationException("Plugin session closed")
                loadedInputs = inputs
                loading.deferred.complete(inputs)
            } catch (e: CancellationException) {
                loading.deferred.cancel(e)
                throw e
            } catch (t: Throwable) {
                if (loading.canceled) {
                    loading.deferred.cancel(CancellationException("Plugin session closed"))
                    throw CancellationException("Plugin session closed", t)
                }
                loadFailure = t
                loading.deferred.completeExceptionally(t)
            } finally {
                synchronized(stateLock) {
                    if (preloadState === loading && !loading.canceled && generation == startGeneration) {
                        val inputs = loadedInputs
                        val error = loadFailure
                        preloadState = when {
                            inputs != null -> PreloadState.Loaded(startGeneration, inputs)
                            error != null -> PreloadState.Failed(startGeneration, error)
                            else -> null
                        }
                    }
                }
            }
        }
        loading.job = job
        return loading
    }

    private fun isLifecycleCurrent(sessionGeneration: Long): Boolean = synchronized(stateLock) {
        generation == sessionGeneration
    }

    private fun isGenerationCurrent(sessionGeneration: Long): Boolean = synchronized(stateLock) {
        activeSession?.generation == sessionGeneration
    }

    private fun logCleanupFailure(stage: String, t: Throwable) {
        Log.w(TAG, "Plugin recognizer $stage failed: ${t.javaClass.simpleName}")
    }

    private class PendingInit {
        @Volatile
        var canceled: Boolean = false
        val done = CompletableDeferred<Unit>()
    }

    private data class SessionInputs(
        val snapshot: PluginScriptSnapshot,
        val profile: JsProviderActiveProfile
    )

    private sealed interface PreloadState {
        val generation: Long

        class Loading(override val generation: Long) : PreloadState {
            val deferred = CompletableDeferred<SessionInputs>()

            @Volatile
            var canceled: Boolean = false

            @Volatile
            var job: Job? = null
        }

        data class Loaded(
            override val generation: Long,
            val inputs: SessionInputs
        ) : PreloadState

        data class Failed(
            override val generation: Long,
            val error: Throwable
        ) : PreloadState
    }

    private sealed interface AcquireInputs {
        data class Ready(val inputs: SessionInputs) : AcquireInputs

        data class Failed(val error: Throwable) : AcquireInputs

        data class Waiting(val loading: PreloadState.Loading) : AcquireInputs
    }

    private class ActiveSession(
        val generation: Long,
        val audioSession: AsrPluginAudioSession,
        val executionSession: JsPluginExecutionSession,
        val recognizer: JsBatchAsrRecognizer
    )

    private inner class GenerationListener(
        private val sessionGeneration: Long,
        private val delegate: StreamingAsrEngine.Listener
    ) : StreamingAsrEngine.Listener {
        override fun onFinal(text: String) {
            if (isGenerationCurrent(sessionGeneration)) delegate.onFinal(text)
        }

        override fun onError(message: String) {
            if (isGenerationCurrent(sessionGeneration)) delegate.onError(message)
        }

        override fun onPartial(text: String) {
            if (isGenerationCurrent(sessionGeneration)) delegate.onPartial(text)
        }

        override fun onStopped() {
            if (isGenerationCurrent(sessionGeneration)) delegate.onStopped()
        }

        override fun onAmplitude(amplitude: Float) {
            if (isGenerationCurrent(sessionGeneration)) delegate.onAmplitude(amplitude)
        }
    }
}
