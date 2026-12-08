// Coordinates producer shutdown and delivery of the end of a captured PCM stream.
package com.brycewg.asrkb.asr

internal class PcmCaptureEnd {
    @Volatile
    private var capture: Capture? = null

    val isStopping: Boolean get() = capture?.onInputEnded != null

    internal class Capture(val closeProducer: () -> Unit) {
        @Volatile
        var onInputEnded: (() -> Unit)? = null
            internal set

        val isStopping: Boolean get() = onInputEnded != null
    }

    @Synchronized
    fun attach(closeProducer: () -> Unit): Capture = Capture(closeProducer).also { capture = it }

    fun requestStop(onInputEnded: () -> Unit): Boolean {
        val producer = synchronized(this) {
            val active = capture ?: return false
            if (active.isStopping) return true
            active.onInputEnded = onInputEnded
            active.closeProducer
        }
        producer()
        return true
    }

    @Synchronized
    fun detach(active: Capture): (() -> Unit)? {
        if (capture !== active) return null
        capture = null
        return active.onInputEnded
    }
}
