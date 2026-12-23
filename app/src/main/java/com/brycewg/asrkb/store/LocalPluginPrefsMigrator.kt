// Migrates legacy local ASR SharedPreferences and backup fields into ProviderConfigStore.
package com.brycewg.asrkb.store

import android.content.Context
import com.brycewg.asrkb.asr.AsrVendorRegistry
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderConfigProfile
import com.brycewg.asrkb.asr.provider.ProviderConfigProfiles
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import java.io.IOException
import org.json.JSONObject

internal object LocalPluginPrefsMigrator {
    // v2 adds X-ASR local plugin config/selection migration for installs that already ran v1.
    private const val MIGRATION_STEP = "local_plugin_prefs_v2"

    private enum class FieldKind {
        VARIANT,
        STRING,
        INT,
        BOOLEAN,
        KEEP_ALIVE
    }

    private data class FieldSpec(
        val configKey: String,
        val legacyKey: String,
        val kind: FieldKind,
        val defaultValue: Any
    )

    private data class ProviderSpec(
        val providerId: ProviderId,
        val fields: List<FieldSpec>,
        val variantAliases: Map<String, String> = emptyMap()
    )

    private val funAsrAliases = mapOf(
        "funasr-mlt-nano-int8" to "mlt-int8",
        "mlt-nano-int8" to "mlt-int8",
        "nano-full" to "nano-int8"
    )
    private val qwenAliases = mapOf(
        "0.6b" to "qwen3-0.6b-int8",
        "0.6b-int8" to "qwen3-0.6b-int8",
        "1.7b" to "qwen3-1.7b-int8",
        "1.7b-int8" to "qwen3-1.7b-int8",
        "qwen3-0.6b" to "qwen3-0.6b-int8",
        "qwen3-1.7b" to "qwen3-1.7b-int8"
    )
    private val parakeetAliases = mapOf(
        "v2" to "0.6b-v2-int8",
        "v2-int8" to "0.6b-v2-int8"
    )

