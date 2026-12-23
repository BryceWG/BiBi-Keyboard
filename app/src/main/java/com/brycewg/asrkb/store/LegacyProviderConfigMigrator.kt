// Converts legacy ASR prefs and backup payloads into ProviderConfigStore profiles.
package com.brycewg.asrkb.store

import android.content.Context
import com.brycewg.asrkb.BuildConfig
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.GeminiAsrMode
import com.brycewg.asrkb.asr.GeminiTranscribeModelCatalog
import com.brycewg.asrkb.asr.TencentAsrModelCatalog
import com.brycewg.asrkb.asr.VolcAsrModelCatalog
import com.brycewg.asrkb.asr.normalizeCohereLanguageForModel
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderConfigProfile
import com.brycewg.asrkb.asr.provider.ProviderConfigProfiles
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

internal object LegacyProviderConfigMigrator {
    private const val OPENAI_PROVIDER_PROMPTS = "_openAiPrompts"
    private const val OPENAI_OMIT_PROVIDER_PROMPTS = "_omitProviderPrompts"
    private const val MIMO_PRESET_KEYS_MIGRATION_STEP = "mimo_preset_keys"
    private const val MIMO_PRESET_KEYS_IMPORT_MARKER = "__mimoPresetKeysImport"
    private const val STEPAUDIO_PRESET_KEYS_MIGRATION_STEP = "stepaudio_preset_keys"
    private const val STEPAUDIO_KEY_IMPORT_MARKER = "__stepAudioKeyImport"

