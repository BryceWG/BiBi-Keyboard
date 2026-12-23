// Standard JDK-backed crypto primitives exposed to ASR plugins through host.crypto.
package com.brycewg.asrkb.plugin.core

import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** SDK crypto hash/HMAC input: JS `string` as UTF-8 or JS `Uint8Array` as raw bytes. */
internal sealed interface PluginCryptoInput {
    data class Text(val value: String) : PluginCryptoInput
    data class Bytes(val value: ByteArray) : PluginCryptoInput
}

internal fun PluginCryptoInput.toByteArray(): ByteArray = when (this) {
    is PluginCryptoInput.Text -> value.toByteArray(Charsets.UTF_8)
    is PluginCryptoInput.Bytes -> value
}

/** SDK `base64Encode` input: raw bytes or a session-registered [AudioHandle]. */
internal sealed interface PluginBase64Input {
    data class Bytes(val value: ByteArray) : PluginBase64Input
    data class Audio(val handle: AudioHandle) : PluginBase64Input
}

internal class PluginCryptoBridge(
    private val audioHandles: PluginAudioHandleAccess
) {
    fun hmacSha1(key: PluginCryptoInput, data: PluginCryptoInput): ByteArray = hmac(HMAC_SHA1_ALGORITHM, key, data)

    fun hmacSha256(key: PluginCryptoInput, data: PluginCryptoInput): ByteArray = hmac(HMAC_SHA256_ALGORITHM, key, data)

    private fun hmac(algorithm: String, key: PluginCryptoInput, data: PluginCryptoInput): ByteArray {
        val keyBytes = key.toByteArray()
        require(keyBytes.isNotEmpty()) { "HMAC key must not be empty" }
        val mac = Mac.getInstance(algorithm)
        mac.init(SecretKeySpec(keyBytes, algorithm))
        return mac.doFinal(data.toByteArray())
    }

    fun sha256(data: PluginCryptoInput): ByteArray = digest("SHA-256", data)

    fun md5(data: PluginCryptoInput): ByteArray = digest("MD5", data)

    fun base64Encode(input: PluginBase64Input): String = when (input) {
        is PluginBase64Input.Bytes -> base64Encode(input.value)
        is PluginBase64Input.Audio -> base64Encode(input.handle)
    }

    fun base64Encode(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

    fun base64Encode(audio: AudioHandle): String {
        val lease = audioHandles.acquireReadable(audio)
        return try {
            Base64.getEncoder().encodeToString(lease.bytes)
        } finally {
            lease.close()
        }
    }

    fun base64Decode(str: String): ByteArray = Base64.getDecoder().decode(str)

    fun hexEncode(data: ByteArray): String {
        val out = CharArray(data.size * 2)
        val digits = HEX_DIGITS
        for (index in data.indices) {
            val value = data[index].toInt() and 0xFF
            out[index * 2] = digits[value ushr 4]
            out[index * 2 + 1] = digits[value and 0x0F]
        }
        return String(out)
    }

    fun uuid(): String = UUID.randomUUID().toString()

    private fun digest(algorithm: String, data: PluginCryptoInput): ByteArray = MessageDigest.getInstance(algorithm).digest(data.toByteArray())

    private companion object {
        const val HMAC_SHA1_ALGORITHM = "HmacSHA1"
        const val HMAC_SHA256_ALGORITHM = "HmacSHA256"
        const val HEX_DIGITS = "0123456789abcdef"
    }
}
