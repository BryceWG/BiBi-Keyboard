// Provider icon metadata: optional remote HTTPS URLs and bundled asset paths.
package com.brycewg.asrkb.asr.provider

internal data class PluginIconSpec(
    val lightUrl: String? = null,
    val darkUrl: String? = null,
    val bundledLightAsset: String? = null,
    val bundledDarkAsset: String? = null
) {
    val isEmpty: Boolean
        get() = lightUrl.isNullOrBlank() &&
            darkUrl.isNullOrBlank() &&
            bundledLightAsset.isNullOrBlank() &&
            bundledDarkAsset.isNullOrBlank()

    fun preferredAsset(isDark: Boolean): String? = if (isDark) {
        bundledDarkAsset?.takeIf { it.isNotBlank() }
            ?: bundledLightAsset?.takeIf { it.isNotBlank() }
    } else {
        bundledLightAsset?.takeIf { it.isNotBlank() }
    }

    fun preferredUrl(isDark: Boolean): String? = if (isDark) {
        darkUrl?.takeIf { it.isNotBlank() }
            ?: lightUrl?.takeIf { it.isNotBlank() }
    } else {
        lightUrl?.takeIf { it.isNotBlank() }
    }
}
