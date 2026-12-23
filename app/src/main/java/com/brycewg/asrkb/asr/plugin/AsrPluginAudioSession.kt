// ASR-specific audio materialization and session handle lifecycle (asr/plugin).
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import com.brycewg.asrkb.asr.UploadAudioEncodingSpec
import com.brycewg.asrkb.asr.encodePcmForUpload
import com.brycewg.asrkb.asr.isOggOpusUploadEncodingSupported
import com.brycewg.asrkb.asr.pcm16MonoToWav
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.brycewg.asrkb.asr.resamplePcm16Mono
import com.brycewg.asrkb.plugin.core.AudioBufferLease
import com.brycewg.asrkb.plugin.core.AudioBufferRegistry
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.PluginAudioHandleAccess

/**
 * One ASR recognition/stream session's audio handles and PCM-to-plugin-format materialization.
 *
 * Batch PCM is always 16 kHz mono PCM16LE from the host recording pipeline. Streaming frames are
 * materialized as raw PCM16LE at the requested 16 kHz or 24 kHz stream rate. Unsupported formats
 * fail explicitly instead of substituting another container. Callers must not mutate a passed PCM
 * array after registering it while the session retains the reference.
 */
internal class AsrPluginAudioSession(
    context: Context,
    val sessionId: String
) : PluginAudioHandleAccess,
    AutoCloseable {
    private val appContext = context.applicationContext ?: context
    private val registry = AudioBufferRegistry(sessionId)

    val isClosed: Boolean
        get() = registry.isClosed

    val activeHandleCount: Int
        get() = registry.activeHandleCount

    fun registerBatchPcm(pcm16kMono: ByteArray, format: ProviderAudioFormat): AudioHandle {
        val durationMs = pcm16MonoDurationMs(pcm16kMono.size, PCM_SAMPLE_RATE_16K)
        val encoded = when (format) {
            ProviderAudioFormat.PCM_16K_MONO -> MaterializedAudio(pcm16kMono, durationMs)
            ProviderAudioFormat.PCM_24K_MONO -> MaterializedAudio(
                resamplePcm16Mono(pcm16kMono, PCM_SAMPLE_RATE_16K, PCM_SAMPLE_RATE_24K),
                durationMs
            )
            ProviderAudioFormat.WAV_16K_MONO -> MaterializedAudio(
                pcm16MonoToWav(pcm16kMono, PCM_SAMPLE_RATE_16K),
                durationMs
            )
            ProviderAudioFormat.OGG_OPUS_16K -> encodeWithAndroidEncoder(
                pcm16kMono = pcm16kMono,
                format = format,
                spec = UploadAudioEncodingSpec.OGG_OPUS
            )
            ProviderAudioFormat.MP3_16K -> throw UnsupportedPluginAudioFormatException(
                format = format,
                reason = "MP3 encoding is not implemented by the host audio pipeline"
            )
            ProviderAudioFormat.AAC_ADTS_16K -> encodeWithAndroidEncoder(
                pcm16kMono = pcm16kMono,
                format = format,
                spec = UploadAudioEncodingSpec.AAC_ADTS
            )
            ProviderAudioFormat.M4A_AAC_16K -> encodeWithAndroidEncoder(
                pcm16kMono = pcm16kMono,
                format = format,
                spec = UploadAudioEncodingSpec.M4A_AAC_LC
            )
        }
        return registry.register(encoded.bytes, format, encoded.durationMs)
    }

    fun registerStreamPcmFrame(pcm16kMono: ByteArray, sampleRate: Int): AudioHandle {
        val format = when (sampleRate) {
            PCM_SAMPLE_RATE_16K -> ProviderAudioFormat.PCM_16K_MONO
            PCM_SAMPLE_RATE_24K -> ProviderAudioFormat.PCM_24K_MONO
            else -> throw IllegalArgumentException("Unsupported stream sample rate: $sampleRate (expected 16000 or 24000)")
        }
        val bytes = if (sampleRate == PCM_SAMPLE_RATE_16K) {
            pcm16kMono
        } else {
            resamplePcm16Mono(pcm16kMono, PCM_SAMPLE_RATE_16K, PCM_SAMPLE_RATE_24K)
        }
        val durationMs = pcm16MonoDurationMs(pcm16kMono.size, PCM_SAMPLE_RATE_16K)
        return registry.register(bytes, format, durationMs)
    }

    fun registerEncodedAudio(
        bytes: ByteArray,
        format: ProviderAudioFormat,
        durationMs: Long
    ): AudioHandle = registry.register(bytes, format, durationMs)

    fun release(handle: AudioHandle): Boolean = registry.release(handle)

    fun release(handleId: Int): Boolean = registry.release(handleId)

    override fun acquireReadable(handle: AudioHandle): AudioBufferLease = registry.acquireReadable(handle)

    override fun close() = registry.close()

    private fun encodeWithAndroidEncoder(
        pcm16kMono: ByteArray,
        format: ProviderAudioFormat,
        spec: UploadAudioEncodingSpec
    ): MaterializedAudio {
        val unsupportedReason = unsupportedReason(format)
        if (unsupportedReason != null) {
            throw UnsupportedPluginAudioFormatException(format, unsupportedReason)
        }
        val encoded = encodePcmForUpload(
            context = appContext,
            pcm = pcm16kMono,
            sampleRate = PCM_SAMPLE_RATE_16K,
            spec = spec
        )
        return MaterializedAudio(encoded.bytes, encoded.durationMs)
    }

    private data class MaterializedAudio(
        val bytes: ByteArray,
        val durationMs: Long
    )

    companion object {
        const val PCM_SAMPLE_RATE_16K = 16_000
        const val PCM_SAMPLE_RATE_24K = 24_000

        fun isFormatSupported(format: ProviderAudioFormat): Boolean = unsupportedReason(format) == null

        fun requireFormatSupported(format: ProviderAudioFormat) {
            unsupportedReason(format)?.let { reason ->
                throw UnsupportedPluginAudioFormatException(format, reason)
            }
        }

        internal fun pcm16MonoDurationMs(byteLength: Int, sampleRate: Int): Long {
            require(sampleRate > 0) { "sampleRate must be > 0" }
            val samples = byteLength / 2
            return samples.toLong() * 1000L / sampleRate
        }

        private fun unsupportedReason(format: ProviderAudioFormat): String? = when (format) {
            ProviderAudioFormat.MP3_16K -> "MP3 encoding is not implemented by the host audio pipeline"
            ProviderAudioFormat.OGG_OPUS_16K -> if (isOggOpusUploadEncodingSupported()) {
                null
            } else {
                "OGG Opus encoding requires Android 10 (API 29)"
            }
            ProviderAudioFormat.PCM_16K_MONO,
            ProviderAudioFormat.PCM_24K_MONO,
            ProviderAudioFormat.WAV_16K_MONO,
            ProviderAudioFormat.AAC_ADTS_16K,
            ProviderAudioFormat.M4A_AAC_16K -> null
        }
    }
}

internal class UnsupportedPluginAudioFormatException(
    val format: ProviderAudioFormat,
    reason: String
) : UnsupportedOperationException("Unsupported plugin audio format '${format.wireName}': $reason")
