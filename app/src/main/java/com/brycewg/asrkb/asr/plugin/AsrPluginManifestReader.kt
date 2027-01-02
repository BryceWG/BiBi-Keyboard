// Executes a plugin once in an isolated QuickJS session and strictly decodes its ASR manifest.
package com.brycewg.asrkb.asr.plugin

import com.brycewg.asrkb.asr.provider.AudioEncodingSpec
import com.brycewg.asrkb.asr.provider.ConditionalSelectionLimit
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigSliderRange
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ContextInputSpec
import com.brycewg.asrkb.asr.provider.DEFAULT_NATIVE_VOICE_EDIT_MAX_SOURCE_BYTES
import com.brycewg.asrkb.asr.provider.HotwordSyncSpec
import com.brycewg.asrkb.asr.provider.HotwordsSpec
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.NativeVoiceEditSpec
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderAudioFormat
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderDisplayTag
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.RecordedAudioReplayMode
import com.brycewg.asrkb.asr.provider.RecordedAudioReplayRule
import com.brycewg.asrkb.asr.provider.RecordedAudioReplaySpec
import com.brycewg.asrkb.asr.provider.SelectOption
import com.brycewg.asrkb.asr.provider.SwitchExplainer
import com.brycewg.asrkb.asr.provider.VisibilityCondition
import com.brycewg.asrkb.asr.provider.asDecimalOrNull
import com.brycewg.asrkb.plugin.core.PluginAllowedDomainParseResult
import com.brycewg.asrkb.plugin.core.QuickJsRuntimeManager
import com.brycewg.asrkb.plugin.core.parsePluginAllowedDomain
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MANIFEST_SESSION_PROVIDER_ID = "plugin_manifest_reader"
private const val MANIFEST_SESSION_PLUGIN_VERSION = "0.0.0"
private const val MANIFEST_EXTRACTION_FILENAME = "plugin_manifest_bootstrap.js"
private const val MANIFEST_EVALUATION_TIMEOUT_MILLIS = 500L
private const val MANIFEST_STREAM_FRAME_MIN_MS = 40
private const val MANIFEST_STREAM_FRAME_MAX_MS = 500
private const val MAX_PLUGIN_ICON_URL_LENGTH = 2048
private const val MAX_PLUGIN_RELEASE_NOTES_LENGTH = 1000

private val STRICT_JSON = Json { isLenient = false }

/**
 * Reads and validates the manifest exported by a single-file ASR plugin module.
 *
 * Both CommonJS `module.exports = ...` and ES module `export default ...` are supported through
 * one native QuickJS module execution. This reader is an explicit installation/update-time
 * operation: callers must not invoke it during app startup, settings rendering, or ordinary list
 * reads. Each read creates a fresh QuickJS session without host bindings or I/O, exposes only the
 * entry source through a session-scoped in-memory module loader, applies the runtime's 500ms
 * evaluation budget, and closes the session immediately afterwards.
 */
internal class AsrPluginManifestReader {
    /**
     * Executes [source] once and returns its validated manifest.
     *
     * Cancellation exceptions propagate unchanged. Validation and extraction failures throw
     * [AsrPluginManifestException] with a stable [AsrPluginManifestException.code] and field path.
     */
    suspend fun read(source: String): AsrPluginManifest = readDocument(source).manifest

