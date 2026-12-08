/**
 * Compose AI 设置页的选择器与模型列表操作。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptPreset
import com.brycewg.asrkb.ui.settings.ai.AiPostSettingsViewModel
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMultiChoiceSheetState

internal class AiSettingsPickerActions(
    private val context: Context,
    private val prefs: Prefs,
    private val localState: AiSettingsLocalState,
    private val viewModel: AiPostSettingsViewModel,
    private val selectedVendor: LlmVendor,
    private val builtinConfig: AiPostSettingsViewModel.BuiltinVendorConfig,
    private val profiles: List<Prefs.LlmProvider>,
    private val activeProfile: Prefs.LlmProvider?,
    private val promptPresets: List<PromptPreset>,
    private val onChoiceSheetChange: (SettingsChoiceSheetState?) -> Unit,
    private val onMultiChoiceSheetChange: (SettingsMultiChoiceSheetState?) -> Unit,
    private val onMessage: (Int) -> Unit,
    private val onFetchFailed: (String) -> Unit
) {
    fun showVendorSelectionDialog() {
        onChoiceSheetChange(
            llmVendorChoiceSheetState(
                context = context,
                prefs = prefs,
                selectedVendor = selectedVendor,
                onSelected = { vendor ->
                    if (vendor != selectedVendor) {
                        localState.sfCustomModelInputVisible = false
                        localState.customModelInputVisible = false
                        viewModel.selectVendor(prefs, vendor)
                    }
                }
            )
        )
    }

    fun showSfModelDialog() {
        onChoiceSheetChange(
            aiModelChoiceSheetState(
                context = context,
                titleRes = R.string.label_sf_free_llm_model,
                presetModels = getSfPresetModels(prefs),
                currentModel = localState.sfModel,
                customModelInputVisible = localState.sfCustomModelInputVisible,
                onCustomSelected = { localState.sfCustomModelInputVisible = true },
                onModelSelected = { selected ->
                    if (prefs.sfFreeLlmUsePaidKey) {
                        prefs.setLlmVendorModel(LlmVendor.SF_FREE, selected)
                    } else {
                        prefs.sfFreeLlmModel = selected
                    }
                    localState.sfModel = selected
                    localState.sfCustomModelInputVisible = false
                }
            )
        )
    }

    fun showBuiltinModelDialog() {
        val isTypesafe = selectedVendor == LlmVendor.TYPESAFE
        val presetModels = if (isTypesafe) {
            builtinConfig.classifierChannel.presetModelIds()
        } else {
            prefs.getLlmVendorModels(selectedVendor)
        }
        val currentModel = builtinConfig.model.ifBlank {
            if (isTypesafe) builtinConfig.classifierChannel.defaultModelId() else selectedVendor.defaultModel
        }
        onChoiceSheetChange(
            aiModelChoiceSheetState(
                context = context,
                titleRes = R.string.label_llm_model_select,
                presetModels = presetModels,
                currentModel = currentModel,
                customModelInputVisible = builtinConfig.customModelInputVisible,
                onCustomSelected = viewModel::editBuiltinCustomModel,
                onModelSelected = { selected -> viewModel.updateBuiltinModel(prefs, selected) }
            )
        )
    }

    fun showProfileDialog() {
        onChoiceSheetChange(
            aiProfileChoiceSheetState(
                context = context,
                profiles = profiles,
                selectedIndex = viewModel.getActiveLlmProviderIndex(),
                onSelected = { profile -> viewModel.selectLlmProvider(prefs, profile.id) }
            )
        )
    }

    fun showCustomModelDialog() {
        val provider = activeProfile
        val presetModels = customProviderModels(provider)
        val currentModel = provider?.model.orEmpty()
        onChoiceSheetChange(
            aiModelChoiceSheetState(
                context = context,
                titleRes = R.string.label_llm_model_select,
                presetModels = presetModels,
                currentModel = currentModel,
                customModelInputVisible = localState.customModelInputVisible,
                onCustomSelected = { localState.customModelInputVisible = true },
                onModelSelected = { selected ->
                    localState.customModelInputVisible = false
                    viewModel.updateActiveLlmProvider(prefs) { it.copy(model = selected) }
                }
            )
        )
    }

    fun showPromptPresetDialog() {
        onChoiceSheetChange(
            aiPromptPresetChoiceSheetState(
                context = context,
                promptPresets = promptPresets,
                selectedIndex = viewModel.getActivePromptPresetIndex(),
                onSelected = { preset -> viewModel.selectPromptPreset(prefs, preset.id) }
            )
        )
    }

    fun showBuiltinModelsPicker(vendor: LlmVendor, models: List<String>) {
        val currentModels = prefs.getLlmVendorModels(vendor)
        val sheetState = aiModelsMultiChoiceSheetState(
            context = context,
            models = models,
            currentModels = currentModels
        ) { selected ->
            if (selected.isEmpty()) {
                onMessage(R.string.toast_llm_models_none_selected)
                true
            } else {
                prefs.setLlmVendorModels(vendor, selected)
                val sfFreeRoute = vendor == LlmVendor.SF_FREE && !prefs.sfFreeLlmUsePaidKey
                val currentModel = if (sfFreeRoute) prefs.sfFreeLlmModel else prefs.getLlmVendorModel(vendor)
                val nextModel = nextSelectedModel(currentModel, selected)
                when {
                    vendor == LlmVendor.SF_FREE -> {
                        if (sfFreeRoute) {
                            prefs.sfFreeLlmModel = nextModel
                        } else {
                            prefs.setLlmVendorModel(vendor, nextModel)
                        }
                        localState.refreshSfState()
                    }
                    vendor == viewModel.builtinVendorConfig.value.vendor -> viewModel.updateBuiltinModel(prefs, nextModel)
                    else -> prefs.setLlmVendorModel(vendor, nextModel)
                }
                true
            }
        }
        if (sheetState == null) {
            onFetchFailed(context.getString(R.string.llm_test_failed_generic))
            return
        }
        onMultiChoiceSheetChange(sheetState)
    }

    fun showCustomModelsPicker(models: List<String>) {
        val provider = activeProfile
        val currentModels = customProviderModels(provider)
        val sheetState = aiModelsMultiChoiceSheetState(
            context = context,
            models = models,
            currentModels = currentModels
        ) { selected ->
            if (selected.isEmpty()) {
                onMessage(R.string.toast_llm_models_none_selected)
                true
            } else {
                val currentModel = provider?.model.orEmpty()
                val nextModel = nextSelectedModel(currentModel, selected)
                localState.customModelInputVisible = false
                viewModel.updateActiveLlmProvider(prefs) {
                    it.copy(models = selected, model = nextModel)
                }
                true
            }
        }
        if (sheetState == null) {
            onFetchFailed(context.getString(R.string.llm_test_failed_generic))
            return
        }
        onMultiChoiceSheetChange(sheetState)
    }
}