    // Add future incremental provider migrations here so old installs still run them after the
    // initial full migration flag is already true.
    private val incrementalProviderIds = listOf(
        ProviderId.OPENAI,
        ProviderId.GEMINI,
        ProviderId.ZHIPU,
        ProviderId.OPENROUTER,
        ProviderId.COHERE,
        ProviderId.DEEPSEEK,
        ProviderId.MIMO,
        ProviderId.SILICONFLOW,
        ProviderId.SONIOX,
        ProviderId.ELEVENLABS,
        ProviderId.STEP_AUDIO,
        ProviderId.TENCENT,
        ProviderId.DASHSCOPE,
        ProviderId.VOLC
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class LegacyProviderSelection(
        val primaryProviderId: ProviderId?,
        val backupProviderId: ProviderId?
    )

    data class LegacyMigrationPlan(
        val configs: Map<ProviderId, ProviderConfigProfiles>,
        val selection: LegacyProviderSelection
    )

    data class MigrationResult(
        val writtenProviderIds: Set<ProviderId>,
        val selection: LegacyProviderSelection
    )

    fun hasPendingMigrations(prefs: Prefs): Boolean = !prefs.providerConfigMigrationDone ||
        pendingIncrementalProviderIds(prefs).isNotEmpty() ||
        MIMO_PRESET_KEYS_MIGRATION_STEP !in prefs.providerConfigMigratedSteps() ||
        STEPAUDIO_PRESET_KEYS_MIGRATION_STEP !in prefs.providerConfigMigratedSteps()

    private fun pendingIncrementalProviderIds(prefs: Prefs): List<ProviderId> {
        val completed = prefs.providerConfigMigratedSteps()
        return incrementalProviderIds.filter { it.value !in completed }
    }

    fun convert(prefs: Prefs): LegacyMigrationPlan {
        val source = PrefsLegacyValueSource(prefs)
        return buildPlan(
            source = source,
            presentSource = source,
            includeDefaults = true,
            defaultOpenAiProfileName = prefs.getLocalizedString(R.string.openai_profile_default_name, 1)
        )
    }

    internal fun currentConfigProfiles(
        prefs: Prefs,
        store: ProviderConfigStore,
        providerId: ProviderId
    ): ProviderConfigProfiles? = ProviderConfigStore.withStoreLock {
        store.read(providerId) ?: convert(prefs).configs[providerId]
    }

    internal fun buildLocalMergeBaseConfigs(prefs: Prefs): Map<ProviderId, ProviderConfigProfiles> {
        val source = PrefsLegacyValueSource(prefs)
        return buildLocalMergeBaseConfigs(
            source = source,
            defaultOpenAiProfileName = prefs.getLocalizedString(R.string.openai_profile_default_name, 1)
        )
    }

    private fun buildLocalMergeBaseConfigs(
        source: LegacyValueSource,
        defaultOpenAiProfileName: String
    ): Map<ProviderId, ProviderConfigProfiles> {
        val configs = buildPlan(
            source = source,
            presentSource = source,
            includeDefaults = true,
            defaultOpenAiProfileName = defaultOpenAiProfileName
        ).configs.toMutableMap()
        if (ProviderId.SILICONFLOW !in configs) {
            val values = readFieldValues(
                source = source,
                presentSource = source,
                specs = LegacyProviderConfigFields.SiliconFlow.fields,
                includeDefaults = true,
                sourceKey = { it.legacyKey }
            ).toMutableMap()
            normalizeSiliconFlowValues(values)
            configs[ProviderId.SILICONFLOW] = singleProfileConfig(values)
        }
        return configs
    }

    fun migrateIfNeeded(
        prefs: Prefs,
        store: ProviderConfigStore = ProviderConfigStore(prefs.appContext)
    ): MigrationResult = ProviderConfigStore.withStoreLock {
        if (!prefs.providerConfigMigrationDone) {
            val plan = convert(prefs)
            val written = linkedSetOf<ProviderId>()
            plan.configs.forEach { (providerId, config) ->
                if (store.read(providerId) != null) return@forEach
                var wroteConfig = false
                store.update(providerId) { existing ->
                    if (existing != null) {
                        existing
                    } else {
                        wroteConfig = true
                        config
                    }
                }
                if (wroteConfig) written += providerId
            }
            upgradeExistingMiMoPresetApiKeys(store)
            upgradeExistingStepAudioPresetConfig(store)
            upgradeExistingOpenAiConfig(store)
            upgradeExistingGeminiConfig(store)
            upgradeExistingTencentConfig(store)
            upgradeExistingDashScopeConfig(store)
            upgradeExistingVolcConfig(store)
            val primaryToCommit = if (!prefs.hasExplicitPrimaryProviderId()) {
                plan.selection.primaryProviderId ?: prefs.primaryProviderId
            } else {
                null
            }
            val backupToCommit = if (!prefs.hasExplicitBackupProviderId() && prefs.hasConfiguredLegacyBackupProvider()) {
                plan.selection.backupProviderId ?: prefs.backupProviderId
            } else {
                null
            }
            val completedSteps = prefs.providerConfigMigratedSteps() +
                incrementalProviderIds.map { it.value } +
                MIMO_PRESET_KEYS_MIGRATION_STEP +
                STEPAUDIO_PRESET_KEYS_MIGRATION_STEP
            if (!prefs.commitProviderConfigMigration(
                    primaryProviderId = primaryToCommit,
                    backupProviderId = backupToCommit,
                    markDone = true,
                    migratedSteps = completedSteps
                )
            ) {
                throw IOException("Failed to persist provider config migration state")
            }
            return@withStoreLock MigrationResult(
                writtenProviderIds = written,
                selection = LegacyProviderSelection(prefs.primaryProviderId, prefs.backupProviderId)
            )
        }

        val written = linkedSetOf<ProviderId>()
        val completedSteps = prefs.providerConfigMigratedSteps().toMutableSet()
        pendingIncrementalProviderIds(prefs).forEach { providerId ->
            val source = PrefsLegacyValueSource(prefs)
            if (providerId == ProviderId.OPENAI) {
                val existing = store.read(providerId)
                if (existing == null) {
                    val config = buildOpenAiProfiles(
                        source = source,
                        defaultProfileName = prefs.getLocalizedString(R.string.openai_profile_default_name, 1),
                        includeDefaults = true
                    )
                    if (config != null) {
                        store.write(providerId, config)
                        written += providerId
                    }
                } else {
                    val normalized = normalizeOpenAiConfig(existing)
                    if (normalized != existing) store.write(providerId, normalized)
                }
                completedSteps += providerId.value
                if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                    throw IOException("Failed to persist incremental provider config migration state")
                }
                return@forEach
            }
            if (providerId == ProviderId.GEMINI) {
                val existing = store.read(providerId)
                if (existing == null) {
                    val values = buildGeminiValues(
                        source = source,
                        presentSource = source,
                        includeDefaults = true
                    )
                    if (values.isNotEmpty()) {
                        store.write(providerId, singleProfileConfig(values))
                        written += providerId
                    }
                } else {
                    val normalized = normalizeGeminiConfig(existing)
                    if (normalized != existing) store.write(providerId, normalized)
                }
                completedSteps += providerId.value
                if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                    throw IOException("Failed to persist incremental provider config migration state")
                }
                return@forEach
            }
            if (providerId == ProviderId.TENCENT) {
                val existing = store.read(providerId)
                if (existing == null) {
                    val values = buildTencentValues(
                        source = source,
                        presentSource = source,
                        includeDefaults = true
                    )
                    if (values.isNotEmpty()) {
                        store.write(providerId, singleProfileConfig(values))
                        written += providerId
                    }
                } else {
                    val normalized = normalizeTencentConfig(existing)
                    if (normalized != existing) store.write(providerId, normalized)
                }
                completedSteps += providerId.value
                if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                    throw IOException("Failed to persist incremental provider config migration state")
                }
                return@forEach
            }
            if (providerId == ProviderId.DASHSCOPE) {
                val existing = store.read(providerId)
                if (existing == null) {
                    val values = buildDashScopeValues(
                        source = source,
                        presentSource = source,
                        includeDefaults = true
                    )
                    if (values.isNotEmpty()) {
                        store.write(providerId, singleProfileConfig(values))
                        written += providerId
                    }
                } else {
                    val normalized = normalizeDashScopeConfig(existing)
                    if (normalized != existing) store.write(providerId, normalized)
                }
                completedSteps += providerId.value
                if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                    throw IOException("Failed to persist incremental provider config migration state")
                }
                return@forEach
            }
            if (providerId == ProviderId.VOLC) {
                val existing = store.read(providerId)
                if (existing == null) {
                    val values = buildVolcValues(
                        source = source,
                        presentSource = source,
                        includeDefaults = true
                    )
                    if (values.isNotEmpty()) {
                        store.write(providerId, singleProfileConfig(values))
                        written += providerId
                    }
                } else {
                    val normalized = normalizeVolcConfig(existing)
                    if (normalized != existing) store.write(providerId, normalized)
                }
                completedSteps += providerId.value
                if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                    throw IOException("Failed to persist incremental provider config migration state")
                }
                return@forEach
            }
            val values: Map<String, ConfigValue>? = when (providerId) {
                ProviderId.ZHIPU -> buildZhipuValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.OPENROUTER -> buildOpenRouterValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.COHERE -> buildCohereValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.DEEPSEEK -> buildDeepSeekValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.MIMO -> buildMiMoValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.SILICONFLOW -> buildSiliconFlowValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.SONIOX -> buildSonioxValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.ELEVENLABS -> buildElevenLabsValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                ProviderId.STEP_AUDIO -> buildStepAudioValues(
                    source = source,
                    presentSource = source,
                    includeDefaults = true
                )

                else -> null
            }
            if (values != null && store.read(providerId) == null) {
                store.write(providerId, singleProfileConfig(values))
                written += providerId
            }
            completedSteps += providerId.value
            if (!prefs.commitProviderConfigMigrationStep(providerId.value, completedSteps)) {
                throw IOException("Failed to persist incremental provider config migration state")
            }
        }
        if (MIMO_PRESET_KEYS_MIGRATION_STEP !in completedSteps) {
            upgradeExistingMiMoPresetApiKeys(store)
            completedSteps += MIMO_PRESET_KEYS_MIGRATION_STEP
            if (!prefs.commitProviderConfigMigrationStep(MIMO_PRESET_KEYS_MIGRATION_STEP, completedSteps)) {
                throw IOException("Failed to persist MiMo preset key migration state")
            }
        }
        if (STEPAUDIO_PRESET_KEYS_MIGRATION_STEP !in completedSteps) {
            upgradeExistingStepAudioPresetConfig(store)
            completedSteps += STEPAUDIO_PRESET_KEYS_MIGRATION_STEP
            if (!prefs.commitProviderConfigMigrationStep(STEPAUDIO_PRESET_KEYS_MIGRATION_STEP, completedSteps)) {
                throw IOException("Failed to persist StepAudio preset config migration state")
            }
        }
        MigrationResult(
            writtenProviderIds = written,
            selection = LegacyProviderSelection(prefs.primaryProviderId, prefs.backupProviderId)
        )
    }

    fun mergeLegacyBackup(
        backup: JSONObject,
        prefs: Prefs,
        store: ProviderConfigStore = ProviderConfigStore(prefs.appContext)
    ): MigrationResult = mergeLegacyBackup(backup, prefs, store, emptySet())

    internal fun mergeLegacyBackup(
        backup: JSONObject,
        prefs: Prefs,
        store: ProviderConfigStore,
        excludedProviderIds: Set<ProviderId>
    ): MigrationResult {
        val backupSource = JsonLegacyValueSource(backup)
        val prefsSource = PrefsLegacyValueSource(prefs)
        val combinedSource = OverlayLegacyValueSource(primary = backupSource, fallback = prefsSource)
        val defaultOpenAiProfileName = prefs.getLocalizedString(R.string.openai_profile_default_name, 1)
        val written = linkedSetOf<ProviderId>()
        var localMergeBaseConfigs: Map<ProviderId, ProviderConfigProfiles>? = null

        fun localMergeBase(providerId: ProviderId): ProviderConfigProfiles? {
            val configs = localMergeBaseConfigs ?: buildLocalMergeBaseConfigs(
                source = prefsSource,
                defaultOpenAiProfileName = defaultOpenAiProfileName
            ).also { localMergeBaseConfigs = it }
            return configs[providerId]
        }

        if (ProviderId.OPENAI !in excludedProviderIds &&
            mergeOpenAiBackup(backup, backupSource, combinedSource, prefsSource, store, defaultOpenAiProfileName)
        ) {
            written += ProviderId.OPENAI
        }
        if (ProviderId.STEP_AUDIO !in excludedProviderIds) {
            val stepAudioValues = buildStepAudioValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (stepAudioValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.STEP_AUDIO,
                    partial = stepAudioValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.STEP_AUDIO),
                    normalize = { values, existingValues ->
                        syncStepAudioValues(values, existingValues, backupSource, combinedSource)
                    }
                )
                written += ProviderId.STEP_AUDIO
            }
        }
        if (ProviderId.GEMINI !in excludedProviderIds) {
            val geminiValues = buildGeminiValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (geminiValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.GEMINI,
                    partial = geminiValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.GEMINI),
                    normalize = { values, _ ->
                        syncGeminiModel(values, geminiValues.keys)
                        normalizeGeminiProfileValues(values)?.let { normalized ->
                            values.clear()
                            values.putAll(normalized)
                        }
                    }
                )
                written += ProviderId.GEMINI
            }
        }
        if (ProviderId.SILICONFLOW !in excludedProviderIds) {
            buildSiliconFlowValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )?.let { values ->
                mergeSingleProfilePartial(
                    providerId = ProviderId.SILICONFLOW,
                    partial = values,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.SILICONFLOW)
                )
                written += ProviderId.SILICONFLOW
            }
        }
        if (ProviderId.ZHIPU !in excludedProviderIds) {
            val zhipuValues = buildZhipuValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (zhipuValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.ZHIPU,
                    partial = zhipuValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.ZHIPU)
                )
                written += ProviderId.ZHIPU
            }
        }
        if (ProviderId.OPENROUTER !in excludedProviderIds) {
            val openRouterValues = buildOpenRouterValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (openRouterValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.OPENROUTER,
                    partial = openRouterValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.OPENROUTER)
                )
                written += ProviderId.OPENROUTER
            }
        }
        if (ProviderId.COHERE !in excludedProviderIds) {
            val cohereValues = buildCohereValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (cohereValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.COHERE,
                    partial = cohereValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.COHERE)
                )
                written += ProviderId.COHERE
            }
        }
        if (ProviderId.DEEPSEEK !in excludedProviderIds) {
            val deepSeekValues = buildDeepSeekValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (deepSeekValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.DEEPSEEK,
                    partial = deepSeekValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.DEEPSEEK)
                )
                written += ProviderId.DEEPSEEK
            }
        }
        if (ProviderId.MIMO !in excludedProviderIds) {
            val miMoValues = buildMiMoValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (miMoValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.MIMO,
                    partial = miMoValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.MIMO),
                    normalize = { values, existingValues ->
                        syncMiMoValues(values, existingValues, backupSource, combinedSource)
                    }
                )
                written += ProviderId.MIMO
            }
        }
        if (ProviderId.SONIOX !in excludedProviderIds) {
            val sonioxValues = buildSonioxValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (sonioxValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.SONIOX,
                    partial = sonioxValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.SONIOX)
                )
                written += ProviderId.SONIOX
            }
        }
        if (ProviderId.ELEVENLABS !in excludedProviderIds) {
            val elevenLabsValues = buildElevenLabsValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (elevenLabsValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.ELEVENLABS,
                    partial = elevenLabsValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.ELEVENLABS)
                )
                written += ProviderId.ELEVENLABS
            }
        }
        if (ProviderId.TENCENT !in excludedProviderIds) {
            val tencentValues = buildTencentValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (tencentValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.TENCENT,
                    partial = tencentValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.TENCENT),
                    normalize = { values, _ ->
                        normalizeTencentProfileValues(values)?.let { normalized ->
                            values.clear()
                            values.putAll(normalized)
                        }
                    }
                )
                written += ProviderId.TENCENT
            }
        }
        if (ProviderId.DASHSCOPE !in excludedProviderIds) {
            val dashScopeValues = buildDashScopeValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (dashScopeValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.DASHSCOPE,
                    partial = dashScopeValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.DASHSCOPE),
                    normalize = { values, _ ->
                        normalizeDashScopeProfileValues(values)?.let { normalized ->
                            values.clear()
                            values.putAll(normalized)
                        }
                    }
                )
                written += ProviderId.DASHSCOPE
            }
        }
        if (ProviderId.VOLC !in excludedProviderIds) {
            val volcValues = buildVolcValues(
                source = combinedSource,
                presentSource = backupSource,
                includeDefaults = false
            )
            if (volcValues.isNotEmpty()) {
                mergeSingleProfilePartial(
                    providerId = ProviderId.VOLC,
                    partial = volcValues,
                    store = store,
                    fallbackConfig = localMergeBase(ProviderId.VOLC),
                    normalize = { values, _ ->
                        normalizeVolcProfileValues(values)?.let { normalized ->
                            values.clear()
                            values.putAll(normalized)
                        }
                    }
                )
                written += ProviderId.VOLC
            }
        }
        return MigrationResult(
            writtenProviderIds = written,
            selection = buildSelection(combinedSource, onlyProvided = true)
        )
    }

    private fun buildPlan(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean,
        defaultOpenAiProfileName: String
    ): LegacyMigrationPlan {
        val configs = linkedMapOf<ProviderId, ProviderConfigProfiles>()
        buildOpenAiProfiles(source, defaultOpenAiProfileName, includeDefaults)?.let { config ->
            configs[ProviderId.OPENAI] = config
        }
        val stepAudioValues = buildStepAudioValues(source, presentSource, includeDefaults)
        if (stepAudioValues.isNotEmpty()) {
            configs[ProviderId.STEP_AUDIO] = singleProfileConfig(stepAudioValues)
        }
        val geminiValues = buildGeminiValues(source, presentSource, includeDefaults)
        if (geminiValues.isNotEmpty()) {
            configs[ProviderId.GEMINI] = singleProfileConfig(geminiValues)
        }
        buildSiliconFlowValues(source, presentSource, includeDefaults)?.let { values ->
            configs[ProviderId.SILICONFLOW] = singleProfileConfig(values)
        }
        val zhipuValues = buildZhipuValues(source, presentSource, includeDefaults)
        if (zhipuValues.isNotEmpty()) {
            configs[ProviderId.ZHIPU] = singleProfileConfig(zhipuValues)
        }
        val openRouterValues = buildOpenRouterValues(source, presentSource, includeDefaults)
        if (openRouterValues.isNotEmpty()) {
            configs[ProviderId.OPENROUTER] = singleProfileConfig(openRouterValues)
        }
        val cohereValues = buildCohereValues(source, presentSource, includeDefaults)
        if (cohereValues.isNotEmpty()) {
            configs[ProviderId.COHERE] = singleProfileConfig(cohereValues)
        }
        val deepSeekValues = buildDeepSeekValues(source, presentSource, includeDefaults)
        if (deepSeekValues.isNotEmpty()) {
            configs[ProviderId.DEEPSEEK] = singleProfileConfig(deepSeekValues)
        }
        val miMoValues = buildMiMoValues(source, presentSource, includeDefaults)
        if (miMoValues.isNotEmpty()) {
            configs[ProviderId.MIMO] = singleProfileConfig(miMoValues)
        }
        val sonioxValues = buildSonioxValues(source, presentSource, includeDefaults)
        if (sonioxValues.isNotEmpty()) {
            configs[ProviderId.SONIOX] = singleProfileConfig(sonioxValues)
        }
        val elevenLabsValues = buildElevenLabsValues(source, presentSource, includeDefaults)
        if (elevenLabsValues.isNotEmpty()) {
            configs[ProviderId.ELEVENLABS] = singleProfileConfig(elevenLabsValues)
        }
        val tencentValues = buildTencentValues(source, presentSource, includeDefaults)
        if (tencentValues.isNotEmpty()) {
            configs[ProviderId.TENCENT] = singleProfileConfig(tencentValues)
        }
        val dashScopeValues = buildDashScopeValues(source, presentSource, includeDefaults)
        if (dashScopeValues.isNotEmpty()) {
            configs[ProviderId.DASHSCOPE] = singleProfileConfig(dashScopeValues)
        }
        val volcValues = buildVolcValues(source, presentSource, includeDefaults)
        if (volcValues.isNotEmpty()) {
            configs[ProviderId.VOLC] = singleProfileConfig(volcValues)
        }
        return LegacyMigrationPlan(
            configs = configs,
            selection = buildSelection(source, onlyProvided = false)
        )
    }

    private fun readFieldValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        specs: List<LegacyFieldSpec>,
        includeDefaults: Boolean,
        sourceKey: (LegacyFieldSpec) -> String
    ): Map<String, ConfigValue> {
        val values = linkedMapOf<String, ConfigValue>()
        specs.forEach { spec ->
            val key = sourceKey(spec)
            if (!includeDefaults && !presentSource.has(key)) return@forEach
            val value = when (spec.type) {
                LegacyFieldType.STRING -> {
                    val default = (spec.defaultValue as ConfigValue.StringValue).value
                    val raw = source.string(key, default)
                    ConfigValue.StringValue(if (spec.trim) raw.trim() else raw)
                }
                LegacyFieldType.FLOAT -> {
                    val default = (spec.defaultValue as? ConfigValue.StringValue)?.value
                        ?.toFloatOrNull()
                        ?: 0f
                    val raw = source.float(key, default)
                    val normalized = if (raw.isFinite()) raw.coerceIn(0f, 1f) else default
                    ConfigValue.StringValue(normalized.toString())
                }
                LegacyFieldType.INT -> {
                    val default = (spec.defaultValue as? ConfigValue.IntValue)?.value ?: 0
                    val raw = source.int(key, default)
                    val normalized = spec.intRange?.let { range -> raw.coerceIn(range) } ?: raw
                    ConfigValue.IntValue(normalized)
                }
                LegacyFieldType.BOOLEAN -> {
                    val default = (spec.defaultValue as ConfigValue.BooleanValue).value
                    ConfigValue.BooleanValue(source.boolean(key, default))
                }
                LegacyFieldType.STRING_LIST -> {
                    val decoder = requireNotNull(spec.stringListDecoder)
                    ConfigValue.StringListValue(decoder(source.string(key, "")))
                }
            }
            values[spec.key] = value
        }
        return values
    }

    private fun buildOpenAiProfiles(
        source: LegacyValueSource,
        defaultProfileName: String,
        includeDefaults: Boolean
    ): ProviderConfigProfiles? {
        val parsed = parseOpenAiProviders(source.string(KEY_OA_ASR_PROVIDERS, ""))
        if (!parsed.isNullOrEmpty()) {
            val profiles = parsed.map { legacy ->
                val profileSource = OpenAiProfileValueSource(legacy)
                val rawValues = readFieldValues(
                    source = profileSource,
                    presentSource = profileSource,
                    specs = LegacyProviderConfigFields.OpenAi.fields,
                    includeDefaults = true,
                    sourceKey = { it.key }
                )
                val values = normalizeOpenAiLanguageValues(rawValues) ?: rawValues
                ProviderConfigProfile(id = legacy.id, name = legacy.name, values = values)
            }
            val activeRaw = source.string(KEY_OA_ASR_ACTIVE_ID, "").trim()
            val activeId = profiles.firstOrNull { it.id == activeRaw }?.id ?: profiles.first().id
            return ProviderConfigProfiles(activeProfileId = activeId, profiles = profiles)
        }
        if (!includeDefaults) return null
        val rawValues = readFieldValues(
            source = source,
            presentSource = source,
            specs = LegacyProviderConfigFields.OpenAi.fields,
            includeDefaults = true,
            sourceKey = { it.legacyKey }
        )
        val values = normalizeOpenAiLanguageValues(rawValues) ?: rawValues
        val profileId = ProviderConfigStore.DEFAULT_PROFILE_ID
        return ProviderConfigProfiles(
            activeProfileId = profileId,
            profiles = listOf(ProviderConfigProfile(profileId, defaultProfileName, values))
        )
    }

    private fun parseOpenAiProviders(raw: String): List<Prefs.OpenAiAsrProvider>? {
        if (raw.isBlank()) return null
        return try {
            json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(raw)
        } catch (_: Exception) {
            null
        }
    }

    internal fun normalizeOpenAiLanguage(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() ||
            trimmed.equals(LegacyProviderConfigFields.OpenAi.AUTO_LANGUAGE, ignoreCase = true)
        ) {
            LegacyProviderConfigFields.OpenAi.AUTO_LANGUAGE
        } else {
            trimmed
        }
    }

    internal fun normalizeOpenAiLanguageValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val key = LegacyProviderConfigFields.OpenAi.LANGUAGE
        val current = (values[key] as? ConfigValue.StringValue)?.value ?: return null
        val normalized = normalizeOpenAiLanguage(current)
        if (normalized == current) return null
        return values + (key to ConfigValue.StringValue(normalized))
    }

    internal fun normalizeOpenAiProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? = normalizeOpenAiLanguageValues(values)

    internal fun normalizeOpenAiConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = normalizeOpenAiProfileValues(profile.values)
            if (normalized == null) profile else profile.copy(values = normalized)
        }
    )

    private fun upgradeExistingOpenAiConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.OPENAI) ?: return
        val normalized = normalizeOpenAiConfig(existing)
        if (normalized != existing) store.write(ProviderId.OPENAI, normalized)
    }

    internal fun normalizeStepAudioLanguage(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() ||
            trimmed.equals(LegacyProviderConfigFields.StepAudio.AUTO_LANGUAGE, ignoreCase = true)
        ) {
            LegacyProviderConfigFields.StepAudio.AUTO_LANGUAGE
        } else {
            trimmed
        }
    }

    internal fun normalizeStepAudioLanguageValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val key = LegacyProviderConfigFields.StepAudio.LANGUAGE
        val current = (values[key] as? ConfigValue.StringValue)?.value ?: return null
        val normalized = normalizeStepAudioLanguage(current)
        if (normalized == current) return null
        return values + (key to ConfigValue.StringValue(normalized))
    }

    internal fun normalizeStepAudioLegacyPresetKeyFields(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val legacyApiKeyField = LegacyProviderConfigFields.StepAudio.LEGACY_CONFIG_API_KEY
        val legacyJsonField = LegacyProviderConfigFields.StepAudio.LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON
        val hasLegacyApiKey = legacyApiKeyField in values
        val hasLegacyJson = legacyJsonField in values
        if (!hasLegacyApiKey && !hasLegacyJson) return null
        val updated = values.toMutableMap()
        val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
        val legacyApiKey = (values[legacyApiKeyField] as? ConfigValue.StringValue)?.value?.trim().orEmpty()
        val legacyJson = (values[legacyJsonField] as? ConfigValue.StringValue)?.value.orEmpty()
        val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(legacyJson)
        LegacyProviderConfigFields.StepAudio.apiKeyFieldByPreset.forEach { (presetKey, fieldKey) ->
            if (fieldKey in values) return@forEach
            val value = when {
                keysMap.isEmpty() && presetKey == preset -> legacyApiKey
                else -> keysMap[presetKey].orEmpty()
            }
            updated[fieldKey] = ConfigValue.StringValue(value)
        }
        updated.remove(legacyApiKeyField)
        updated.remove(legacyJsonField)
        return updated
    }

    internal fun normalizeStepAudioProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val keyNormalized = normalizeStepAudioLegacyPresetKeyFields(values)
        val afterKeys = keyNormalized ?: values
        val languageNormalized = normalizeStepAudioLanguageValues(afterKeys)
        return languageNormalized ?: keyNormalized
    }

    private fun buildStepAudioValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.StepAudio.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()

        if (LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET in values) {
            val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
                .trim()
                .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
            values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] = ConfigValue.StringValue(preset)
        }
        if (LegacyProviderConfigFields.StepAudio.LANGUAGE in values) {
            val language = (values[LegacyProviderConfigFields.StepAudio.LANGUAGE] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            values[LegacyProviderConfigFields.StepAudio.LANGUAGE] =
                ConfigValue.StringValue(normalizeStepAudioLanguage(language))
        }
        if (includeDefaults || presentSource.has(KEY_STEPAUDIO_MODEL)) {
            val model = (values[LegacyProviderConfigFields.StepAudio.MODEL] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            if (model.isBlank()) {
                values[LegacyProviderConfigFields.StepAudio.MODEL] =
                    ConfigValue.StringValue(Prefs.DEFAULT_STEPAUDIO_ASR_MODEL)
            }
        }
        if (includeDefaults) {
            val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
                ?.value
                ?.trim()
                .orEmpty()
                .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
            val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(
                source.string(KEY_STEPAUDIO_API_KEYS_JSON, "")
            )
            val legacyApiKey = source.string(KEY_STEPAUDIO_API_KEY, "").trim()
            val keyFields = LegacyProviderConfigFields.StepAudio.apiKeyFieldByPreset
            if (keysMap.isNotEmpty()) {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(keysMap[presetKey].orEmpty())
                }
            } else {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(
                        if (presetKey == preset) legacyApiKey else ""
                    )
                }
            }
        } else if (presentSource.has(KEY_STEPAUDIO_API_KEY) || presentSource.has(KEY_STEPAUDIO_API_KEYS_JSON)) {
            values[STEPAUDIO_KEY_IMPORT_MARKER] = ConfigValue.BooleanValue(true)
        }
        return values
    }

    private fun syncStepAudioValues(
        values: MutableMap<String, ConfigValue>,
        existingValues: Map<String, ConfigValue>?,
        backupSource: LegacyValueSource,
        fallbackSource: LegacyValueSource
    ) {
        values.remove(STEPAUDIO_KEY_IMPORT_MARKER)
        if (LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET in values) {
            val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
                .trim()
                .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
            values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] = ConfigValue.StringValue(preset)
        }
        if (LegacyProviderConfigFields.StepAudio.LANGUAGE in values) {
            val language = (values[LegacyProviderConfigFields.StepAudio.LANGUAGE] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            values[LegacyProviderConfigFields.StepAudio.LANGUAGE] =
                ConfigValue.StringValue(normalizeStepAudioLanguage(language))
        }
        val importedLegacyApiKey = backupSource.has(KEY_STEPAUDIO_API_KEY)
        val importedApiKeysJson = backupSource.has(KEY_STEPAUDIO_API_KEYS_JSON)
        if (!importedLegacyApiKey && !importedApiKeysJson) return
        val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty {
                (existingValues?.get(LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET) as? ConfigValue.StringValue)
                    ?.value
                    ?.trim()
                    .orEmpty()
            }
            .ifEmpty { fallbackSource.string(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO).trim() }
            .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
        val keyFields = LegacyProviderConfigFields.StepAudio.apiKeyFieldByPreset
        if (importedApiKeysJson) {
            val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(
                backupSource.string(KEY_STEPAUDIO_API_KEYS_JSON, "")
            )
            if (keysMap.isNotEmpty()) {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(keysMap[presetKey].orEmpty())
                }
                return
            }
            keyFields.values.forEach { fieldKey ->
                values[fieldKey] = ConfigValue.StringValue("")
            }
        }
        if (importedLegacyApiKey) {
            val explicitKey = backupSource.string(KEY_STEPAUDIO_API_KEY, "").trim()
            keyFields[preset]?.let { fieldKey ->
                values[fieldKey] = ConfigValue.StringValue(explicitKey)
            }
        }
    }

    private fun upgradeExistingStepAudioPresetConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.STEP_AUDIO) ?: return
        var changed = false
        val updatedProfiles = existing.profiles.map { profile ->
            val normalizedValues = normalizeStepAudioProfileValues(profile.values) ?: return@map profile
            changed = true
            profile.copy(values = normalizedValues)
        }
        if (!changed) return
        store.write(ProviderId.STEP_AUDIO, existing.copy(profiles = updatedProfiles))
    }

    private fun buildGeminiValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.Gemini.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()

        if (LegacyProviderConfigFields.Gemini.MODE in values) {
            val rawMode = (values[LegacyProviderConfigFields.Gemini.MODE] as? ConfigValue.StringValue)?.value
            values[LegacyProviderConfigFields.Gemini.MODE] = ConfigValue.StringValue(GeminiAsrMode.fromId(rawMode).id)
        }
        if (includeDefaults || presentSource.has(KEY_GEM_TRANSCRIBE_MODEL)) {
            val rawModel = source.string(KEY_GEM_TRANSCRIBE_MODEL, Prefs.DEFAULT_GEM_TRANSCRIBE_MODEL).trim()
            val customSelected = if (source.has(KEY_GEM_TRANSCRIBE_CUSTOM_MODEL)) {
                source.boolean(KEY_GEM_TRANSCRIBE_CUSTOM_MODEL, false)
            } else {
                GeminiTranscribeModelCatalog.isLegacyCustomModel(rawModel)
            }
            val effectiveModel = if (customSelected) {
                rawModel
            } else {
                GeminiTranscribeModelCatalog.resolveStoredModel(rawModel)
            }
            values[LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL] = ConfigValue.StringValue(effectiveModel)
        }
        if (includeDefaults) {
            syncGeminiModel(values)
        }
        return values
    }

    internal fun normalizeGeminiProfileValues(values: Map<String, ConfigValue>): Map<String, ConfigValue>? {
        val updated = values.toMutableMap()
        var changed = false
        fun putIfChanged(key: String, value: ConfigValue) {
            if (updated[key] != value) {
                updated[key] = value
                changed = true
            }
        }

        val mode = updated[LegacyProviderConfigFields.Gemini.MODE]
        if (mode is ConfigValue.StringValue) {
            putIfChanged(
                LegacyProviderConfigFields.Gemini.MODE,
                ConfigValue.StringValue(GeminiAsrMode.fromId(mode.value).id)
            )
        }
        val apiKey = updated[LegacyProviderConfigFields.Gemini.API_KEY]
        when (apiKey) {
            is ConfigValue.StringValue ->
                putIfChanged(
                    LegacyProviderConfigFields.Gemini.API_KEY,
                    ConfigValue.StringListValue(decodeGeminiApiKeys(apiKey.value))
                )
            is ConfigValue.StringListValue ->
                putIfChanged(
                    LegacyProviderConfigFields.Gemini.API_KEY,
                    ConfigValue.StringListValue(
                        apiKey.value.map { it.trim() }.filter { it.isNotEmpty() }
                    )
                )
            else -> Unit
        }
        val transcribeApiKey = updated[LegacyProviderConfigFields.Gemini.TRANSCRIBE_API_KEY]
        if (transcribeApiKey is ConfigValue.StringValue) {
            putIfChanged(
                LegacyProviderConfigFields.Gemini.TRANSCRIBE_API_KEY,
                ConfigValue.StringValue(transcribeApiKey.value.trim())
            )
        }
        val geminiModel = updated[LegacyProviderConfigFields.Gemini.GEMINI_MODEL]
        if (geminiModel is ConfigValue.StringValue) {
            val normalized = geminiModel.value.trim().ifEmpty { Prefs.DEFAULT_GEM_MODEL }
            putIfChanged(
                LegacyProviderConfigFields.Gemini.GEMINI_MODEL,
                ConfigValue.StringValue(normalized)
            )
        }
        val transcribeModel = updated[LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL]
        if (transcribeModel is ConfigValue.StringValue) {
            val normalized = transcribeModel.value.trim().ifEmpty { Prefs.DEFAULT_GEM_TRANSCRIBE_MODEL }
            putIfChanged(
                LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL,
                ConfigValue.StringValue(normalized)
            )
        }
        val languages = updated[LegacyProviderConfigFields.Gemini.TRANSCRIBE_LANGUAGES]
        when (languages) {
            is ConfigValue.StringValue ->
                putIfChanged(
                    LegacyProviderConfigFields.Gemini.TRANSCRIBE_LANGUAGES,
                    ConfigValue.StringListValue(GeminiTranscribeLanguages.decode(languages.value).codes)
                )
            is ConfigValue.StringListValue ->
                putIfChanged(
                    LegacyProviderConfigFields.Gemini.TRANSCRIBE_LANGUAGES,
                    ConfigValue.StringListValue(GeminiTranscribeLanguages.normalizeCodes(languages.value))
                )
            else -> Unit
        }

        val beforeSync = updated.toMap()
        syncGeminiModel(updated)
        if (updated != beforeSync) changed = true
        return if (changed) updated.toMap() else null
    }

    internal fun normalizeGeminiConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = normalizeGeminiProfileValues(profile.values)
            if (normalized == null) profile else profile.copy(values = normalized)
        }
    )

    private fun upgradeExistingGeminiConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.GEMINI) ?: return
        val normalized = normalizeGeminiConfig(existing)
        if (normalized != existing) store.write(ProviderId.GEMINI, normalized)
    }

    private fun syncGeminiModel(
        values: MutableMap<String, ConfigValue>,
        providedFields: Set<String>? = null
    ) {
        if (providedFields != null) {
            val modeOrModelProvided = LegacyProviderConfigFields.Gemini.MODE in providedFields || LegacyProviderConfigFields.Gemini.GEMINI_MODEL in providedFields || LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL in providedFields
            if (!modeOrModelProvided) return
        }
        val modeRaw = (values[LegacyProviderConfigFields.Gemini.MODE] as? ConfigValue.StringValue)?.value
        val mode = GeminiAsrMode.fromId(modeRaw).id
        val modelKey = if (mode == GeminiAsrMode.Transcribe.id) {
            LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL
        } else {
            LegacyProviderConfigFields.Gemini.GEMINI_MODEL
        }
        val model = values[modelKey] as? ConfigValue.StringValue ?: return
        values[LegacyProviderConfigFields.Gemini.MODEL] = model
    }

    private fun buildOpenRouterValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.OpenRouter.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        normalizeOpenRouterValues(values)
        return values
    }

    private fun normalizeOpenRouterValues(values: MutableMap<String, ConfigValue>) {
        if (LegacyProviderConfigFields.OpenRouter.ENDPOINT in values) {
            val endpoint = (values[LegacyProviderConfigFields.OpenRouter.ENDPOINT] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            if (endpoint.isBlank()) {
                values[LegacyProviderConfigFields.OpenRouter.ENDPOINT] =
                    ConfigValue.StringValue(Prefs.DEFAULT_OPENROUTER_ASR_ENDPOINT)
            }
        }
        if (LegacyProviderConfigFields.OpenRouter.MODEL in values) {
            val model = (values[LegacyProviderConfigFields.OpenRouter.MODEL] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            if (model.isBlank()) {
                values[LegacyProviderConfigFields.OpenRouter.MODEL] =
                    ConfigValue.StringValue(Prefs.DEFAULT_OPENROUTER_ASR_MODEL)
            }
        }
    }

    private fun buildCohereValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.Cohere.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        normalizeCohereValues(values)
        return values
    }

    private fun normalizeCohereValues(values: MutableMap<String, ConfigValue>) {
        if (LegacyProviderConfigFields.Cohere.LANGUAGE !in values) return
        val model = (values[LegacyProviderConfigFields.Cohere.MODEL] as? ConfigValue.StringValue)?.value.orEmpty()
        val language = (values[LegacyProviderConfigFields.Cohere.LANGUAGE] as? ConfigValue.StringValue)?.value.orEmpty()
        values[LegacyProviderConfigFields.Cohere.LANGUAGE] =
            ConfigValue.StringValue(normalizeCohereLanguageForModel(model, language))
    }

    private fun buildDeepSeekValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> = readFieldValues(
        source = source,
        presentSource = presentSource,
        specs = LegacyProviderConfigFields.DeepSeek.fields,
        includeDefaults = includeDefaults,
        sourceKey = { it.legacyKey }
    )

    private fun buildMiMoValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.MiMo.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        if (LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET in values) {
            val preset = (values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
                .trim()
                .ifEmpty { Prefs.MIMO_ENDPOINT_PRESET_PAYGO }
            values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] = ConfigValue.StringValue(preset)
        }
        if (includeDefaults || presentSource.has(KEY_MIMO_ASR_MODEL)) {
            val model = (values[LegacyProviderConfigFields.MiMo.MODEL] as? ConfigValue.StringValue)?.value.orEmpty()
            if (model.isBlank()) {
                values[LegacyProviderConfigFields.MiMo.MODEL] =
                    ConfigValue.StringValue(LegacyProviderConfigFields.MiMo.DEFAULT_MODEL)
            }
        }
        if (includeDefaults || presentSource.has(KEY_MIMO_ASR_LANGUAGE)) {
            val language = (values[LegacyProviderConfigFields.MiMo.LANGUAGE] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
            if (language.isBlank()) {
                values[LegacyProviderConfigFields.MiMo.LANGUAGE] =
                    ConfigValue.StringValue(Prefs.DEFAULT_MIMO_ASR_LANGUAGE)
            }
        }
        if (includeDefaults) {
            val preset = (values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] as? ConfigValue.StringValue)
                ?.value
                ?.trim()
                .orEmpty()
                .ifEmpty { Prefs.MIMO_ENDPOINT_PRESET_PAYGO }
            val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(
                source.string(KEY_MIMO_ASR_API_KEYS_JSON, "")
            )
            val legacyApiKey = source.string(KEY_MIMO_ASR_API_KEY, "").trim()
            val keyFields = LegacyProviderConfigFields.MiMo.apiKeyFieldByPreset
            if (keysMap.isNotEmpty()) {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(keysMap[presetKey].orEmpty())
                }
            } else {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(
                        if (presetKey == preset) legacyApiKey else ""
                    )
                }
            }
        } else if (presentSource.has(KEY_MIMO_ASR_API_KEYS_JSON) || presentSource.has(KEY_MIMO_ASR_API_KEY)) {
            values[MIMO_PRESET_KEYS_IMPORT_MARKER] = ConfigValue.BooleanValue(true)
        }
        return values
    }

    private fun syncMiMoValues(
        values: MutableMap<String, ConfigValue>,
        existingValues: Map<String, ConfigValue>?,
        backupSource: LegacyValueSource,
        fallbackSource: LegacyValueSource
    ) {
        values.remove(MIMO_PRESET_KEYS_IMPORT_MARKER)
        val importedLegacyApiKey = backupSource.has(KEY_MIMO_ASR_API_KEY)
        val importedApiKeysJson = backupSource.has(KEY_MIMO_ASR_API_KEYS_JSON)
        if (!importedLegacyApiKey && !importedApiKeysJson) return
        val preset = (values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty {
                (existingValues?.get(LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET) as? ConfigValue.StringValue)
                    ?.value
                    ?.trim()
                    .orEmpty()
            }
            .ifEmpty { fallbackSource.string(KEY_MIMO_ASR_ENDPOINT_PRESET, Prefs.MIMO_ENDPOINT_PRESET_PAYGO).trim() }
            .ifEmpty { Prefs.MIMO_ENDPOINT_PRESET_PAYGO }
        val keyFields = LegacyProviderConfigFields.MiMo.apiKeyFieldByPreset
        if (importedApiKeysJson) {
            val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(
                backupSource.string(KEY_MIMO_ASR_API_KEYS_JSON, "")
            )
            if (keysMap.isNotEmpty()) {
                keyFields.forEach { (presetKey, fieldKey) ->
                    values[fieldKey] = ConfigValue.StringValue(keysMap[presetKey].orEmpty())
                }
                return
            }
            keyFields.values.forEach { fieldKey ->
                values[fieldKey] = ConfigValue.StringValue("")
            }
        }
        if (importedLegacyApiKey) {
            val explicitKey = backupSource.string(KEY_MIMO_ASR_API_KEY, "").trim()
            keyFields[preset]?.let { fieldKey ->
                values[fieldKey] = ConfigValue.StringValue(explicitKey)
            }
        }
    }

    internal fun normalizeMiMoLegacyPresetKeyFields(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val legacyApiKeyField = LegacyProviderConfigFields.MiMo.LEGACY_CONFIG_API_KEY
        val legacyJsonField = LegacyProviderConfigFields.MiMo.LEGACY_CONFIG_API_KEYS_BY_PRESET_JSON
        val hasLegacyApiKey = legacyApiKeyField in values
        val hasLegacyJson = legacyJsonField in values
        if (!hasLegacyApiKey && !hasLegacyJson) return null
        val updated = values.toMutableMap()
        val preset = (values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty { Prefs.MIMO_ENDPOINT_PRESET_PAYGO }
        val legacyApiKey = (values[legacyApiKeyField] as? ConfigValue.StringValue)?.value?.trim().orEmpty()
        val legacyJson = (values[legacyJsonField] as? ConfigValue.StringValue)?.value.orEmpty()
        val keysMap = PrefsEndpointPresetApiKeyStore.readKeys(legacyJson)
        LegacyProviderConfigFields.MiMo.apiKeyFieldByPreset.forEach { (presetKey, fieldKey) ->
            if (fieldKey in values) return@forEach
            val value = when {
                keysMap.isEmpty() && presetKey == preset -> legacyApiKey
                else -> keysMap[presetKey].orEmpty()
            }
            updated[fieldKey] = ConfigValue.StringValue(value)
        }
        updated.remove(legacyApiKeyField)
        updated.remove(legacyJsonField)
        return updated
    }

    private fun upgradeExistingMiMoPresetApiKeys(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.MIMO) ?: return
        var changed = false
        val updatedProfiles = existing.profiles.map { profile ->
            val normalizedValues = normalizeMiMoLegacyPresetKeyFields(profile.values) ?: return@map profile
            changed = true
            profile.copy(values = normalizedValues)
        }
        if (!changed) return
        store.write(ProviderId.MIMO, existing.copy(profiles = updatedProfiles))
    }

    private fun buildSiliconFlowValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue>? {
        val hasPaidField = LegacyProviderConfigFields.SiliconFlow.fields.any { spec ->
            presentSource.has(spec.legacyKey)
        }
        if (!includeDefaults && !hasPaidField) return null
        if (includeDefaults) {
            val freeEnabled = source.boolean(KEY_SF_FREE_ASR_ENABLED, true)
            if (freeEnabled && !hasPaidField) return null
        }

        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.SiliconFlow.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        normalizeSiliconFlowValues(values)
        return values
    }

    private fun buildSonioxValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.Soniox.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        if (includeDefaults ||
            presentSource.has(KEY_SONIOX_LANGUAGES) ||
            presentSource.has(KEY_SONIOX_LANGUAGE)
        ) {
            // 旧备份只有单值语言字段时，不能用本机残留的数组字段覆盖它。
            val rawLanguagesJson = if (includeDefaults || presentSource.has(KEY_SONIOX_LANGUAGES)) {
                source.string(KEY_SONIOX_LANGUAGES, "")
            } else {
                ""
            }
            val languages = SonioxLanguagesStore.decode(
                rawJson = rawLanguagesJson,
                fallbackSingle = source.string(KEY_SONIOX_LANGUAGE, "")
            )
            values[LegacyProviderConfigFields.Soniox.LANGUAGES] =
                ConfigValue.StringListValue(languages)
        }
        return values
    }

    private fun buildElevenLabsValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.ElevenLabs.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()
        if (LegacyProviderConfigFields.ElevenLabs.LANGUAGE in values) {
            val raw = (values[LegacyProviderConfigFields.ElevenLabs.LANGUAGE] as? ConfigValue.StringValue)
                ?.value
                .orEmpty()
                .trim()
            values[LegacyProviderConfigFields.ElevenLabs.LANGUAGE] = ConfigValue.StringValue(
                if (raw.isEmpty() || raw.equals(LegacyProviderConfigFields.ElevenLabs.AUTO_LANGUAGE, ignoreCase = true)) {
                    LegacyProviderConfigFields.ElevenLabs.AUTO_LANGUAGE
                } else {
                    raw
                }
            )
        }
        return values
    }

    private fun buildZhipuValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> = readFieldValues(
        source = source,
        presentSource = presentSource,
        specs = LegacyProviderConfigFields.Zhipu.fields,
        includeDefaults = includeDefaults,
        sourceKey = { it.legacyKey }
    )

    private fun buildTencentValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val rawValues = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.Tencent.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        )
        if (!includeDefaults) {
            // Partial backup import is normalized after merging into the existing active profile,
            // so category/model resolution can see the untouched side of the pair.
            return trimTencentProfileValues(rawValues)
        }
        return normalizeTencentProfileValues(rawValues) ?: rawValues
    }

    internal fun normalizeTencentProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val trimmed = trimTencentProfileValues(values)
        val updated = trimmed.toMutableMap()
        var changed = trimmed != values
        fun putIfChanged(key: String, value: ConfigValue) {
            if (updated[key] != value) {
                updated[key] = value
                changed = true
            }
        }

        val category = updated[LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY]
        val model = updated[LegacyProviderConfigFields.Tencent.ENGINE_TYPE]
        val categoryPresent = LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY in updated
        val modelPresent = LegacyProviderConfigFields.Tencent.ENGINE_TYPE in updated
        val canNormalizeSelection =
            (!categoryPresent || category is ConfigValue.StringValue) &&
                (!modelPresent || model is ConfigValue.StringValue)
        if ((categoryPresent || modelPresent) && canNormalizeSelection) {
            val selection = TencentAsrModelCatalog.resolveSelection(
                categoryId = (category as? ConfigValue.StringValue)?.value.orEmpty(),
                modelId = (model as? ConfigValue.StringValue)?.value.orEmpty()
            )
            putIfChanged(
                LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY,
                ConfigValue.StringValue(selection.category.id)
            )
            putIfChanged(
                LegacyProviderConfigFields.Tencent.ENGINE_TYPE,
                ConfigValue.StringValue(selection.model.id)
            )
        }
        return if (changed) updated.toMap() else null
    }

    private fun trimTencentProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue> {
        var trimmed: MutableMap<String, ConfigValue>? = null
        LegacyProviderConfigFields.Tencent.fields.forEach { spec ->
            if (!spec.trim) return@forEach
            val current = values[spec.key] as? ConfigValue.StringValue ?: return@forEach
            val value = current.value.trim()
            if (value == current.value) return@forEach
            val target = trimmed ?: values.toMutableMap().also { trimmed = it }
            target[spec.key] = ConfigValue.StringValue(value)
        }
        return trimmed ?: values
    }

    internal fun normalizeTencentConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = normalizeTencentProfileValues(profile.values)
            if (normalized == null) profile else profile.copy(values = normalized)
        }
    )

    private fun upgradeExistingTencentConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.TENCENT) ?: return
        val normalized = normalizeTencentConfig(existing)
        if (normalized != existing) store.write(ProviderId.TENCENT, normalized)
    }

    private fun buildDashScopeValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.DashScope.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()

        val modelKey = LegacyProviderConfigFields.DashScope.MODEL
        if (includeDefaults) {
            val rawModel = source.string(KEY_DASH_ASR_MODEL, "").trim()
            val model = if (rawModel.isNotEmpty()) {
                DashScopePrefsCompat.normalizeDashAsrModel(rawModel)
            } else {
                DashScopePrefsCompat.deriveDashAsrModelFromLegacyFlags(
                    streaming = source.boolean(KEY_DASH_STREAMING_ENABLED, false),
                    funAsr = source.boolean(KEY_DASH_FUNASR_ENABLED, false)
                )
            }
            values[modelKey] = ConfigValue.StringValue(model)
        } else {
            when {
                presentSource.has(KEY_DASH_ASR_MODEL) -> {
                    val rawModel = source.string(KEY_DASH_ASR_MODEL, "").trim()
                    values[modelKey] = ConfigValue.StringValue(
                        DashScopePrefsCompat.normalizeDashAsrModel(rawModel)
                    )
                }

                presentSource.has(KEY_DASH_STREAMING_ENABLED) || presentSource.has(KEY_DASH_FUNASR_ENABLED) -> {
                    values[modelKey] = ConfigValue.StringValue(
                        DashScopePrefsCompat.deriveDashAsrModelFromLegacyFlags(
                            streaming = source.boolean(KEY_DASH_STREAMING_ENABLED, false),
                            funAsr = source.boolean(KEY_DASH_FUNASR_ENABLED, false)
                        )
                    )
                }
            }
        }
        return normalizeDashScopeProfileValues(values) ?: values
    }

    internal fun normalizeDashScopeProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val updated = values.toMutableMap()
        var changed = false
        fun putIfChanged(key: String, value: ConfigValue) {
            if (updated[key] != value) {
                updated[key] = value
                changed = true
            }
        }

        LegacyProviderConfigFields.DashScope.fields.forEach { spec ->
            if (!spec.trim) return@forEach
            val current = updated[spec.key] as? ConfigValue.StringValue ?: return@forEach
            val trimmed = current.value.trim()
            if (trimmed != current.value) {
                putIfChanged(spec.key, ConfigValue.StringValue(trimmed))
            }
        }
        val model = updated[LegacyProviderConfigFields.DashScope.MODEL]
        if (model is ConfigValue.StringValue) {
            putIfChanged(
                LegacyProviderConfigFields.DashScope.MODEL,
                ConfigValue.StringValue(DashScopePrefsCompat.normalizeDashAsrModel(model.value))
            )
        }
        val region = updated[LegacyProviderConfigFields.DashScope.REGION]
        if (region is ConfigValue.StringValue) {
            putIfChanged(
                LegacyProviderConfigFields.DashScope.REGION,
                ConfigValue.StringValue(DashScopePrefsCompat.normalizeDashRegion(region.value))
            )
        }
        val language = updated[LegacyProviderConfigFields.DashScope.LANGUAGE]
        when (language) {
            is ConfigValue.StringValue ->
                putIfChanged(
                    LegacyProviderConfigFields.DashScope.LANGUAGE,
                    ConfigValue.StringListValue(DashScopePrefsCompat.parseDashLanguages(language.value))
                )

            is ConfigValue.StringListValue ->
                putIfChanged(
                    LegacyProviderConfigFields.DashScope.LANGUAGE,
                    ConfigValue.StringListValue(
                        DashScopePrefsCompat.parseDashLanguages(language.value.joinToString(","))
                    )
                )

            else -> Unit
        }
        return if (changed) updated.toMap() else null
    }

    internal fun normalizeDashScopeConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = normalizeDashScopeProfileValues(profile.values)
            if (normalized == null) profile else profile.copy(values = normalized)
        }
    )

    private fun upgradeExistingDashScopeConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.DASHSCOPE) ?: return
        val normalized = normalizeDashScopeConfig(existing)
        if (normalized != existing) store.write(ProviderId.DASHSCOPE, normalized)
    }

    internal fun normalizeVolcModel(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty()) VolcAsrModelCatalog.DEFAULT_ID else trimmed
    }

    internal fun normalizeVolcLanguage(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() ||
            trimmed.equals(LegacyProviderConfigFields.Volc.AUTO_LANGUAGE, ignoreCase = true)
        ) {
            LegacyProviderConfigFields.Volc.AUTO_LANGUAGE
        } else {
            trimmed
        }
    }

    private fun buildVolcValues(
        source: LegacyValueSource,
        presentSource: LegacyValueSource,
        includeDefaults: Boolean
    ): Map<String, ConfigValue> {
        val values = readFieldValues(
            source = source,
            presentSource = presentSource,
            specs = LegacyProviderConfigFields.Volc.fields,
            includeDefaults = includeDefaults,
            sourceKey = { it.legacyKey }
        ).toMutableMap()

        val modelKey = LegacyProviderConfigFields.Volc.MODEL
        val rawModel = source.string(KEY_VOLC_ASR_MODEL, "").trim()
        val hasLegacyFlags = presentSource.has(KEY_VOLC_STREAMING_ENABLED) ||
            presentSource.has(KEY_VOLC_FILE_STANDARD_ENABLED) ||
            presentSource.has(KEY_VOLC_MODEL_V2_ENABLED)
        val legacyModel = {
            VolcAsrModelCatalog.fromLegacyFlags(
                streaming = source.boolean(KEY_VOLC_STREAMING_ENABLED, true),
                fileStandard = source.boolean(KEY_VOLC_FILE_STANDARD_ENABLED, true),
                modelV2 = source.boolean(KEY_VOLC_MODEL_V2_ENABLED, true)
            ).id
        }
        when {
            includeDefaults -> {
                values[modelKey] = ConfigValue.StringValue(
                    if (rawModel.isNotEmpty()) normalizeVolcModel(rawModel) else legacyModel()
                )
            }
            presentSource.has(KEY_VOLC_ASR_MODEL) -> {
                values[modelKey] = ConfigValue.StringValue(
                    when {
                        rawModel.isNotEmpty() -> normalizeVolcModel(rawModel)
                        hasLegacyFlags -> legacyModel()
                        else -> VolcAsrModelCatalog.DEFAULT_ID
                    }
                )
            }
            hasLegacyFlags -> {
                values[modelKey] = ConfigValue.StringValue(legacyModel())
            }
        }
        return normalizeVolcProfileValues(values) ?: values
    }

    internal fun normalizeVolcProfileValues(
        values: Map<String, ConfigValue>
    ): Map<String, ConfigValue>? {
        val updated = values.toMutableMap()
        var changed = false
        fun putIfChanged(key: String, value: ConfigValue) {
            if (updated[key] != value) {
                updated[key] = value
                changed = true
            }
        }
        LegacyProviderConfigFields.Volc.fields.forEach { spec ->
            if (!spec.trim) return@forEach
            val current = updated[spec.key] as? ConfigValue.StringValue ?: return@forEach
            val trimmed = current.value.trim()
            if (trimmed != current.value) {
                putIfChanged(spec.key, ConfigValue.StringValue(trimmed))
            }
        }
        val model = updated[LegacyProviderConfigFields.Volc.MODEL]
        if (model is ConfigValue.StringValue) {
            val normalized = normalizeVolcModel(model.value)
            if (normalized != model.value) {
                putIfChanged(LegacyProviderConfigFields.Volc.MODEL, ConfigValue.StringValue(normalized))
            }
        }
        val language = updated[LegacyProviderConfigFields.Volc.LANGUAGE]
        if (language is ConfigValue.StringValue) {
            val normalized = normalizeVolcLanguage(language.value)
            if (normalized != language.value) {
                putIfChanged(LegacyProviderConfigFields.Volc.LANGUAGE, ConfigValue.StringValue(normalized))
            }
        }
        return if (changed) updated.toMap() else null
    }

    internal fun normalizeVolcConfig(config: ProviderConfigProfiles): ProviderConfigProfiles = config.copy(
        profiles = config.profiles.map { profile ->
            val normalized = normalizeVolcProfileValues(profile.values)
            if (normalized == null) profile else profile.copy(values = normalized)
        }
    )

    private fun upgradeExistingVolcConfig(store: ProviderConfigStore) {
        val existing = store.read(ProviderId.VOLC) ?: return
        val normalized = normalizeVolcConfig(existing)
        if (normalized != existing) store.write(ProviderId.VOLC, normalized)
    }

    private fun normalizeSiliconFlowValues(values: MutableMap<String, ConfigValue>) {
        if (LegacyProviderConfigFields.SiliconFlow.API_KEY in values) {
            val rawApiKey = (values[LegacyProviderConfigFields.SiliconFlow.API_KEY] as? ConfigValue.StringValue)?.value.orEmpty()
            val builtinApiKey = BuildConfig.SF_FREE_API_KEY
            if (builtinApiKey.isNotBlank() && rawApiKey == builtinApiKey) {
                values[LegacyProviderConfigFields.SiliconFlow.API_KEY] = ConfigValue.StringValue("")
            }
        }
        if (LegacyProviderConfigFields.SiliconFlow.MODEL in values) {
            val model = (values[LegacyProviderConfigFields.SiliconFlow.MODEL] as? ConfigValue.StringValue)?.value.orEmpty()
            if (model.isBlank()) {
                values[LegacyProviderConfigFields.SiliconFlow.MODEL] = ConfigValue.StringValue(Prefs.DEFAULT_SF_MODEL)
            }
        }
    }

    private fun buildSelection(
        source: LegacyValueSource,
        onlyProvided: Boolean
    ): LegacyProviderSelection {
        val freeEnabled = source.boolean(KEY_SF_FREE_ASR_ENABLED, true)
        val primaryRaw: String?
        val backupRaw: String?
        if (onlyProvided) {
            primaryRaw = if (source.has(KEY_ASR_VENDOR)) source.string(KEY_ASR_VENDOR, "") else null
            backupRaw = if (source.has(KEY_BACKUP_ASR_VENDOR)) source.string(KEY_BACKUP_ASR_VENDOR, "") else null
        } else {
            primaryRaw = source.string(KEY_ASR_VENDOR, AsrVendor.SiliconFlow.id)
            val storedBackup = source.string(KEY_BACKUP_ASR_VENDOR, "")
            backupRaw = if (storedBackup.isBlank()) primaryRaw else storedBackup
        }
        return LegacyProviderSelection(
            primaryProviderId = primaryRaw?.let { mapLegacyVendorId(it, freeEnabled) },
            backupProviderId = backupRaw?.let { mapLegacyVendorId(it, freeEnabled) }
        )
    }

    private fun mapLegacyVendorId(rawId: String?, freeEnabled: Boolean): ProviderId? {
        val normalized = LegacyVendorIdMapper.normalize(rawId) ?: return null
        LegacyVendorIdMapper.findProviderId(normalized)?.let { mapped ->
            return if (mapped == ProviderId.SILICONFLOW && freeEnabled) {
                ProviderId.SILICONFLOW_FREE
            } else {
                mapped
            }
        }
        return parseProviderIdOrNull(normalized)
    }

    private fun singleProfileConfig(values: Map<String, ConfigValue>): ProviderConfigProfiles {
        val profileId = ProviderConfigStore.DEFAULT_PROFILE_ID
        return ProviderConfigProfiles(
            activeProfileId = profileId,
            profiles = listOf(
                ProviderConfigProfile(
                    id = profileId,
                    name = ProviderConfigStore.DEFAULT_PROFILE_ID,
                    values = values
                )
            )
        )
    }

    private fun mergeOpenAiBackup(
        backup: JSONObject,
        backupSource: LegacyValueSource,
        combinedSource: LegacyValueSource,
        prefsSource: LegacyValueSource,
        store: ProviderConfigStore,
        defaultProfileName: String
    ): Boolean {
        val overlay = buildOpenAiBackupOverlay(
            backup = backup,
            backupSource = backupSource,
            combinedSource = combinedSource
        ) ?: return false
        val fallbackConfig = buildOpenAiProfiles(
            source = prefsSource,
            defaultProfileName = defaultProfileName,
            includeDefaults = true
        ) ?: return false
        store.update(ProviderId.OPENAI) { existing ->
            mergeOpenAiOverlay(existing, overlay, fallbackConfig)
        }
        return true
    }

    private fun buildOpenAiBackupOverlay(
        backup: JSONObject,
        backupSource: LegacyValueSource,
        combinedSource: LegacyValueSource
    ): OpenAiBackupOverlay? {
        val profileOverlays = if (backupSource.has(KEY_OA_ASR_PROVIDERS)) {
            parseOpenAiProfileOverlays(
                raw = backupSource.string(KEY_OA_ASR_PROVIDERS, ""),
                omitPrompts = backup.optBoolean(OPENAI_OMIT_PROVIDER_PROMPTS, false)
            ).takeIf { it.isNotEmpty() }
        } else {
            null
        }
        if (profileOverlays != null) {
            val activeId = if (backupSource.has(KEY_OA_ASR_ACTIVE_ID)) {
                backupSource.string(KEY_OA_ASR_ACTIVE_ID, "").trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
            return OpenAiBackupOverlay(
                profiles = profileOverlays,
                activeProfileId = activeId,
                singleValues = emptyMap(),
                promptOverrides = emptyMap()
            )
        }

        val rawSingleValues = readFieldValues(
            source = combinedSource,
            presentSource = backupSource,
            specs = LegacyProviderConfigFields.OpenAi.fields,
            includeDefaults = false,
            sourceKey = { it.legacyKey }
        )
        val singleValues = normalizeOpenAiLanguageValues(rawSingleValues) ?: rawSingleValues
        val promptOverrides = parseOpenAiPromptOverrides(backup.optJSONObject(OPENAI_PROVIDER_PROMPTS))
        if (singleValues.isEmpty() && promptOverrides.isEmpty()) return null
        return OpenAiBackupOverlay(
            profiles = null,
            activeProfileId = null,
            singleValues = singleValues,
            promptOverrides = promptOverrides
        )
    }

    private fun parseOpenAiProfileOverlays(
        raw: String,
        omitPrompts: Boolean
    ): List<OpenAiProfileOverlay> {
        if (raw.isBlank()) return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        val overlays = ArrayList<OpenAiProfileOverlay>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue
            val name = if (item.has("name") && !item.isNull("name")) {
                item.optString("name", "").trim()
            } else {
                null
            }
            val itemSource = JsonLegacyValueSource(item)
            val rawValues = readFieldValues(
                source = itemSource,
                presentSource = itemSource,
                specs = LegacyProviderConfigFields.OpenAi.fields,
                includeDefaults = false,
                sourceKey = { it.key }
            )
            val values = (normalizeOpenAiLanguageValues(rawValues) ?: rawValues).toMutableMap()
            if (omitPrompts) {
                values.remove(LegacyProviderConfigFields.OpenAi.PROMPT)
            }
            overlays += OpenAiProfileOverlay(id = id, name = name, values = values)
        }
        return overlays
    }

    private fun parseOpenAiPromptOverrides(prompts: JSONObject?): Map<String, String> {
        if (prompts == null) return emptyMap()
        return buildMap {
            prompts.keys().forEach { id ->
                if (!prompts.isNull(id)) {
                    put(id, prompts.optString(id, "").trim())
                }
            }
        }
    }

    private fun mergeOpenAiOverlay(
        existing: ProviderConfigProfiles?,
        overlay: OpenAiBackupOverlay,
        fallbackConfig: ProviderConfigProfiles
    ): ProviderConfigProfiles {
        val baseConfig = normalizeOpenAiConfig(existing ?: fallbackConfig)
        val incomingProfiles = overlay.profiles
        if (incomingProfiles != null) {
            val baseById = baseConfig.profiles.associateBy { it.id }
            val mergedProfiles = incomingProfiles.map { incoming ->
                val previous = baseById[incoming.id]
                val rawValues = if (previous != null) {
                    previous.values + incoming.values
                } else {
                    openAiProfileDefaults() + incoming.values
                }
                val values = normalizeOpenAiLanguageValues(rawValues) ?: rawValues
                ProviderConfigProfile(
                    id = incoming.id,
                    name = incoming.name ?: previous?.name ?: "",
                    values = values
                )
            }
            val activeId = overlay.activeProfileId?.takeIf { id -> mergedProfiles.any { it.id == id } }
                ?: baseConfig.activeProfileId.takeIf { id -> mergedProfiles.any { it.id == id } }
                ?: mergedProfiles.first().id
            return ProviderConfigProfiles(activeProfileId = activeId, profiles = mergedProfiles)
        }

        val activeId = baseConfig.activeProfileId
        var profiles = baseConfig.profiles.map { profile ->
            if (profile.id == activeId && overlay.singleValues.isNotEmpty()) {
                profile.copy(values = profile.values + overlay.singleValues)
            } else {
                profile
            }
        }
        if (overlay.promptOverrides.isNotEmpty()) {
            profiles = profiles.map { profile ->
                val prompt = overlay.promptOverrides[profile.id] ?: return@map profile
                profile.copy(
                    values = profile.values + (LegacyProviderConfigFields.OpenAi.PROMPT to ConfigValue.StringValue(prompt))
                )
            }
        }
        return normalizeOpenAiConfig(baseConfig.copy(profiles = profiles))
    }

    private fun openAiProfileDefaults(): Map<String, ConfigValue> = LegacyProviderConfigFields.OpenAi.fields.associateTo(linkedMapOf()) { spec -> spec.key to spec.profileDefaultValue }

    private fun mergeSingleProfilePartial(
        providerId: ProviderId,
        partial: Map<String, ConfigValue>,
        store: ProviderConfigStore,
        fallbackConfig: ProviderConfigProfiles?,
        normalize: ((MutableMap<String, ConfigValue>, Map<String, ConfigValue>?) -> Unit)? = null
    ) {
        store.update(providerId) { existing ->
            if (existing == null) {
                val fallbackValues = fallbackConfig?.activeProfile?.values
                val values = (fallbackValues.orEmpty() + partial).toMutableMap()
                normalize?.invoke(values, fallbackValues)
                singleProfileConfig(values)
            } else {
                val activeId = existing.activeProfileId
                existing.copy(
                    profiles = existing.profiles.map { profile ->
                        if (profile.id == activeId) {
                            val values = (profile.values + partial).toMutableMap()
                            normalize?.invoke(values, profile.values)
                            profile.copy(values = values)
                        } else {
                            profile
                        }
                    }
                )
            }
        }
    }

    private data class OpenAiProfileOverlay(
        val id: String,
        val name: String?,
        val values: Map<String, ConfigValue>
    )

    private data class OpenAiBackupOverlay(
        val profiles: List<OpenAiProfileOverlay>?,
        val activeProfileId: String?,
        val singleValues: Map<String, ConfigValue>,
        val promptOverrides: Map<String, String>
    )

    private class OpenAiProfileValueSource(
        private val profile: Prefs.OpenAiAsrProvider
    ) : LegacyValueSource {
        override fun has(key: String): Boolean = true

        override fun string(key: String, default: String): String = when (key) {
            LegacyProviderConfigFields.OpenAi.ENDPOINT -> profile.endpoint
            LegacyProviderConfigFields.OpenAi.API_KEY -> profile.apiKey
            LegacyProviderConfigFields.OpenAi.MODEL -> profile.model
            LegacyProviderConfigFields.OpenAi.PROMPT -> profile.prompt
            LegacyProviderConfigFields.OpenAi.LANGUAGE -> profile.language
            else -> error("Unsupported OpenAI profile string field: $key")
        }

        override fun boolean(key: String, default: Boolean): Boolean = when (key) {
            LegacyProviderConfigFields.OpenAi.STREAMING_ENABLED -> profile.streamingEnabled
            LegacyProviderConfigFields.OpenAi.USE_COMPLETIONS -> profile.useCompletions
            LegacyProviderConfigFields.OpenAi.USE_PROMPT -> profile.usePrompt
            else -> error("Unsupported OpenAI profile boolean field: $key")
        }

        override fun float(key: String, default: Float): Float = default

        override fun int(key: String, default: Int): Int = default
    }

    private interface LegacyValueSource {
        fun has(key: String): Boolean

        fun string(key: String, default: String): String

        fun boolean(key: String, default: Boolean): Boolean

        fun float(key: String, default: Float): Float

        fun int(key: String, default: Int): Int
    }

    private class PrefsLegacyValueSource(private val prefs: Prefs) : LegacyValueSource {
        private val sp = prefs.appContext.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)

        override fun has(key: String): Boolean = sp.contains(key)

        override fun string(key: String, default: String): String = prefs.getPrefString(key, default)

        override fun boolean(key: String, default: Boolean): Boolean = prefs.getPrefBoolean(key, default)

        override fun float(key: String, default: Float): Float = when (val raw = sp.all[key]) {
            null -> default
            is Number -> raw.toFloat()
            is String -> raw.trim().toFloatOrNull() ?: default
            else -> default
        }

        override fun int(key: String, default: Int): Int = when (val raw = sp.all[key]) {
            null -> default
            is Number -> raw.toDouble().takeIf { it.isFinite() }?.roundToInt() ?: default
            is String -> raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt() ?: default
            else -> default
        }
    }

    private class JsonLegacyValueSource(private val value: JSONObject) : LegacyValueSource {
        override fun has(key: String): Boolean = value.has(key) && !value.isNull(key)

        override fun string(key: String, default: String): String = if (has(key)) value.optString(key, default) else default

        override fun boolean(key: String, default: Boolean): Boolean = if (has(key)) value.optBoolean(key, default) else default

        override fun float(key: String, default: Float): Float = if (!has(key)) {
            default
        } else {
            when (val raw = value.opt(key)) {
                is Number -> raw.toFloat()
                is String -> raw.trim().toFloatOrNull() ?: default
                else -> default
            }
        }

        override fun int(key: String, default: Int): Int = if (!has(key)) {
            default
        } else {
            when (val raw = value.opt(key)) {
                is Number -> raw.toDouble().takeIf { it.isFinite() }?.roundToInt() ?: default
                is String -> raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt() ?: default
                else -> default
            }
        }
    }

    private class OverlayLegacyValueSource(
        private val primary: LegacyValueSource,
        private val fallback: LegacyValueSource
    ) : LegacyValueSource {
        override fun has(key: String): Boolean = primary.has(key)

        override fun string(key: String, default: String): String = if (primary.has(key)) primary.string(key, default) else fallback.string(key, default)

        override fun boolean(key: String, default: Boolean): Boolean = if (primary.has(key)) primary.boolean(key, default) else fallback.boolean(key, default)

        override fun float(key: String, default: Float): Float = if (primary.has(key)) primary.float(key, default) else fallback.float(key, default)

        override fun int(key: String, default: Int): Int = if (primary.has(key)) primary.int(key, default) else fallback.int(key, default)
    }
}
