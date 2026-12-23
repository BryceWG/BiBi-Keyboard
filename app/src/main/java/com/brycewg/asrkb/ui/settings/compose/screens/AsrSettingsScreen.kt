/**
 * Compose 语音识别设置页。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.VadDetector
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.asr.AsrSettingsViewModel
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFeatureExplainerDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.settingsFeatureExplainerDialogState
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsActionController
import com.brycewg.asrkb.ui.settings.compose.state.rememberAsrRecommendationLanguageState

@Composable
fun AsrSettingsScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    onOpenProviderManager: () -> Unit,
    actions: SettingsActionController
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember(context) { Prefs(context) }
    var currentProviderId by remember(context) { mutableStateOf(prefs.primaryProviderId) }
    val providerRegistryRevision by AsrProviderRegistry.revision.collectAsStateWithLifecycle()
    val recommendationLanguageState = rememberAsrRecommendationLanguageState(prefs)
    var providerChoiceSheet by remember { mutableStateOf<AsrProviderChoiceSheetRequest?>(null) }
    val viewModel: AsrSettingsViewModel = viewModel()
    remember(context, viewModel) {
        viewModel.initialize(context)
        true
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var sfFreeAsrEnabled by remember(context) { mutableStateOf(prefs.sfFreeAsrEnabled) }
    var sfFreeAsrModel by remember(context) { mutableStateOf(displaySiliconFlowFreeModel(prefs)) }
    var sfApiKey by remember(context) { mutableStateOf(prefs.sfApiKey) }
    var sfModel by remember(context) { mutableStateOf(displaySiliconFlowPaidModel(prefs)) }
    var backupAsrEnabled by remember(context) { mutableStateOf(prefs.backupAsrEnabled) }
    var backupProviderId by remember(context) { mutableStateOf(prefs.backupProviderId) }
    var backupSensitivity by remember(context) {
        mutableIntStateOf(prefs.backupAsrTimeoutSensitivity.coerceIn(0, 2))
    }
    var backupLocalResidency by remember(context) { mutableStateOf(prefs.backupAsrLocalResidency) }
    var choiceSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var featureExplainerDialog by remember { mutableStateOf<SettingsFeatureExplainerDialogState?>(null) }
    var messageDialog by remember { mutableStateOf<SettingsMessageDialogState?>(null) }

    fun refreshSiliconFlowState() {
        sfFreeAsrEnabled = prefs.sfFreeAsrEnabled
        sfFreeAsrModel = displaySiliconFlowFreeModel(prefs)
        sfApiKey = prefs.sfApiKey
        sfModel = displaySiliconFlowPaidModel(prefs)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshFromPrefs()
                currentProviderId = prefs.primaryProviderId
                backupAsrEnabled = prefs.backupAsrEnabled
                backupProviderId = prefs.backupProviderId
                backupSensitivity = prefs.backupAsrTimeoutSensitivity.coerceIn(0, 2)
                backupLocalResidency = prefs.backupAsrLocalResidency
                refreshSiliconFlowState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun showAsrMessage(messageRes: Int) {
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.title_asr_settings),
            message = context.getString(messageRes),
            confirmText = context.getString(android.R.string.ok)
        )
    }

    fun selectPrimaryProvider(providerId: ProviderId) {
        viewModel.updatePrimaryProvider(providerId)
        currentProviderId = prefs.primaryProviderId
        backupProviderId = prefs.backupProviderId
        refreshSiliconFlowState()
    }

    fun selectBackupProvider(providerId: ProviderId) {
        prefs.backupProviderId = providerId
        backupProviderId = prefs.backupProviderId
    }

    fun showPrimaryProviderPicker() {
        providerChoiceSheet = AsrProviderChoiceSheetRequest(
            titleResId = R.string.label_asr_vendor,
            selectedProviderId = currentProviderId,
            target = AsrProviderChoiceTarget.PRIMARY,
            onSelected = ::selectPrimaryProvider
        )
    }

    fun showBackupProviderPicker() {
        providerChoiceSheet = AsrProviderChoiceSheetRequest(
            titleResId = R.string.label_backup_asr_vendor,
            selectedProviderId = backupProviderId,
            target = AsrProviderChoiceTarget.BACKUP,
            onSelected = ::selectBackupProvider
        )
    }

    fun showSfFreeModelPicker() {
        choiceSheet = sfFreeAsrModelChoiceSheetState(
            context = context,
            selectedModel = sfFreeAsrModel
        ) { model ->
            sfFreeAsrModel = model
            prefs.sfFreeAsrModel = model
        }
    }

    fun showSfPaidModelPicker() {
        choiceSheet = sfPaidAsrModelChoiceSheetState(
            context = context,
            selectedModel = sfModel
        ) { model ->
            sfModel = model
            prefs.sfModel = model
            viewModel.updateSfUseOmni(isSiliconFlowOmniModel(model))
        }
    }

    fun applyAutoStopSwitch(target: Boolean) {
        featureExplainerDialog = settingsFeatureExplainerDialogState(
            context = context,
            titleRes = R.string.label_auto_stop_silence,
            offDescRes = R.string.feature_auto_stop_silence_off_desc,
            onDescRes = R.string.feature_auto_stop_silence_on_desc,
            currentState = uiState.autoStopSilenceEnabled,
            preferenceKey = "auto_stop_silence_explained",
            onConfirm = {
                viewModel.updateAutoStopSilence(target)
                if (target) {
                    try {
                        VadDetector.preload(
                            context.applicationContext,
                            16000,
                            prefs.autoStopSilenceSensitivity
                        )
                    } catch (t: Throwable) {
                        android.util.Log.w("AsrSettingsScreen", "Failed to preload VAD", t)
                    }
                }
            }
        )
    }

    fun applyRecordingAutoStopMode(mode: Prefs.RecordingAutoStopMode) {
        when (mode) {
            Prefs.RecordingAutoStopMode.SILENCE -> {
                if (uiState.recordingAutoStopMode == Prefs.RecordingAutoStopMode.MANUAL) {
                    applyAutoStopSwitch(true)
                } else {
                    viewModel.updateRecordingAutoStopMode(mode)
                    try {
                        VadDetector.preload(
                            context.applicationContext,
                            16000,
                            prefs.autoStopSilenceSensitivity
                        )
                    } catch (t: Throwable) {
                        android.util.Log.w("AsrSettingsScreen", "Failed to preload VAD", t)
                    }
                }
            }
            Prefs.RecordingAutoStopMode.MANUAL,
            Prefs.RecordingAutoStopMode.MAX_DURATION -> viewModel.updateRecordingAutoStopMode(mode)
        }
    }

    fun rebuildVadIfNeeded() {
        if (!prefs.autoStopOnSilenceEnabled) return
        try {
            VadDetector.rebuildGlobal(
                context.applicationContext,
                16000,
                prefs.autoStopSilenceSensitivity
            )
            showAsrMessage(R.string.toast_vad_sensitivity_applied)
        } catch (t: Throwable) {
            android.util.Log.w("AsrSettingsScreen", "Failed to rebuild VAD", t)
        }
    }

    AsrScaffold(uiMode = uiMode, onBack = onBack) { innerPadding, scrollModifier ->
        AsrProviderChoiceSheet(
            request = providerChoiceSheet,
            prefs = prefs,
            languageState = recommendationLanguageState,
            uiMode = uiMode,
            onDismiss = { providerChoiceSheet = null }
        )
        AsrSettingsDialogHost(
            uiMode = uiMode,
            choiceSheet = choiceSheet,
            multiChoiceSheet = null,
            featureExplainerDialog = featureExplainerDialog,
            messageDialog = messageDialog,
            onDismissChoiceSheet = { choiceSheet = null },
            onDismissMultiChoiceSheet = {},
            onDismissFeatureExplainerDialog = { featureExplainerDialog = null },
            onDismissMessageDialog = { messageDialog = null }
        )
        AsrSettingsRouteContent(
            uiMode = uiMode,
            context = context,
            prefs = prefs,
            viewModel = viewModel,
            uiState = uiState,
            currentProviderId = currentProviderId,
            providerRegistryRevision = providerRegistryRevision,
            innerPadding = innerPadding,
            scrollModifier = scrollModifier,
            siliconFlowState = AsrSiliconFlowRouteState(
                sfFreeAsrEnabled = sfFreeAsrEnabled,
                onSfFreeAsrEnabledChange = { checked ->
                    prefs.sfFreeAsrEnabled = checked
                    prefs.primaryProviderId = if (checked) {
                        ProviderId.SILICONFLOW_FREE
                    } else {
                        ProviderId.SILICONFLOW
                    }
                    sfFreeAsrEnabled = prefs.sfFreeAsrEnabled
                    currentProviderId = prefs.primaryProviderId
                    backupProviderId = prefs.backupProviderId
                },
                sfFreeAsrModel = sfFreeAsrModel,
                sfApiKey = sfApiKey,
                onSfApiKeyChange = { value ->
                    sfApiKey = value
                    prefs.sfApiKey = value
                },
                sfModel = sfModel
            ),
            backupState = AsrBackupSettingsRouteState(
                enabled = backupAsrEnabled,
                onEnabledChange = { backupAsrEnabled = it },
                providerId = backupProviderId,
                sensitivity = backupSensitivity,
                localResidency = backupLocalResidency,
                onSensitivityChange = { backupSensitivity = it },
                onLocalResidencyChange = { backupLocalResidency = it }
            ),
            routeActions = AsrSettingsRouteActions(
                showPrimaryProviderPicker = ::showPrimaryProviderPicker,
                showBackupProviderPicker = ::showBackupProviderPicker,
                showSfFreeModelPicker = ::showSfFreeModelPicker,
                showSfPaidModelPicker = ::showSfPaidModelPicker,
                applyRecordingAutoStopMode = ::applyRecordingAutoStopMode,
                applyAutoStopSwitch = ::applyAutoStopSwitch,
                rebuildVadIfNeeded = ::rebuildVadIfNeeded,
                onOpenUrl = { url ->
                    openHttpUrl(url) { target -> actions.openUrl(target) }
                },
                onOpenProviderManager = onOpenProviderManager
            )
        )
    }
}

private fun openHttpUrl(url: String, onValid: (String) -> Unit) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    val uri = Uri.parse(trimmed)
    val scheme = uri.scheme?.lowercase()
    if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
        onValid(trimmed)
    }
}
