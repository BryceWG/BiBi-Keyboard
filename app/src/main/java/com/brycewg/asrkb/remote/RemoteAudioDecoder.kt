/**
 * 远程 ASR 服务端音频解码：将上传音频统一转为 16kHz 单声道 PCM16。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.brycewg.asrkb.asr.mixPcm16ToMono
import com.brycewg.asrkb.asr.resamplePcm16Mono
import com.brycewg.asrkb.asr.writePcm16LE
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RemoteAudioDecodeException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal data class DecodedPcmAudio(val pcm16kMono: ByteArray, val durationMs: Long)

internal class RemoteAudioDecoder(private val context: Context) {
    suspend fun decodeToPcm16kMono(
        bytes: ByteArray,
        fileName: String? = null,
        contentType: String? = null
    ): DecodedPcmAudio = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) throw RemoteAudioDecodeException("Empty audio payload")
        if (isRiffWave(bytes)) {
            decodeWav(bytes)
        } else {
            decodeWithMediaCodec(bytes, fileName, contentType)
        }
    }

    private fun decodeWav(bytes: ByteArray): DecodedPcmAudio {
        val header = parseWavHeader(bytes)
        val interleaved = when (header.audioFormat) {
            WAV_FORMAT_PCM -> {
                if (header.bitsPerSample != 16) {
                    throw RemoteAudioDecodeException(
                        "Unsupported WAV PCM bit depth: ${header.bitsPerSample}"
                    )
                }
                val frameBytes = header.channels * 2
                val usableSize = header.dataSize - (header.dataSize % frameBytes)
                if (usableSize <= 0) {
                    ByteArray(0)
                } else {
                    bytes.copyOfRange(header.dataOffset, header.dataOffset + usableSize)
                }
            }

            WAV_FORMAT_IEEE_FLOAT -> {
                if (header.bitsPerSample != 32) {
                    throw RemoteAudioDecodeException(
                        "Unsupported WAV float bit depth: ${header.bitsPerSample}"
                    )
                }
                val frameSize = header.channels * 4
                val frames = header.dataSize / frameSize
                val pcm16 = ByteArray(frames * header.channels * 2)
                var sampleIndex = 0
                var offset = header.dataOffset
                val end = header.dataOffset + frames * frameSize
                while (offset + 4 <= end) {
                    val value = Float.fromBits(readIntLE(bytes, offset))
                    val clamped = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
                    val sample = (clamped * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    writePcm16LE(pcm16, sampleIndex, sample.toShort())
                    sampleIndex++
                    offset += 4
                }
                pcm16
            }

            else -> throw RemoteAudioDecodeException(
                "Unsupported WAV audio format: ${header.audioFormat}"
            )
        }
        if (interleaved.isEmpty()) return DecodedPcmAudio(ByteArray(0), 0L)
        val mono = mixPcm16ToMono(interleaved, header.channels)
        val resampled = resamplePcm16Mono(mono, header.sampleRate, TARGET_SAMPLE_RATE)
        return DecodedPcmAudio(resampled, pcmDurationMs(resampled))
    }

    private fun decodeWithMediaCodec(
        bytes: ByteArray,
        fileName: String?,
        contentType: String?
    ): DecodedPcmAudio {
        val tempFile = File.createTempFile("remote_asr_", resolveSuffix(fileName, contentType), context.cacheDir)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            tempFile.writeBytes(bytes)
            extractor.setDataSource(tempFile.absolutePath)

            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = format
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                throw RemoteAudioDecodeException("No audio track found")
            }
            extractor.selectTrack(trackIndex)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                ?: throw RemoteAudioDecodeException("Audio track has no MIME type")
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val output = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var sampleRate = trackFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, 0)
            var channelCount = trackFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 0)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var formatLoaded = false
            var inputDone = false
            var outputDone = false
            var idleLoops = 0

            fun refreshOutputFormat() {
                val outFormat = try {
                    codec.outputFormat
                } catch (_: Throwable) {
                    null
                } ?: return
                sampleRate = outFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                channelCount = outFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                pcmEncoding = outFormat.intOrDefault(MediaFormat.KEY_PCM_ENCODING, pcmEncoding)
                formatLoaded = true
            }

            while (!outputDone) {
                var progressed = false
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw RemoteAudioDecodeException("Decoder input buffer unavailable")
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                sampleSize,
                                extractor.sampleTime,
                                0
                            )
                            extractor.advance()
                        }
                        progressed = true
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DECODE_TIMEOUT_US)
                when {
                    outputIndex >= 0 -> {
                        if (!formatLoaded) refreshOutputFormat()
                        val size = bufferInfo.size
                        val isCodecConfig =
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (size > 0 && !isCodecConfig) {
                            val outBuffer = codec.getOutputBuffer(outputIndex)
                            if (outBuffer != null) {
                                outBuffer.position(bufferInfo.offset)
                                outBuffer.limit(bufferInfo.offset + size)
                                val chunk = ByteArray(size)
                                outBuffer.get(chunk)
                                appendAsPcm16(output, chunk, pcmEncoding)
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        progressed = true
                    }

                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        refreshOutputFormat()
                        progressed = true
                    }

                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> Unit
                }

                if (progressed) {
                    idleLoops = 0
                } else {
                    idleLoops++
                    if (idleLoops > MAX_IDLE_LOOPS) {
                        throw RemoteAudioDecodeException("Timed out decoding audio")
                    }
                }
            }

            if (sampleRate <= 0 || channelCount <= 0) {
                throw RemoteAudioDecodeException("Invalid decoded audio format")
            }
            val interleaved = output.toByteArray()
            if (interleaved.isEmpty()) throw RemoteAudioDecodeException("Decoded audio is empty")
            val mono = mixPcm16ToMono(interleaved, channelCount)
            val resampled = resamplePcm16Mono(mono, sampleRate, TARGET_SAMPLE_RATE)
            return DecodedPcmAudio(resampled, pcmDurationMs(resampled))
        } catch (e: CancellationException) {
            throw e
        } catch (e: RemoteAudioDecodeException) {
            throw e
        } catch (e: Exception) {
            throw RemoteAudioDecodeException(
                "Failed to decode audio: ${e.message ?: e.javaClass.simpleName}",
                e
            )
        } finally {
            try {
                decoder?.stop()
            } catch (_: Throwable) {
            }
            try {
                decoder?.release()
            } catch (_: Throwable) {
            }
            try {
                extractor.release()
            } catch (_: Throwable) {
            }
            tempFile.delete()
        }
    }

    private fun appendAsPcm16(output: ByteArrayOutputStream, chunk: ByteArray, pcmEncoding: Int) {
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_16BIT -> {
                val usable = chunk.size - (chunk.size % 2)
                if (usable > 0) output.write(chunk, 0, usable)
            }

            AudioFormat.ENCODING_PCM_FLOAT -> {
                val count = chunk.size / 4
                val pcm = ByteArray(count * 2)
                for (i in 0 until count) {
                    val value = Float.fromBits(readIntLE(chunk, i * 4))
                    val clamped = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
                    val sample = (clamped * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    writePcm16LE(pcm, i, sample.toShort())
                }
                output.write(pcm, 0, pcm.size)
            }

            AudioFormat.ENCODING_PCM_8BIT -> {
                val count = chunk.size
                val pcm = ByteArray(count * 2)
                for (i in 0 until count) {
                    val sample = (((chunk[i].toInt() and 0xFF) - 128) shl 8)
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    writePcm16LE(pcm, i, sample.toShort())
                }
                output.write(pcm, 0, pcm.size)
            }

            AudioFormat.ENCODING_PCM_32BIT -> {
                val count = chunk.size / 4
                val pcm = ByteArray(count * 2)
                for (i in 0 until count) {
                    val sample = (readIntLE(chunk, i * 4) shr 16)
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    writePcm16LE(pcm, i, sample.toShort())
                }
                output.write(pcm, 0, pcm.size)
            }

            else -> throw RemoteAudioDecodeException("Unsupported PCM encoding: $pcmEncoding")
        }
    }

    private fun parseWavHeader(bytes: ByteArray): WavHeader {
        var audioFormat = -1
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = readIntLE(bytes, pos + 4)
            val bodyOffset = pos + 8
            if (chunkSize < 0) throw RemoteAudioDecodeException("Invalid WAV chunk size")
            val availableSize = minOf(chunkSize, bytes.size - bodyOffset)
            when (chunkId) {
                "fmt " -> {
                    if (availableSize < 16) throw RemoteAudioDecodeException("Invalid WAV fmt chunk")
                    audioFormat = readU16LE(bytes, bodyOffset)
                    channels = readU16LE(bytes, bodyOffset + 2)
                    sampleRate = readIntLE(bytes, bodyOffset + 4)
                    bitsPerSample = readU16LE(bytes, bodyOffset + 14)
                }

                "data" -> {
                    dataOffset = bodyOffset
                    dataSize = availableSize
                    break
                }
            }
            val nextPos = bodyOffset.toLong() + chunkSize.toLong() + (chunkSize and 1).toLong()
            if (nextPos <= pos.toLong() || nextPos > Int.MAX_VALUE) break
            pos = nextPos.toInt()
        }
        if (audioFormat <= 0 || channels <= 0 || sampleRate <= 0 || dataOffset < 0) {
            throw RemoteAudioDecodeException("Incomplete WAV header")
        }
        return WavHeader(
            audioFormat = audioFormat,
            channels = channels,
            sampleRate = sampleRate,
            bitsPerSample = bitsPerSample,
            dataOffset = dataOffset,
            dataSize = dataSize
        )
    }

    private fun resolveSuffix(fileName: String?, contentType: String?): String {
        val fromName = fileName
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() && it.length <= 8 && it.all(Char::isLetterOrDigit) }
        if (fromName != null) return ".$fromName"
        val subtype = contentType
            ?.substringBefore(';')
            ?.substringAfter('/', "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        val fromType = when (subtype) {
            "mpeg", "mp3" -> "mp3"
            "mp4", "m4a", "x-m4a" -> "m4a"
            "wav", "x-wav", "wave" -> "wav"
            "ogg", "opus" -> "ogg"
            "webm" -> "webm"
            "flac", "x-flac" -> "flac"
            else -> null
        }
        return if (fromType != null) ".$fromType" else ".audio"
    }

    private fun isRiffWave(bytes: ByteArray): Boolean = bytes.size >= 12 &&
        asciiMatches(bytes, 0, "RIFF") &&
        asciiMatches(bytes, 8, "WAVE")

    private fun asciiMatches(bytes: ByteArray, offset: Int, expected: String): Boolean {
        if (offset < 0 || offset + expected.length > bytes.size) return false
        for (i in expected.indices) {
            if (bytes[offset + i].toInt().toChar() != expected[i]) return false
        }
        return true
    }

    private fun readU16LE(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }

    private fun readIntLE(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun MediaFormat.intOrDefault(key: String, fallback: Int): Int = try {
        if (containsKey(key)) getInteger(key) else fallback
    } catch (_: Throwable) {
        fallback
    }

    private fun pcmDurationMs(pcm: ByteArray): Long {
        val samples = pcm.size / 2
        return samples.toLong() * 1000L / TARGET_SAMPLE_RATE
    }

    private data class WavHeader(
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
        val dataOffset: Int,
        val dataSize: Int
    )

    private companion object {
        const val TARGET_SAMPLE_RATE = 16000
        const val WAV_FORMAT_PCM = 1
        const val WAV_FORMAT_IEEE_FLOAT = 3
        const val DECODE_TIMEOUT_US = 10_000L
        const val MAX_IDLE_LOOPS = 1000
    }
}
