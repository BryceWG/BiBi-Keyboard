package com.brycewg.asrkb.asr

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

/**
 * 振幅非零判定阈值
 *
 * 用于检测音频采样是否包含有效信号。
 * 经验值：环境噪音通常 < 30，正常语音信号 > 100。
 */
private const val AMPLITUDE_NON_ZERO_THRESHOLD = 30

// 更保守的“坏源”判定阈值（近乎全零）。
// 仅用于预热阶段识别 VOICE_RECOGNITION 管线失效的场景；不用于用户是否开口的判断。
private const val BAD_SOURCE_MAX_ABS_THRESHOLD = 12
private const val BAD_SOURCE_RMS_THRESHOLD = 4.0

/**
 * 通用的音频处理工具方法。
 */

@Suppress("unused")
internal fun isLikelyBadSource(maxAbs: Int, rms: Double, countAbove30: Int): Boolean = (
    maxAbs < BAD_SOURCE_MAX_ABS_THRESHOLD &&
        rms < BAD_SOURCE_RMS_THRESHOLD &&
        countAbove30 == 0
    )

data class FrameStats(
    val maxAbs: Int,
    val sumSquares: Long,
    val countAboveThreshold: Int,
    val sampleCount: Int
)

/**
 * 单次遍历计算帧统计数据（maxAbs、sumSquares、countAboveThreshold）
 */
internal fun computeFrameStats16le(buf: ByteArray, len: Int, threshold: Int = 30): FrameStats {
    var i = 0
    var maxAbs = 0
    var sumSquares = 0L
    var count = 0
    var samples = 0
    while (i + 1 < len) {
        val lo = buf[i].toInt() and 0xFF
        val hi = buf[i + 1].toInt() and 0xFF
        val s = (hi shl 8) or lo
        val v = if (s < 0x8000) s else s - 0x10000
        val a = kotlin.math.abs(v)
        if (a > maxAbs) maxAbs = a
        sumSquares += (v * v).toLong()
        if (a > threshold) count++
        samples++
        i += 2
    }
    return FrameStats(maxAbs, sumSquares, count, samples)
}

/**
 * 计算音频块的归一化振幅（0.0-1.0）用于波形动画
 *
 * 使用 RMS（均方根）算法计算音频能量，并归一化到 [0.0, 1.0] 范围。
 *
 * @param audioChunk PCM 16-bit little-endian 音频数据
 * @return 归一化的振幅值（0.0-1.0）
 */
fun calculateNormalizedAmplitude(audioChunk: ByteArray): Float {
    if (audioChunk.isEmpty()) return 0f

    val stats = computeFrameStats16le(audioChunk, audioChunk.size)
    if (stats.sampleCount == 0) return 0f

    // 计算 RMS
    val rms = kotlin.math.sqrt(stats.sumSquares.toDouble() / stats.sampleCount)

    // 归一化到 0.0-1.0 范围
    // 16-bit PCM 最大值为 32768，RMS 典型范围约 0-10000
    // 使用 3000 作为参考值以获得良好的视觉效果（正常说话音量约 1000-5000）
    val normalized = (rms / 3000.0).coerceIn(0.0, 1.0).toFloat()

    return normalized
}

internal fun mixPcm16ToMono(pcm: ByteArray, channels: Int): ByteArray {
    if (channels <= 1) return pcm
    val frameSize = channels * 2
    val frames = pcm.size / frameSize
    if (frames <= 0) return ByteArray(0)
    val out = ByteArray(frames * 2)
    var frame = 0
    while (frame < frames) {
        var sum = 0L
        val base = frame * channels
        var ch = 0
        while (ch < channels) {
            sum += readPcm16LE(pcm, base + ch)
            ch++
        }
        val mixed = (sum / channels).coerceIn(
            Short.MIN_VALUE.toLong(),
            Short.MAX_VALUE.toLong()
        )
        writePcm16LE(out, frame, mixed.toShort())
        frame++
    }
    return out
}

internal fun resamplePcm16Mono(pcm: ByteArray, fromRate: Int, toRate: Int): ByteArray {
    if (fromRate <= 0 || toRate <= 0 || pcm.isEmpty()) return pcm
    if (fromRate == toRate) return pcm
    val srcSamples = pcm.size / 2
    if (srcSamples <= 1) return pcm

    val dstSamples = ((srcSamples.toLong() * toRate) / fromRate).toInt().coerceAtLeast(1)
    val out = ByteArray(dstSamples * 2)
    var i = 0
    while (i < dstSamples) {
        val srcPos = i.toDouble() * fromRate.toDouble() / toRate.toDouble()
        val idx0 = srcPos.toInt().coerceIn(0, srcSamples - 1)
        val idx1 = (idx0 + 1).coerceAtMost(srcSamples - 1)
        val frac = srcPos - idx0
        val s0 = readPcm16LE(pcm, idx0)
        val s1 = readPcm16LE(pcm, idx1)
        val v = (s0 + (s1 - s0) * frac).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        writePcm16LE(out, i, v.toShort())
        i++
    }
    return out
}

internal fun pcm16MonoToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
    val channels = 1
    val bitsPerSample = 16
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val dataSize = pcm.size
    val out = ByteArrayOutputStream(44 + dataSize)
    out.write("RIFF".toByteArray())
    out.write(intToBytesLE(dataSize + 36))
    out.write("WAVE".toByteArray())
    out.write("fmt ".toByteArray())
    out.write(intToBytesLE(16))
    out.write(shortToBytesLE(1))
    out.write(shortToBytesLE(channels))
    out.write(intToBytesLE(sampleRate))
    out.write(intToBytesLE(byteRate))
    out.write(shortToBytesLE(channels * bitsPerSample / 8))
    out.write(shortToBytesLE(bitsPerSample))
    out.write("data".toByteArray())
    out.write(intToBytesLE(dataSize))
    out.write(pcm)
    return out.toByteArray()
}

private fun intToBytesLE(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

private fun shortToBytesLE(value: Int): ByteArray = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()

internal fun readPcm16LE(src: ByteArray, sampleIndex: Int): Int {
    val o = sampleIndex * 2
    val lo = src[o].toInt() and 0xFF
    val hi = src[o + 1].toInt()
    return (hi shl 8) or lo
}

internal fun writePcm16LE(dst: ByteArray, sampleIndex: Int, value: Short) {
    val o = sampleIndex * 2
    dst[o] = (value.toInt() and 0xFF).toByte()
    dst[o + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
}

/** Keep the newest PCM16 mono audio within the pre-connect buffer duration. */
internal fun ArrayDeque<ByteArray>.appendPcmWindow(pcm: ByteArray, sampleRate: Int, durationMs: Int) {
    val maxBytes = sampleRate * durationMs / 1000 * 2
    addLast(pcm)
    var excess = sumOf { it.size } - maxBytes
    while (excess > 0) {
        val oldest = removeFirst()
        if (oldest.size > excess) {
            addFirst(oldest.copyOfRange(excess, oldest.size))
        }
        excess -= oldest.size
    }
}
