// Audio input and upload preferences declared by an ASR provider.
package com.brycewg.asrkb.asr.provider

internal enum class ProviderAudioFormat(val wireName: String) {
    PCM_16K_MONO("pcm_16k_mono"),
    PCM_24K_MONO("pcm_24k_mono"),
    WAV_16K_MONO("wav_16k_mono"),
    OGG_OPUS_16K("ogg_opus_16k"),
    MP3_16K("mp3_16k"),
    AAC_ADTS_16K("aac_adts_16k"),
    M4A_AAC_16K("m4a_aac_16k")
}

internal data class AudioEncodingSpec(
    val batchFormat: ProviderAudioFormat = ProviderAudioFormat.WAV_16K_MONO,
    val compressedBatchFormat: ProviderAudioFormat? = null,
    val streamSampleRate: Int = DEFAULT_STREAM_SAMPLE_RATE,
    val streamFrameMs: Int = DEFAULT_STREAM_FRAME_MS
) {
    companion object {
        const val DEFAULT_STREAM_SAMPLE_RATE = 16_000
        const val DEFAULT_STREAM_FRAME_MS = 200

        val WAV_16K_MONO = AudioEncodingSpec()
        val PCM_16K_MONO = AudioEncodingSpec(batchFormat = ProviderAudioFormat.PCM_16K_MONO)
        val PCM_24K_MONO = AudioEncodingSpec(batchFormat = ProviderAudioFormat.PCM_24K_MONO)
        val OGG_OPUS_16K = AudioEncodingSpec(batchFormat = ProviderAudioFormat.OGG_OPUS_16K)
        val MP3_16K = AudioEncodingSpec(batchFormat = ProviderAudioFormat.MP3_16K)
        val AAC_ADTS_16K = AudioEncodingSpec(batchFormat = ProviderAudioFormat.AAC_ADTS_16K)
        val M4A_AAC_16K = AudioEncodingSpec(batchFormat = ProviderAudioFormat.M4A_AAC_16K)
    }
}
