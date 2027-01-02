// Validated ASR plugin manifest model and explicit validation error types.
package com.brycewg.asrkb.asr.plugin

import com.brycewg.asrkb.asr.provider.AudioEncodingSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ContextInputSpec
import com.brycewg.asrkb.asr.provider.HotwordSyncSpec
import com.brycewg.asrkb.asr.provider.HotwordsSpec
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.NativeVoiceEditSpec
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderDisplayTag
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.RecordedAudioReplaySpec
import kotlinx.serialization.json.JsonObject

internal const val ASR_PLUGIN_API_VERSION = 1

internal enum class AsrPluginType(val wireName: String) {
    ASR("asr")
}

internal enum class AsrPluginRuntime(val wireName: String) {
    JS("js"),
    LOCAL_SHERPA("local_sherpa")
}

internal enum class LocalSherpaEngine(val wireName: String) {
    OFFLINE_SHERPA("offline_sherpa"),
    X_ASR_STREAMING("x_asr_streaming")
}

internal enum class SherpaFieldTarget(val wireName: String) {
    FAMILY("family"),
    MODEL("model"),
    RECOGNIZER("recognizer")
}

internal enum class SherpaValueCast(val wireName: String) {
    STRING("string"),
    INT("int"),
    FLOAT("float"),
    BOOLEAN("boolean")
}

internal sealed interface LocalSherpaBindingSource {
    data class File(val slot: String) : LocalSherpaBindingSource

    data class Dir(val relativePath: String? = null, val slot: String? = null) : LocalSherpaBindingSource

    data class Config(val key: String) : LocalSherpaBindingSource

    data class Const(val value: ConfigValue) : LocalSherpaBindingSource

    data object Hotwords : LocalSherpaBindingSource
}

internal data class LocalSherpaBinding(
    val target: SherpaFieldTarget,
    val fields: List<String>,
    val source: LocalSherpaBindingSource,
    val cast: SherpaValueCast? = null,
    val omitIfBlank: Boolean = false
)

internal data class LocalModelFileRule(
    val slot: String,
    val fileName: String,
    val altFileNames: List<String> = emptyList(),
    val sizeBytes: Long? = null,
    val minBytes: Long? = null,
    val sha256: String? = null
)

internal data class LocalModelVariantSpec(
    val id: String,
    val label: LocalizedText,
    val subDir: String,
    val legacySubDirs: List<String> = emptyList(),
    val downloadUrl: String,
    val estimatedSizeMb: Double? = null,
    val files: List<LocalModelFileRule>,
    val extraSherpaFields: Map<String, ConfigValue> = emptyMap()
)

internal data class LocalSherpaRuntimeConfigKeys(
    val numThreads: String = "numThreads",
    val keepAliveMinutes: String = "keepAliveMinutes",
    val preloadEnabled: String = "preloadEnabled",
    val pseudoStream: String = "pseudoStream"
)

internal data class LocalSherpaFinalizeText(
    val chineseItnConfigKey: String? = null,
    val offlinePunctuation: Boolean = false
)

internal data class LocalSherpaSpec(
    val family: String,
    val familyConfigClass: String = "",
    val modelConfigProperty: List<String> = emptyList(),
    val storageRoot: String,
    val legacyCleanupPaths: List<String> = emptyList(),
    val variantConfigKey: String = "variant",
    val runtimeConfigKeys: LocalSherpaRuntimeConfigKeys = LocalSherpaRuntimeConfigKeys(),
    val variantAliases: Map<String, String> = emptyMap(),
    val supportsPseudoStreaming: Boolean = false,
    val supportsZipImport: Boolean = true,
    val bindings: List<LocalSherpaBinding> = emptyList(),
    val variants: List<LocalModelVariantSpec>,
    val missingModelMessage: LocalizedText? = null,
    val finalizeText: LocalSherpaFinalizeText = LocalSherpaFinalizeText(),
    val engine: LocalSherpaEngine = LocalSherpaEngine.OFFLINE_SHERPA
) {
    fun variantById(id: String): LocalModelVariantSpec? = variants.firstOrNull { it.id == id }
}

internal data class AsrPluginLogRedaction(
    val redactPath: Boolean = false,
    val redactErrorBody: Boolean = false,
    val sensitiveHeaders: Set<String> = emptySet()
)

internal data class AsrPluginManifest(
    val id: ProviderId,
    val pluginType: AsrPluginType = AsrPluginType.ASR,
    val runtime: AsrPluginRuntime = AsrPluginRuntime.JS,
    val legacyIds: List<ProviderId> = emptyList(),
    val name: LocalizedText,
    val description: LocalizedText? = null,
    val releaseNotes: LocalizedText? = null,
    val icon: PluginIconSpec? = null,
    val author: String? = null,
    val homepage: String? = null,
    val updateUrl: String? = null,
    val version: String,
    val minApiVersion: Int,
    val tags: Set<ProviderDisplayTag> = emptySet(),
    val capabilities: Set<ProviderCapability>,
    val allowedDomains: Set<String>,
    val allowUserConfiguredEndpointHost: Boolean = false,
    val batchAudioFormat: ProviderAudioFormat = ProviderAudioFormat.WAV_16K_MONO,
    val streamSampleRate: Int = AudioEncodingSpec.DEFAULT_STREAM_SAMPLE_RATE,
    val streamFrameMs: Int = AudioEncodingSpec.DEFAULT_STREAM_FRAME_MS,
    val logRedaction: AsrPluginLogRedaction = AsrPluginLogRedaction(),
    val configSchema: List<ConfigFieldSpec>,
    val nativeVoiceEdit: NativeVoiceEditSpec? = null,
    val recordedAudioReplay: RecordedAudioReplaySpec? = null,
    val hotwordSync: HotwordSyncSpec? = null,
    val hotwords: HotwordsSpec? = null,
    val contextInput: ContextInputSpec? = null,
    val localSherpa: LocalSherpaSpec? = null
) {
    val isLocal: Boolean
        get() = runtime == AsrPluginRuntime.LOCAL_SHERPA ||
            localSherpa != null ||
            ProviderCapability.LOCAL in capabilities

    val audioEncodingSpec: AudioEncodingSpec
        get() = AudioEncodingSpec(
            batchFormat = batchAudioFormat,
            streamSampleRate = streamSampleRate,
            streamFrameMs = streamFrameMs
        )
}

/** Validated manifest paired with the pure JSON object persisted in the plugin cache. */
internal data class AsrPluginManifestDocument(
    val manifest: AsrPluginManifest,
    val manifestJson: JsonObject
)

internal enum class AsrPluginManifestError {
    EVALUATION_TIMEOUT,
    EVALUATION_FAILED,
    INVALID_EXPORT,
    MISSING_MANIFEST,
    INVALID_MANIFEST,
    CAPABILITY_MISMATCH
}

internal class AsrPluginManifestException(
    val code: AsrPluginManifestError,
    message: String,
    val fieldPath: String? = null,
    val line: Int? = null,
    val column: Int? = null
) : Exception(if (fieldPath.isNullOrEmpty()) message else "$fieldPath: $message")