    /**
     * Executes [source] once and returns both the validated model and its pure JSON manifest
     * object, which callers may persist as the zero-JS metadata cache.
     */
    suspend fun readDocument(source: String): AsrPluginManifestDocument {
        val runtimeManager = QuickJsRuntimeManager(
            evaluationTimeoutMillis = MANIFEST_EVALUATION_TIMEOUT_MILLIS,
            createModuleLoader = { asrPluginModuleLoader(source) }
        )
        val envelopeJson = try {
            runtimeManager.withSession(
                providerId = MANIFEST_SESSION_PROVIDER_ID,
                pluginVersion = MANIFEST_SESSION_PLUGIN_VERSION
            ) {
                evaluate<String>(
                    code = MANIFEST_EXTRACTION_SCRIPT,
                    filename = MANIFEST_EXTRACTION_FILENAME,
                    asModule = false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: QuickJsInterruptedException) {
            throw AsrPluginManifestException(
                code = AsrPluginManifestError.EVALUATION_TIMEOUT,
                message = "Plugin manifest script exceeded the evaluation time limit"
            )
        } catch (error: QuickJsException) {
            throw AsrPluginManifestException(
                code = AsrPluginManifestError.EVALUATION_FAILED,
                message = error.message
                    ?.lineSequence()
                    ?.firstOrNull()
                    ?.take(240)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Plugin manifest script failed to execute",
                line = error.lineNumber?.takeIf { it > 0 },
                column = error.columnNumber?.takeIf { it > 0 }
            )
        } catch (_: Exception) {
            throw AsrPluginManifestException(
                code = AsrPluginManifestError.EVALUATION_FAILED,
                message = "Plugin manifest script failed to execute"
            )
        }

        val envelope = decodeEnvelope(envelopeJson)
        envelope.error?.let { throw extractionFailure(it) }
        val manifestObject = envelope.manifest ?: throw AsrPluginManifestException(
            code = AsrPluginManifestError.EVALUATION_FAILED,
            message = "Plugin manifest extraction returned no manifest"
        )
        val manifest = decodeManifestObject(manifestObject)
        validateCapabilityExports(
            manifest = manifest,
            hasRecognize = envelope.hasRecognize,
            hasCreateStreamSession = envelope.hasCreateStreamSession,
            hasSyncHotwords = envelope.hasSyncHotwords
        )
        return AsrPluginManifestDocument(manifest = manifest, manifestJson = manifestObject)
    }
}

/** Decodes and re-validates a previously extracted pure JSON manifest without running JS. */
internal fun decodeCachedAsrPluginManifest(manifestJson: JsonElement): AsrPluginManifest {
    val obj = manifestJson as? JsonObject ?: failManifest("manifest", "must be a JSON object")
    return decodeManifestObject(obj)
}

private data class ExtractionEnvelope(
    val error: String?,
    val manifest: JsonObject?,
    val hasRecognize: Boolean,
    val hasCreateStreamSession: Boolean,
    val hasSyncHotwords: Boolean
)

private fun extractionFailure(failure: String): AsrPluginManifestException = when (failure) {
    "INVALID_EXPORT" -> AsrPluginManifestException(
        code = AsrPluginManifestError.INVALID_EXPORT,
        message = "module.exports must be an object"
    )

    "MISSING_MANIFEST" -> AsrPluginManifestException(
        code = AsrPluginManifestError.MISSING_MANIFEST,
        message = "module.exports.manifest is required"
    )

    "INVALID_MANIFEST_TYPE" -> AsrPluginManifestException(
        code = AsrPluginManifestError.INVALID_MANIFEST,
        message = "module.exports.manifest must be a JSON object"
    )

    "MANIFEST_NOT_JSON" -> AsrPluginManifestException(
        code = AsrPluginManifestError.INVALID_MANIFEST,
        message = "module.exports.manifest must contain only JSON-serializable values"
    )

    else -> AsrPluginManifestException(
        code = AsrPluginManifestError.EVALUATION_FAILED,
        message = "Plugin manifest extraction failed"
    )
}

private fun extractionInvalid(): AsrPluginManifestException = AsrPluginManifestException(
    code = AsrPluginManifestError.EVALUATION_FAILED,
    message = "Plugin manifest extraction returned invalid data"
)

private fun decodeEnvelope(raw: String): ExtractionEnvelope {
    val root = try {
        STRICT_JSON.parseToJsonElement(raw)
    } catch (_: Exception) {
        throw extractionInvalid()
    }
    val obj = root as? JsonObject ?: throw extractionInvalid()
    val errorElement = obj["error"] ?: throw extractionInvalid()
    val error = when {
        errorElement === JsonNull -> null
        errorElement is JsonPrimitive -> {
            if (!errorElement.isString) throw extractionInvalid()
            errorElement.content
        }

        else -> throw extractionInvalid()
    }
    val manifestElement = obj["manifest"] ?: throw extractionInvalid()
    val manifest = when {
        manifestElement === JsonNull -> null
        manifestElement is JsonObject -> manifestElement
        else -> throw extractionInvalid()
    }
    if (error != null && manifest != null) throw extractionInvalid()
    return ExtractionEnvelope(
        error = error,
        manifest = manifest,
        hasRecognize = decodeEnvelopeBoolean(obj["hasRecognize"]),
        hasCreateStreamSession = decodeEnvelopeBoolean(obj["hasCreateStreamSession"]),
        hasSyncHotwords = decodeEnvelopeBoolean(obj["hasSyncHotwords"])
    )
}

private fun decodeEnvelopeBoolean(element: JsonElement?): Boolean {
    if (element == null || element === JsonNull) throw extractionInvalid()
    val primitive = element as? JsonPrimitive ?: throw extractionInvalid()
    if (primitive.isString) throw extractionInvalid()
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> throw extractionInvalid()
    }
}

private fun decodeManifestObject(obj: JsonObject): AsrPluginManifest {
    val root = "manifest"

    val idPath = childPath(root, "id")
    val id = decodeProviderId(obj.required("id", idPath), idPath)

    val pluginTypePath = childPath(root, "pluginType")
    val pluginType = obj["pluginType"]?.let { element ->
        val raw = decodeString(element, pluginTypePath)
        AsrPluginType.entries.firstOrNull { it.wireName == raw }
            ?: failManifest(pluginTypePath, "must be \"${AsrPluginType.ASR.wireName}\"")
    } ?: AsrPluginType.ASR

    val legacyIdsPath = childPath(root, "legacyIds")
    val legacyIds = obj["legacyIds"]?.let { element ->
        decodeArray(element, legacyIdsPath).mapIndexed { index, item ->
            val itemPath = indexPath(legacyIdsPath, index)
            decodeProviderId(item, itemPath)
        }
    } ?: emptyList()

    val namePath = childPath(root, "name")
    val name = decodeLocalizedText(
        element = obj.required("name", namePath),
        path = namePath,
        requireVisible = true
    )
    val description = obj["description"]?.let {
        decodeLocalizedText(it, childPath(root, "description"), requireVisible = false)
    }
    val releaseNotesPath = childPath(root, "releaseNotes")
    val releaseNotes = obj["releaseNotes"]?.let {
        decodeLocalizedReleaseNotes(it, releaseNotesPath)
    }
    val iconPath = childPath(root, "icon")
    val icon = obj["icon"]?.let { element ->
        decodePluginIcon(element, iconPath)
    }
    val author = obj["author"]?.let { decodeString(it, childPath(root, "author"), allowBlank = true) }
    val homepage = obj["homepage"]?.let { decodeString(it, childPath(root, "homepage"), allowBlank = true) }
    val updateUrl = obj["updateUrl"]?.let { element ->
        val updateUrlPath = childPath(root, "updateUrl")
        val value = decodeString(element, updateUrlPath)
        if (pluginScriptDownloadUrl(value) == null) {
            failManifest(updateUrlPath, "must be a valid HTTPS plugin script URL without credentials or fragment")
        }
        value
    }

    val versionPath = childPath(root, "version")
    val version = decodeString(obj.required("version", versionPath), versionPath)
    if (!isValidPluginVersion(version)) {
        failManifest(versionPath, "must be a valid SemVer version")
    }

    val minApiVersionPath = childPath(root, "minApiVersion")
    val minApiVersion = decodeInt(obj.required("minApiVersion", minApiVersionPath), minApiVersionPath)
    if (minApiVersion != ASR_PLUGIN_API_VERSION) {
        failManifest(
            minApiVersionPath,
            "must equal the supported plugin API version $ASR_PLUGIN_API_VERSION"
        )
    }

    val runtimePath = childPath(root, "runtime")
    val runtime = obj["runtime"]?.let { element ->
        val raw = decodeString(element, runtimePath)
        AsrPluginRuntime.entries.firstOrNull { it.wireName == raw }
            ?: failManifest(runtimePath, "must be \"js\" or \"local_sherpa\"")
    } ?: AsrPluginRuntime.JS

    val tagsPath = childPath(root, "tags")
    val tags = obj["tags"]?.let { decodeTags(it, tagsPath) } ?: emptySet()

    val capabilitiesPath = childPath(root, "capabilities")
    val capabilities = decodeCapabilities(obj.required("capabilities", capabilitiesPath), capabilitiesPath)

    val allowedDomainsPath = childPath(root, "allowedDomains")
    val allowedDomains = decodeAllowedDomains(
        obj.required("allowedDomains", allowedDomainsPath),
        allowedDomainsPath
    )

    val allowUserConfiguredEndpointHost = obj["allowUserConfiguredEndpointHost"]?.let {
        decodeBoolean(it, childPath(root, "allowUserConfiguredEndpointHost"))
    } ?: false

    val batchAudioFormatPath = childPath(root, "batchAudioFormat")
    val batchAudioFormat = obj["batchAudioFormat"]?.let { element ->
        val raw = decodeString(element, batchAudioFormatPath)
        ProviderAudioFormat.entries.firstOrNull { it.wireName == raw }
            ?: failManifest(batchAudioFormatPath, "is not a supported audio format")
    } ?: ProviderAudioFormat.WAV_16K_MONO

    val streamSampleRatePath = childPath(root, "streamSampleRate")
    val streamSampleRate = obj["streamSampleRate"]?.let { element ->
        val rate = decodeInt(element, streamSampleRatePath)
        if (rate != 16_000 && rate != 24_000) {
            failManifest(streamSampleRatePath, "must be 16000 or 24000")
        }
        rate
    } ?: AudioEncodingSpec.DEFAULT_STREAM_SAMPLE_RATE

    val streamFrameMsPath = childPath(root, "streamFrameMs")
    val streamFrameMs = obj["streamFrameMs"]?.let { element ->
        val frameMs = decodeInt(element, streamFrameMsPath)
        if (frameMs !in MANIFEST_STREAM_FRAME_MIN_MS..MANIFEST_STREAM_FRAME_MAX_MS) {
            failManifest(
                streamFrameMsPath,
                "must be between $MANIFEST_STREAM_FRAME_MIN_MS and $MANIFEST_STREAM_FRAME_MAX_MS"
            )
        }
        frameMs
    } ?: AudioEncodingSpec.DEFAULT_STREAM_FRAME_MS

    val logRedaction = obj["logRedaction"]?.let {
        decodeLogRedaction(it, childPath(root, "logRedaction"))
    } ?: AsrPluginLogRedaction()

    val configSchemaPath = childPath(root, "configSchema")
    val configSchema = decodeConfigSchema(
        element = obj.required("configSchema", configSchemaPath),
        path = configSchemaPath
    )
    val configKeys = configSchema.mapTo(linkedSetOf()) { it.key }

    val nativeVoiceEditPath = childPath(root, "nativeVoiceEdit")
    val nativeVoiceEdit = obj["nativeVoiceEdit"]?.let { element ->
        if (ProviderCapability.VOICE_EDIT_NATIVE !in capabilities) {
            failManifest(nativeVoiceEditPath, "requires capability \"voice_edit_native\"")
        }
        decodeNativeVoiceEdit(
            element = element,
            path = nativeVoiceEditPath,
            configKeys = configKeys
        )
    }

    val recordedAudioReplayPath = childPath(root, "recordedAudioReplay")
    val recordedAudioReplay = obj["recordedAudioReplay"]?.let { element ->
        decodeRecordedAudioReplay(
            element = element,
            path = recordedAudioReplayPath,
            configKeys = configKeys,
            capabilities = capabilities
        )
    }

    val hotwordSyncPath = childPath(root, "hotwordSync")
    val hotwordSync = obj["hotwordSync"]?.let { element ->
        decodeHotwordSync(
            element = element,
            path = hotwordSyncPath,
            configKeys = configKeys,
            runtime = runtime,
            capabilities = capabilities
        )
    }

    val hotwordsPath = childPath(root, "hotwords")
    val hotwords = obj["hotwords"]?.let { element ->
        decodeHotwordsSpec(
            element = element,
            path = hotwordsPath,
            configKeys = configKeys,
            capabilities = capabilities
        )
    }

    val contextInputPath = childPath(root, "contextInput")
    val contextInput = obj["contextInput"]?.let { element ->
        decodeContextInputSpec(
            element = element,
            path = contextInputPath,
            configKeys = configKeys,
            capabilities = capabilities
        )
    }

    val localSherpaPath = childPath(root, "localSherpa")
    val localSherpa = obj["localSherpa"]?.let { element ->
        if (runtime != AsrPluginRuntime.LOCAL_SHERPA) {
            failManifest(localSherpaPath, "requires runtime \"local_sherpa\"")
        }
        decodeLocalSherpa(
            element = element,
            path = localSherpaPath,
            configKeys = configKeys
        )
    }
    if (runtime == AsrPluginRuntime.LOCAL_SHERPA && localSherpa == null) {
        failManifest(localSherpaPath, "is required when runtime is \"local_sherpa\"")
    }

    return AsrPluginManifest(
        id = id,
        pluginType = pluginType,
        runtime = runtime,
        legacyIds = legacyIds,
        name = name,
        description = description,
        releaseNotes = releaseNotes,
        icon = icon,
        author = author,
        homepage = homepage,
        updateUrl = updateUrl,
        version = version,
        minApiVersion = minApiVersion,
        tags = tags,
        capabilities = capabilities,
        allowedDomains = allowedDomains,
        allowUserConfiguredEndpointHost = allowUserConfiguredEndpointHost,
        batchAudioFormat = batchAudioFormat,
        streamSampleRate = streamSampleRate,
        streamFrameMs = streamFrameMs,
        logRedaction = logRedaction,
        configSchema = configSchema,
        nativeVoiceEdit = nativeVoiceEdit,
        recordedAudioReplay = recordedAudioReplay,
        hotwordSync = hotwordSync,
        hotwords = hotwords,
        contextInput = contextInput,
        localSherpa = localSherpa
    )
}

private fun decodeProviderId(element: JsonElement, path: String): ProviderId {
    val raw = decodeString(element, path)
    return try {
        ProviderId(raw)
    } catch (_: IllegalArgumentException) {
        failManifest(path, "must match the provider id format")
    }
}

private fun decodeTags(element: JsonElement, path: String): Set<ProviderDisplayTag> {
    val result = LinkedHashSet<ProviderDisplayTag>()
    decodeArray(element, path).forEachIndexed { index, item ->
        val itemPath = indexPath(path, index)
        val raw = decodeString(item, itemPath)
        val tag = when (raw) {
            "online" -> ProviderDisplayTag.ONLINE
            "local" -> ProviderDisplayTag.LOCAL
            "recommended" -> ProviderDisplayTag.RECOMMENDED
            "streaming" -> ProviderDisplayTag.STREAMING
            "non_streaming" -> ProviderDisplayTag.NON_STREAMING
            "pseudo_streaming" -> ProviderDisplayTag.PSEUDO_STREAMING
            "custom" -> ProviderDisplayTag.CUSTOM
            "chinese_dialect" -> ProviderDisplayTag.CHINESE_DIALECT
            "russian" -> ProviderDisplayTag.RUSSIAN
            "accurate" -> ProviderDisplayTag.ACCURATE
            else -> failManifest(itemPath, "is not a supported display tag")
        }
        result += tag
    }
    return result
}

private fun decodeCapabilities(element: JsonElement, path: String): Set<ProviderCapability> {
    val result = LinkedHashSet<ProviderCapability>()
    decodeArray(element, path).forEachIndexed { index, item ->
        val itemPath = indexPath(path, index)
        val raw = decodeString(item, itemPath)
        val capability = when (raw) {
            "batch" -> ProviderCapability.BATCH
            "streaming" -> ProviderCapability.STREAMING
            "pseudo_streaming" -> ProviderCapability.PSEUDO_STREAMING
            "local" -> ProviderCapability.LOCAL
            "backup_candidate" -> ProviderCapability.BACKUP_CANDIDATE
            "hotwords" -> ProviderCapability.HOTWORDS
            "precompiled_hotwords" -> ProviderCapability.PRECOMPILED_HOTWORDS
            "context_prompt" -> ProviderCapability.CONTEXT_PROMPT
            "language_hint" -> ProviderCapability.LANGUAGE_HINT
            "voice_edit_native" -> ProviderCapability.VOICE_EDIT_NATIVE
            "multi_profile" -> ProviderCapability.MULTI_PROFILE
            else -> failManifest(itemPath, "is not a supported capability")
        }
        result += capability
    }
    return result
}

private fun decodeAllowedDomains(element: JsonElement, path: String): Set<String> {
    val result = LinkedHashSet<String>()
    decodeArray(element, path).forEachIndexed { index, item ->
        val itemPath = indexPath(path, index)
        result += normalizeAllowedDomain(decodeString(item, itemPath), itemPath)
    }
    return result
}

private fun normalizeAllowedDomain(raw: String, path: String): String = when (val parsed = parsePluginAllowedDomain(raw)) {
    is PluginAllowedDomainParseResult.Valid -> parsed.normalized
    is PluginAllowedDomainParseResult.Invalid -> failManifest(path, parsed.message)
}

private fun decodeLogRedaction(element: JsonElement, path: String): AsrPluginLogRedaction {
    val obj = decodeObject(element, path)
    val redactPath = obj["redactPath"]?.let {
        decodeBoolean(it, childPath(path, "redactPath"))
    } ?: false
    val redactErrorBody = obj["redactErrorBody"]?.let {
        decodeBoolean(it, childPath(path, "redactErrorBody"))
    } ?: false
    val headersPath = childPath(path, "sensitiveHeaders")
    val sensitiveHeaders = obj["sensitiveHeaders"]?.let { headersElement ->
        val result = LinkedHashSet<String>()
        decodeArray(headersElement, headersPath).forEachIndexed { index, item ->
            val itemPath = indexPath(headersPath, index)
            val normalized = decodeString(item, itemPath).lowercase()
            if (!isValidHeaderName(normalized)) {
                failManifest(itemPath, "must be a valid HTTP header name")
            }
            result += normalized
        }
        result
    } ?: emptySet()
    return AsrPluginLogRedaction(
        redactPath = redactPath,
        redactErrorBody = redactErrorBody,
        sensitiveHeaders = sensitiveHeaders
    )
}

private fun isValidHeaderName(value: String): Boolean {
    if (value.isEmpty()) return false
    return value.all { ch ->
        ch in 'a'..'z' ||
            ch in '0'..'9' ||
            ch == '!' ||
            ch == '#' ||
            ch == '$' ||
            ch == '%' ||
            ch == '&' ||
            ch == '\'' ||
            ch == '*' ||
            ch == '+' ||
            ch == '-' ||
            ch == '.' ||
            ch == '^' ||
            ch == '_' ||
            ch == '`' ||
            ch == '|' ||
            ch == '~'
    }
}

private data class RawConfigField(
    val path: String,
    val obj: JsonObject,
    val key: String
)

private fun decodeConfigSchema(element: JsonElement, path: String): List<ConfigFieldSpec> {
    val array = decodeArray(element, path)
    val keys = LinkedHashSet<String>()
    val rawFields = array.mapIndexed { index, item ->
        val itemPath = indexPath(path, index)
        val obj = decodeObject(item, itemPath)
        val keyPath = childPath(itemPath, "key")
        val key = decodeString(obj.required("key", keyPath), keyPath)
        if (!keys.add(key)) {
            failManifest(keyPath, "must be unique within configSchema")
        }
        RawConfigField(path = itemPath, obj = obj, key = key)
    }
    return rawFields.map { decodeConfigField(it, keys) }
}

private fun decodeConfigField(raw: RawConfigField, allKeys: Set<String>): ConfigFieldSpec {
    val path = raw.path
    val obj = raw.obj

    val typePath = childPath(path, "type")
    val typeRaw = decodeString(obj.required("type", typePath), typePath)
    val type = decodeFieldType(typeRaw, typePath)

    val labelPath = childPath(path, "label")
    val label = decodeLocalizedText(
        element = obj.required("label", labelPath),
        path = labelPath,
        requireVisible = true
    )
    val description = obj["description"]?.let {
        decodeLocalizedText(it, childPath(path, "description"), requireVisible = false)
    }
    val placeholder = obj["placeholder"]?.let {
        decodeLocalizedText(it, childPath(path, "placeholder"), requireVisible = false)
    }
    val role = obj["role"]?.let { element ->
        val rolePath = childPath(path, "role")
        decodeFieldRole(decodeString(element, rolePath), rolePath)
    }
    val required = obj["required"]?.let {
        decodeBoolean(it, childPath(path, "required"))
    } ?: false

    val defaultValue = obj["defaultValue"]?.let { element ->
        val defaultValuePath = childPath(path, "defaultValue")
        val value = decodeConfigValue(element, defaultValuePath)
        validateDefaultValue(type, value, defaultValuePath)
        value
    }

    val multiline = obj["multiline"]?.let {
        decodeBoolean(it, childPath(path, "multiline"))
    } ?: false

    val regex = obj["regex"]?.let { element ->
        val regexPath = childPath(path, "regex")
        val pattern = decodeString(element, regexPath, allowBlank = true)
        try {
            Regex(pattern).pattern
        } catch (_: IllegalArgumentException) {
            failManifest(regexPath, "must be a valid regular expression")
        }
    }

    val optionsPath = childPath(path, "options")
    val options = obj["options"]?.let { optionsElement ->
        val seenValues = LinkedHashSet<String>()
        decodeArray(optionsElement, optionsPath).mapIndexed { index, optionElement ->
            val optionPath = indexPath(optionsPath, index)
            val optionObj = decodeObject(optionElement, optionPath)
            val valuePath = childPath(optionPath, "value")
            val value = decodeString(optionObj.required("value", valuePath), valuePath)
            if (!seenValues.add(value)) {
                failManifest(valuePath, "must be unique within options")
            }
            val optionLabelPath = childPath(optionPath, "label")
            val optionLabel = decodeLocalizedText(
                element = optionObj.required("label", optionLabelPath),
                path = optionLabelPath,
                requireVisible = true
            )
            val optionDescription = optionObj["description"]?.let {
                decodeLocalizedText(it, childPath(optionPath, "description"), requireVisible = false)
            }
            SelectOption(
                value = value,
                label = optionLabel,
                description = optionDescription
            )
        }
    } ?: emptyList()

    val allowCustom = obj["allowCustom"]?.let {
        decodeBoolean(it, childPath(path, "allowCustom"))
    } ?: false
    val customPlaceholder = obj["customPlaceholder"]?.let {
        decodeLocalizedText(it, childPath(path, "customPlaceholder"), requireVisible = false)
    }
    val maxSelection = obj["maxSelection"]?.let { element ->
        val maxSelectionPath = childPath(path, "maxSelection")
        val value = decodeInt(element, maxSelectionPath)
        if (value <= 0) {
            failManifest(maxSelectionPath, "must be greater than 0")
        }
        value
    }

    val maxSelectionWhen = obj["maxSelectionWhen"]?.let { element ->
        val limitPath = childPath(path, "maxSelectionWhen")
        if (type != ConfigFieldType.MULTI_SELECT) failManifest(limitPath, "requires a multi_select field")
        val limit = decodeObject(element, limitPath)
        val whenPath = childPath(limitPath, "when")
        val countPath = childPath(limitPath, "count")
        val count = decodeInt(limit.required("count", countPath), countPath)
        if (count <= 0) failManifest(countPath, "must be greater than 0")
        ConditionalSelectionLimit(
            condition = decodeVisibilityCondition(limit.required("when", whenPath), whenPath, allKeys),
            count = count
        )
    }

    val sliderRange = if (type == ConfigFieldType.SLIDER) decodeSliderRange(obj, path, defaultValue) else null
    val min = if (sliderRange == null) obj["min"]?.let { decodeInt(it, childPath(path, "min")) } else null
    val max = if (sliderRange == null) obj["max"]?.let { decodeInt(it, childPath(path, "max")) } else null
    val step = obj["step"]?.takeIf { sliderRange == null }?.let { element ->
        val stepPath = childPath(path, "step")
        val value = decodeInt(element, stepPath)
        if (value <= 0) {
            failManifest(stepPath, "must be greater than 0")
        }
        value
    }
    if (min != null && max != null && min > max) {
        failManifest(childPath(path, "min"), "must be less than or equal to max")
    }

    val explainer = obj["explainer"]?.let { element ->
        val explainerPath = childPath(path, "explainer")
        val explainerObj = decodeObject(element, explainerPath)
        val title = explainerObj["title"]?.let {
            decodeLocalizedText(it, childPath(explainerPath, "title"), requireVisible = true)
        }
        val offPath = childPath(explainerPath, "offDesc")
        val offDesc = decodeLocalizedText(
            element = explainerObj.required("offDesc", offPath),
            path = offPath,
            requireVisible = true
        )
        val onPath = childPath(explainerPath, "onDesc")
        val onDesc = decodeLocalizedText(
            element = explainerObj.required("onDesc", onPath),
            path = onPath,
            requireVisible = true
        )
        SwitchExplainer(title = title, offDesc = offDesc, onDesc = onDesc)
    }

    val url = obj["url"]?.let {
        decodeLocalizedText(it, childPath(path, "url"), requireVisible = false)
    }
    val visibleWhen = obj["visibleWhen"]?.let { element ->
        decodeVisibilityConditions(element, childPath(path, "visibleWhen"), allKeys)
    }.orEmpty()

    return ConfigFieldSpec(
        key = raw.key,
        type = type,
        label = label,
        description = description,
        placeholder = placeholder,
        role = role,
        required = required,
        defaultValue = defaultValue,
        multiline = multiline,
        regex = regex,
        options = options,
        allowCustom = allowCustom,
        customPlaceholder = customPlaceholder,
        maxSelection = maxSelection,
        min = min,
        max = max,
        step = step,
        explainer = explainer,
        url = url,
        visibleWhen = visibleWhen,
        sliderRange = sliderRange,
        maxSelectionWhen = maxSelectionWhen
    )
}

private fun decodeSliderRange(obj: JsonObject, path: String, defaultValue: ConfigValue?): ConfigSliderRange {
    fun number(key: String): Double {
        val fieldPath = childPath(path, key)
        val value = decodeConfigValue(obj.required(key, fieldPath), fieldPath)
        validateDefaultValue(ConfigFieldType.SLIDER, value, fieldPath)
        return checkNotNull(value.asDecimalOrNull())
    }

    val min = number("min")
    val max = number("max")
    val step = number("step")
    val intervals = (max - min) / step
    val roundedCount = kotlin.math.round(intervals)
    if (step <= 0 || roundedCount !in 1.0..10_000.0 || kotlin.math.abs(intervals - roundedCount) > 1e-8) {
        failManifest(path, "slider range must have 1 to 10000 whole steps")
    }
    val initial = defaultValue.asDecimalOrNull()
    if (initial == null || initial !in min..max) {
        failManifest(childPath(path, "defaultValue"), "must be a number in the slider range")
    }
    return ConfigSliderRange(min, max, step, roundedCount.toInt())
}

private fun decodeFieldType(raw: String, path: String): ConfigFieldType = when (raw) {
    "text" -> ConfigFieldType.TEXT
    "secret" -> ConfigFieldType.SECRET
    "secret_list" -> ConfigFieldType.SECRET_LIST
    "select" -> ConfigFieldType.SELECT
    "multi_select" -> ConfigFieldType.MULTI_SELECT
    "switch" -> ConfigFieldType.SWITCH
    "int" -> ConfigFieldType.INT
    "slider" -> ConfigFieldType.SLIDER
    "action_link" -> ConfigFieldType.ACTION_LINK
    else -> failManifest(path, "is not a supported config field type")
}

private fun decodeFieldRole(raw: String, path: String): ConfigFieldRole = when (raw) {
    "credential" -> ConfigFieldRole.CREDENTIAL
    "endpoint" -> ConfigFieldRole.ENDPOINT
    "model" -> ConfigFieldRole.MODEL
    "language" -> ConfigFieldRole.LANGUAGE
    "prompt" -> ConfigFieldRole.PROMPT
    "streaming_toggle" -> ConfigFieldRole.STREAMING_TOGGLE
    "runtime_option" -> ConfigFieldRole.RUNTIME_OPTION
    else -> failManifest(path, "is not a supported config field role")
}

private fun validateDefaultValue(type: ConfigFieldType, value: ConfigValue, path: String) {
    val valid = when (type) {
        ConfigFieldType.TEXT,
        ConfigFieldType.SECRET,
        ConfigFieldType.SELECT,
        ConfigFieldType.ACTION_LINK -> value is ConfigValue.StringValue

        ConfigFieldType.SECRET_LIST,
        ConfigFieldType.MULTI_SELECT -> value is ConfigValue.StringListValue

        ConfigFieldType.SWITCH -> value is ConfigValue.BooleanValue

        ConfigFieldType.INT,
        ConfigFieldType.SLIDER -> value is ConfigValue.IntValue || value is ConfigValue.DecimalValue
    }
    if (!valid) {
        failManifest(path, "does not match the field type '${type.name.lowercase()}'")
    }
}

private fun decodePluginIcon(element: JsonElement, path: String): PluginIconSpec {
    if (element is JsonObject) {
        val lightPath = childPath(path, "light")
        val lightUrl = decodePluginIconUrl(
            decodeString(element.required("light", lightPath), lightPath),
            lightPath
        )
        val darkPath = childPath(path, "dark")
        val darkUrl = element["dark"]?.let { darkElement ->
            decodePluginIconUrl(decodeString(darkElement, darkPath), darkPath)
        }
        return PluginIconSpec(lightUrl = lightUrl, darkUrl = darkUrl)
    }
    val lightUrl = decodePluginIconUrl(decodeString(element, path), path)
    return PluginIconSpec(lightUrl = lightUrl)
}

private fun decodePluginIconUrl(raw: String, path: String): String {
    if (raw.length > MAX_PLUGIN_ICON_URL_LENGTH) {
        failManifest(path, "must be at most $MAX_PLUGIN_ICON_URL_LENGTH characters")
    }
    if (raw != raw.trim()) {
        failManifest(path, "must not contain surrounding whitespace")
    }
    if (pluginScriptDownloadUrl(raw) == null) {
        failManifest(path, "must be a valid HTTPS URL without credentials or fragment")
    }
    return raw
}

private fun decodeNativeVoiceEdit(
    element: JsonElement,
    path: String,
    configKeys: Set<String>
): NativeVoiceEditSpec {
    val obj = decodeObject(element, path)
    val maxSourceBytesPath = childPath(path, "maxSourceBytes")
    val maxSourceBytes = obj["maxSourceBytes"]?.let { value ->
        decodeInt(value, maxSourceBytesPath).also {
            if (it <= 0) failManifest(maxSourceBytesPath, "must be greater than 0")
        }
    } ?: DEFAULT_NATIVE_VOICE_EDIT_MAX_SOURCE_BYTES
    return NativeVoiceEditSpec(
        whenConditions = obj["when"]?.let {
            decodeVisibilityConditions(it, childPath(path, "when"), configKeys)
        }.orEmpty(),
        maxSourceBytes = maxSourceBytes
    )
}

private fun decodeRecordedAudioReplay(
    element: JsonElement,
    path: String,
    configKeys: Set<String>,
    capabilities: Set<ProviderCapability>
): RecordedAudioReplaySpec {
    val obj = decodeObject(element, path)
    val rulesPath = childPath(path, "rules")
    val rules = obj["rules"]?.let { rulesElement ->
        decodeArray(rulesElement, rulesPath).mapIndexed { index, item ->
            decodeRecordedAudioReplayRule(
                element = item,
                path = indexPath(rulesPath, index),
                configKeys = configKeys,
                capabilities = capabilities
            )
        }
    }.orEmpty()
    val defaultModePath = childPath(path, "defaultMode")
    val defaultMode = obj["defaultMode"]?.let { defaultModeElement ->
        val raw = decodeString(defaultModeElement, defaultModePath)
        val mode = when (raw) {
            "direct_file" -> RecordedAudioReplayMode.DIRECT_FILE
            "replay_stream" -> RecordedAudioReplayMode.REPLAY_STREAM
            "unsupported" -> RecordedAudioReplayMode.UNSUPPORTED
            else -> failManifest(
                defaultModePath,
                "must be one of \"direct_file\", \"replay_stream\", or \"unsupported\""
            )
        }
        if (mode == RecordedAudioReplayMode.REPLAY_STREAM &&
            ProviderCapability.STREAMING !in capabilities
        ) {
            failManifest(defaultModePath, "requires capability \"streaming\"")
        }
        mode
    }
    val defaultNotice = obj["defaultNotice"]?.let {
        decodeLocalizedText(it, childPath(path, "defaultNotice"), requireVisible = false)
    }
    return RecordedAudioReplaySpec(
        rules = rules,
        defaultMode = defaultMode,
        defaultNotice = defaultNotice
    )
}

private fun decodeRecordedAudioReplayRule(
    element: JsonElement,
    path: String,
    configKeys: Set<String>,
    capabilities: Set<ProviderCapability>
): RecordedAudioReplayRule {
    val obj = decodeObject(element, path)
    val modePath = childPath(path, "mode")
    val rawMode = decodeString(obj.required("mode", modePath), modePath)
    val mode = when (rawMode) {
        "direct_file" -> RecordedAudioReplayMode.DIRECT_FILE
        "replay_stream" -> RecordedAudioReplayMode.REPLAY_STREAM
        "mapped_fallback" -> RecordedAudioReplayMode.MAPPED_FALLBACK
        "unsupported" -> RecordedAudioReplayMode.UNSUPPORTED
        else -> failManifest(
            modePath,
            "must be one of \"direct_file\", \"replay_stream\", \"mapped_fallback\", or \"unsupported\""
        )
    }
    if (mode == RecordedAudioReplayMode.REPLAY_STREAM &&
        ProviderCapability.STREAMING !in capabilities
    ) {
        failManifest(modePath, "requires capability \"streaming\"")
    }
    val fallbackModelPath = childPath(path, "fallbackModel")
    val fallbackModel = if (mode == RecordedAudioReplayMode.MAPPED_FALLBACK) {
        decodeString(obj.required("fallbackModel", fallbackModelPath), fallbackModelPath)
    } else {
        if (obj.containsKey("fallbackModel")) {
            failManifest(fallbackModelPath, "is only allowed when mode is \"mapped_fallback\"")
        }
        null
    }
    val fallbackModelLabel = obj["fallbackModelLabel"]?.let {
        decodeLocalizedText(it, childPath(path, "fallbackModelLabel"), requireVisible = false)
    }
    val notice = obj["notice"]?.let {
        decodeLocalizedText(it, childPath(path, "notice"), requireVisible = false)
    }
    val whenConditions = obj["when"]?.let {
        decodeVisibilityConditions(it, childPath(path, "when"), configKeys)
    }.orEmpty()
    return RecordedAudioReplayRule(
        mode = mode,
        whenConditions = whenConditions,
        fallbackModel = fallbackModel,
        fallbackModelLabel = fallbackModelLabel,
        notice = notice
    )
}

private fun decodeHotwordSync(
    element: JsonElement,
    path: String,
    configKeys: Set<String>,
    runtime: AsrPluginRuntime,
    capabilities: Set<ProviderCapability>
): HotwordSyncSpec {
    if (runtime != AsrPluginRuntime.JS) {
        failManifest(path, "is only supported when runtime is \"js\"")
    }
    if (ProviderCapability.PRECOMPILED_HOTWORDS !in capabilities) {
        failManifest(path, "requires capability \"precompiled_hotwords\"")
    }
    val obj = decodeObject(element, path)
    val scopePath = childPath(path, "scopeConfigKeys")
    val scopeConfigKeys = LinkedHashSet<String>()
    decodeArray(obj.required("scopeConfigKeys", scopePath), scopePath).forEachIndexed { index, item ->
        val itemPath = indexPath(scopePath, index)
        val key = decodeString(item, itemPath)
        if (key !in configKeys) {
            failManifest(itemPath, "must reference a key declared in configSchema")
        }
        if (!scopeConfigKeys.add(key)) {
            failManifest(itemPath, "must not contain duplicate keys")
        }
    }
    if (scopeConfigKeys.isEmpty()) {
        failManifest(scopePath, "must not be empty")
    }
    val maxWordsPath = childPath(path, "maxWords")
    val maxWords = obj["maxWords"]?.let { value ->
        decodeInt(value, maxWordsPath).also {
            if (it <= 0) failManifest(maxWordsPath, "must be greater than 0")
        }
    }
    val whenConditions = obj["when"]?.let { value ->
        decodeVisibilityConditions(value, childPath(path, "when"), configKeys)
    }.orEmpty()
    return HotwordSyncSpec(
        whenConditions = whenConditions,
        scopeConfigKeys = scopeConfigKeys.toList(),
        maxWords = maxWords
    )
}

private fun decodeHotwordsSpec(
    element: JsonElement,
    path: String,
    configKeys: Set<String>,
    capabilities: Set<ProviderCapability>
): HotwordsSpec {
    if (ProviderCapability.HOTWORDS !in capabilities) {
        failManifest(path, "requires capability \"hotwords\"")
    }
    val obj = decodeObject(element, path)
    val maxWordsPath = childPath(path, "maxWords")
    val maxWords = obj["maxWords"]?.let { value ->
        decodeInt(value, maxWordsPath).also {
            if (it <= 0) failManifest(maxWordsPath, "must be greater than 0")
        }
    }
    val whenConditions = obj["when"]?.let { value ->
        decodeVisibilityConditions(value, childPath(path, "when"), configKeys)
    }.orEmpty()
    return HotwordsSpec(
        whenConditions = whenConditions,
        maxWords = maxWords
    )
}

private fun decodeContextInputSpec(
    element: JsonElement,
    path: String,
    configKeys: Set<String>,
    capabilities: Set<ProviderCapability>
): ContextInputSpec {
    if (ProviderCapability.CONTEXT_PROMPT !in capabilities) {
        failManifest(path, "requires capability \"context_prompt\"")
    }
    val obj = decodeObject(element, path)
    val maxCharsPath = childPath(path, "maxChars")
    val maxChars = obj["maxChars"]?.let { value ->
        decodeInt(value, maxCharsPath).also {
            if (it <= 0) failManifest(maxCharsPath, "must be greater than 0")
        }
    }
    val whenConditions = obj["when"]?.let { value ->
        decodeVisibilityConditions(value, childPath(path, "when"), configKeys)
    }.orEmpty()
    return ContextInputSpec(
        whenConditions = whenConditions,
        maxChars = maxChars
    )
}

private fun decodeVisibilityConditions(
    element: JsonElement,
    path: String,
    allKeys: Set<String>
): List<VisibilityCondition> = if (element is JsonArray) {
    element.mapIndexed { index, condition ->
        decodeVisibilityCondition(condition, indexPath(path, index), allKeys)
    }
} else {
    listOf(decodeVisibilityCondition(element, path, allKeys))
}

private fun decodeVisibilityCondition(
    element: JsonElement,
    path: String,
    allKeys: Set<String>
): VisibilityCondition {
    val obj = decodeObject(element, path)
    val fieldPath = childPath(path, "field")
    val field = decodeString(obj.required("field", fieldPath), fieldPath)
    if (field !in allKeys) {
        failManifest(fieldPath, "must reference a key declared in configSchema")
    }
    val equals = obj["equals"]?.let {
        decodePrimitiveConfigValue(it, childPath(path, "equals"))
    }
    val notEquals = obj["notEquals"]?.let {
        decodePrimitiveConfigValue(it, childPath(path, "notEquals"))
    }
    val inValues = obj["in"]?.let { inElement ->
        val inPath = childPath(path, "in")
        decodeArray(inElement, inPath).mapIndexed { index, item ->
            decodePrimitiveConfigValue(item, indexPath(inPath, index))
        }
    }
    return VisibilityCondition(
        field = field,
        equals = equals,
        notEquals = notEquals,
        inValues = inValues,
        custom = obj["custom"]?.let { decodeBoolean(it, childPath(path, "custom")) }
    )
}

private fun decodeLocalizedText(
    element: JsonElement,
    path: String,
    requireVisible: Boolean
): LocalizedText {
    if (element === JsonNull) {
        failManifest(path, "must be a string or localized text object")
    }
    if (element is JsonPrimitive) {
        if (!element.isString) {
            failManifest(path, "must be a string or localized text object")
        }
        val value = element.content
        if (requireVisible && value.isBlank()) {
            failManifest(path, "must not be blank")
        }
        return LocalizedText(default = value)
    }
    val obj = element as? JsonObject
        ?: failManifest(path, "must be a string or localized text object")
    val defaultPath = childPath(path, "default")
    val default = decodeString(
        element = obj.required("default", defaultPath),
        path = defaultPath,
        allowBlank = !requireVisible
    )
    val translations = LinkedHashMap<String, String>()
    var translationIndex = 0
    for ((lang, value) in obj) {
        if (lang == "default") continue
        if (lang.isBlank()) {
            failManifest(path, "localized text language key must not be blank")
        }
        val translationPath = "$path.translations[$translationIndex]"
        translations[lang] = decodeString(value, translationPath, allowBlank = true)
        translationIndex++
    }
    return LocalizedText(default = default, translations = translations)
}

private fun decodeLocalizedReleaseNotes(
    element: JsonElement,
    path: String
): LocalizedText {
    val localized = decodeLocalizedText(element, path, requireVisible = true)
    val defaultPath = if (element is JsonObject) childPath(path, "default") else path
    validateReleaseNotesText(localized.default, defaultPath)
    localized.translations.forEach { (lang, value) ->
        validateReleaseNotesText(value, childPath(path, lang))
    }
    return localized
}

private fun validateReleaseNotesText(value: String, path: String) {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) {
        failManifest(path, "must not be blank")
    }
    if (trimmed.length > MAX_PLUGIN_RELEASE_NOTES_LENGTH) {
        failManifest(path, "must be at most $MAX_PLUGIN_RELEASE_NOTES_LENGTH characters")
    }
}

