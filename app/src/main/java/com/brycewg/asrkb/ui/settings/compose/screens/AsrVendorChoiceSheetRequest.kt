/**
 * 供应商选择请求与动态推荐展示，复用通用单选弹层。
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.AsrRecommendationLanguages
import com.brycewg.asrkb.ui.settings.compose.components.AsrRecommendationLanguageControl
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheet
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.state.AsrRecommendationLanguageState

internal data class AsrProviderChoiceSheetRequest(
    @param:StringRes val titleResId: Int,
    val selectedProviderId: ProviderId,
    val target: AsrProviderChoiceTarget,
    val onSelected: (ProviderId) -> Unit
)

@Composable
internal fun AsrProviderChoiceSheet(
    request: AsrProviderChoiceSheetRequest?,
    prefs: Prefs,
    languageState: AsrRecommendationLanguageState,
    uiMode: BibiUiMode,
    onDismiss: () -> Unit
) {
    if (request == null) return
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val languageTag = AsrRecommendationLanguages.resolve(context, languageState.selectedTag)
    val hiddenProviderIds = prefs.hiddenProviderIds()
    val pickerOrder = prefs.providerPickerOrder()
    val registryRevision by AsrProviderRegistry.revision.collectAsStateWithLifecycle()
    val configStore = remember(context) { ProviderConfigStore(context) }
    var jsConfiguredById by remember(request, registryRevision) {
        mutableStateOf<Map<ProviderId, Boolean>>(emptyMap())
    }
    LaunchedEffect(request, registryRevision, configStore) {
        val checkDescriptors = providerJsConfigCheckDescriptors(request.target)
        if (checkDescriptors.isEmpty()) {
            jsConfiguredById = emptyMap()
            return@LaunchedEffect
        }
        jsConfiguredById = readProviderJsConfigStatuses(context, configStore, checkDescriptors)
    }
    val sheet = remember(
        request,
        configuration,
        languageTag,
        hiddenProviderIds,
        pickerOrder,
        registryRevision,
        jsConfiguredById
    ) {
        val state = when (request.target) {
            AsrProviderChoiceTarget.PRIMARY -> asrPrimaryProviderChoiceSheetState(
                context = context,
                prefs = prefs,
                titleResId = request.titleResId,
                selectedProviderId = request.selectedProviderId,
                recommendationLanguage = languageTag,
                jsConfiguredById = jsConfiguredById,
                onSelected = request.onSelected
            )
            AsrProviderChoiceTarget.BACKUP -> asrBackupProviderChoiceSheetState(
                context = context,
                prefs = prefs,
                titleResId = request.titleResId,
                selectedProviderId = request.selectedProviderId,
                recommendationLanguage = languageTag,
                jsConfiguredById = jsConfiguredById,
                onSelected = request.onSelected
            )
        }
        state.copy(
            // 配置状态异步更新时，沿用本次打开的弹层。
            presentationKey = request,
            header = { mode ->
                AsrRecommendationLanguageControl(
                    state = languageState,
                    uiMode = mode,
                    modifier = Modifier.padding(
                        horizontal = SettingsLayoutMetrics.ComponentSpacing,
                        vertical = 12.dp
                    )
                )
            }
        )
    }
    SettingsChoiceSheet(state = sheet, uiMode = uiMode, onDismiss = onDismiss)
}