    private val specs: List<ProviderSpec> = listOf(
        ProviderSpec(
            providerId = ProviderId.SENSEVOICE,
            fields = listOf(
                FieldSpec("variant", KEY_SV_MODEL_VARIANT, FieldKind.VARIANT, "small-int8"),
                FieldSpec("language", KEY_SV_LANGUAGE, FieldKind.STRING, "auto"),
                FieldSpec("numThreads", KEY_SV_NUM_THREADS, FieldKind.INT, 2),
                FieldSpec("useItn", KEY_SV_USE_ITN, FieldKind.BOOLEAN, true),
                FieldSpec("preloadEnabled", KEY_SV_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_SV_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1),
                FieldSpec("pseudoStream", KEY_SV_PSEUDO_STREAM_ENABLED, FieldKind.BOOLEAN, false)
            )
        ),
        ProviderSpec(
            providerId = ProviderId.FUNASR_NANO,
            fields = listOf(
                FieldSpec("variant", KEY_FN_MODEL_VARIANT, FieldKind.VARIANT, "nano-int8"),
                FieldSpec("language", KEY_FN_LANGUAGE, FieldKind.STRING, ""),
                FieldSpec("numThreads", KEY_FN_NUM_THREADS, FieldKind.INT, 4),
                FieldSpec("useItn", KEY_FN_USE_ITN, FieldKind.BOOLEAN, true),
                FieldSpec("preloadEnabled", KEY_FN_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_FN_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1),
                FieldSpec("userPrompt", KEY_FN_USER_PROMPT, FieldKind.STRING, "语音转写：")
            ),
            variantAliases = funAsrAliases
        ),
        ProviderSpec(
            providerId = ProviderId.QWEN3_ASR,
            fields = listOf(
                FieldSpec("variant", KEY_QW_MODEL_VARIANT, FieldKind.VARIANT, "qwen3-0.6b-int8"),
                FieldSpec("numThreads", KEY_QW_NUM_THREADS, FieldKind.INT, 3),
                FieldSpec("useItn", KEY_QW_USE_ITN, FieldKind.BOOLEAN, true),
                FieldSpec("preloadEnabled", KEY_QW_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_QW_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1)
            ),
            variantAliases = qwenAliases
        ),
        ProviderSpec(
            providerId = ProviderId.PARAKEET,
            fields = listOf(
                FieldSpec("variant", KEY_PK_MODEL_VARIANT, FieldKind.VARIANT, "0.6b-v3-int8"),
                FieldSpec("numThreads", KEY_PK_NUM_THREADS, FieldKind.INT, 3),
                FieldSpec("preloadEnabled", KEY_PK_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_PK_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1)
            ),
            variantAliases = parakeetAliases
        ),
        ProviderSpec(
            providerId = ProviderId.GIGA_AM,
            fields = listOf(
                FieldSpec("variant", KEY_GIGA_AM_MODEL_VARIANT, FieldKind.VARIANT, "giga-v3"),
                FieldSpec("numThreads", KEY_GIGA_AM_NUM_THREADS, FieldKind.INT, 3),
                FieldSpec("preloadEnabled", KEY_GIGA_AM_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_GIGA_AM_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1)
            )
        ),
        ProviderSpec(
            providerId = ProviderId.FIRERED_ASR,
            fields = listOf(
                FieldSpec("variant", KEY_FR_MODEL_VARIANT, FieldKind.VARIANT, "ctc-int8"),
                FieldSpec("numThreads", KEY_FR_NUM_THREADS, FieldKind.INT, 2),
                FieldSpec("preloadEnabled", KEY_FR_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_FR_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1),
                FieldSpec("useItn", KEY_FR_USE_ITN, FieldKind.BOOLEAN, true),
                FieldSpec("pseudoStream", KEY_FR_PSEUDO_STREAM_ENABLED, FieldKind.BOOLEAN, false)
            )
        ),
        ProviderSpec(
            providerId = ProviderId.X_ASR,
            fields = listOf(
                FieldSpec("variant", KEY_X_ASR_MODEL_VARIANT, FieldKind.VARIANT, "x-asr-480ms"),
                FieldSpec("numThreads", KEY_X_ASR_NUM_THREADS, FieldKind.INT, 2),
                FieldSpec("preloadEnabled", KEY_X_ASR_PRELOAD_ENABLED, FieldKind.BOOLEAN, true),
                FieldSpec("keepAliveMinutes", KEY_X_ASR_KEEP_ALIVE_MINUTES, FieldKind.KEEP_ALIVE, -1),
                FieldSpec("useItn", KEY_X_ASR_USE_ITN, FieldKind.BOOLEAN, true)
            )
        )
    )

    private val localProviderIds = specs.mapTo(linkedSetOf()) { it.providerId }

    data class MigrationResult(
        val writtenProviderIds: Set<ProviderId>,
        val primaryProviderId: ProviderId?,
        val backupProviderId: ProviderId?
    )

    fun hasPendingMigrations(prefs: Prefs): Boolean = MIGRATION_STEP !in prefs.providerConfigMigratedSteps()

    fun convert(prefs: Prefs): Map<ProviderId, ProviderConfigProfiles> {
        val source = PrefsSource(prefs)
        return buildConfigs(source) { spec -> spec.fields.any { source.has(it.legacyKey) } }
    }

