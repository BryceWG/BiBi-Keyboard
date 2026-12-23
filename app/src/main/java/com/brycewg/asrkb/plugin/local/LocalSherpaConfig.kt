// Config/default/variant helpers shared by the generic local_sherpa runtime.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.LocalModelVariantSpec
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.asDecimalOrNull

internal data class LocalSherpaRuntimeParams(
    val variant: LocalModelVariantSpec,
    val effectiveValues: Map<String, ConfigValue>,
    val numThreads: Int,
    val keepAliveMinutes: Int,
    val preloadEnabled: Boolean,
    val pseudoStreamEnabled: Boolean,
    val chineseItnEnabled: Boolean
) {
    val keepAliveMs: Long
        get() = if (keepAliveMinutes <= 0) 0L else keepAliveMinutes.toLong() * 60_000L

    val alwaysKeep: Boolean
        get() = keepAliveMinutes < 0
}

internal object LocalSherpaConfig {
    private const val TAG = "LocalSherpaConfig"

    fun loadActiveValues(context: Context, providerId: ProviderId): Map<String, ConfigValue> = try {
        ProviderConfigStore(context.applicationContext ?: context)
            .readActiveValues(providerId)
            ?.toMap()
            ?: emptyMap()
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to read active config for $providerId", t)
        emptyMap()
    }

    fun mergeDefaults(
        schema: List<ConfigFieldSpec>,
        savedValues: Map<String, ConfigValue>
    ): Map<String, ConfigValue> = buildMap {
        for (field in schema) {
            val value = savedValues[field.key] ?: field.defaultValue ?: continue
            if (field.type == ConfigFieldType.SLIDER) {
                val decimal = value.asDecimalOrNull()
                if (decimal != null) {
                    put(field.key, ConfigValue.DecimalValue(decimal))
                    continue
                }
            }
            put(field.key, value)
        }
    }

    fun runtimeParams(
        manifest: AsrPluginManifest,
        spec: LocalSherpaSpec,
        savedValues: Map<String, ConfigValue>
    ): LocalSherpaRuntimeParams {
        val keys = spec.runtimeConfigKeys
        val effective = mergeDefaults(manifest.configSchema, savedValues)
        val schemaByKey = manifest.configSchema.associateBy { it.key }

        val numThreads = parseInt(effective[keys.numThreads])
            ?.coerceIn(1, 8)
            ?: 2
        val keepAliveMinutes = parseKeepAliveMinutes(effective[keys.keepAliveMinutes])
        val preloadEnabled = parseBoolean(effective[keys.preloadEnabled]) ?: true
        val pseudoStreamEnabled = parseBoolean(effective[keys.pseudoStream]) ?: false
        val itnKey = spec.finalizeText.chineseItnConfigKey
        val chineseItnEnabled = if (itnKey != null) {
            parseBoolean(effective[itnKey])
                ?: parseBoolean(schemaByKey[itnKey]?.defaultValue)
                ?: false
        } else {
            false
        }
        return LocalSherpaRuntimeParams(
            variant = resolveVariant(spec, savedValues),
            effectiveValues = effective,
            numThreads = numThreads,
            keepAliveMinutes = keepAliveMinutes,
            preloadEnabled = preloadEnabled,
            pseudoStreamEnabled = pseudoStreamEnabled,
            chineseItnEnabled = chineseItnEnabled
        )
    }

    fun resolveVariant(spec: LocalSherpaSpec, rawValues: Map<String, ConfigValue>): LocalModelVariantSpec {
        val raw = configString(rawValues[spec.variantConfigKey])?.trim().orEmpty()
        val normalized = raw.lowercase()
        val aliasTarget = if (normalized.isEmpty()) {
            null
        } else {
            spec.variantAliases.entries.firstOrNull { (alias, _) ->
                alias.trim().lowercase() == normalized
            }?.value
        }
        val target = (aliasTarget ?: raw).trim()
        if (target.isNotEmpty()) {
            spec.variants.firstOrNull { it.id.equals(target, ignoreCase = true) }?.let { return it }
        }
        return spec.variants.first()
    }

