/**
 * Compose AI 设置页本地可编辑字段状态。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptPreset
import com.brycewg.asrkb.ui.settings.ai.AiPostSettingsViewModel

internal class AiSettingsLocalState(private val prefs: Prefs) {
    var postProcessEnabled by mutableStateOf(prefs.postProcessEnabled)
    var inputContextEnabled by mutableStateOf(prefs.postprocInputContextEnabled)
    var typewriterEnabled by mutableStateOf(prefs.postprocTypewriterEnabled)
    var aiEditPreferLastAsr by mutableStateOf(prefs.aiEditDefaultToLastAsr)
    var aiEditNativeEnabled by mutableStateOf(prefs.aiEditNativeEnabled)
    var skipUnderChars by mutableStateOf(prefs.postprocSkipUnderChars.coerceIn(0, 100))
    var aiEditCustomSystemPromptEnabled by mutableStateOf(prefs.aiEditCustomSystemPromptEnabled)
    var aiEditSystemPrompt by mutableStateOf(prefs.aiEditSystemPrompt)
    var sfUseFreeService by mutableStateOf(!prefs.sfFreeLlmUsePaidKey)
    var sfApiKey by mutableStateOf(prefs.getLlmVendorApiKey(LlmVendor.SF_FREE))
    var sfModel by mutableStateOf(currentSfModel(prefs))
    var sfReasoningCharThreshold by mutableStateOf(prefs.getLlmVendorReasoningCharThreshold(LlmVendor.SF_FREE))
    var sfReasoningOnJson by mutableStateOf(prefs.getLlmVendorReasoningParamsOnJson(LlmVendor.SF_FREE))
    var sfReasoningOffJson by mutableStateOf(prefs.getLlmVendorReasoningParamsOffJson(LlmVendor.SF_FREE))
    var sfCustomReasoningParamsEnabled by mutableStateOf(
        prefs.getLlmVendorCustomReasoningParamsEnabled(LlmVendor.SF_FREE)
    )
    var sfTemperature by mutableStateOf(prefs.getLlmVendorTemperature(LlmVendor.SF_FREE).coerceIn(0f, 2f))
    var sfCustomModelInputVisible by mutableStateOf(false)
    var customModelInputVisible by mutableStateOf(false)
    var focusPromptTitleAfterAdd by mutableStateOf(false)
    var focusProfileNameAfterAdd by mutableStateOf(false)

    fun refreshSfState() {
        sfUseFreeService = !prefs.sfFreeLlmUsePaidKey
        sfApiKey = prefs.getLlmVendorApiKey(LlmVendor.SF_FREE)
        sfModel = currentSfModel(prefs)
        sfReasoningCharThreshold = prefs.getLlmVendorReasoningCharThreshold(LlmVendor.SF_FREE)
        sfReasoningOnJson = prefs.getLlmVendorReasoningParamsOnJson(LlmVendor.SF_FREE)
        sfReasoningOffJson = prefs.getLlmVendorReasoningParamsOffJson(LlmVendor.SF_FREE)
        sfCustomReasoningParamsEnabled = prefs.getLlmVendorCustomReasoningParamsEnabled(LlmVendor.SF_FREE)
        sfTemperature = prefs.getLlmVendorTemperature(LlmVendor.SF_FREE).coerceIn(0f, 2f)
        sfCustomModelInputVisible = false
    }

    fun toRouteState(
        selectedVendor: LlmVendor,
        builtinConfig: AiPostSettingsViewModel.BuiltinVendorConfig,
        activeProfile: Prefs.LlmProvider?,
        activePromptPreset: PromptPreset?,
        llmTestRunning: Boolean
    ): AiSettingsRouteState = AiSettingsRouteState(
        selectedVendor = selectedVendor,
        builtinConfig = builtinConfig,
        activeProfile = activeProfile,
        activePromptPreset = activePromptPreset,
        postProcessEnabled = postProcessEnabled,
        inputContextEnabled = inputContextEnabled,
        typewriterEnabled = typewriterEnabled,
        aiEditPreferLastAsr = aiEditPreferLastAsr,
        aiEditNativeEnabled = aiEditNativeEnabled,
        skipUnderChars = skipUnderChars,
        aiEditCustomSystemPromptEnabled = aiEditCustomSystemPromptEnabled,
        aiEditSystemPrompt = aiEditSystemPrompt,
        sfUseFreeService = sfUseFreeService,
        sfApiKey = sfApiKey,
        sfModel = sfModel,
        sfReasoningCharThreshold = sfReasoningCharThreshold,
        sfReasoningOnJson = sfReasoningOnJson,
        sfReasoningOffJson = sfReasoningOffJson,
        sfCustomReasoningParamsEnabled = sfCustomReasoningParamsEnabled,
        sfTemperature = sfTemperature,
        sfCustomModelInputVisible = sfCustomModelInputVisible,
        customModelInputVisible = customModelInputVisible,
        focusProfileNameAfterAdd = focusProfileNameAfterAdd,
        focusPromptTitleAfterAdd = focusPromptTitleAfterAdd,
        llmTestRunning = llmTestRunning
    )
}

@Composable
internal fun rememberAiSettingsLocalState(prefs: Prefs): AiSettingsLocalState = remember(prefs) {
    AiSettingsLocalState(prefs)
}
