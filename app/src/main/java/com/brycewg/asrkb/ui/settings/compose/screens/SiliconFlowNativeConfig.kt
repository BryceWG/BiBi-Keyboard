/**
 * Compose SiliconFlow 原生设置组件与状态辅助。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode

internal fun displaySiliconFlowFreeModel(prefs: Prefs): String = prefs.sfFreeAsrModel.ifBlank {
    Prefs.DEFAULT_SF_FREE_ASR_MODEL
}

internal fun displaySiliconFlowPaidModel(prefs: Prefs): String = prefs.sfModel.ifBlank {
    Prefs.DEFAULT_SF_MODEL
}

internal fun siliconFlowPaidModels(): List<String> = Prefs.SF_PAID_ASR_MODELS

internal fun isSiliconFlowOmniModel(model: String): Boolean = model.startsWith("Qwen/Qwen3-Omni-30B-A3B-")

@Composable
internal fun SiliconFlowNativeConfig(
    uiMode: BibiUiMode,
    sfFreeAsrEnabled: Boolean,
    onSfFreeAsrEnabledChange: (Boolean) -> Unit,
    sfFreeAsrModel: String,
    onChooseSfFreeAsrModel: () -> Unit,
    sfApiKey: String,
    onSfApiKeyChange: (String) -> Unit,
    sfModel: String,
    onChooseSfModel: () -> Unit,
    primaryIndexOffset: Int = 0,
    primaryGroupCount: Int? = null
) {
    var itemIndex = primaryIndexOffset
    val itemCount = primaryGroupCount ?: if (sfFreeAsrEnabled) 4 else 5
    AsrSwitchPreference(
        id = "sf_free_asr_enabled",
        titleRes = R.string.label_sf_free_enabled,
        checked = sfFreeAsrEnabled,
        index = itemIndex++,
        count = itemCount,
        onCheckedChange = onSfFreeAsrEnabledChange
    )
    if (sfFreeAsrEnabled) {
        AsrValuePreference(
            titleRes = R.string.label_sf_model_select,
            value = sfFreeAsrModel.ifBlank { Prefs.DEFAULT_SF_FREE_ASR_MODEL },
            uiMode = uiMode,
            index = itemIndex++,
            count = itemCount,
            onClick = onChooseSfFreeAsrModel
        )
    } else {
        AsrTextField(
            uiMode = uiMode,
            value = sfApiKey,
            onValueChange = onSfApiKeyChange,
            label = stringResource(R.string.label_sf_api_key),
            password = true,
            index = itemIndex++,
            count = itemCount
        )
        AsrValuePreference(
            titleRes = R.string.label_sf_model_select,
            value = sfModel.ifBlank { Prefs.DEFAULT_SF_MODEL },
            uiMode = uiMode,
            index = itemIndex++,
            count = itemCount,
            onClick = onChooseSfModel
        )
    }
    AsrBodyText(
        uiMode = uiMode,
        textRes = R.string.sf_free_description,
        index = itemIndex++,
        count = itemCount
    )
    SiliconFlowPoweredByImage(
        index = itemIndex,
        count = itemCount
    )
}
