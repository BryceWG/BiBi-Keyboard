/**
 * 设置备份中 providerConfigs 的导入导出与字段分类合并。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import com.brycewg.asrkb.BuildConfig
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigProfile
import com.brycewg.asrkb.asr.provider.ProviderConfigProfiles
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import org.json.JSONObject

internal object ProviderConfigBackup {
    private const val KEY_PROVIDER_CONFIGS = "providerConfigs"

    private val supportedProviders = listOf(
        ProviderId.OPENAI,
        ProviderId.STEP_AUDIO,
        ProviderId.GEMINI,
        ProviderId.SILICONFLOW,
        ProviderId.ZHIPU,
        ProviderId.OPENROUTER,
        ProviderId.COHERE,
        ProviderId.DEEPSEEK,
        ProviderId.MIMO,
        ProviderId.SONIOX,
        ProviderId.ELEVENLABS,
        ProviderId.TENCENT,
        ProviderId.DASHSCOPE,
        ProviderId.VOLC,
        ProviderId.SENSEVOICE,
        ProviderId.FUNASR_NANO,
        ProviderId.QWEN3_ASR,
        ProviderId.PARAKEET,
        ProviderId.GIGA_AM,
        ProviderId.FIRERED_ASR,
        ProviderId.X_ASR
    )

    private val supportedProviderSet = supportedProviders.toSet()

    private data class FieldPolicy(
        val allowedFields: Set<String>,
        val promptFields: Set<String>,
        val fieldTypes: Map<String, LegacyFieldType>
    )

    private val promptFields: Map<ProviderId, Set<String>> = mapOf(
        ProviderId.OPENAI to setOf(LegacyProviderConfigFields.OpenAi.PROMPT),
        ProviderId.GEMINI to setOf(LegacyProviderConfigFields.Gemini.PROMPT),
        ProviderId.SILICONFLOW to setOf(LegacyProviderConfigFields.SiliconFlow.OMNI_PROMPT),
        ProviderId.ZHIPU to setOf(LegacyProviderConfigFields.Zhipu.PROMPT),
        ProviderId.MIMO to setOf(LegacyProviderConfigFields.MiMo.PROMPT),
        ProviderId.DASHSCOPE to setOf(LegacyProviderConfigFields.DashScope.PROMPT, "smoothPrompt"),
        ProviderId.FUNASR_NANO to setOf("userPrompt")
    )

    private val exportableFields: Map<ProviderId, Set<String>> = mapOf(
        ProviderId.OPENAI to legacyFieldKeys(LegacyProviderConfigFields.OpenAi.fields),
        ProviderId.STEP_AUDIO to legacyFieldKeys(
            LegacyProviderConfigFields.StepAudio.fields,
            *LegacyProviderConfigFields.StepAudio.apiKeyFieldKeys.toTypedArray()
        ),
        ProviderId.GEMINI to legacyFieldKeys(
            LegacyProviderConfigFields.Gemini.fields,
            LegacyProviderConfigFields.Gemini.MODEL
        ),
        ProviderId.SILICONFLOW to legacyFieldKeys(LegacyProviderConfigFields.SiliconFlow.fields),
        ProviderId.ZHIPU to legacyFieldKeys(
            LegacyProviderConfigFields.Zhipu.fields,
            LegacyProviderConfigFields.Zhipu.MODEL
        ),
        ProviderId.OPENROUTER to legacyFieldKeys(LegacyProviderConfigFields.OpenRouter.fields),
        ProviderId.COHERE to legacyFieldKeys(LegacyProviderConfigFields.Cohere.fields),
        ProviderId.DEEPSEEK to legacyFieldKeys(LegacyProviderConfigFields.DeepSeek.fields),
        ProviderId.MIMO to legacyFieldKeys(
            LegacyProviderConfigFields.MiMo.fields,
            *LegacyProviderConfigFields.MiMo.apiKeyFieldKeys.toTypedArray()
        ),
        ProviderId.SONIOX to legacyFieldKeys(LegacyProviderConfigFields.Soniox.fields),
        ProviderId.ELEVENLABS to legacyFieldKeys(LegacyProviderConfigFields.ElevenLabs.fields),
        ProviderId.TENCENT to legacyFieldKeys(LegacyProviderConfigFields.Tencent.fields),
        ProviderId.DASHSCOPE to legacyFieldKeys(
            LegacyProviderConfigFields.DashScope.fields,
            "polishMode",
            "smoothPrompt"
        ),
        ProviderId.VOLC to legacyFieldKeys(
            LegacyProviderConfigFields.Volc.fields,
            "delay",
            "recognitionScenario",
            "smartMode",
            "noiseSuppression",
            "enableAccelerateText"
        ),
        ProviderId.SENSEVOICE to setOf(
            "variant",
            "language",
            "numThreads",
            "useItn",
            "preloadEnabled",
            "keepAliveMinutes",
            "pseudoStream"
        ),
        ProviderId.FUNASR_NANO to setOf(
            "variant",
            "language",
            "numThreads",
            "useItn",
            "preloadEnabled",
            "keepAliveMinutes",
            "userPrompt"
        ),
        ProviderId.QWEN3_ASR to setOf(
            "variant",
            "numThreads",
            "useItn",
            "preloadEnabled",
            "keepAliveMinutes"
        ),
        ProviderId.PARAKEET to setOf(
            "variant",
            "numThreads",
            "preloadEnabled",
            "keepAliveMinutes"
        ),
        ProviderId.GIGA_AM to setOf(
            "variant",
            "numThreads",
            "preloadEnabled",
            "keepAliveMinutes"
        ),
        ProviderId.FIRERED_ASR to setOf(
            "variant",
            "numThreads",
            "useItn",
            "preloadEnabled",
            "keepAliveMinutes",
            "pseudoStream"
        ),
        ProviderId.X_ASR to setOf(
            "variant",
            "numThreads",
            "preloadEnabled",
            "keepAliveMinutes",
            "useItn"
        )
    )

    private val fieldTypes: Map<ProviderId, Map<String, LegacyFieldType>> = mapOf(
        ProviderId.OPENAI to fieldTypeMap(LegacyProviderConfigFields.OpenAi.fields),
        ProviderId.STEP_AUDIO to fieldTypeMap(
            LegacyProviderConfigFields.StepAudio.fields,
            LegacyProviderConfigFields.StepAudio.LEGACY_CONFIG_API_KEY to LegacyFieldType.STRING,
            LegacyProviderConfigFields.StepAudio.LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON to LegacyFieldType.STRING,
            *LegacyProviderConfigFields.StepAudio.apiKeyFieldKeys.map { it to LegacyFieldType.STRING }.toTypedArray()
        ),
        ProviderId.GEMINI to fieldTypeMap(
            LegacyProviderConfigFields.Gemini.fields,
            LegacyProviderConfigFields.Gemini.MODEL to LegacyFieldType.STRING
        ),
        ProviderId.SILICONFLOW to fieldTypeMap(LegacyProviderConfigFields.SiliconFlow.fields),
        ProviderId.ZHIPU to fieldTypeMap(
            LegacyProviderConfigFields.Zhipu.fields,
            LegacyProviderConfigFields.Zhipu.MODEL to LegacyFieldType.STRING
        ),
        ProviderId.OPENROUTER to fieldTypeMap(LegacyProviderConfigFields.OpenRouter.fields),
        ProviderId.COHERE to fieldTypeMap(LegacyProviderConfigFields.Cohere.fields),
        ProviderId.DEEPSEEK to fieldTypeMap(LegacyProviderConfigFields.DeepSeek.fields),
        ProviderId.MIMO to fieldTypeMap(
            LegacyProviderConfigFields.MiMo.fields,
            LegacyProviderConfigFields.MiMo.LEGACY_CONFIG_API_KEY to LegacyFieldType.STRING,
            LegacyProviderConfigFields.MiMo.LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON to LegacyFieldType.STRING,
            *LegacyProviderConfigFields.MiMo.apiKeyFieldKeys.map { it to LegacyFieldType.STRING }.toTypedArray()
        ),
        ProviderId.SONIOX to fieldTypeMap(LegacyProviderConfigFields.Soniox.fields),
        ProviderId.ELEVENLABS to fieldTypeMap(LegacyProviderConfigFields.ElevenLabs.fields),
        ProviderId.TENCENT to fieldTypeMap(LegacyProviderConfigFields.Tencent.fields),
        ProviderId.DASHSCOPE to fieldTypeMap(
            LegacyProviderConfigFields.DashScope.fields,
            "polishMode" to LegacyFieldType.STRING,
            "smoothPrompt" to LegacyFieldType.STRING
        ),
        ProviderId.VOLC to fieldTypeMap(
            LegacyProviderConfigFields.Volc.fields,
            "delay" to LegacyFieldType.STRING,
            "recognitionScenario" to LegacyFieldType.STRING,
            "smartMode" to LegacyFieldType.BOOLEAN,
            "noiseSuppression" to LegacyFieldType.BOOLEAN,
            "enableAccelerateText" to LegacyFieldType.BOOLEAN
        ),
        ProviderId.SENSEVOICE to localPluginFieldTypes(
            "useItn",
            "preloadEnabled",
            "pseudoStream"
        ),
        ProviderId.FUNASR_NANO to localPluginFieldTypes("useItn", "preloadEnabled"),
        ProviderId.QWEN3_ASR to localPluginFieldTypes("useItn", "preloadEnabled"),
        ProviderId.PARAKEET to localPluginFieldTypes("preloadEnabled"),
        ProviderId.GIGA_AM to localPluginFieldTypes("preloadEnabled"),
        ProviderId.FIRERED_ASR to localPluginFieldTypes("useItn", "preloadEnabled", "pseudoStream"),
        ProviderId.X_ASR to localPluginFieldTypes("useItn", "preloadEnabled")
    )

    private fun localPluginFieldTypes(
        vararg booleanKeys: String
    ): Map<String, LegacyFieldType> = buildMap {
        put("variant", LegacyFieldType.STRING)
        put("language", LegacyFieldType.STRING)
        put("userPrompt", LegacyFieldType.STRING)
        put("keepAliveMinutes", LegacyFieldType.STRING)
        put("numThreads", LegacyFieldType.INT)
        booleanKeys.forEach { put(it, LegacyFieldType.BOOLEAN) }
    }

    private fun fieldTypeMap(
        fields: List<LegacyFieldSpec>,
        vararg extras: Pair<String, LegacyFieldType>
    ): Map<String, LegacyFieldType> = buildMap {
        fields.forEach { put(it.key, it.type) }
        extras.forEach { (key, type) -> put(key, type) }
    }

    private fun legacyFieldKeys(fields: List<LegacyFieldSpec>, vararg extraKeys: String): Set<String> = buildSet {
        fields.forEach { add(it.key) }
        addAll(extraKeys)
    }

    data class ImportedSelection(
        val primaryProviderId: ProviderId?,
        val backupSpecified: Boolean,
        val backupProviderId: ProviderId?
    )

    data class ImportEntry(
        val providerId: ProviderId,
        val config: ProviderConfigProfiles
    )

    data class ImportPlan(
        val excludedProviderIds: Set<ProviderId>,
        val entries: List<ImportEntry>,
        val selection: ImportedSelection
    )

    fun parseImportPlan(backup: JSONObject, store: ProviderConfigStore): ImportPlan {
        val selection = parseImportedSelection(backup)
        if (!backup.has(KEY_PROVIDER_CONFIGS) || backup.isNull(KEY_PROVIDER_CONFIGS)) {
            return ImportPlan(emptySet(), emptyList(), selection)
        }
        val payload = backup.optJSONObject(KEY_PROVIDER_CONFIGS)
            ?: throw IllegalArgumentException("providerConfigs must be a JSON object")
        val entries = ArrayList<ImportEntry>()
        val excluded = linkedSetOf<ProviderId>()
        val providerIds = linkedSetOf<ProviderId>()
        providerIds.addAll(supportedProviders)
        val payloadKeys = payload.keys()
        while (payloadKeys.hasNext()) {
            val rawKey = payloadKeys.next()
            val providerId = runCatching { ProviderId(rawKey) }.getOrNull() ?: continue
            if (providerId !in providerIds && isRegisteredJsUserProvider(providerId)) {
                providerIds += providerId
            }
        }
        providerIds.forEach { providerId ->
            if (!payload.has(providerId.value) || payload.isNull(providerId.value)) return@forEach
            val policy = resolveFieldPolicy(providerId) ?: return@forEach
            val entry = payload.optJSONObject(providerId.value)
                ?: throw IllegalArgumentException("Provider config '${providerId.value}' must be a JSON object")
            val decoded = store.decodeConfig(providerId, entry.toString())
            val normalized = normalizeProviderConfig(providerId, decoded)
            validateFieldTypes(providerId, normalized, policy.fieldTypes)
            val filtered = filterConfig(
                providerId = providerId,
                normalizedConfig = normalized,
                policy = policy,
                includePrompts = true,
                includeServices = true
            )
            excluded += providerId
            if (filtered != null) entries += ImportEntry(providerId, filtered)
        }
        return ImportPlan(excludedProviderIds = excluded, entries = entries, selection = selection)
    }

    fun exportToJson(prefs: Prefs, output: JSONObject, sections: Set<BackupSection>) {
        val includePrompts = BackupSection.Prompts in sections
        val includeServices = BackupSection.Services in sections
        if (!includePrompts && !includeServices) return
        val exported = ProviderConfigStore.withStoreLock {
            val store = ProviderConfigStore(prefs.appContext)
            var fallbackConfigs: Map<ProviderId, ProviderConfigProfiles>? = null
            fun currentConfig(providerId: ProviderId): ProviderConfigProfiles? = store.read(providerId) ?: run {
                val fallback = fallbackConfigs ?: (
                    LegacyProviderConfigMigrator.convert(prefs).configs +
                        LocalPluginPrefsMigrator.convert(prefs)
                    ).also {
                    fallbackConfigs = it
                }
                fallback[providerId]
            }
            val providerIds = linkedSetOf<ProviderId>()
            providerIds.addAll(supportedProviders)
            store.listStoredProviderIds()
                .filter { it !in supportedProviderSet && isRegisteredJsUserProvider(it) }
                .forEach { providerIds += it }
            val payload = JSONObject()
            providerIds.forEach { providerId ->
                val policy = resolveFieldPolicy(providerId) ?: return@forEach
                val config = currentConfig(providerId) ?: return@forEach
                val normalized = normalizeProviderConfig(providerId, config)
                val filtered = filterConfig(
                    providerId = providerId,
                    normalizedConfig = normalized,
                    policy = policy,
                    includePrompts = includePrompts,
                    includeServices = includeServices
                ) ?: return@forEach
                payload.put(providerId.value, JSONObject(store.encodeConfig(filtered)))
            }
            if (payload.length() == 0) null else payload
        } ?: return
        output.put(KEY_PROVIDER_CONFIGS, exported)
    }

    internal fun readCurrentActiveValues(prefs: Prefs, providerId: ProviderId): Map<String, ConfigValue>? {
        val store = ProviderConfigStore(prefs.appContext)
        return LegacyProviderConfigMigrator.currentConfigProfiles(prefs, store, providerId)
            ?.activeProfile
            ?.values
    }

    fun applyImportPlan(
        plan: ImportPlan,
        prefs: Prefs,
        store: ProviderConfigStore
    ): Set<ProviderId> {
        val written = linkedSetOf<ProviderId>()
        var fallbackConfigs: Map<ProviderId, ProviderConfigProfiles>? = null
        plan.entries.forEach { entry ->
            val providerId = entry.providerId
            val incoming = entry.config
            val existing = store.read(providerId) ?: run {
                val fallback = fallbackConfigs ?: (
                    LegacyProviderConfigMigrator.buildLocalMergeBaseConfigs(prefs) +
                        LocalPluginPrefsMigrator.convert(prefs)
                    ).also {
                    fallbackConfigs = it
                }
                fallback[providerId]
            }
            val merged = if (isPromptOnly(providerId, incoming)) {
                mergePromptOnly(providerId, existing, incoming)
            } else {
                mergeConfig(providerId, existing, incoming)
            }
            val normalized = normalizeProviderConfig(providerId, merged)
            store.write(providerId, normalized)
            written += providerId
        }
        return written
    }

    private fun parseImportedSelection(backup: JSONObject): ImportedSelection {
        val primaryRaw = parseImportedStringField(backup, KEY_PRIMARY_PROVIDER_ID)
        val primaryProviderId = if (primaryRaw == null) {
            null
        } else {
            if (primaryRaw.isEmpty()) throw IllegalArgumentException("Invalid primary provider id")
            parseProviderIdOrNull(primaryRaw) ?: throw IllegalArgumentException("Invalid primary provider id")
        }
        val backupRaw = parseImportedStringField(backup, KEY_BACKUP_PROVIDER_ID)
        val backupSpecified = backupRaw != null
        val backupProviderId = if (backupRaw.isNullOrEmpty()) {
            null
        } else {
            parseProviderIdOrNull(backupRaw) ?: throw IllegalArgumentException("Invalid backup provider id")
        }
        return ImportedSelection(primaryProviderId, backupSpecified, backupProviderId)
    }

    private fun parseImportedStringField(backup: JSONObject, key: String): String? {
        if (!backup.has(key) || backup.isNull(key)) return null
        val raw = backup.opt(key)
        require(raw is String) { "Field '$key' must be a string" }
        return raw.trim()
    }

    private fun filterConfig(
        providerId: ProviderId,
        normalizedConfig: ProviderConfigProfiles,
        policy: FieldPolicy,
        includePrompts: Boolean,
        includeServices: Boolean
    ): ProviderConfigProfiles? {
        var hasValue = false
        val profiles = normalizedConfig.profiles.map { profile ->
            val values = linkedMapOf<String, ConfigValue>()
            profile.values.forEach { (key, value) ->
                if (key !in policy.allowedFields) return@forEach
                val isPrompt = key in policy.promptFields
                if ((isPrompt && !includePrompts) || (!isPrompt && !includeServices)) return@forEach
                values[key] = sanitizeValue(providerId, key, value)
                hasValue = true
            }
            profile.copy(values = values)
        }
        if (!hasValue) return null
        return normalizedConfig.copy(profiles = profiles)
    }

    private fun validateFieldTypes(
        providerId: ProviderId,
        config: ProviderConfigProfiles,
        types: Map<String, LegacyFieldType>
    ) {
        if (types.isEmpty()) return
        config.profiles.forEach { profile ->
            profile.values.forEach { (key, value) ->
                val expectedType = types[key] ?: return@forEach
                val valid = when (expectedType) {
                    LegacyFieldType.STRING -> value is ConfigValue.StringValue
                    LegacyFieldType.FLOAT ->
                        value is ConfigValue.StringValue ||
                            value is ConfigValue.IntValue ||
                            value is ConfigValue.DecimalValue
                    LegacyFieldType.INT ->
                        value is ConfigValue.IntValue ||
                            value is ConfigValue.DecimalValue
                    LegacyFieldType.BOOLEAN -> value is ConfigValue.BooleanValue
                    LegacyFieldType.STRING_LIST -> value is ConfigValue.StringListValue
                }
                require(valid) { "Provider config field '$key' has unexpected type: ${providerId.value}/${profile.id}" }
            }
        }
    }

    private fun normalizeProviderConfig(
        providerId: ProviderId,
        config: ProviderConfigProfiles
    ): ProviderConfigProfiles = when (providerId) {
        ProviderId.MIMO -> normalizeMiMoConfig(config)
        ProviderId.STEP_AUDIO -> normalizeStepAudioConfig(config)
        ProviderId.OPENAI -> normalizeOpenAiConfig(config)
        ProviderId.GEMINI -> normalizeGeminiConfig(config)
        ProviderId.TENCENT -> normalizeTencentConfig(config)
        ProviderId.DASHSCOPE -> normalizeDashScopeConfig(config)
        ProviderId.VOLC -> normalizeVolcConfig(config)
        ProviderId.SENSEVOICE,
        ProviderId.FUNASR_NANO,
        ProviderId.QWEN3_ASR,
        ProviderId.PARAKEET,
        ProviderId.GIGA_AM,
        ProviderId.FIRERED_ASR,
        ProviderId.X_ASR -> normalizeLocalPluginConfig(providerId, config)
        else -> config
    }

    private fun resolveFieldPolicy(providerId: ProviderId): FieldPolicy? {
        val descriptor = AsrProviderRegistry.descriptorFor(providerId)
        if (descriptor?.source == ProviderSource.JS_USER) {
            val fields = descriptor.configSchemaFields()
                .filter { it.type != ConfigFieldType.ACTION_LINK }
            if (fields.isNotEmpty()) {
                return FieldPolicy(
                    allowedFields = fields.mapTo(linkedSetOf()) { it.key },
                    promptFields = fields
                        .filter { it.role == ConfigFieldRole.PROMPT }
                        .mapTo(linkedSetOf()) { it.key },
                    fieldTypes = fields.associate { it.key to legacyFieldType(it.type) }
                )
            }
        }
        val allowed = exportableFields[providerId] ?: return null
        return FieldPolicy(
            allowedFields = allowed,
            promptFields = promptFields[providerId].orEmpty(),
            fieldTypes = fieldTypes[providerId].orEmpty()
        )
    }

    private fun isRegisteredJsUserProvider(providerId: ProviderId): Boolean {
        val descriptor = AsrProviderRegistry.descriptorFor(providerId) ?: return false
        return descriptor.source == ProviderSource.JS_USER &&
            descriptor.configSchemaFields().any { it.type != ConfigFieldType.ACTION_LINK }
    }

    private fun ProviderDescriptor.configSchemaFields(): List<ConfigFieldSpec> = when (val ui = configUi) {
        is ProviderConfigUi.Schema -> ui.fields
        is ProviderConfigUi.LocalSherpaSchema -> ui.fields
        is ProviderConfigUi.NativeScreen -> emptyList()
    }

    private fun legacyFieldType(type: ConfigFieldType): LegacyFieldType = when (type) {
        ConfigFieldType.TEXT,
        ConfigFieldType.SECRET,
        ConfigFieldType.SELECT,
        ConfigFieldType.ACTION_LINK -> LegacyFieldType.STRING

        ConfigFieldType.SECRET_LIST,
        ConfigFieldType.MULTI_SELECT -> LegacyFieldType.STRING_LIST

        ConfigFieldType.SWITCH -> LegacyFieldType.BOOLEAN

        ConfigFieldType.INT,
        ConfigFieldType.SLIDER -> LegacyFieldType.INT
    }

    private fun promptFieldsFor(providerId: ProviderId): Set<String> = resolveFieldPolicy(providerId)?.promptFields.orEmpty()

    private fun normalizeMiMoConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalizedValues = LegacyProviderConfigMigrator.normalizeMiMoLegacyPresetKeyFields(profile.values)
            if (normalizedValues == null) profile else profile.copy(values = normalizedValues)
        }
    )

    private fun normalizeLocalPluginConfig(
        providerId: ProviderId,
        config: ProviderConfigProfiles
    ): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = LocalPluginPrefsMigrator.normalizeConfigValues(providerId, profile.values)
            if (normalized == profile.values) profile else profile.copy(values = normalized)
        }
    )

    private fun normalizeStepAudioConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalizedValues = LegacyProviderConfigMigrator.normalizeStepAudioProfileValues(profile.values)
            if (normalizedValues == null) profile else profile.copy(values = normalizedValues)
        }
    )

    private fun normalizeOpenAiConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = LegacyProviderConfigMigrator.normalizeOpenAiConfig(config)

    private fun normalizeGeminiConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = LegacyProviderConfigMigrator.normalizeGeminiConfig(config)

    private fun normalizeTencentConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = LegacyProviderConfigMigrator.normalizeTencentConfig(config)

    private fun normalizeDashScopeConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = LegacyProviderConfigMigrator.normalizeDashScopeConfig(config)

    private fun normalizeVolcConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = LegacyProviderConfigMigrator.normalizeVolcConfig(config)

    private fun sanitizeValue(providerId: ProviderId, key: String, value: ConfigValue): ConfigValue {
        if (providerId == ProviderId.SILICONFLOW &&
            key == LegacyProviderConfigFields.SiliconFlow.API_KEY &&
            value is ConfigValue.StringValue
        ) {
            val builtinKey = BuildConfig.SF_FREE_API_KEY
            if (builtinKey.isNotBlank() && value.value.trim() == builtinKey) {
                return ConfigValue.StringValue("")
            }
        }
        return value
    }

    private fun isPromptOnly(providerId: ProviderId, config: ProviderConfigProfiles): Boolean {
        val promptSet = promptFieldsFor(providerId)
        var hasPrompt = false
        var hasNonPrompt = false
        config.profiles.forEach { profile ->
            profile.values.keys.forEach { key ->
                if (key in promptSet) {
                    hasPrompt = true
                } else {
                    hasNonPrompt = true
                }
            }
        }
        return hasPrompt && !hasNonPrompt
    }

    private fun mergePromptOnly(
        providerId: ProviderId,
        existing: ProviderConfigProfiles?,
        incoming: ProviderConfigProfiles
    ): ProviderConfigProfiles {
        val promptSet = promptFieldsFor(providerId)
        if (existing == null) {
            val profiles = incoming.profiles.mapNotNull { profile ->
                val values = profile.values.filterKeys { it in promptSet }
                if (values.isEmpty()) null else profile.copy(values = values)
            }
            val activeId = incoming.activeProfileId.takeIf { id -> profiles.any { it.id == id } }
                ?: profiles.first().id
            return ProviderConfigProfiles(activeProfileId = activeId, profiles = profiles)
        }
        val incomingById = incoming.profiles.associateBy { it.id }
        val profiles = existing.profiles.map { profile ->
            val updates = incomingById[profile.id]?.values?.filterKeys { it in promptSet }
            if (updates.isNullOrEmpty()) {
                profile
            } else {
                profile.copy(values = profile.values + updates)
            }
        }
        return existing.copy(profiles = profiles)
    }

    private fun mergeConfig(
        providerId: ProviderId,
        existing: ProviderConfigProfiles?,
        incoming: ProviderConfigProfiles
    ): ProviderConfigProfiles {
        val existingById = existing?.profiles.orEmpty().associateBy { it.id }
        val defaults = newProfileDefaults(providerId)
        val profiles = incoming.profiles.map { incomingProfile ->
            val previous = existingById[incomingProfile.id]
            ProviderConfigProfile(
                id = incomingProfile.id,
                name = incomingProfile.name,
                values = (previous?.values ?: defaults) + incomingProfile.values
            )
        }
        val activeId = incoming.activeProfileId.takeIf { id -> profiles.any { it.id == id } }
            ?: existing?.activeProfileId?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.first().id
        return ProviderConfigProfiles(activeProfileId = activeId, profiles = profiles)
    }

    private fun newProfileDefaults(providerId: ProviderId): Map<String, ConfigValue> = if (providerId == ProviderId.OPENAI) {
        // New profiles follow the schema defaults; legacy multi-profile migration keeps its own
        // historical profile defaults when merging old oa_asr_providers backups.
        LegacyProviderConfigFields.OpenAi.fields.associateTo(linkedMapOf()) { spec ->
            spec.key to spec.defaultValue
        }
    } else {
        emptyMap()
    }
}
