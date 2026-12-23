// Minimal QuickJS value conversion seam for the host crypto/codec/audio primitives.
@file:OptIn(ExperimentalUnsignedTypes::class)

package com.brycewg.asrkb.plugin.core

import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.dokar.quickjs.binding.JsObject
import com.dokar.quickjs.binding.toJsObject

/**
 * Converts values crossing the quickjs-kt binding boundary.
 *
 * quickjs-kt 1.1.4 maps JS `Uint8Array` to Kotlin [UByteArray], while a Kotlin [ByteArray]
 * becomes a JS `Int8Array`. Bridge primitives keep using [ByteArray] internally; JS bindings must
 * accept [UByteArray] for `Uint8Array` arguments and return [UByteArray] results.
 * [AudioHandle] values cross the boundary as plain JS objects containing metadata only.
 * 归属模块：plugin/core。
 */
internal object PluginJsHostAdapter {
    fun readString(value: Any?, argumentName: String): String = value as? String ?: throw IllegalArgumentException("$argumentName must be a string")

    fun readCryptoInput(value: Any?, argumentName: String): PluginCryptoInput = when (value) {
        is String -> PluginCryptoInput.Text(value)
        is UByteArray -> PluginCryptoInput.Bytes(value.asByteArray())
        else -> throw IllegalArgumentException("$argumentName must be a string or Uint8Array")
    }

    fun readUint8Array(value: Any?, argumentName: String): ByteArray = when (value) {
        is UByteArray -> value.asByteArray()
        else -> throw IllegalArgumentException("$argumentName must be a Uint8Array")
    }

    fun readBase64Input(value: Any?, argumentName: String): PluginBase64Input = when (value) {
        is UByteArray -> PluginBase64Input.Bytes(value.asByteArray())
        is Map<*, *> -> PluginBase64Input.Audio(readAudioHandle(value, argumentName))
        else -> throw IllegalArgumentException("$argumentName must be a Uint8Array or AudioHandle")
    }

    fun toJsUint8Array(bytes: ByteArray): UByteArray = bytes.asUByteArray()

    fun toJsAudioHandle(handle: AudioHandle): JsObject = handle.toMetadataMap().toJsObject()

    fun readAudioHandle(value: Any?, argumentName: String = "audioHandle"): AudioHandle {
        val map = value as? Map<*, *>
            ?: throw IllegalArgumentException("$argumentName must be an AudioHandle object")
        val handleIdLong = readWholeNumber(requiredField(map, "handleId", argumentName), "$argumentName.handleId")
        val byteLengthLong = readWholeNumber(requiredField(map, "byteLength", argumentName), "$argumentName.byteLength")
        val durationMs = readWholeNumber(requiredField(map, "durationMs", argumentName), "$argumentName.durationMs")
        val formatWireName = requiredStringField(map, "format", argumentName)
        val format = ProviderAudioFormat.entries.firstOrNull { it.wireName == formatWireName }
            ?: throw IllegalArgumentException("$argumentName.format is not a supported AudioFormat: $formatWireName")
        val mimeType = requiredStringField(map, "mimeType", argumentName)
        val fileName = requiredStringField(map, "fileName", argumentName)
        if (handleIdLong !in Int.MIN_VALUE..Int.MAX_VALUE) {
            throw IllegalArgumentException("$argumentName.handleId is out of Int range")
        }
        if (byteLengthLong !in 0L..Int.MAX_VALUE.toLong()) {
            throw IllegalArgumentException("$argumentName.byteLength is out of range")
        }
        if (durationMs < 0L) {
            throw IllegalArgumentException("$argumentName.durationMs must be >= 0")
        }
        return AudioHandle(
            handleId = handleIdLong.toInt(),
            byteLength = byteLengthLong.toInt(),
            durationMs = durationMs,
            format = format,
            mimeType = mimeType,
            fileName = fileName
        )
    }

    private fun requiredField(map: Map<*, *>, key: String, path: String): Any = map[key] ?: throw IllegalArgumentException("$path.$key is required")

    private fun requiredStringField(map: Map<*, *>, key: String, path: String): String = requiredField(map, key, path) as? String ?: throw IllegalArgumentException("$path.$key must be a string")

    private fun readWholeNumber(value: Any?, path: String): Long = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is Short -> value.toLong()
        is Byte -> value.toLong()
        is Float -> readDoubleWholeNumber(value.toDouble(), path)
        is Double -> readDoubleWholeNumber(value, path)
        else -> throw IllegalArgumentException("$path must be a number")
    }

    private fun readDoubleWholeNumber(value: Double, path: String): Long {
        if (
            !value.isFinite() ||
            value % 1.0 != 0.0 ||
            value < LONG_MIN_AS_DOUBLE ||
            value >= LONG_MAX_EXCLUSIVE_AS_DOUBLE
        ) {
            throw IllegalArgumentException("$path must be an integer")
        }
        return value.toLong()
    }

    private const val LONG_MIN_AS_DOUBLE = -9_223_372_036_854_775_808.0
    private const val LONG_MAX_EXCLUSIVE_AS_DOUBLE = 9_223_372_036_854_775_808.0
}