private fun decodeConfigValue(element: JsonElement, path: String): ConfigValue {
    if (element === JsonNull) {
        failManifest(path, "contains an unsupported value")
    }
    if (element is JsonPrimitive) {
        return decodePrimitiveConfigValue(element, path)
    }
    if (element is JsonArray) {
        return ConfigValue.StringListValue(
            element.mapIndexed { index, item ->
                decodeString(item, indexPath(path, index), allowBlank = true)
            }
        )
    }
    failManifest(path, "contains an unsupported value")
}

private fun decodePrimitiveConfigValue(element: JsonElement, path: String): ConfigValue {
    val primitive = requirePrimitive(element, path, "must be a string, number, or boolean")
    if (primitive.isString) {
        return ConfigValue.StringValue(primitive.content)
    }
    return when (primitive.content) {
        "true" -> ConfigValue.BooleanValue(true)
        "false" -> ConfigValue.BooleanValue(false)
        else -> decodeNumberConfigValue(primitive.content, path)
    }
}

private fun decodeNumberConfigValue(content: String, path: String): ConfigValue {
    content.toIntOrNull()?.let { return ConfigValue.IntValue(it) }
    val number = content.toDoubleOrNull()
        ?: failManifest(path, "contains an unsupported value")
    if (!number.isFinite()) {
        failManifest(path, "contains an unsupported value")
    }
    return ConfigValue.DecimalValue(number)
}

