/**
 * Compose ASR 设置页选择弹层的状态构造辅助函数。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import android.util.Log
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorRecommendations
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.isAsrProviderConfigured
import com.brycewg.asrkb.asr.isAsrVendorConfigured
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.asr.provider.supportsBackupJsExecution
import com.brycewg.asrkb.asr.provider.supportsPrimaryJsExecution
import com.brycewg.asrkb.plugin.local.LocalSherpaConfig
import com.brycewg.asrkb.plugin.local.localSherpaModelStatus
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.AsrVendorTag
import com.brycewg.asrkb.ui.AsrVendorUi
import com.brycewg.asrkb.ui.settings.compose.components.ProviderIconBadge
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceGroup
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceItem
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceTag
import com.brycewg.asrkb.ui.settings.compose.components.isSchemaRequiredConfigSatisfied
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.components.settingsChoiceSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PROVIDER_PICKER_LOG_TAG = "AsrPickerSheetFactories"

internal fun asrSimpleChoiceSheetState(
    context: Context,
    titleResId: Int,
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
): SettingsChoiceSheetState? = settingsChoiceSheetState(
    title = context.getString(titleResId),
    items = items,
    selectedIndex = selectedIndex,
    onSelected = onSelected
)

internal fun asrStringChoiceSheetState(
    context: Context,
    titleResId: Int,
    items: List<String>,
    selectedItem: String,
    fallbackItem: String,
    onSelected: (String) -> Unit
): SettingsChoiceSheetState? = asrSimpleChoiceSheetState(
    context = context,
    titleResId = titleResId,
    items = items,
    selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
) { selectedIdx ->
    onSelected(items.getOrElse(selectedIdx) { fallbackItem })
}

internal fun <T> asrValueChoiceSheetState(
    context: Context,
    titleResId: Int,
    options: List<T>,
    selectedValue: String,
    fallbackValue: String,
    valueOf: (T) -> String,
    labelOf: (T) -> String,
    onSelected: (String) -> Unit
): SettingsChoiceSheetState? = asrSimpleChoiceSheetState(
    context = context,
    titleResId = titleResId,
    items = options.map(labelOf),
    selectedIndex = options.indexOfFirst { valueOf(it) == selectedValue }.coerceAtLeast(0)
) { selectedIdx ->
    onSelected(options.getOrNull(selectedIdx)?.let(valueOf) ?: fallbackValue)
}

internal fun sfFreeAsrModelChoiceSheetState(
    context: Context,
    selectedModel: String,
    onSelected: (String) -> Unit
): SettingsChoiceSheetState? = asrStringChoiceSheetState(
    context = context,
    titleResId = R.string.label_sf_model_select,
    items = Prefs.SF_FREE_ASR_MODELS,
    selectedItem = selectedModel,
    fallbackItem = Prefs.DEFAULT_SF_FREE_ASR_MODEL,
    onSelected = onSelected
)

internal fun sfPaidAsrModelChoiceSheetState(
    context: Context,
    selectedModel: String,
    onSelected: (String) -> Unit
): SettingsChoiceSheetState? = asrStringChoiceSheetState(
    context = context,
    titleResId = R.string.label_sf_model_select,
    items = siliconFlowPaidModels(),
    selectedItem = selectedModel,
    fallbackItem = Prefs.DEFAULT_SF_MODEL,
    onSelected = onSelected
)

private data class ProviderChoiceCandidate(
    val providerId: ProviderId,
    val title: String,
    val icon: PluginIconSpec?,
    val isLocal: Boolean,
    val tags: List<SettingsChoiceTag>,
    val recommended: Boolean,
    val configured: Boolean
)

internal fun asrPrimaryProviderChoiceSheetState(
    context: Context,
    prefs: Prefs,
    titleResId: Int,
    selectedProviderId: ProviderId,
    recommendationLanguage: String,
    jsConfiguredById: Map<ProviderId, Boolean> = emptyMap(),
    onSelected: (ProviderId) -> Unit
): SettingsChoiceSheetState = asrProviderChoiceSheetState(
    context = context,
    prefs = prefs,
    titleResId = titleResId,
    selectedProviderId = selectedProviderId,
    recommendationLanguage = recommendationLanguage,
    target = AsrProviderChoiceTarget.PRIMARY,
    jsConfiguredById = jsConfiguredById,
    onSelected = onSelected
)

internal fun asrBackupProviderChoiceSheetState(
    context: Context,
    prefs: Prefs,
    titleResId: Int,
    selectedProviderId: ProviderId,
    recommendationLanguage: String,
    jsConfiguredById: Map<ProviderId, Boolean> = emptyMap(),
    onSelected: (ProviderId) -> Unit
): SettingsChoiceSheetState = asrProviderChoiceSheetState(
    context = context,
    prefs = prefs,
    titleResId = titleResId,
    selectedProviderId = selectedProviderId,
    recommendationLanguage = recommendationLanguage,
    target = AsrProviderChoiceTarget.BACKUP,
    jsConfiguredById = jsConfiguredById,
    onSelected = onSelected
)

private fun asrProviderChoiceSheetState(
    context: Context,
    prefs: Prefs,
    titleResId: Int,
    selectedProviderId: ProviderId,
    recommendationLanguage: String,
    target: AsrProviderChoiceTarget,
    jsConfiguredById: Map<ProviderId, Boolean>,
    onSelected: (ProviderId) -> Unit
): SettingsChoiceSheetState {
    val hiddenProviderIds = prefs.hiddenProviderIds()
    val recommendedVendors = AsrVendorRecommendations.forLanguage(recommendationLanguage)
    val pickerOrder = prefs.providerPickerOrder()
    val candidates = providerChoiceCandidates(
        context = context,
        prefs = prefs,
        hiddenProviderIds = hiddenProviderIds,
        recommendedVendors = recommendedVendors,
        target = target,
        jsConfiguredById = jsConfiguredById
    )
    val candidateItems = candidates.mapIndexed { index, candidate ->
        SettingsChoiceItem(
            title = candidate.title,
            originalIndex = index,
            recommended = candidate.recommended,
            tags = candidate.tags,
            leadingIcon = { mode ->
                ProviderIconBadge(
                    uiMode = mode,
                    icon = candidate.icon,
                    isLocal = candidate.isLocal,
                    size = 32.dp
                )
            }
        )
    }
    fun groupItems(configured: Boolean): List<SettingsChoiceItem> {
        val indices = candidates.indices
            .filter { candidates[it].configured == configured }
            .sortedBy { if (candidates[it].recommended) 0 else 1 }
        return indices.withProviderPickerOrder(pickerOrder) { index -> candidates[index].providerId }
            .map { candidateItems[it] }
    }
    val normalizedSelectedId = AsrProviderRegistry.providerIdForLegacyId(selectedProviderId.value)
        ?: selectedProviderId
    return SettingsChoiceSheetState(
        title = context.getString(titleResId),
        groups = listOf(
            SettingsChoiceGroup(
                label = context.getString(R.string.asr_vendor_group_configured),
                items = groupItems(configured = true)
            ),
            SettingsChoiceGroup(
                label = context.getString(R.string.asr_vendor_group_unconfigured),
                items = groupItems(configured = false)
            )
        ),
        selectedIndex = candidates.indexOfFirst { it.providerId == normalizedSelectedId },
        onSelected = { selectedIdx ->
            candidates.getOrNull(selectedIdx)?.let { candidate -> onSelected(candidate.providerId) }
        }
    )
}

private fun providerChoiceCandidates(
    context: Context,
    prefs: Prefs,
    hiddenProviderIds: Set<ProviderId>,
    recommendedVendors: Set<AsrVendor>,
    target: AsrProviderChoiceTarget,
    jsConfiguredById: Map<ProviderId, Boolean>
): List<ProviderChoiceCandidate> = buildList {
    // Registry descriptors are metadata-only; picker construction never reads scripts or runs QuickJS.
    AsrProviderRegistry.descriptors.forEach { descriptor ->
        if (descriptor.id in hiddenProviderIds) return@forEach
        when (descriptor.source) {
            ProviderSource.JS_BUILTIN,
            ProviderSource.JS_USER -> {
                if (!target.supportsJs(descriptor)) return@forEach
                add(
                    ProviderChoiceCandidate(
                        providerId = descriptor.id,
                        title = descriptor.displayName.resolveLocalizedText(context)
                            .ifBlank { descriptor.id.value },
                        icon = descriptor.icon,
                        isLocal = descriptor.isLocalSherpaProvider,
                        tags = AsrVendorUi.tags(descriptor).toChoiceTags(context),
                        recommended = isProviderRecommended(
                            descriptor.id,
                            descriptor.hasBuiltinBaseline,
                            recommendedVendors
                        ),
                        configured = descriptor.isJsConfigured(jsConfiguredById)
                    )
                )
            }
            ProviderSource.NATIVE_BUILTIN,
            ProviderSource.LEGACY_ONLINE -> {
                val vendor = LegacyVendorIdMapper.legacyVendorFor(descriptor.id) ?: return@forEach
                val configured = if (descriptor.id == ProviderId.SILICONFLOW_FREE) {
                    isAsrProviderConfigured(context, descriptor.id)
                } else {
                    isAsrVendorConfigured(context, prefs, vendor)
                }
                add(
                    ProviderChoiceCandidate(
                        providerId = descriptor.id,
                        title = descriptor.displayName.resolveLocalizedText(context)
                            .ifBlank { AsrVendorUi.name(context, vendor) },
                        icon = descriptor.icon,
                        isLocal = descriptor.isLocalSherpaProvider,
                        tags = AsrVendorUi.tags(descriptor).toChoiceTags(context),
                        recommended = isProviderRecommended(descriptor.id, true, recommendedVendors),
                        configured = configured
                    )
                )
            }
        }
    }
}

private fun AsrProviderChoiceTarget.supportsJs(descriptor: ProviderDescriptor): Boolean = when (this) {
    AsrProviderChoiceTarget.PRIMARY -> descriptor.supportsPrimaryJsExecution
    AsrProviderChoiceTarget.BACKUP -> descriptor.supportsBackupJsExecution
}

private fun ProviderDescriptor.configUiFields(): List<ConfigFieldSpec> = when (val ui = configUi) {
    is ProviderConfigUi.Schema -> ui.fields
    is ProviderConfigUi.LocalSherpaSchema -> ui.fields
    else -> emptyList()
}

private fun ProviderDescriptor.hasRequiredJsConfigFields(): Boolean = configUiFields().any { it.required }

private fun ProviderDescriptor.isJsConfigured(loadedById: Map<ProviderId, Boolean>): Boolean {
    if (isLocalSherpaProvider) return loadedById[id] == true
    if (!hasRequiredJsConfigFields()) return true
    return loadedById[id] == true
}

internal fun providerJsConfigCheckDescriptors(target: AsrProviderChoiceTarget): List<ProviderDescriptor> = AsrProviderRegistry.descriptors.filter { descriptor ->
    target.supportsJs(descriptor) &&
        (descriptor.isLocalSherpaProvider || descriptor.hasRequiredJsConfigFields())
}

internal suspend fun readProviderJsConfigStatuses(
    context: Context,
    configStore: ProviderConfigStore,
    descriptors: List<ProviderDescriptor>
): Map<ProviderId, Boolean> = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext ?: context
    descriptors.associate { descriptor ->
        val fields = descriptor.configUiFields()
        val configured = try {
            val activeValues = configStore.readActiveValues(descriptor.id).orEmpty()
            if (descriptor.isLocalSherpaProvider) {
                val effective = LocalSherpaConfig.mergeDefaults(fields, activeValues)
                isSchemaRequiredConfigSatisfied(fields, effective) &&
                    localSherpaModelStatus(appContext, descriptor, activeValues) is LocalModelCheck.Ready
            } else {
                isSchemaRequiredConfigSatisfied(fields, activeValues)
            }
        } catch (e: Exception) {
            Log.w(
                PROVIDER_PICKER_LOG_TAG,
                "Failed to read provider config for provider picker: ${descriptor.id.value}",
                e
            )
            false
        }
        descriptor.id to configured
    }
}

internal fun <T> List<T>.withProviderPickerOrder(
    pickerOrder: List<ProviderId>,
    providerId: (T) -> ProviderId
): List<T> {
    if (pickerOrder.isEmpty()) return this
    val ranks = pickerOrder.withIndex().associate { it.value to it.index }
    return sortedBy { ranks[providerId(it)] ?: Int.MAX_VALUE }
}

internal fun isProviderRecommended(
    providerId: ProviderId,
    hasBuiltinBaseline: Boolean,
    recommendedVendors: Set<AsrVendor>
): Boolean = hasBuiltinBaseline && LegacyVendorIdMapper.legacyVendorFor(providerId) in recommendedVendors

internal fun List<AsrVendorTag>.toChoiceTags(
    context: Context,
    includeRecommended: Boolean = false
): List<SettingsChoiceTag> = filter { includeRecommended || it != AsrVendorTag.Recommended }
    .map { tag ->
        SettingsChoiceTag(
            label = context.getString(tag.labelResId),
            bgColorResId = tag.bgColorResId,
            textColorResId = tag.textColorResId
        )
    }
