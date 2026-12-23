// Audio spec selection helper for plugin manifest/resolveAudioSpec declarations.
package com.brycewg.asrkb.asr.plugin

import com.brycewg.asrkb.asr.provider.AudioEncodingSpec
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat

/**
 * Selects the batch upload format for one session.
 *
 * Use the optional compressed format only when compression is enabled and the device supports it.
 * Otherwise use the plugin's declared uncompressed format.
 */
internal fun AudioEncodingSpec.effectivePluginBatchFormat(
    uploadAudioCompressionEnabled: Boolean
): ProviderAudioFormat = if (uploadAudioCompressionEnabled) {
    compressedBatchFormat?.takeIf(AsrPluginAudioSession::isFormatSupported) ?: batchFormat
} else {
    batchFormat
}