private val SHERPA_CLASS_NAME_REGEX = Regex("^[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+$")
private val SHERPA_VARIANT_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
private val SHERPA_SHA256_REGEX = Regex("^[0-9a-f]{64}$")
private val SAFE_ASSET_SEGMENT_REGEX = Regex("^[A-Za-z0-9._+-]+$")

private fun decodeLocalSherpa(
    element: JsonElement,
    path: String,
    configKeys: Set<String>
): LocalSherpaSpec {
    val obj = decodeObject(element, path)
    val family = decodeString(obj.required("family", childPath(path, "family")), childPath(path, "family"))

    val enginePath = childPath(path, "engine")
    val engine = obj["engine"]?.let { element ->
        val raw = decodeString(element, enginePath)
        LocalSherpaEngine.entries.firstOrNull { it.wireName == raw }
            ?: failManifest(enginePath, "must be \"offline_sherpa\" or \"x_asr_streaming\"")
    } ?: LocalSherpaEngine.OFFLINE_SHERPA
    val requiresOfflineFields = engine == LocalSherpaEngine.OFFLINE_SHERPA

    val classPath = childPath(path, "familyConfigClass")
    val familyConfigClass = if (obj.containsKey("familyConfigClass") || requiresOfflineFields) {
        decodeString(obj.required("familyConfigClass", classPath), classPath).also {
            if (!SHERPA_CLASS_NAME_REGEX.matches(it)) {
                failManifest(classPath, "must be a fully qualified Java class name")
            }
        }
    } else {
        ""
    }

    val propsPath = childPath(path, "modelConfigProperty")
    val modelConfigProperty = if (obj.containsKey("modelConfigProperty") || requiresOfflineFields) {
        decodeUniqueNonBlankStrings(
            element = obj.required("modelConfigProperty", propsPath),
            path = propsPath,
            label = "property name"
        ).also {
            if (it.isEmpty()) failManifest(propsPath, "must contain at least one property name")
        }
    } else {
        emptyList()
    }

    val storagePath = childPath(path, "storageRoot")
    val storageRoot = decodeString(obj.required("storageRoot", storagePath), storagePath)
    if (storageRoot == "." ||
        storageRoot == ".." ||
        storageRoot.any { it == '/' || it == '\\' || it == ':' }
    ) {
        failManifest(storagePath, "must be a single safe directory name")
    }
    validateSafePath(storageRoot, storagePath, allowDot = false)

    val variantConfigKey = obj["variantConfigKey"]?.let { decodeString(it, childPath(path, "variantConfigKey")) } ?: "variant"
    val supportsPseudoStreaming = obj["supportsPseudoStreaming"]?.let {
        decodeBoolean(it, childPath(path, "supportsPseudoStreaming"))
    } ?: false
    val supportsZipImport = obj["supportsZipImport"]?.let {
        decodeBoolean(it, childPath(path, "supportsZipImport"))
    } ?: true
    val missingModelMessage = obj["missingModelMessage"]?.let {
        decodeLocalizedText(it, childPath(path, "missingModelMessage"), requireVisible = true)
    }

    val legacyCleanupPathsPath = childPath(path, "legacyCleanupPaths")
    val legacyCleanupPaths = obj["legacyCleanupPaths"]?.let { element ->
        val seen = LinkedHashSet<String>()
        decodeArray(element, legacyCleanupPathsPath).mapIndexed { index, item ->
            val itemPath = indexPath(legacyCleanupPathsPath, index)
            val text = decodeString(item, itemPath)
            validateSafePath(text, itemPath, allowDot = false)
            if (!seen.add(text)) failManifest(itemPath, "must be unique")
            text
        }
    } ?: emptyList()

    val runtimeKeysPath = childPath(path, "runtimeConfigKeys")
    val runtimeKeysObj = obj["runtimeConfigKeys"]?.let { decodeObject(it, runtimeKeysPath) }
    val runtimeKeys = LocalSherpaRuntimeConfigKeys(
        numThreads = runtimeKeysObj.decodeRuntimeConfigKey("numThreads", childPath(runtimeKeysPath, "numThreads"), configKeys) ?: "numThreads",
        keepAliveMinutes = runtimeKeysObj.decodeRuntimeConfigKey("keepAliveMinutes", childPath(runtimeKeysPath, "keepAliveMinutes"), configKeys) ?: "keepAliveMinutes",
        preloadEnabled = runtimeKeysObj.decodeRuntimeConfigKey("preloadEnabled", childPath(runtimeKeysPath, "preloadEnabled"), configKeys) ?: "preloadEnabled",
        pseudoStream = runtimeKeysObj.decodeRuntimeConfigKey("pseudoStream", childPath(runtimeKeysPath, "pseudoStream"), configKeys) ?: "pseudoStream"
    )
    runtimeKeysObj?.keys?.forEach { key ->
        if (key !in setOf("numThreads", "keepAliveMinutes", "preloadEnabled", "pseudoStream")) {
            failManifest(childPath(runtimeKeysPath, key), "is not a supported runtime config key mapping")
        }
    }

    val finalizePath = childPath(path, "finalizeText")
    val finalizeText = obj["finalizeText"]?.let { element ->
        val finalizeObj = decodeObject(element, finalizePath)
        val itnKey = finalizeObj["chineseItnConfigKey"]?.let { raw ->
            val keyPath = childPath(finalizePath, "chineseItnConfigKey")
            val key = decodeString(raw, keyPath)
            if (key !in configKeys) {
                failManifest(keyPath, "must reference a key declared in configSchema ('$key')")
            }
            key
        }
        val offlinePunctuation = finalizeObj["offlinePunctuation"]?.let {
            decodeBoolean(it, childPath(finalizePath, "offlinePunctuation"))
        } ?: false
        LocalSherpaFinalizeText(
            chineseItnConfigKey = itnKey,
            offlinePunctuation = offlinePunctuation
        )
    } ?: LocalSherpaFinalizeText()

    val variantsPath = childPath(path, "variants")
    val variantsArray = decodeArray(obj.required("variants", variantsPath), variantsPath)
    if (variantsArray.isEmpty()) {
        failManifest(variantsPath, "must contain at least one variant")
    }
    val variantIds = LinkedHashSet<String>()
    val variantSlotSets = ArrayList<Set<String>>()
    val variants = variantsArray.mapIndexed { index, item ->
        val variantPath = indexPath(variantsPath, index)
        val variantObj = decodeObject(item, variantPath)
        val idPath = childPath(variantPath, "id")
        val id = decodeString(variantObj.required("id", idPath), idPath)
        if (!SHERPA_VARIANT_ID_REGEX.matches(id)) {
            failManifest(idPath, "must match the model variant id format")
        }
        if (!variantIds.add(id)) failManifest(idPath, "must be unique")
        val labelPath = childPath(variantPath, "label")
        val label = decodeLocalizedText(
            element = variantObj.required("label", labelPath),
            path = labelPath,
            requireVisible = true
        )
        val subDir = variantObj["subDir"]?.let { raw ->
            val subDirPath = childPath(variantPath, "subDir")
            val text = decodeString(raw, subDirPath)
            validateSafePath(text, subDirPath, allowDot = true)
            text
        } ?: id
        val legacySubDirsPath = childPath(variantPath, "legacySubDirs")
        val legacySubDirs = variantObj["legacySubDirs"]?.let { raw ->
            val seen = LinkedHashSet<String>()
            decodeArray(raw, legacySubDirsPath).mapIndexed { dirIndex, dirValue ->
                val dirPath = indexPath(legacySubDirsPath, dirIndex)
                val text = decodeString(dirValue, dirPath)
                validateSafePath(text, dirPath, allowDot = true)
                if (!seen.add(text)) failManifest(dirPath, "must be unique")
                text
            }
        } ?: emptyList()
        val urlPath = childPath(variantPath, "downloadUrl")
        val downloadUrl = decodeString(variantObj.required("downloadUrl", urlPath), urlPath)
        if (!downloadUrl.startsWith("http://") && !downloadUrl.startsWith("https://")) {
            failManifest(urlPath, "must be a valid http(s) URL")
        }
        val estimatedSizeMb = variantObj["estimatedSizeMb"]?.let {
            decodePositiveNumber(it, childPath(variantPath, "estimatedSizeMb"))
        }
        val extraSherpaFields = variantObj["extraSherpaFields"]?.let {
            decodeExtraSherpaFields(it, childPath(variantPath, "extraSherpaFields"))
        } ?: emptyMap()
        val filesPath = childPath(variantPath, "files")
        val filesArray = decodeArray(variantObj.required("files", filesPath), filesPath)
        if (filesArray.isEmpty()) failManifest(filesPath, "must contain at least one file rule")
        val slots = LinkedHashSet<String>()
        val files = filesArray.mapIndexed { fileIndex, fileElement ->
            val filePath = indexPath(filesPath, fileIndex)
            val fileObj = decodeObject(fileElement, filePath)
            val slotPath = childPath(filePath, "slot")
            val slot = decodeString(fileObj.required("slot", slotPath), slotPath)
            if (!slots.add(slot)) failManifest(slotPath, "must be unique within the variant")
            val fileNamePath = childPath(filePath, "fileName")
            val fileName = decodeString(fileObj.required("fileName", fileNamePath), fileNamePath)
            validateFileName(fileName, fileNamePath)
            val altFileNamesPath = childPath(filePath, "altFileNames")
            val altFileNames = fileObj["altFileNames"]?.let { raw ->
                val seen = LinkedHashSet<String>()
                decodeArray(raw, altFileNamesPath).mapIndexed { altIndex, nameElement ->
                    val namePath = indexPath(altFileNamesPath, altIndex)
                    val name = decodeString(nameElement, namePath)
                    validateFileName(name, namePath)
                    if (!seen.add(name)) failManifest(namePath, "must be unique")
                    name
                }
            } ?: emptyList()
            val sizeBytes = fileObj["sizeBytes"]?.let { raw ->
                val sizePath = childPath(filePath, "sizeBytes")
                decodeLong(raw, sizePath).also {
                    if (it <= 0L) failManifest(sizePath, "must be greater than 0")
                }
            }
            val minBytes = fileObj["minBytes"]?.let { raw ->
                val minPath = childPath(filePath, "minBytes")
                decodeLong(raw, minPath).also {
                    if (it <= 0L) failManifest(minPath, "must be greater than 0")
                }
            }
            val sha256 = fileObj["sha256"]?.let { raw ->
                val shaPath = childPath(filePath, "sha256")
                decodeString(raw, shaPath).also {
                    if (!SHERPA_SHA256_REGEX.matches(it)) {
                        failManifest(shaPath, "must be lowercase 64-character SHA-256 hex")
                    }
                }
            }
            if (sizeBytes == null && minBytes == null && sha256 == null) {
                failManifest(filePath, "must declare sizeBytes, minBytes, or sha256")
            }
            LocalModelFileRule(
                slot = slot,
                fileName = fileName,
                altFileNames = altFileNames,
                sizeBytes = sizeBytes,
                minBytes = minBytes,
                sha256 = sha256
            )
        }
        variantSlotSets += slots
        LocalModelVariantSpec(
            id = id,
            label = label,
            subDir = subDir,
            legacySubDirs = legacySubDirs,
            downloadUrl = downloadUrl,
            estimatedSizeMb = estimatedSizeMb,
            files = files,
            extraSherpaFields = extraSherpaFields
        )
    }

    val aliasesPath = childPath(path, "variantAliases")
    val variantAliases = obj["variantAliases"]?.let { raw ->
        val aliasesObj = decodeObject(raw, aliasesPath)
        aliasesObj.mapValues { (alias, targetElement) ->
            val aliasPath = childPath(aliasesPath, alias)
            if (alias.isBlank()) failManifest(aliasesPath, "alias keys must not be blank")
            val target = decodeString(targetElement, aliasPath)
            if (target !in variantIds) {
                failManifest(aliasPath, "must reference a declared variant id ('$target')")
            }
            target
        }
    } ?: emptyMap()

    val bindingsPath = childPath(path, "bindings")
    val bindings = if (obj.containsKey("bindings") || requiresOfflineFields) {
        decodeArray(obj.required("bindings", bindingsPath), bindingsPath).mapIndexed { index, item ->
            val bindingPath = indexPath(bindingsPath, index)
            val bindingObj = decodeObject(item, bindingPath)
            val targetPath = childPath(bindingPath, "target")
            val targetRaw = decodeString(bindingObj.required("target", targetPath), targetPath)
            val target = SherpaFieldTarget.entries.firstOrNull { it.wireName == targetRaw }
                ?: failManifest(targetPath, "is not a supported sherpa field target")
            val fieldsPath = childPath(bindingPath, "fields")
            val fields = decodeUniqueNonBlankStrings(
                element = bindingObj.required("fields", fieldsPath),
                path = fieldsPath,
                label = "field name"
            )
            if (fields.isEmpty()) failManifest(fieldsPath, "must contain at least one field name")
            val sourcePath = childPath(bindingPath, "source")
            val sourceObj = decodeObject(bindingObj.required("source", sourcePath), sourcePath)
            val kindPath = childPath(sourcePath, "kind")
            val kind = decodeString(sourceObj.required("kind", kindPath), kindPath)
            fun requireSlotExists(slot: String, slotPath: String) {
                if (variantSlotSets.any { slot !in it }) {
                    failManifest(
                        slotPath,
                        "references file slot '$slot' missing from one or more variants"
                    )
                }
            }
            val source = when (kind) {
                "file" -> {
                    val slotPath = childPath(sourcePath, "slot")
                    val slot = decodeString(sourceObj.required("slot", slotPath), slotPath)
                    requireSlotExists(slot, slotPath)
                    LocalSherpaBindingSource.File(slot)
                }
                "dir" -> {
                    val slot = sourceObj["slot"]?.let { raw ->
                        val slotPath = childPath(sourcePath, "slot")
                        decodeString(raw, slotPath).also { requireSlotExists(it, slotPath) }
                    }
                    val relativePath = sourceObj["relativePath"]?.let { raw ->
                        val relPath = childPath(sourcePath, "relativePath")
                        val text = decodeString(raw, relPath)
                        validateSafePath(text, relPath, allowDot = true)
                        text
                    }
                    LocalSherpaBindingSource.Dir(relativePath = relativePath, slot = slot)
                }
                "config" -> {
                    val keyPath = childPath(sourcePath, "key")
                    val key = decodeString(sourceObj.required("key", keyPath), keyPath)
                    if (key !in configKeys) {
                        failManifest(keyPath, "must reference a key declared in configSchema ('$key')")
                    }
                    LocalSherpaBindingSource.Config(key)
                }
                "const" -> {
                    val valuePath = childPath(sourcePath, "value")
                    val valueElement = sourceObj.required("value", valuePath)
                    val value = decodePrimitiveConfigValue(valueElement, valuePath)
                    LocalSherpaBindingSource.Const(value)
                }
                "hotwords" -> LocalSherpaBindingSource.Hotwords
                else -> failManifest(kindPath, "is not a supported sherpa binding source kind")
            }
            val cast = bindingObj["cast"]?.let { raw ->
                val castPath = childPath(bindingPath, "cast")
                val rawCast = decodeString(raw, castPath)
                SherpaValueCast.entries.firstOrNull { it.wireName == rawCast }
                    ?: failManifest(castPath, "is not a supported cast")
            }
            val omitIfBlank = bindingObj["omitIfBlank"]?.let {
                decodeBoolean(it, childPath(bindingPath, "omitIfBlank"))
            } ?: false
            LocalSherpaBinding(
                target = target,
                fields = fields,
                source = source,
                cast = cast,
                omitIfBlank = omitIfBlank
            )
        }
    } else {
        emptyList()
    }

    return LocalSherpaSpec(
        family = family,
        familyConfigClass = familyConfigClass,
        modelConfigProperty = modelConfigProperty,
        storageRoot = storageRoot,
        legacyCleanupPaths = legacyCleanupPaths,
        variantConfigKey = variantConfigKey,
        runtimeConfigKeys = runtimeKeys,
        variantAliases = variantAliases,
        supportsPseudoStreaming = supportsPseudoStreaming,
        supportsZipImport = supportsZipImport,
        bindings = bindings,
        variants = variants,
        missingModelMessage = missingModelMessage,
        finalizeText = finalizeText,
        engine = engine
    )
}

