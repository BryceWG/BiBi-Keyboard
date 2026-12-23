// Standard JDK-backed encoding and compression primitives exposed through host.codec.
package com.brycewg.asrkb.plugin.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * JDK-backed codec primitives for `host.codec`.
 *
 * Decompression enforces its own [maxGzipDecompressedBytes] host cap, independent from the
 * QuickJS heap limit configured on [QuickJsRuntimeManager], so a small compressed payload cannot
 * expand past the host upload/response budget.
 */
internal class PluginCodecBridge(
    private val maxGzipDecompressedBytes: Int = DEFAULT_MAX_GZIP_DECOMPRESSED_BYTES
) {
    init {
        require(maxGzipDecompressedBytes > 0) { "maxGzipDecompressedBytes must be > 0" }
    }

    fun gzipCompress(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size.coerceAtLeast(32))
        GZIPOutputStream(out).use { gzip ->
            gzip.write(data)
        }
        return out.toByteArray()
    }

    fun gzipDecompress(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DECOMPRESS_BUFFER_BYTES)
        var total = 0L
        GZIPInputStream(ByteArrayInputStream(data)).use { gzip ->
            while (true) {
                val read = gzip.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                if (total + read > maxGzipDecompressedBytes) {
                    throw PluginGzipLimitExceededException(maxGzipDecompressedBytes)
                }
                out.write(buffer, 0, read)
                total += read
            }
        }
        return out.toByteArray()
    }

    fun utf8Encode(str: String): ByteArray = str.toByteArray(Charsets.UTF_8)

    fun utf8Decode(data: ByteArray): String = data.toString(Charsets.UTF_8)

    companion object {
        const val DEFAULT_MAX_GZIP_DECOMPRESSED_BYTES = 16 * 1024 * 1024
        private const val DECOMPRESS_BUFFER_BYTES = 8 * 1024
    }
}

internal class PluginGzipLimitExceededException(
    val limitBytes: Int
) : IllegalArgumentException("Gzip decompressed output exceeds the $limitBytes byte host limit")
