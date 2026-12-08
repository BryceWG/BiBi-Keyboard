// ASR front end for session-scoped VoxLock target speaker extraction.
package com.brycewg.asrkb.asr

import android.content.Context
import android.util.AtomicFile
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserVoxLockModelConfig
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiserConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object VoxLock {
    const val SAMPLE_RATE = 16_000

    private data class Key(val model: VoxLockModel, val voiceRevision: Long, val modelRevision: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var voiceRevision = 0L
    private var idle: Pair<Key, OnlineSpeechDenoiser>? = null
    private var expiry: Job? = null
    private val leased = mutableMapOf<Key, Int>()
    private val modelRevisions = mutableMapOf<VoxLockModel, Int>()

    private fun keyFor(model: VoxLockModel): Key = Key(model, voiceRevision, modelRevisions.getOrDefault(model, 0))

    fun voiceFile(context: Context): File = File(File(context.noBackupFilesDir, "voxlock"), "voice.wav")

    suspend fun saveVoice(context: Context, wav: ByteArray) = mutex.withLock {
        val atomic = AtomicFile(voiceFile(context))
        val stream = atomic.startWrite()
        try {
            stream.write(wav)
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
        voiceRevision++
        clearIdle()
    }

    suspend fun deleteVoice(context: Context) = mutex.withLock {
        val file = voiceFile(context)
        AtomicFile(file).delete()
        check(!file.exists()) { "Failed to delete VoxLock voice sample" }
        voiceRevision++
        clearIdle()
    }

    suspend fun deleteModel(context: Context, model: VoxLockModel) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val directory = model.directory(context)
            check(directory.deleteRecursively()) { "Failed to delete VoxLock model" }
            modelRevisions[model] = modelRevisions.getOrDefault(model, 0) + 1
            if (idle?.first?.model == model) clearIdle()
        }
    }

    fun preload(context: Context, prefs: Prefs) {
        val app = context.applicationContext
        scope.launch {
            try {
                mutex.withLock {
                    val model = prefs.voxLockModel
                    if (prefs.audioQualityMode != AudioQualityMode.SpeakerExtraction || !model.isInstalled(app)) {
                        clearIdle()
                        return@withLock
                    }
                    val key = keyFor(model)
                    if (idle?.first != key) {
                        clearIdle()
                        if (key in leased) return@withLock
                        idle = key to load(app, key.model)
                    }
                    scheduleExpiry(prefs)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logError("audio", "voxlock_preload_failed", data = mapOf("errorType" to e.javaClass.simpleName))
            }
        }
    }

    suspend fun acquire(context: Context, prefs: Prefs, model: VoxLockModel): Session = mutex.withLock {
        val key = keyFor(model)
        check(key.model.isInstalled(context)) { context.getString(R.string.voxlock_download_required) }
        val cached = idle?.takeIf { it.first == key }?.second
        if (cached != null) {
            idle = null
            expiry?.cancel()
        } else {
            clearIdle()
        }
        val denoiser = cached ?: load(context, key.model)
        leased[key] = leased.getOrDefault(key, 0) + 1
        Session(denoiser, model.chunkMillis) {
            mutex.withLock {
                val count = leased.getValue(key)
                if (count == 1) leased.remove(key) else leased[key] = count - 1
                if (prefs.audioQualityMode == AudioQualityMode.SpeakerExtraction &&
                    key == keyFor(prefs.voxLockModel) &&
                    prefs.voxLockKeepAliveMinutes != 0 &&
                    idle == null
                ) {
                    idle = key to denoiser
                    scheduleExpiry(prefs)
                } else {
                    denoiser.release()
                }
            }
        }
    }

    private fun scheduleExpiry(prefs: Prefs) {
        expiry?.cancel()
        val minutes = prefs.voxLockKeepAliveMinutes
        expiry = if (minutes > 0) {
            scope.launch {
                delay(minutes.toLong() * 60_000)
                mutex.withLock { clearIdle() }
            }
        } else {
            null
        }
    }

    private fun clearIdle() {
        expiry?.cancel()
        expiry = null
        idle?.second?.release()
        idle = null
    }

    private fun load(context: Context, model: VoxLockModel): OnlineSpeechDenoiser {
        val directory = model.directory(context)
        val voice = voiceFile(context).takeIf { it.isFile }?.absolutePath.orEmpty()
        return OnlineSpeechDenoiser(
            assetManager = null,
            config = OnlineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(
                    voxlock = OfflineSpeechDenoiserVoxLockModelConfig(
                        enrollModel = File(directory, VoxLockModel.ENROLL_FILE).absolutePath,
                        chunkModel = File(directory, VoxLockModel.CHUNK_FILE).absolutePath,
                        voiceSample = voice
                    ),
                    numThreads = model.threads
                )
            )
        ).also {
            DebugLogManager.logBase("audio", "voxlock_model_loaded", mapOf("model" to model.name, "hasVoiceSample" to voice.isNotEmpty()))
        }
    }

    internal class Session(
        private val denoiser: OnlineSpeechDenoiser,
        chunkMillis: Int,
        private val recycle: suspend () -> Unit
    ) {
        private val pending = ByteArray(SAMPLE_RATE * chunkMillis / 1000 * 2)
        private var pendingSize = 0
        private var flushed = false

        fun append(input: ByteArray, sampleRate: Int, emit: (ByteArray) -> Unit) {
            val pcm = if (sampleRate == SAMPLE_RATE) input else resamplePcm16Mono(input, sampleRate, SAMPLE_RATE)
            var offset = 0
            while (offset < pcm.size) {
                val count = minOf(pcm.size - offset, pending.size - pendingSize)
                pcm.copyInto(pending, pendingSize, offset, offset + count)
                pendingSize += count
                offset += count
                if (pendingSize == pending.size) {
                    runPending(emit)
                }
            }
        }

        fun finish(emit: (ByteArray) -> Unit) {
            if (pendingSize > 0) runPending(emit)
            emitSamples(denoiser.flush().samples, emit)
            flushed = true
        }

        suspend fun close() {
            if (!flushed) denoiser.reset()
            recycle()
        }

        private fun runPending(emit: (ByteArray) -> Unit) {
            val input = ByteBuffer.wrap(pending).order(ByteOrder.LITTLE_ENDIAN)
            val samples = FloatArray(pendingSize / 2) { input.short / 32768f }
            pendingSize = 0
            emitSamples(denoiser.run(samples, SAMPLE_RATE).samples, emit)
        }

        private fun emitSamples(samples: FloatArray, emit: (ByteArray) -> Unit) {
            if (samples.isEmpty()) return
            val pcm = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            samples.forEach { sample -> pcm.putShort((sample.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
            emit(pcm.array())
        }
    }
}

internal fun Flow<ByteArray>.extractSpeaker(
    context: Context,
    prefs: Prefs,
    model: VoxLockModel,
    sampleRate: Int
): Flow<ByteArray> = flow {
    var session: VoxLock.Session? = null
    val output = ArrayList<ByteArray>()
    try {
        collect { pcm ->
            val extractor = session ?: VoxLock.acquire(context, prefs, model).also { session = it }
            extractor.append(pcm, sampleRate, output::add)
            for (chunk in output) {
                emit(resamplePcm16Mono(chunk, VoxLock.SAMPLE_RATE, sampleRate))
            }
            output.clear()
        }
        session?.finish(output::add)
        for (chunk in output) {
            emit(resamplePcm16Mono(chunk, VoxLock.SAMPLE_RATE, sampleRate))
        }
    } finally {
        session?.let { extractor ->
            withContext(NonCancellable) { extractor.close() }
        }
    }
}