private fun JsonObject?.decodeRuntimeConfigKey(
    key: String,
    path: String,
    configKeys: Set<String>
): String? {
    val raw = this?.get(key) ?: return null
    val configKey = decodeString(raw, path)
    if (configKey !in configKeys) {
        failManifest(path, "must reference a key declared in configSchema ('$configKey')")
    }
    return configKey
}

private fun decodeUniqueNonBlankStrings(
    element: JsonElement,
    path: String,
    label: String
): List<String> {
    val seen = LinkedHashSet<String>()
    return decodeArray(element, path).mapIndexed { index, item ->
        val itemPath = indexPath(path, index)
        val text = decodeString(item, itemPath)
        if (!seen.add(text)) failManifest(itemPath, "must be a unique $label")
        text
    }
}

private fun validateSafePath(text: String, path: String, allowDot: Boolean) {
    if (allowDot && text == ".") return
    if (
        text.startsWith("/") ||
        text.contains('\\') ||
        text.contains(':') ||
        text.any { it.code < 0x20 }
    ) {
        failManifest(path, "must be a safe relative path")
    }
    val parts = text.split('/')
    if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
        failManifest(path, "must be a safe relative path")
    }
    if (parts.any { !SAFE_ASSET_SEGMENT_REGEX.matches(it) }) {
        failManifest(path, "contains unsupported path characters")
    }
}

