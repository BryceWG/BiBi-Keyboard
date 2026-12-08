// Records the private, unprocessed enrollment sample for VoxLock.
package com.brycewg.asrkb.asr

import android.content.Context
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext

internal object VoxLockVoiceRecorder {
    const val MIN_SECONDS = 5
    private const val MAX_SECONDS = 10
    private const val BYTES_PER_SECOND = VoxLock.SAMPLE_RATE * 2

    suspend fun record(
        context: Context,
        stopRequested: () -> Boolean,
        onDuration: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val pcm = ByteArrayOutputStream(MAX_SECONDS * BYTES_PER_SECOND)
        val captureId = -SystemClock.elapsedRealtimeNanos()
        ContinuousCaptureCoordinator.beginVoiceSample(captureId)
        try {
            AudioCaptureManager(context, chunkMillis = 100).startRawCapture()
                .takeWhile { !stopRequested() && pcm.size() < MAX_SECONDS * BYTES_PER_SECOND }
                .collect { chunk ->
                    pcm.write(chunk, 0, minOf(chunk.size, MAX_SECONDS * BYTES_PER_SECOND - pcm.size()))
                    onDuration(pcm.size() / BYTES_PER_SECOND)
                }
        } finally {
            ContinuousCaptureCoordinator.endSession(captureId)
        }
        check(pcm.size() >= MIN_SECONDS * BYTES_PER_SECOND)
        VoxLock.saveVoice(context, pcm16MonoToWav(pcm.toByteArray(), VoxLock.SAMPLE_RATE))
    }
}
