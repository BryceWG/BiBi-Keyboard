/**
 * ASR 设置页备用识别路由区块。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import com.brycewg.asrkb.asr.BackupAsrLocalResidency
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode

@Composable
internal fun AsrBackupRouteSection(
    uiMode: BibiUiMode,
    prefs: Prefs,
    enabled: Boolean,
    providerName: String,
    sensitivity: Int,
    localResidency: BackupAsrLocalResidency,
    onEnabledChange: (Boolean) -> Unit,
    showProviderPicker: () -> Unit,
    onSensitivityChange: (Int) -> Unit,
    onLocalResidencyChange: (BackupAsrLocalResidency) -> Unit
) {
    AsrBackupSection(
        uiMode = uiMode,
        enabled = enabled,
        vendorName = providerName,
        sensitivity = sensitivity,
        localResidency = localResidency,
        onEnabledChange = { checked ->
            onEnabledChange(checked)
            prefs.backupAsrEnabled = checked
        },
        onVendorClick = showProviderPicker,
        onSensitivityChange = { value ->
            onSensitivityChange(value)
            prefs.backupAsrTimeoutSensitivity = value
        },
        onLocalResidencyChange = { value ->
            onLocalResidencyChange(value)
            prefs.backupAsrLocalResidency = value
        }
    )
}