private fun validateFileName(text: String, path: String) {
    if (text == "." || text == ".." || text.contains('/') || text.contains('\\')) {
        failManifest(path, "must be a file name without path separators")
    }
}

private fun decodeExtraSherpaFields(element: JsonElement, path: String): Map<String, ConfigValue> {
    val obj = decodeObject(element, path)
    val result = LinkedHashMap<String, ConfigValue>()
    obj.forEach { (key, item) ->
        if (key.isBlank()) failManifest(path, "field names must not be blank")
        val valuePath = childPath(path, key)
        val primitive = requirePrimitive(item, valuePath, "must be a string, number, or boolean")
        result[key] = decodePrimitiveConfigValue(primitive, valuePath)
    }
    return result
}

private fun decodePositiveNumber(element: JsonElement, path: String): Double {
    val primitive = requirePrimitive(element, path, "must be a positive number")
    if (primitive.isString) failManifest(path, "must be a positive number")
    val value = primitive.content.toDoubleOrNull() ?: failManifest(path, "must be a positive number")
    if (!value.isFinite() || value <= 0.0) failManifest(path, "must be a positive number")
    return value
}

private fun decodeLong(element: JsonElement, path: String): Long {
    val primitive = requirePrimitive(element, path, "must be an integer")
    if (primitive.isString) failManifest(path, "must be an integer")
    val number = primitive.content.toDoubleOrNull() ?: failManifest(path, "must be an integer")
    if (!number.isFinite()) failManifest(path, "must be an integer")
    if (number % 1.0 != 0.0) failManifest(path, "must be an integer")
    if (number < Long.MIN_VALUE.toDouble() || number > Long.MAX_VALUE.toDouble()) {
        failManifest(path, "must be an integer")
    }
    return number.toLong()
}