    fun migrateIfNeeded(
        prefs: Prefs,
        store: ProviderConfigStore = ProviderConfigStore(prefs.appContext)
    ): MigrationResult = ProviderConfigStore.withStoreLock {
        if (!hasPendingMigrations(prefs)) {
            return@withStoreLock MigrationResult(emptySet(), null, null)
        }
        val source = PrefsSource(prefs)
        val written = linkedSetOf<ProviderId>()
        specs.forEach { spec ->
            if (spec.fields.none { source.has(it.legacyKey) }) return@forEach
            if (store.read(spec.providerId) != null) return@forEach
            store.write(spec.providerId, singleProfile(buildValues(spec, source)))
            written += spec.providerId
        }

        val legacyPrimary = resolveLocalLegacySelection(prefs, KEY_ASR_VENDOR)
        val legacyBackup = resolveLocalLegacySelection(prefs, KEY_BACKUP_ASR_VENDOR)
        val primaryToCommit = if (!prefs.hasExplicitPrimaryProviderId() && legacyPrimary != null) {
            legacyPrimary
        } else {
            null
        }
        val backupToCommit = if (!prefs.hasExplicitBackupProviderId() && legacyBackup != null) {
            legacyBackup
        } else {
            null
        }
        val completedSteps = prefs.providerConfigMigratedSteps() + MIGRATION_STEP
        if (!prefs.commitProviderConfigMigration(
                primaryProviderId = primaryToCommit,
                backupProviderId = backupToCommit,
                markDone = false,
                migratedSteps = completedSteps
            )
        ) {
            throw IOException("Failed to persist local plugin prefs migration state")
        }
        MigrationResult(
            writtenProviderIds = written,
            primaryProviderId = primaryToCommit,
            backupProviderId = backupToCommit
        )
    }

    fun mergeLegacyBackup(
        backup: JSONObject,
        prefs: Prefs,
        store: ProviderConfigStore = ProviderConfigStore(prefs.appContext),
        excludedProviderIds: Set<ProviderId> = emptySet()
    ): Set<ProviderId> = ProviderConfigStore.withStoreLock {
        val backupSource = JsonSource(backup)
        val prefsSource = PrefsSource(prefs)
        val combined = OverlaySource(primary = backupSource, fallback = prefsSource)
        val written = linkedSetOf<ProviderId>()
        specs.forEach { spec ->
            if (spec.providerId in excludedProviderIds) return@forEach
            if (spec.fields.none { backupSource.has(it.legacyKey) }) return@forEach
            if (store.read(spec.providerId) != null) return@forEach
            store.write(spec.providerId, singleProfile(buildValues(spec, combined)))
            written += spec.providerId
        }
        written
    }

    /** Normalizes alias/legacy values when reading local plugin configs from backups. */
    fun normalizeConfigValues(
        providerId: ProviderId,
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue> {
        val spec = specs.firstOrNull { it.providerId == providerId } ?: return values
        val variantField = spec.fields.firstOrNull { it.kind == FieldKind.VARIANT } ?: return values
        val value = values[variantField.configKey] as? ConfigValue.StringValue ?: return values
        val normalized = normalizeVariant(spec, value.value)
        if (normalized == value.value) return values
        return values + (variantField.configKey to ConfigValue.StringValue(normalized))
    }

    private fun buildConfigs(
        source: ValueSource,
        include: (ProviderSpec) -> Boolean
    ): Map<ProviderId, ProviderConfigProfiles> = buildMap {
        specs.forEach { spec ->
            if (!include(spec)) return@forEach
            put(spec.providerId, singleProfile(buildValues(spec, source)))
        }
    }

    private fun buildValues(spec: ProviderSpec, source: ValueSource): Map<String, ConfigValue> = buildMap {
        spec.fields.forEach { field ->
            val value = when (field.kind) {
                FieldKind.VARIANT -> {
                    val raw = source.string(field.legacyKey, field.defaultValue as String)
                    ConfigValue.StringValue(normalizeVariant(spec, raw))
                }

                FieldKind.STRING -> {
                    val raw = source.string(field.legacyKey, field.defaultValue as String)
                    ConfigValue.StringValue(raw.trim())
                }

                FieldKind.INT -> {
                    val raw = source.int(field.legacyKey, field.defaultValue as Int)
                    ConfigValue.IntValue(raw.coerceIn(1, 8))
                }

                FieldKind.BOOLEAN -> {
                    val raw = source.boolean(field.legacyKey, field.defaultValue as Boolean)
                    ConfigValue.BooleanValue(raw)
                }

                FieldKind.KEEP_ALIVE -> {
                    val raw = source.int(field.legacyKey, field.defaultValue as Int)
                    ConfigValue.StringValue(raw.toString())
                }
            }
            put(field.configKey, value)
        }
    }

    private fun normalizeVariant(spec: ProviderSpec, raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return spec.fields.first { it.kind == FieldKind.VARIANT }.defaultValue as String
        val normalized = trimmed.lowercase()
        when (spec.providerId) {
            ProviderId.FUNASR_NANO -> {
                if (normalized.contains("mlt")) return "mlt-int8"
                return spec.variantAliases[normalized] ?: "nano-int8"
            }

            ProviderId.QWEN3_ASR -> return spec.variantAliases[normalized]
                ?: if (normalized.contains("1.7b")) "qwen3-1.7b-int8" else "qwen3-0.6b-int8"

            ProviderId.PARAKEET -> return spec.variantAliases[normalized]
                ?: if (normalized.contains("v2")) "0.6b-v2-int8" else "0.6b-v3-int8"

            ProviderId.SENSEVOICE -> return if (normalized == "small-full") "small-full" else "small-int8"

            ProviderId.GIGA_AM -> return "giga-v3"

            ProviderId.FIRERED_ASR -> return "ctc-int8"

            ProviderId.X_ASR -> return "x-asr-480ms"

            else -> Unit
        }
        return spec.variantAliases[normalized] ?: trimmed
    }

    private fun resolveLocalLegacySelection(prefs: Prefs, key: String): ProviderId? {
        val sp = prefs.appContext.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)
        val raw = sp.getString(key, null)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val vendor = AsrVendorRegistry.vendorFromIdOrNull(raw) ?: return null
        val providerId = LegacyVendorIdMapper.providerIdFor(vendor)
        return providerId.takeIf { it in localProviderIds }
    }

