// SDK v1 AsrSessionContext model and builder for one ASR plugin session snapshot.
package com.brycewg.asrkb.asr.plugin

import com.brycewg.asrkb.asr.provider.AsrContextSegment
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderSessionContext
import com.brycewg.asrkb.asr.provider.asDecimalOrNull
import com.brycewg.asrkb.asr.provider.normalizeConstrainedConfigValues
import com.brycewg.asrkb.store.LegacyProviderConfigFields
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class AsrSessionHotword(
    val word: String,
    val weight: Int? = null
)

internal data class AsrSessionContext(
    val sessionId: String,
    val providerId: String,
    val config: Map<String, Any?>,
    val isBackup: Boolean,
    val language: String?,
    val hotwords: List<AsrSessionHotword>,
    val precompiledHotwordId: String?,
    val contextPrompt: String?,
    val contextSegments: List<AsrContextSegment> = emptyList(),
    val voiceEditSourceText: String?,
    val appLocale: String
)

/**
 * Builds the immutable SDK context passed to `resolveMode`, `resolveAudioSpec`, `prepare`, and
 * `recognize`.
 *
 * [savedConfigValues] are the user's persisted raw profile values. Schema defaults fill fields the
 * profile has not set, legacy migration-only keys are excluded, and a request-scoped model override
 * replaces model-role fields (or a schema field literally named `model` when no model role exists).
 * The same raw profile map must be passed separately to the host bridge so endpoint authorization
 * and secret access never rely on defaults or request overrides.
 */
internal fun buildAsrPluginEffectiveConfig(
    manifest: AsrPluginManifest,
    savedConfigValues: Map<String, ConfigValue>,
    modelOverride: String? = null
): Map<String, Any?> {
    val modelFields = resolveModelFieldKeys(manifest.configSchema)
    val normalizedModelOverride = modelOverride?.trim()?.takeIf { it.isNotEmpty() }
    val effectiveValues = LinkedHashMap<String, ConfigValue>()
    for (field in manifest.configSchema) {
        if (LegacyProviderConfigFields.isMigrationOnlyField(field.key)) continue
        val saved = savedConfigValues[field.key]
        val effective = if (field.key in modelFields) {
            normalizedModelOverride?.let { ConfigValue.StringValue(it) }
                ?: saved.takeUnless { it is ConfigValue.StringValue && it.value.isBlank() }
                ?: field.defaultValue
        } else {
            saved ?: field.defaultValue
        }
        if (field.type == ConfigFieldType.SLIDER) {
            val decimal = effective.asDecimalOrNull() ?: field.defaultValue.asDecimalOrNull()
            if (decimal != null) effectiveValues[field.key] = ConfigValue.DecimalValue(decimal)
        } else if (effective != null) {
            effectiveValues[field.key] = effective
        }
    }
    return normalizeConstrainedConfigValues(manifest.configSchema, effectiveValues)
        .mapValues { (_, value) -> value.toPluginJsValue() }
}

internal fun buildAsrSessionContext(
    manifest: AsrPluginManifest,
    savedConfigValues: Map<String, ConfigValue>,
    modelOverride: String? = null,
    session: ProviderSessionContext = ProviderSessionContext(),
    voiceEditSourceText: String? = null
): AsrSessionContext {
    val config = buildAsrPluginEffectiveConfig(
        manifest = manifest,
        savedConfigValues = savedConfigValues,
        modelOverride = modelOverride
    )
    return AsrSessionContext(
        sessionId = session.sessionId.ifBlank { UUID.randomUUID().toString() },
        providerId = manifest.id.value,
        config = config,
        isBackup = session.isBackup,
        language = session.language?.trim()?.takeIf { it.isNotEmpty() },
        hotwords = session.hotwords.map { AsrSessionHotword(word = it.word, weight = it.weight) },
        precompiledHotwordId = session.precompiledHotwordId?.trim()?.takeIf { it.isNotEmpty() },
        contextPrompt = session.contextPrompt?.takeIf { it.isNotBlank() },
        contextSegments = session.contextSegments.filter { it.text.isNotBlank() },
        voiceEditSourceText = voiceEditSourceText?.takeIf { it.isNotBlank() },
        appLocale = session.appLocale.ifBlank { "default" }
    )
}

internal fun ConfigValue.toPluginJsValue(): Any? = when (this) {
    is ConfigValue.StringValue -> value
    is ConfigValue.IntValue -> value
    is ConfigValue.DecimalValue -> value
    is ConfigValue.BooleanValue -> value
    is ConfigValue.StringListValue -> value
}

internal fun AsrSessionContext.toPluginJsJson(): String = buildJsonObject {
    put("sessionId", sessionId)
    put("providerId", providerId)
    put("config", config.toPluginJsJsonElement())
    put("isBackup", isBackup)
    language?.let { put("language", it) }
    put(
        "hotwords",
        buildJsonArray {
            hotwords.forEach { hotword ->
                add(
                    buildJsonObject {
                        put("word", hotword.word)
                        hotword.weight?.let { put("weight", it) }
                    }
                )
            }
        }
    )
    precompiledHotwordId?.let { put("precompiledHotwordId", it) }
    contextPrompt?.let { put("contextPrompt", it) }
    if (contextSegments.isNotEmpty()) {
        put(
            "contextSegments",
            buildJsonArray {
                contextSegments.forEach { segment ->
                    add(
                        buildJsonObject {
                            put("kind", segment.kind.wireName)
                            put("text", segment.text)
                        }
                    )
                }
            }
        )
    }
    voiceEditSourceText?.let { put("voiceEditSourceText", it) }
    put("appLocale", appLocale)
}.toString()

private fun resolveModelFieldKeys(schema: List<ConfigFieldSpec>): Set<String> {
    val roleModelKeys = schema.asSequence()
        .filter { !LegacyProviderConfigFields.isMigrationOnlyField(it.key) }
        .filter { it.role == ConfigFieldRole.MODEL }
        .map { it.key }
        .toSet()
    if (roleModelKeys.isNotEmpty()) return roleModelKeys
    return schema.asSequence()
        .filter { !LegacyProviderConfigFields.isMigrationOnlyField(it.key) }
        .map { it.key }
        .filter { it == "model" }
        .toSet()
}

internal fun Map<String, Any?>.toPluginJsJsonElement(): JsonElement = buildJsonObject {
    forEach { (key, value) -> put(key, value.toPluginJsJsonElement()) }
}

private fun Any?.toPluginJsJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Int -> JsonPrimitive(this)
    is Long -> JsonPrimitive(this)
    is Float -> JsonPrimitive(this)
    is Double -> JsonPrimitive(this)
    is List<*> -> JsonArray(map { it.toPluginJsJsonElement() })
    else -> JsonPrimitive(toString())
}