private fun validateCapabilityExports(
    manifest: AsrPluginManifest,
    hasRecognize: Boolean,
    hasCreateStreamSession: Boolean,
    hasSyncHotwords: Boolean
) {
    if (manifest.runtime == AsrPluginRuntime.LOCAL_SHERPA) {
        if (hasRecognize || hasCreateStreamSession) {
            throw AsrPluginManifestException(
                code = AsrPluginManifestError.CAPABILITY_MISMATCH,
                message = "local_sherpa plugins must not export recognize or createStreamSession",
                fieldPath = "manifest.capabilities"
            )
        }
        return
    }
    val declaresBatch = ProviderCapability.BATCH in manifest.capabilities
    if (declaresBatch != hasRecognize) {
        val detail = if (declaresBatch) {
            "declares 'batch' but module.exports.recognize is not a function"
        } else {
            "does not declare 'batch' but module.exports.recognize is a function"
        }
        throw AsrPluginManifestException(
            code = AsrPluginManifestError.CAPABILITY_MISMATCH,
            message = detail,
            fieldPath = "manifest.capabilities"
        )
    }
    val declaresStreaming = ProviderCapability.STREAMING in manifest.capabilities
    if (declaresStreaming != hasCreateStreamSession) {
        val detail = if (declaresStreaming) {
            "declares 'streaming' but module.exports.createStreamSession is not a function"
        } else {
            "does not declare 'streaming' but module.exports.createStreamSession is a function"
        }
        throw AsrPluginManifestException(
            code = AsrPluginManifestError.CAPABILITY_MISMATCH,
            message = detail,
            fieldPath = "manifest.capabilities"
        )
    }
    if (!hasRecognize && !hasCreateStreamSession) {
        throw AsrPluginManifestException(
            code = AsrPluginManifestError.CAPABILITY_MISMATCH,
            message = "module.exports must provide recognize or createStreamSession",
            fieldPath = "manifest.capabilities"
        )
    }
    if (manifest.hotwordSync != null && !hasSyncHotwords) {
        throw AsrPluginManifestException(
            code = AsrPluginManifestError.CAPABILITY_MISMATCH,
            message = "declares hotwordSync but module.exports.syncHotwords is not a function",
            fieldPath = "manifest.hotwordSync"
        )
    }
}