    fun configString(value: ConfigValue?): String? = when (value) {
        is ConfigValue.StringValue -> value.value
        is ConfigValue.IntValue -> value.value.toString()
        is ConfigValue.DecimalValue -> value.value.toString()
        is ConfigValue.BooleanValue -> value.value.toString()
        is ConfigValue.StringListValue -> value.value.joinToString(",")
        null -> null
    }

    fun configInt(value: ConfigValue?): Int? = parseInt(value)

    fun configBoolean(value: ConfigValue?): Boolean? = parseBoolean(value)

    fun parseInt(value: ConfigValue?): Int? = when (value) {
        is ConfigValue.IntValue -> value.value
        is ConfigValue.DecimalValue -> value.value.takeIf { it.isFinite() }?.toInt()
        is ConfigValue.StringValue -> value.value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()
        is ConfigValue.BooleanValue -> if (value.value) 1 else 0
        is ConfigValue.StringListValue -> null
        null -> null
    }

    fun parseBoolean(value: ConfigValue?): Boolean? = when (value) {
        is ConfigValue.BooleanValue -> value.value
        is ConfigValue.IntValue -> value.value != 0
        is ConfigValue.DecimalValue -> value.value != 0.0
        is ConfigValue.StringValue -> when (value.value.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off", "" -> false
            else -> null
        }
        is ConfigValue.StringListValue -> null
        null -> null
    }

    fun parseKeepAliveMinutes(value: ConfigValue?): Int = when (value) {
        is ConfigValue.StringValue -> value.value.trim().toIntOrNull()
        is ConfigValue.IntValue -> value.value
        is ConfigValue.DecimalValue -> value.value.takeIf { it.isFinite() }?.toInt()
        is ConfigValue.BooleanValue -> if (value.value) -1 else 0
        is ConfigValue.StringListValue -> null
        null -> null
    } ?: -1

    fun toPlainValue(value: ConfigValue): Any? = when (value) {
        is ConfigValue.StringValue -> value.value
        is ConfigValue.IntValue -> value.value
        is ConfigValue.DecimalValue -> value.value
        is ConfigValue.BooleanValue -> value.value
        is ConfigValue.StringListValue -> value.value
    }

    fun buildConfigSummary(
        manifest: AsrPluginManifest,
        spec: LocalSherpaSpec,
        params: LocalSherpaRuntimeParams
    ): String {
        val parts = mutableListOf(
            "engine=local",
            "provider=cpu",
            "variant=${params.variant.id}",
            "threads=${params.numThreads}",
            "keepAliveMinutes=${params.keepAliveMinutes}"
        )
        for (field in manifest.configSchema) {
            if (field.role == ConfigFieldRole.CREDENTIAL) continue
            if (field.type == ConfigFieldType.SECRET || field.type == ConfigFieldType.SECRET_LIST) continue
            val value = params.effectiveValues[field.key] ?: continue
            val key = field.key
            if (key == spec.runtimeConfigKeys.numThreads ||
                key == spec.runtimeConfigKeys.keepAliveMinutes
            ) {
                continue
            }
            if (spec.runtimeConfigKeys.pseudoStream == key) {
                parts += "pseudoStream=${parseBoolean(value) ?: false}"
                continue
            }
            if (spec.runtimeConfigKeys.preloadEnabled == key) continue
            if (key.contains("prompt", ignoreCase = true)) {
                parts += "promptChars=${configString(value)?.length ?: 0}"
                continue
            }
            if (field.type == ConfigFieldType.TEXT || field.type == ConfigFieldType.SELECT) {
                parts += "$key=${configString(value)?.replace('\n', ' ')?.take(64).orEmpty()}"
            } else if (field.type == ConfigFieldType.SWITCH) {
                parts += "$key=${parseBoolean(value) ?: false}"
            } else {
                parts += "$key=${configString(value).orEmpty()}"
            }
        }
        return parts.joinToString("; ")
    }

    fun configFingerprint(
        spec: LocalSherpaSpec,
        params: LocalSherpaRuntimeParams,
        hotwords: String = ""
    ): String = buildString {
        append(spec.storageRoot)
        append("|variant=")
        append(params.variant.id)
        append("|params=")
        params.effectiveValues.toSortedMap().forEach { (key, value) ->
            append(key)
            append('=')
            append(configString(value).orEmpty())
            append(';')
        }
        append("|hotwords=")
        append(hotwords.length)
        append(':')
        append(hotwords.hashCode())
    }
}
