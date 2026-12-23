/**
 * Compose ASR 设置页路由内容。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.AsrVendorUi
import com.brycewg.asrkb.ui.settings.asr.AsrSettingsUiState
import com.brycewg.asrkb.ui.settings.asr.AsrSettingsViewModel
import com.brycewg.asrkb.ui.settings.compose.components.ProviderConfigPanel
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry

@Composable
internal fun AsrSettingsRouteContent(
    uiMode: BibiUiMode,
    context: Context,
    prefs: Prefs,
    viewModel: AsrSettingsViewModel,
    uiState: AsrSettingsUiState,
    currentProviderId: ProviderId,
    providerRegistryRevision: Long,
    innerPadding: PaddingValues,
    scrollModifier: Modifier,
    siliconFlowState: AsrSiliconFlowRouteState,
    backupState: AsrBackupSettingsRouteState,
    routeActions: AsrSettingsRouteActions
) {
    val providerDescriptor = remember(currentProviderId, providerRegistryRevision) {
        AsrProviderRegistry.descriptorFor(currentProviderId)
    }
    val backupProviderDescriptor = remember(backupState.providerId, providerRegistryRevision) {
        AsrProviderRegistry.descriptorFor(backupState.providerId)
    }
    val backupProviderName = backupProviderDescriptor
        ?.let { descriptor -> AsrVendorUi.providerName(context, descriptor) }
        ?: backupState.providerId.value
    val schemaDescriptor = providerDescriptor?.takeIf {
        it.configUi is ProviderConfigUi.Schema || it.configUi is ProviderConfigUi.LocalSherpaSchema
    }
    val nativeScreenProvider = providerDescriptor?.takeIf {
        it.id == ProviderId.SILICONFLOW_FREE && it.configUi is ProviderConfigUi.NativeScreen
    }
    var hiddenProviderIds by remember(prefs) { mutableStateOf(prefs.hiddenProviderIds()) }
    DisposableEffect(prefs) {
        val unsubscribe = prefs.observeHiddenAsrProviders {
            hiddenProviderIds = prefs.hiddenProviderIds()
        }
        onDispose { unsubscribe() }
    }
    with(routeActions) {
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("silence") {
                AsrSilenceSection(
                    uiMode = uiMode,
                    autoStopMode = uiState.recordingAutoStopMode,
                    silenceWindowMs = uiState.silenceWindowMs,
                    silenceSensitivity = uiState.silenceSensitivity,
                    recordingMaxDurationMs = uiState.recordingMaxDurationMs,
                    onAutoStopModeChange = applyRecordingAutoStopMode,
                    onWindowChange = { value ->
                        viewModel.updateSilenceWindow(value.coerceIn(300, 5000))
                    },
                    onWindowFinished = {},
                    onSensitivityChange = { value ->
                        viewModel.updateSilenceSensitivity(value.coerceIn(1, 10))
                    },
                    onSensitivityFinished = {
                        rebuildVadIfNeeded()
                    },
                    onMaxDurationChange = { value ->
                        viewModel.updateRecordingMaxDuration(value)
                    },
                    onMaxDurationFinished = {
                    }
                )
            }

            item("provider_manager") {
                val summary = if (AsrProviderRegistry.isPluginCatalogInitializing()) {
                    stringResource(R.string.asr_provider_manager_loading)
                } else {
                    val enabledCount = AsrProviderRegistry.descriptors.count { descriptor ->
                        descriptor.id !in hiddenProviderIds
                    }
                    stringResource(R.string.asr_provider_manager_summary, enabledCount)
                }
                AsrSection(uiMode = uiMode, titleRes = R.string.asr_provider_manager_section) {
                    SettingsPreference(
                        SettingsEntry.Action(
                            id = "asr_provider_manager_entry",
                            titleRes = R.string.asr_provider_manager_entry,
                            summary = summary,
                            onClick = onOpenProviderManager
                        )
                    )
                }
            }

            item("vendor") {
                when {
                    schemaDescriptor != null -> {
                        AsrSection(
                            uiMode = uiMode,
                            titleRes = R.string.label_asr_vendor
                        ) {
                            AsrValuePreference(
                                titleRes = R.string.label_asr_vendor,
                                value = schemaDescriptor.displayName.resolveLocalizedText(),
                                uiMode = uiMode,
                                highlightId = "asr_vendor",
                                index = 0,
                                count = 1,
                                onClick = showPrimaryProviderPicker
                            )
                        }
                    }

                    nativeScreenProvider != null -> {
                        AsrSection(
                            uiMode = uiMode,
                            titleRes = R.string.label_asr_vendor
                        ) {
                            val vendorGroupCount = 1 + if (siliconFlowState.sfFreeAsrEnabled) 4 else 5
                            AsrValuePreference(
                                titleRes = R.string.label_asr_vendor,
                                value = nativeScreenProvider.displayName.resolveLocalizedText(),
                                uiMode = uiMode,
                                highlightId = "asr_vendor",
                                index = 0,
                                count = vendorGroupCount,
                                onClick = showPrimaryProviderPicker
                            )
                            SiliconFlowNativeConfig(
                                uiMode = uiMode,
                                sfFreeAsrEnabled = siliconFlowState.sfFreeAsrEnabled,
                                onSfFreeAsrEnabledChange = siliconFlowState.onSfFreeAsrEnabledChange,
                                sfFreeAsrModel = siliconFlowState.sfFreeAsrModel,
                                onChooseSfFreeAsrModel = showSfFreeModelPicker,
                                sfApiKey = siliconFlowState.sfApiKey,
                                onSfApiKeyChange = siliconFlowState.onSfApiKeyChange,
                                sfModel = siliconFlowState.sfModel,
                                onChooseSfModel = showSfPaidModelPicker,
                                primaryIndexOffset = 1,
                                primaryGroupCount = vendorGroupCount
                            )
                        }
                    }

                    else -> {
                        AsrSection(
                            uiMode = uiMode,
                            titleRes = R.string.label_asr_vendor
                        ) {
                            val providerName = if (providerDescriptor != null) {
                                providerDescriptor.displayName.resolveLocalizedText()
                            } else {
                                context.getString(
                                    R.string.asr_provider_not_installed,
                                    currentProviderId.value
                                )
                            }
                            AsrValuePreference(
                                titleRes = R.string.label_asr_vendor,
                                value = providerName,
                                uiMode = uiMode,
                                highlightId = "asr_vendor",
                                index = 0,
                                count = 2,
                                onClick = showPrimaryProviderPicker
                            )
                            AsrBodyText(
                                uiMode = uiMode,
                                textRes = R.string.asr_provider_unavailable_message,
                                index = 1,
                                count = 2
                            )
                        }
                    }
                }
            }

            if (schemaDescriptor != null) {
                item("provider_config_${schemaDescriptor.id.value}") {
                    ProviderConfigPanel(
                        uiMode = uiMode,
                        descriptor = schemaDescriptor,
                        onOpenUrl = onOpenUrl,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item("backup") {
                AsrBackupRouteSection(
                    uiMode = uiMode,
                    prefs = prefs,
                    enabled = backupState.enabled,
                    providerName = backupProviderName,
                    sensitivity = backupState.sensitivity,
                    localResidency = backupState.localResidency,
                    onEnabledChange = backupState.onEnabledChange,
                    showProviderPicker = showBackupProviderPicker,
                    onSensitivityChange = backupState.onSensitivityChange,
                    onLocalResidencyChange = backupState.onLocalResidencyChange
                )
            }
        }
    }
}