private fun JsonObject.required(key: String, path: String): JsonElement = this[key] ?: failManifest(path, "is required")

private fun decodeObject(element: JsonElement, path: String): JsonObject {
    if (element === JsonNull) {
        failManifest(path, "must be a JSON object")
    }
    return element as? JsonObject ?: failManifest(path, "must be a JSON object")
}

private fun decodeArray(element: JsonElement, path: String): JsonArray {
    if (element === JsonNull) {
        failManifest(path, "must be a JSON array")
    }
    return element as? JsonArray ?: failManifest(path, "must be a JSON array")
}

private fun decodeString(
    element: JsonElement,
    path: String,
    allowBlank: Boolean = false
): String {
    val primitive = requirePrimitive(element, path, "must be a string")
    if (!primitive.isString) {
        failManifest(path, "must be a string")
    }
    val value = primitive.content
    if (!allowBlank && value.isBlank()) {
        failManifest(path, "must not be blank")
    }
    return value
}

private fun decodeBoolean(element: JsonElement, path: String): Boolean {
    val primitive = requirePrimitive(element, path, "must be a boolean")
    if (primitive.isString) {
        failManifest(path, "must be a boolean")
    }
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> failManifest(path, "must be a boolean")
    }
}

private fun decodeInt(element: JsonElement, path: String): Int {
    val primitive = requirePrimitive(element, path, "must be an integer")
    if (primitive.isString) {
        failManifest(path, "must be an integer")
    }
    val number = primitive.content.toDoubleOrNull()
        ?: failManifest(path, "must be an integer")
    if (!number.isFinite()) {
        failManifest(path, "must be an integer")
    }
    if (number < Int.MIN_VALUE.toDouble() || number > Int.MAX_VALUE.toDouble()) {
        failManifest(path, "must be a 32-bit integer")
    }
    if (number % 1.0 != 0.0) {
        failManifest(path, "must be an integer")
    }
    return number.toInt()
}

private fun requirePrimitive(element: JsonElement, path: String, message: String): JsonPrimitive {
    if (element === JsonNull) {
        failManifest(path, message)
    }
    return element as? JsonPrimitive ?: failManifest(path, message)
}

private fun failManifest(path: String, message: String): Nothing = throw AsrPluginManifestException(
    code = AsrPluginManifestError.INVALID_MANIFEST,
    message = message,
    fieldPath = path
)

private fun childPath(parent: String, child: String): String = if (parent.isEmpty()) child else "$parent.$child"

private fun indexPath(parent: String, index: Int): String = "$parent[$index]"

private val MANIFEST_EXTRACTION_SCRIPT = """
    await (async () => {
        const jsonStringify = JSON.stringify;
        const objectKeys = Object.keys;
        const objectCreate = Object.create;
        const arrayIsArray = Array.isArray;
        const getPrototypeOf = Object.getPrototypeOf;
        const getOwnPropertyDescriptor = Object.getOwnPropertyDescriptor;
        const objectPrototype = Object.prototype;
        const arrayPrototype = Array.prototype;

        function isPlainObject(value) {
            if (value === null || typeof value !== "object") return false;
            const proto = getPrototypeOf(value);
            return proto === objectPrototype || proto === null;
        }

        function validateJsonValue(value, seen) {
            if (value === null) return true;
            const type = typeof value;
            if (type === "string" || type === "boolean") return true;
            if (type === "number") return value === value && value !== Infinity && value !== -Infinity;
            if (type !== "object") return false;
            if (typeof value.toJSON === "function") return false;
            const seenCount = seen.length;
            for (let i = 0; i < seenCount; i++) {
                if (seen[i] === value) return false;
            }
            seen[seenCount] = value;
            let ok = true;
            if (arrayIsArray(value)) {
                if (getPrototypeOf(value) !== arrayPrototype) {
                    ok = false;
                } else {
                    for (let i = 0; ok && i < value.length; i++) {
                        const descriptor = getOwnPropertyDescriptor(value, i);
                        if (descriptor === undefined || !("value" in descriptor)) {
                            ok = false;
                        } else if (!validateJsonValue(descriptor.value, seen)) {
                            ok = false;
                        }
                    }
                }
            } else if (isPlainObject(value)) {
                const keys = objectKeys(value);
                for (let i = 0; ok && i < keys.length; i++) {
                    const descriptor = getOwnPropertyDescriptor(value, keys[i]);
                    if (descriptor === undefined || !("value" in descriptor)) {
                        ok = false;
                    } else if (!validateJsonValue(descriptor.value, seen)) {
                        ok = false;
                    }
                }
            } else {
                ok = false;
            }
            seen.length = seenCount;
            return ok;
        }

        ${ASR_PLUGIN_EXPORT_LOAD_SNIPPET}
        const exported = __bibiExported;

        let error = null;
        let manifest = null;
        let hasRecognize = false;
        let hasCreateStreamSession = false;
        let hasSyncHotwords = false;
        if (exported === null || (typeof exported !== "object" && typeof exported !== "function")) {
            error = "INVALID_EXPORT";
        } else {
            hasRecognize = typeof exported.recognize === "function";
            hasCreateStreamSession = typeof exported.createStreamSession === "function";
            hasSyncHotwords = typeof exported.syncHotwords === "function";
            const candidate = exported.manifest;
            if (candidate === undefined) {
                error = "MISSING_MANIFEST";
            } else if (
                candidate === null ||
                typeof candidate !== "object" ||
                arrayIsArray(candidate) ||
                !isPlainObject(candidate)
            ) {
                error = "INVALID_MANIFEST_TYPE";
            } else if (!validateJsonValue(candidate, [])) {
                error = "MANIFEST_NOT_JSON";
            } else {
                manifest = candidate;
            }
        }

        const envelope = objectCreate(null);
        envelope.error = error;
        envelope.manifest = manifest;
        envelope.hasRecognize = hasRecognize;
        envelope.hasCreateStreamSession = hasCreateStreamSession;
        envelope.hasSyncHotwords = hasSyncHotwords;
        return jsonStringify(envelope);
    })()
""".trimIndent()