    private fun singleProfile(values: Map<String, ConfigValue>): ProviderConfigProfiles = ProviderConfigProfiles(
        activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID,
        profiles = listOf(
            ProviderConfigProfile(
                id = ProviderConfigStore.DEFAULT_PROFILE_ID,
                name = ProviderConfigStore.DEFAULT_PROFILE_ID,
                values = values
            )
        )
    )

    private interface ValueSource {
        fun has(key: String): Boolean
        fun string(key: String, default: String): String
        fun boolean(key: String, default: Boolean): Boolean
        fun int(key: String, default: Int): Int
    }

    private class PrefsSource(private val prefs: Prefs) : ValueSource {
        private val sp = prefs.appContext.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)

        override fun has(key: String): Boolean = sp.contains(key)

        override fun string(key: String, default: String): String = prefs.getPrefString(key, default)

        override fun boolean(key: String, default: Boolean): Boolean = prefs.getPrefBoolean(key, default)

        override fun int(key: String, default: Int): Int = when (val raw = sp.all[key]) {
            null -> default
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull() ?: default
            else -> default
        }
    }

    private class JsonSource(private val json: JSONObject) : ValueSource {
        override fun has(key: String): Boolean = json.has(key) && !json.isNull(key)

        override fun string(key: String, default: String): String = if (has(key)) json.optString(key, default) else default

        override fun boolean(key: String, default: Boolean): Boolean = if (has(key)) json.optBoolean(key, default) else default

        override fun int(key: String, default: Int): Int {
            if (!has(key)) return default
            return when (val raw = json.opt(key)) {
                is Number -> raw.toInt()
                is String -> raw.trim().toIntOrNull() ?: default
                else -> default
            }
        }
    }

    private class OverlaySource(
        private val primary: ValueSource,
        private val fallback: ValueSource
    ) : ValueSource {
        override fun has(key: String): Boolean = primary.has(key) || fallback.has(key)

        override fun string(key: String, default: String): String = if (primary.has(key)) primary.string(key, default) else fallback.string(key, default)

        override fun boolean(key: String, default: Boolean): Boolean = if (primary.has(key)) primary.boolean(key, default) else fallback.boolean(key, default)

        override fun int(key: String, default: Int): Int = if (primary.has(key)) primary.int(key, default) else fallback.int(key, default)
    }
}
