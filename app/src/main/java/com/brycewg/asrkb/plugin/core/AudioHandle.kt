// Session-scoped audio handle metadata and format-to-container mapping.
package com.brycewg.asrkb.plugin.core

import com.brycewg.asrkb.asr.UploadAudioContainer
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat

/**
 * Metadata reference to audio bytes held by [AudioBufferRegistry].
 *
 * JS plugins only receive this metadata; the backing byte array stays in Kotlin and is read via
 * an [AudioBufferLease] when a host bridge needs the original payload.
 */
internal data class AudioHandle(
    val handleId: Int,
    val byteLength: Int,
    val durationMs: Long,
    val format: ProviderAudioFormat,
    val mimeType: String,
    val fileName: String
) {
    fun toMetadataMap(): Map<String, Any?> = linkedMapOf(
        "handleId" to handleId,
        "byteLength" to byteLength,
        "durationMs" to durationMs,
        "format" to format.wireName,
        "mimeType" to mimeType,
        "fileName" to fileName
    )
}

internal fun ProviderAudioFormat.pluginMimeType(): String = when (this) {
    ProviderAudioFormat.PCM_16K_MONO,
    ProviderAudioFormat.PCM_24K_MONO -> "audio/pcm"
    ProviderAudioFormat.WAV_16K_MONO -> UploadAudioContainer.WAV.mimeType
    ProviderAudioFormat.OGG_OPUS_16K -> UploadAudioContainer.OGG_OPUS.mimeType
    ProviderAudioFormat.MP3_16K -> "audio/mpeg"
    ProviderAudioFormat.AAC_ADTS_16K -> UploadAudioContainer.AAC.mimeType
    ProviderAudioFormat.M4A_AAC_16K -> UploadAudioContainer.M4A.mimeType
}

internal fun ProviderAudioFormat.pluginFileName(): String = when (this) {
    ProviderAudioFormat.PCM_16K_MONO,
    ProviderAudioFormat.PCM_24K_MONO -> "audio.pcm"
    ProviderAudioFormat.WAV_16K_MONO -> "audio.${UploadAudioContainer.WAV.extension}"
    ProviderAudioFormat.OGG_OPUS_16K -> "audio.${UploadAudioContainer.OGG_OPUS.extension}"
    ProviderAudioFormat.MP3_16K -> "audio.mp3"
    ProviderAudioFormat.AAC_ADTS_16K -> "audio.${UploadAudioContainer.AAC.extension}"
    ProviderAudioFormat.M4A_AAC_16K -> "audio.${UploadAudioContainer.M4A.extension}"
}
