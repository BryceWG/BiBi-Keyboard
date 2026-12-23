// Owns the byte buffers and readable handle leases for one recognition or stream session.
package com.brycewg.asrkb.plugin.core

import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Read-only access to session-registered audio handles. */
internal interface PluginAudioHandleAccess {
    fun acquireReadable(handle: AudioHandle): AudioBufferLease
}

/**
 * A lease over one registered audio buffer.
 *
 * The lease holds the same backing byte array reference without copying it. Callers must finish
 * reading before [close]; closing clears the lease's reference to the bytes. Releasing the handle
 * or closing the owning registry only drops the registry's reference, so an already-issued lease
 * remains independently readable until it is closed.
 */
internal class AudioBufferLease internal constructor(
    val handle: AudioHandle,
    bytes: ByteArray
) : AutoCloseable {
    private val retainedBytes = AtomicReference<ByteArray?>(bytes)

    /** Original backing bytes; callers must treat the array as read-only and close after use. */
    val bytes: ByteArray
        get() = retainedBytes.get() ?: throw IllegalStateException("AudioBufferLease is closed")

    override fun close() {
        retainedBytes.set(null)
    }
}

/**
 * Per-session registry of audio handles and their backing bytes.
 *
 * Handles are valid only in the session that registered them. [release] and [close] remove
 * entries immediately so streaming callers can reclaim each frame; any lease already issued holds
 * its own reference to the backing bytes until closed. Handle IDs are process-wide monotonic and
 * never recycled; exhausting the positive Int ID space fails explicitly.
 */
internal class AudioBufferRegistry(
    val sessionId: String
) : PluginAudioHandleAccess,
    AutoCloseable {
    private class Entry(
        val handle: AudioHandle,
        val bytes: ByteArray
    )

    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
    }

    private val lock = Any()
    private val entries = HashMap<Int, Entry>()
    private var closed = false

    val isClosed: Boolean
        get() = synchronized(lock) { closed }

    val activeHandleCount: Int
        get() = synchronized(lock) { entries.size }

    fun register(
        bytes: ByteArray,
        format: ProviderAudioFormat,
        durationMs: Long
    ): AudioHandle {
        require(durationMs >= 0L) { "durationMs must be >= 0" }
        return synchronized(lock) {
            check(!closed) { "AudioBufferRegistry($sessionId) is closed" }
            val handleId = allocateHandleId()
            val handle = AudioHandle(
                handleId = handleId,
                byteLength = bytes.size,
                durationMs = durationMs,
                format = format,
                mimeType = format.pluginMimeType(),
                fileName = format.pluginFileName()
            )
            entries[handleId] = Entry(handle = handle, bytes = bytes)
            handle
        }
    }

    fun release(handle: AudioHandle): Boolean = synchronized(lock) {
        val entry = entries[handle.handleId] ?: return@synchronized false
        if (entry.handle != handle) return@synchronized false
        entries.remove(handle.handleId)
        true
    }

    fun release(handleId: Int): Boolean = synchronized(lock) {
        entries.remove(handleId) != null
    }

    override fun acquireReadable(handle: AudioHandle): AudioBufferLease = synchronized(lock) {
        check(!closed) { "AudioBufferRegistry($sessionId) is closed" }
        val entry = entries[handle.handleId]
            ?: throw AudioHandleNotRegisteredException(sessionId, handle.handleId)
        if (entry.handle != handle) {
            throw AudioHandleMismatchException(sessionId, handle.handleId)
        }
        AudioBufferLease(handle = entry.handle, bytes = entry.bytes)
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            entries.clear()
        }
    }

    companion object {
        private val nextHandleId = AtomicInteger(0)

        private fun allocateHandleId(): Int {
            val id = nextHandleId.incrementAndGet()
            check(id > 0) { "AudioHandle ID space exhausted" }
            return id
        }
    }
}

internal class AudioHandleNotRegisteredException(
    sessionId: String,
    handleId: Int
) : IllegalArgumentException("AudioHandle $handleId is not registered in audio session '$sessionId'")

internal class AudioHandleMismatchException(
    sessionId: String,
    handleId: Int
) : IllegalArgumentException("AudioHandle $handleId does not match the registered handle in audio session '$sessionId'")
