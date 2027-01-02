// Provider metadata exposed by the unified ASR provider registry.
package com.brycewg.asrkb.asr.provider

internal enum class ProviderSource {
    /** Pure Kotlin built-ins: local models and the dedicated SiliconFlow free service. */
    NATIVE_BUILTIN,

    /** Existing Kotlin online providers kept during the JS plugin migration. */
    LEGACY_ONLINE,

    /** Official JS plugin baseline bundled in the APK assets. */
    JS_BUILTIN,

    /** User-installed, hot-updated, or locally edited JS plugins. */
    JS_USER
}

internal enum class ProviderDisplayTag {
    ONLINE,
    LOCAL,
    RECOMMENDED,
    STREAMING,
    NON_STREAMING,
    PSEUDO_STREAMING,
    CUSTOM,
    CHINESE_DIALECT,
    RUSSIAN,
    ACCURATE
}

internal data class ProviderDescriptor(
    val id: ProviderId,
    val legacyIds: Set<String> = emptySet(),
    val displayName: LocalizedText,
    val description: LocalizedText? = null,
    val releaseNotes: LocalizedText? = null,
    val icon: PluginIconSpec? = null,
    val version: String,
    val source: ProviderSource,
    val hasBuiltinBaseline: Boolean,
    val pickerOrder: Int = 1000,
    val tags: Set<ProviderDisplayTag>,
    val capabilities: Set<ProviderCapability>,
    val allowedDomains: Set<String> = emptySet(),
    val allowUserConfiguredEndpointHost: Boolean = false,
    val minApiVersion: Int = 1,
    val configUi: ProviderConfigUi,
    val audioPreference: AudioEncodingSpec = AudioEncodingSpec.WAV_16K_MONO,
    val nativeVoiceEdit: NativeVoiceEditSpec? = null,
    val recordedAudioReplay: RecordedAudioReplaySpec? = null,
    val hotwordSync: HotwordSyncSpec? = null,
    val hotwords: HotwordsSpec? = null,
    val contextInput: ContextInputSpec? = null
)
