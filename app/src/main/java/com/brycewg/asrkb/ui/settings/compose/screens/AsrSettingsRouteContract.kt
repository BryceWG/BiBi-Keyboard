/**
 * Compose ASR 设置页路由状态与动作契约。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import com.brycewg.asrkb.asr.BackupAsrLocalResidency
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs

internal data class AsrSiliconFlowRouteState(
    val sfFreeAsrEnabled: Boolean,
    val onSfFreeAsrEnabledChange: (Boolean) -> Unit,
    val sfFreeAsrModel: String,
    val sfApiKey: String,
    val onSfApiKeyChange: (String) -> Unit,
    val sfModel: String
)

internal data class AsrBackupSettingsRouteState(
    val enabled: Boolean,
    val onEnabledChange: (Boolean) -> Unit,
    val providerId: ProviderId,
    val sensitivity: Int,
    val localResidency: BackupAsrLocalResidency,
    val onSensitivityChange: (Int) -> Unit,
    val onLocalResidencyChange: (BackupAsrLocalResidency) -> Unit
)

internal data class AsrSettingsRouteActions(
    val showPrimaryProviderPicker: () -> Unit,
    val showBackupProviderPicker: () -> Unit,
    val showSfFreeModelPicker: () -> Unit,
    val showSfPaidModelPicker: () -> Unit,
    val applyRecordingAutoStopMode: (Prefs.RecordingAutoStopMode) -> Unit,
    val applyAutoStopSwitch: (Boolean) -> Unit,
    val rebuildVadIfNeeded: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    val onOpenProviderManager: () -> Unit
)
