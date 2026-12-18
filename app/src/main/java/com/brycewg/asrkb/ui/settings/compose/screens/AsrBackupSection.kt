/**
 * Compose ASR 设置页的备用识别引擎区块。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.BackupAsrLocalResidency
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.model.DropdownOption

@Composable
internal fun AsrBackupSection(
    uiMode: BibiUiMode,
    enabled: Boolean,
    vendorName: String,
    sensitivity: Int,
    localResidency: BackupAsrLocalResidency,
    onEnabledChange: (Boolean) -> Unit,
    onVendorClick: () -> Unit,
    onSensitivityChange: (Int) -> Unit,
    onLocalResidencyChange: (BackupAsrLocalResidency) -> Unit
) {
    AsrSection(uiMode = uiMode, titleRes = R.string.label_backup_asr_engine) {
        val itemCount = if (enabled) 7 else 1
        AsrSwitchPreference(
            id = "backup_asr_enabled",
            titleRes = R.string.label_backup_asr_enabled,
            checked = enabled,
            index = 0,
            count = itemCount,
            onCheckedChange = onEnabledChange
        )
        if (enabled) {
            AsrValuePreference(
                titleRes = R.string.label_backup_asr_vendor,
                value = vendorName,
                uiMode = uiMode,
                index = 1,
                count = itemCount,
                onClick = onVendorClick
            )
            AsrDropdownPreference(
                id = "backup_asr_timeout_sensitivity",
                titleRes = R.string.label_backup_asr_timeout_sensitivity,
                options = listOf(
                    DropdownOption("0", stringResource(R.string.option_backup_asr_timeout_sensitivity_relaxed)),
                    DropdownOption("1", stringResource(R.string.option_backup_asr_timeout_sensitivity_balanced)),
                    DropdownOption("2", stringResource(R.string.option_backup_asr_timeout_sensitivity_sensitive))
                ),
                selectedOptionId = sensitivity.toString(),
                index = 2,
                count = itemCount,
                onSelectedOptionChange = { onSensitivityChange(it.toInt()) }
            )
            AsrDropdownPreference(
                id = "backup_asr_local_residency",
                titleRes = R.string.label_backup_asr_local_residency,
                options = listOf(
                    DropdownOption(
                        BackupAsrLocalResidency.OnDemand.id,
                        stringResource(R.string.option_backup_asr_local_residency_on_demand)
                    ),
                    DropdownOption(
                        BackupAsrLocalResidency.Resident.id,
                        stringResource(R.string.option_backup_asr_local_residency_resident)
                    )
                ),
                selectedOptionId = localResidency.id,
                index = 3,
                count = itemCount,
                onSelectedOptionChange = { onLocalResidencyChange(BackupAsrLocalResidency.fromId(it)) }
            )
            AsrBodyText(
                uiMode = uiMode,
                textRes = R.string.hint_backup_asr_uses_existing_config,
                index = 4,
                count = itemCount
            )
            AsrBodyText(
                uiMode = uiMode,
                textRes = R.string.hint_backup_asr_timeout_sensitivity,
                index = 5,
                count = itemCount
            )
            AsrBodyText(
                uiMode = uiMode,
                textRes = R.string.hint_backup_asr_local_residency,
                index = 6,
                count = itemCount
            )
        }
    }
}
