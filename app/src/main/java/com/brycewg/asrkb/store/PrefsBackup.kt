/**
 * 设置备份与导入导出实现。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import android.util.Log
import com.brycewg.asrkb.BuildConfig
import com.brycewg.asrkb.asr.AsrVendorRegistry
import com.brycewg.asrkb.asr.AudioQualityMode
import com.brycewg.asrkb.asr.GeminiAsrMode
import com.brycewg.asrkb.asr.GeminiTranscribeModelCatalog
import com.brycewg.asrkb.asr.LlmReasoningThreshold
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.asr.VolcAsrModelCatalog
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigProfile
import com.brycewg.asrkb.asr.provider.ProviderConfigProfiles
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.asDecimalOrNull
import com.brycewg.asrkb.clipboard.ClipboardHistoryStore
import com.brycewg.asrkb.clipboard.ClipboardSyncReceiveMode
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * 设置备份/导入导出逻辑（从 [Prefs] 中拆出）。
 *
 * 约定：
 * - JSON key 与 SharedPreferences key 保持一致，确保兼容历史备份与跨版本迁移。
 * - [Prefs] 仍保留对外 API（`exportJsonString()` / `importJsonString()`），这里只做实现承载。
 */
internal object PrefsBackup {
    // 保持与 Prefs 原日志 tag 一致，便于排查
    private const val TAG = "Prefs"

    fun exportJsonString(
        prefs: Prefs,
        sections: Set<BackupSection> = BackupSection.entries.toSet()
    ): String = ProviderConfigStore.withStoreLock {
        val o = org.json.JSONObject()
        o.put("_version", 2)
        if (BackupSection.Application in sections) prefs.exportApplication(o)
        if (BackupSection.Prompts in sections) prefs.exportPrompts(o)
        if (BackupSection.Services in sections) prefs.exportServices(o, BackupSection.Prompts in sections)
        if (BackupSection.Personal in sections) prefs.exportPersonal(o)
        ProviderConfigBackup.exportToJson(prefs, o, sections)
        o.toString()
    }

    private fun Prefs.exportApplication(o: org.json.JSONObject) {
        o.put(KEY_TRIM_FINAL_TRAILING_PUNCT, trimFinalTrailingPunct)
        o.put(KEY_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD, trimFinalTrailingPunctThreshold)
        o.put(KEY_HAPTIC_FEEDBACK_LEVEL, hapticFeedbackLevel)
        o.put(KEY_MIC_HAPTIC_ENABLED, micHapticEnabled)
        o.put(KEY_MIC_TAP_TOGGLE_ENABLED, micTapToggleEnabled)
        o.put(KEY_AUTO_START_RECORDING_ON_SHOW, autoStartRecordingOnShow)
        o.put(KEY_AUTO_ENTER_AFTER_ASR, autoEnterAfterAsrEnabled)
        o.put(KEY_AUTO_SWITCH_IME_AFTER_ASR, autoSwitchImeAfterAsrEnabled)
        o.put(KEY_CONTINUOUS_CAPTURE_ENABLED, continuousCaptureEnabled)
        o.put(KEY_KEEP_SCREEN_ON_WHILE_RECORDING, keepScreenOnWhileRecording)
        o.put(KEY_DUCK_MEDIA_ON_RECORD, duckMediaOnRecordEnabled)
        o.put(KEY_AUTO_CANCEL_EMPTY_AUDIO_INPUT, autoCancelEmptyAudioInputEnabled)
        o.put(KEY_AUTO_FILTER_SILENT_AUDIO_SEGMENTS, autoFilterSilentAudioSegmentsEnabled)
        o.put(KEY_AUDIO_QUALITY_MODE, audioQualityMode.id)
        o.put(KEY_VOXLOCK_MODEL, voxLockModel.id)
        o.put(KEY_VOXLOCK_KEEP_ALIVE_MINUTES, voxLockKeepAliveMinutes)
        o.put(KEY_UPLOAD_AUDIO_COMPRESSION_ENABLED, uploadAudioCompressionEnabled)
        o.put(KEY_RECORDING_AUTO_STOP_MODE, recordingAutoStopMode.id)
        o.put(KEY_RECORDING_MAX_DURATION_MS, recordingMaxDurationMs)
        o.put(KEY_AUTO_STOP_ON_SILENCE_ENABLED, autoStopOnSilenceEnabled)
        o.put(KEY_AUTO_STOP_SILENCE_WINDOW_MS, autoStopSilenceWindowMs)
        o.put(KEY_AUTO_STOP_SILENCE_SENSITIVITY, autoStopSilenceSensitivity)
        o.put(KEY_KEYBOARD_HEIGHT_TIER, keyboardHeightTier)
        o.put(KEY_KEYBOARD_BOTTOM_PADDING_DP, keyboardBottomPaddingDp)
        o.put(KEY_IME_TABLET_FLOATING_KEYBOARD_ENABLED, imeTabletFloatingKeyboardEnabled)
        o.put(KEY_IME_FLOATING_KEYBOARD_X_FRACTION, imeFloatingKeyboardXFraction.toDouble())
        o.put(KEY_IME_FLOATING_KEYBOARD_Y_FRACTION, imeFloatingKeyboardYFraction.toDouble())
        o.put(KEY_IME_FLOATING_KEYBOARD_WIDTH_SCALE, imeFloatingKeyboardWidthScale.toDouble())
        o.put(KEY_WAVEFORM_SENSITIVITY, waveformSensitivity)
        o.put(KEY_SWAP_AI_EDIT_IME_SWITCHER, swapAiEditWithImeSwitcher)
        o.put(KEY_FCITX5_RETURN_ON_SWITCHER, fcitx5ReturnOnImeSwitch)
        o.put(KEY_RETURN_PREV_IME_ON_HIDE, returnPrevImeOnHide)
        o.put(KEY_IME_SWITCH_TARGET_ID, imeSwitchTargetId)
        o.put(KEY_HIDE_RECENT_TASK_CARD, hideRecentTaskCard)
        o.put(KEY_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE, keepAliveNotificationClickRoute)
        o.put(KEY_APP_LANGUAGE_TAG, appLanguageTag)
        o.put(KEY_ASR_RECOMMENDATION_LANGUAGE_TAG, asrRecommendationLanguageTag)
        o.put(KEY_SETTINGS_UI_MODE, settingsUiMode)
        o.put(KEY_SETTINGS_THEME_MODE, settingsThemeMode)
        o.put(KEY_SETTINGS_TOP_BAR_BLUR_MODE, settingsTopBarBlurMode.id)
        o.put(KEY_SETTINGS_FLOATING_BOTTOM_BAR_ENABLED, settingsFloatingBottomBarEnabled)
        o.put(KEY_SETTINGS_PREDICTIVE_BACK_ENABLED, settingsPredictiveBackEnabled)
        o.put(KEY_SETTINGS_SWIPE_BACK_ENABLED, settingsSwipeBackEnabled)
        o.put(KEY_SETTINGS_PAGE_SCALE, settingsPageScale.toDouble())
        o.put(KEY_APP_ICON_COLOR, appIconColor)
        o.put(KEY_APP_ICON_STYLE, appIconStyle)
        o.put(KEY_AUTO_UPDATE_CHECK_ENABLED, autoUpdateCheckEnabled)
        o.put(KEY_FLOATING_SWITCHER_ENABLED, floatingSwitcherEnabled)
        o.put(KEY_FLOATING_SWITCHER_ALPHA, floatingSwitcherAlpha)
        o.put(KEY_FLOATING_BALL_SIZE_DP, floatingBallSizeDp)
        o.put(KEY_FLOATING_POS_X, floatingBallPosX)
        o.put(KEY_FLOATING_POS_Y, floatingBallPosY)
        o.put(KEY_FLOATING_DOCK_SIDE, floatingBallDockSide)
        o.put(KEY_FLOATING_DOCK_FRACTION, floatingBallDockFraction.toDouble())
        o.put(KEY_FLOATING_DOCK_HIDDEN, floatingBallDockHidden)
        o.put(KEY_FLOATING_BALL_GESTURES, floatingBallGestureBindings.encode())
        o.put(KEY_FLOATING_MENU_LAYOUT, floatingMenuLayout.encode())
        o.put(KEY_FLOATING_RECORDING_SCREEN_ANIM, floatingRecordingScreenAnimEnabled)
        o.put(KEY_FLOATING_RECORDING_STATUS_TOAST, floatingRecordingStatusToastEnabled)
        o.put(KEY_FLOATING_RECORDING_STOP_ON_IME_HIDDEN, floatingRecordingStopOnImeHidden)
        o.put(KEY_FLOATING_RECORDING_FEEDBACK_MODE, floatingRecordingFeedbackMode.id)
        o.put(KEY_FLOATING_ASR_ENABLED, floatingAsrEnabled)
        o.put(KEY_FLOATING_ONLY_WHEN_IME_VISIBLE, floatingSwitcherOnlyWhenImeVisible)
        o.put(KEY_VOLUME_KEY_RECORDING_ENABLED, volumeKeyRecordingEnabled)
        o.put(KEY_VOLUME_KEY_RECORDING_MODE, volumeKeyRecordingMode)
        o.put(KEY_SHAKE_RECORDING_ENABLED, shakeRecordingEnabled)
        o.put(KEY_SHAKE_RECORDING_SENSITIVITY, shakeRecordingSensitivity)
        o.put(KEY_FLOATING_KEEP_ALIVE_ENABLED, floatingKeepAliveEnabled)
        o.put(KEY_FLOATING_KEEP_ALIVE_PRIVILEGED_ENABLED, floatingKeepAlivePrivilegedEnabled)

        o.put(KEY_TRANSLATION_PRELOAD, translationPreloadEnabled)
        o.put(KEY_TRANSLATION_KEEP_ALIVE, translationKeepAliveMinutes)
        o.put(KEY_TRANSLATION_ENABLED, translationEnabled)
        o.put(KEY_TRANSLATION_VENDOR, translationVendor)
        o.put(KEY_TRANSLATION_ONLINE_SOURCE, translationOnlineSourceLanguage)
        o.put(KEY_TRANSLATION_SOURCE, translationSourceLanguage)
        o.put(KEY_TRANSLATION_TARGET, translationTargetLanguage)
        o.put(KEY_POSTPROC_ENABLED, postProcessEnabled)
        o.put(KEY_POSTPROC_INPUT_CONTEXT_ENABLED, postprocInputContextEnabled)
        o.put(KEY_POSTPROC_TYPEWRITER_ENABLED, postprocTypewriterEnabled)
        o.put(KEY_AI_EDIT_DEFAULT_TO_LAST_ASR, aiEditDefaultToLastAsr)
        o.put(KEY_AI_EDIT_NATIVE_ENABLED, aiEditNativeEnabled)
        o.put(KEY_HEADSET_MIC_PRIORITY_ENABLED, headsetMicPriorityEnabled)
        // 自定义标点
        o.put(KEY_PUNCT_1, punct1)
        o.put(KEY_PUNCT_2, punct2)
        o.put(KEY_PUNCT_3, punct3)
        o.put(KEY_PUNCT_4, punct4)
        o.put(KEY_NUMPAD_CN_PUNCT, numpadCnPunctEnabled)
        // 自定义扩展按钮
        o.put(KEY_EXT_BTN_1, extBtn1.id)
        o.put(KEY_EXT_BTN_2, extBtn2.id)
        o.put(KEY_EXT_BTN_3, extBtn3.id)
        o.put(KEY_EXT_BTN_4, extBtn4.id)
        o.put(KEY_CUSTOM_KEYBOARD_LAYOUTS_JSON, customKeyboardLayoutsJson)
        try {
            o.put(KEY_SHOWN_ONBOARDING_GUIDE_V2_ONCE, hasShownOnboardingGuideV2Once)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to export onboarding guide state", t)
        }
        o.put(KEY_FLOATING_WRITE_COMPATIBILITY_PACKAGES, floatingWriteCompatibilityPackages)
        o.put(KEY_FLOATING_IME_BRIDGE_ENABLED, floatingImeBridgeEnabled)
        o.put(KEY_IME_BRIDGE_PCM_RECORDING_ENABLED, imeBridgePcmRecordingEnabled)
        // 允许外部输入法联动（AIDL）
        o.put(KEY_EXTERNAL_AIDL_ENABLED, externalAidlEnabled)
        // 远程 ASR 服务端：端口与开关可备份；Token 属于本机凭据，不写入明文导出
        o.put(KEY_REMOTE_ASR_ENABLED, remoteAsrEnabled)
        o.put(KEY_REMOTE_ASR_NOTIFICATION_ENABLED, remoteAsrNotificationEnabled)
        o.put(KEY_REMOTE_ASR_PORT, remoteAsrPort)
        o.put(KEY_REMOTE_ASR_ALLOW_NO_AUTH, remoteAsrAllowNoAuth)
        // 隐私开关
        try {
            o.put(KEY_DISABLE_ASR_HISTORY, disableAsrHistory)
            o.put(KEY_AUDIO_HISTORY_RETENTION_COUNT, audioHistoryRetentionCount)
        } catch (_: Throwable) {}
        try {
            o.put(KEY_DISABLE_USAGE_STATS, disableUsageStats)
        } catch (_: Throwable) {}
        try {
            o.put(KEY_DATA_COLLECTION_ENABLED, dataCollectionEnabled)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to export data collection enabled", t)
        }
        // AI 后处理：少于字数跳过
        try {
            o.put(KEY_POSTPROC_SKIP_UNDER_CHARS, postprocSkipUnderChars)
        } catch (_: Throwable) {}
    }

    private fun Prefs.exportPrompts(o: org.json.JSONObject) {
        o.put(
            KEY_AI_EDIT_CUSTOM_SYSTEM_PROMPT_ENABLED,
            aiEditCustomSystemPromptEnabled
        )
        o.put(KEY_AI_EDIT_SYSTEM_PROMPT, aiEditSystemPrompt)
        o.put(KEY_SF_OMNI_PROMPT, sfOmniPrompt)
        getPrefString(KEY_GEM_PROMPT, "").takeIf { it.isNotEmpty() }?.let { o.put(KEY_GEM_PROMPT, it) }
        // 兼容旧字段
        o.put(KEY_LLM_PROMPT, llmPrompt)
        o.put(KEY_LLM_PROMPT_PRESETS, promptPresetsJson)
        o.put(KEY_LLM_PROMPT_ACTIVE_ID, activePromptId)
        // 应用专属 Prompt
        o.put(KEY_APP_PROMPT_SWITCH_ENABLED, appPromptSwitchEnabled)
        o.put(KEY_APP_PROMPT_MAPPINGS, appPromptMappingsJson)
        // 自动选择提示词（润色模式）
        o.put(KEY_PROMPT_AUTO_SELECT_ENABLED, promptAutoSelectEnabled)
        o.put(KEY_PROMPT_SELECT_CANDIDATE_IDS, org.json.JSONArray(getPromptSelectionCandidateIds()))
        o.put(KEY_PROMPT_SELECTOR_MODEL, getPrefString(KEY_PROMPT_SELECTOR_MODEL, ""))
        // 语音预设
        o.put(KEY_SPEECH_PRESETS, speechPresetsJson)
        o.put(KEY_SPEECH_PRESET_ACTIVE_ID, activeSpeechPresetId)
        val fields = PrefsAsrVendorFields.backupFields.filter { it.role == VendorFieldRole.Prompt }
        PrefsAsrVendorFields.exportToJson(asVendorFieldStore(), o, fields)
        exportLegacyZhipuPrompt(o)
        exportLegacyMimoPrompt(o)
        exportLegacySiliconFlowPrompt(o)
        exportLegacyOpenAiPrompt(o)
        exportLegacyGeminiPrompt(o)
        exportLegacyDashPrompt(o)
    }

    private fun Prefs.exportServices(o: org.json.JSONObject, includePrompts: Boolean) {
        o.put(KEY_APP_KEY, getPrefString(KEY_APP_KEY, ""))
        o.put(KEY_ACCESS_KEY, getPrefString(KEY_ACCESS_KEY, ""))
        o.put(KEY_LLM_ENDPOINT, llmEndpoint)
        o.put(KEY_LLM_API_KEY, llmApiKey)
        o.put(KEY_LLM_MODEL, llmModel)
        o.put(KEY_LLM_TEMPERATURE, llmTemperature.toDouble())
        // SiliconFlow 免费/付费 LLM 配置
        o.put(KEY_SF_FREE_LLM_ENABLED, sfFreeLlmEnabled)
        o.put(KEY_SF_FREE_LLM_MODEL, sfFreeLlmModel)
        o.put(KEY_SF_FREE_LLM_USE_PAID_KEY, sfFreeLlmUsePaidKey)
        // OpenRouter ASR 字符串字段（endpoint/apiKey/model）
        // Soniox 单值语言字段保留显式导出；数组字段走 supplier schema。
        o.put(KEY_SONIOX_LANGUAGE, getPrefString(KEY_SONIOX_LANGUAGE, ""))
        // 多 LLM 配置
        o.put(KEY_LLM_PROVIDERS, llmProvidersJson)
        o.put(KEY_LLM_ACTIVE_ID, activeLlmId)
        o.put(KEY_LLM_REQUEST_MODES, llmRequestModesJson)
        o.put(KEY_JEV_TYPESAFE_API_KEY, jevTypesafeApiKey)
        o.put(KEY_JEV_PROVIDER, jevClassifierProvider.id)
        o.put(KEY_JEV_CONFIDENCE_THRESHOLD, jevConfidenceThreshold.toDouble())
        o.put(KEY_JEV_GEMINI_API_KEY, jevGeminiApiKey)
        o.put(KEY_JEV_GEMINI_MODEL, jevGeminiModel)
        o.put(KEY_JEV_LIQUID_API_KEY, jevLiquidApiKey)
        o.put(KEY_JEV_LIQUID_MODEL, jevLiquidModel)
        o.put(KEY_JEV_BASETEN_API_KEY, jevBasetenApiKey)
        o.put(KEY_JEV_BASETEN_MODEL, jevBasetenModel)
        o.put(KEY_JEV_OPENROUTER_API_KEY, jevOpenRouterApiKey)
        o.put(KEY_JEV_OPENROUTER_MODEL, jevOpenRouterModel)
        o.put(KEY_JEV_CLOUDFLARE_API_KEY, jevCloudflareApiKey)
        o.put(KEY_JEV_CLOUDFLARE_MODEL, jevCloudflareModel)
        o.put(KEY_JEV_CLOUDFLARE_ACCOUNT_ID, jevCloudflareAccountId)
        o.put(KEY_JEV_CUSTOM_ENDPOINT, jevCustomEndpoint)
        o.put(KEY_JEV_CUSTOM_API_KEY, jevCustomApiKey)
        o.put(KEY_JEV_CUSTOM_MODEL, jevCustomModel)
        // 供应商设置（通用导出）
        o.put(KEY_ASR_VENDOR, asrVendor.id)
        o.put(KEY_PRIMARY_PROVIDER_ID, primaryProviderId.value)
        o.put(KEY_BACKUP_ASR_ENABLED, backupAsrEnabled)
        o.put(KEY_BACKUP_ASR_VENDOR, backupAsrVendor.id)
        // 新格式用空字符串显式表示“备选跟随主选”；实际备选写入其 ProviderId。
        o.put(
            KEY_BACKUP_PROVIDER_ID,
            if (hasConfiguredBackupProviderSelection()) backupProviderId.value else ""
        )
        o.put(
            KEY_HIDDEN_PROVIDER_IDS,
            org.json.JSONArray(hiddenProviderIds().map { it.value }.sorted())
        )
        o.put(KEY_PROVIDER_PICKER_ORDER, org.json.JSONArray(providerPickerOrder().map { it.value }))
        o.put(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY, backupAsrTimeoutSensitivity)
        o.put(KEY_BACKUP_ASR_LOCAL_RESIDENCY, backupAsrLocalResidency.id)
        o.put(KEY_CUSTOM_DOWNLOAD_MIRRORS, org.json.JSONArray(customDownloadMirrors))
        // FireRedASR（本地 ASR）
        o.put(KEY_FR_MODEL_VARIANT, getPrefString(KEY_FR_MODEL_VARIANT, "ctc-int8"))
        o.put(KEY_FR_NUM_THREADS, getPrefInt(KEY_FR_NUM_THREADS, 2).coerceIn(1, 8))
        o.put(KEY_FR_KEEP_ALIVE_MINUTES, getPrefInt(KEY_FR_KEEP_ALIVE_MINUTES, -1))
        o.put(KEY_FR_PRELOAD_ENABLED, getPrefBoolean(KEY_FR_PRELOAD_ENABLED, true))
        o.put(KEY_FR_USE_ITN, getPrefBoolean(KEY_FR_USE_ITN, true))
        o.put(KEY_FR_PSEUDO_STREAM_ENABLED, frPseudoStreamEnabled)
        // X-ASR（本地 ASR）
        o.put(
            KEY_X_ASR_MODEL_VARIANT,
            getPrefString(KEY_X_ASR_MODEL_VARIANT, getPrefString(LEGACY_KEY_X_ASR_MODEL_VARIANT, "x-asr-480ms"))
        )
        o.put(
            KEY_X_ASR_NUM_THREADS,
            getPrefInt(KEY_X_ASR_NUM_THREADS, getPrefInt(LEGACY_KEY_X_ASR_NUM_THREADS, 2)).coerceIn(1, 8)
        )
        o.put(
            KEY_X_ASR_KEEP_ALIVE_MINUTES,
            getPrefInt(KEY_X_ASR_KEEP_ALIVE_MINUTES, getPrefInt(LEGACY_KEY_X_ASR_KEEP_ALIVE_MINUTES, -1))
        )
        o.put(
            KEY_X_ASR_PRELOAD_ENABLED,
            getPrefBoolean(
                KEY_X_ASR_PRELOAD_ENABLED,
                getPrefBoolean(LEGACY_KEY_X_ASR_PRELOAD_ENABLED, true)
            )
        )
        o.put(
            KEY_X_ASR_USE_ITN,
            getPrefBoolean(KEY_X_ASR_USE_ITN, getPrefBoolean(LEGACY_KEY_X_ASR_USE_ITN, true))
        )
        // GigaAM（本地 ASR）
        o.put(KEY_GIGA_AM_MODEL_VARIANT, getPrefString(KEY_GIGA_AM_MODEL_VARIANT, "giga-v3"))
        o.put(KEY_GIGA_AM_NUM_THREADS, getPrefInt(KEY_GIGA_AM_NUM_THREADS, 3).coerceIn(1, 8))
        o.put(KEY_GIGA_AM_PRELOAD_ENABLED, getPrefBoolean(KEY_GIGA_AM_PRELOAD_ENABLED, true))
        o.put(KEY_GIGA_AM_KEEP_ALIVE_MINUTES, getPrefInt(KEY_GIGA_AM_KEEP_ALIVE_MINUTES, -1))
        // SyncClipboard 配置
        o.put(KEY_SC_ENABLED, syncClipboardEnabled)
        o.put(KEY_SC_SERVER_BASE, syncClipboardServerBase)
        o.put(KEY_SC_USERNAME, syncClipboardUsername)
        o.put(KEY_SC_PASSWORD, syncClipboardPassword)
        o.put(KEY_SC_RECEIVE_MODE, syncClipboardReceiveMode.id)
        o.put(KEY_SC_KEEP_BACKGROUND_REALTIME, syncClipboardKeepBackgroundRealtimeEnabled)
        // 旧字段：保持导出兼容，便于旧版导入
        o.put(KEY_SC_AUTO_PULL, syncClipboardReceiveMode != ClipboardSyncReceiveMode.OFF)
        o.put(KEY_SC_REALTIME, syncClipboardReceiveMode == ClipboardSyncReceiveMode.REALTIME)
        o.put(KEY_SC_PULL_INTERVAL_SEC, syncClipboardPullIntervalSec)
        o.put(KEY_SC_SYNC_IMAGES, syncClipboardImagesEnabled)
        o.put(KEY_SC_SYNC_FILES, syncClipboardFilesEnabled)
        o.put(KEY_SC_ATTACHMENT_MAX_SIZE_MB, syncClipboardAttachmentMaxSizeMb)
        o.put(KEY_SC_WATCH_TREE_URI, syncClipboardWatchTreeUri)
        // WebDAV（可选）
        o.put(KEY_WD_URL, webdavUrl)
        o.put(KEY_WD_USERNAME, webdavUsername)
        o.put(KEY_WD_PASSWORD, webdavPassword)
        // LLM 供应商选择（新架构）
        try {
            o.put(KEY_LLM_VENDOR, llmVendor.id)
        } catch (_: Throwable) {}
        // 内置供应商配置（遍历所有内置供应商）
        for (vendor in LlmVendor.builtinVendors()) {
            val keyPrefix = "llm_vendor_${vendor.id}"
            try {
                o.put("${keyPrefix}_api_key", getLlmVendorApiKey(vendor))
            } catch (_: Throwable) {}
            try {
                val model = if (vendor == LlmVendor.SF_FREE && !sfFreeLlmUsePaidKey) {
                    sfFreeLlmModel
                } else {
                    getLlmVendorModel(vendor)
                }
                o.put("${keyPrefix}_model", model)
            } catch (_: Throwable) {}
            try {
                o.put("${keyPrefix}_temperature", getLlmVendorTemperature(vendor).toDouble())
            } catch (_: Throwable) {}
            try {
                val threshold = getLlmVendorReasoningCharThreshold(vendor)
                o.put("${keyPrefix}_reasoning_char_threshold", threshold)
                o.put("${keyPrefix}_reasoning_enabled", threshold == LlmReasoningThreshold.ALWAYS)
            } catch (_: Throwable) {}
            try {
                o.put(
                    "${keyPrefix}_custom_reasoning_params",
                    getLlmVendorCustomReasoningParamsEnabled(vendor)
                )
            } catch (_: Throwable) {}
            try {
                o.put("${keyPrefix}_reasoning_on_json", getLlmVendorReasoningParamsOnJson(vendor))
            } catch (_: Throwable) {}
            try {
                o.put("${keyPrefix}_reasoning_off_json", getLlmVendorReasoningParamsOffJson(vendor))
            } catch (_: Throwable) {}
            try {
                o.put("${keyPrefix}_models_json", getPrefString("${keyPrefix}_models_json", ""))
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to export LLM vendor models", t)
            }
        }
        val fields = PrefsAsrVendorFields.backupFields.filter { it.role != VendorFieldRole.Prompt }
        PrefsAsrVendorFields.exportToJson(asVendorFieldStore(), o, fields)
        exportLegacyZhipuServiceFields(o)
        exportLegacyOpenRouterServiceFields(o)
        exportLegacyCohereServiceFields(o)
        exportLegacyDeepSeekServiceFields(o)
        exportLegacyMimoServiceFields(o)
        exportLegacySiliconFlowServiceFields(o)
        exportLegacySonioxServiceFields(o)
        exportLegacyElevenLabsServiceFields(o)
        exportLegacyStepAudioServiceFields(o)
        exportLegacyOpenAiServiceFields(o, includePrompts)
        exportLegacyGeminiServiceFields(o)
        exportLegacyTencentServiceFields(o)
        exportLegacyDashServiceFields(o)
        exportLegacyVolcServiceFields(o)
        val builtinSfKey = BuildConfig.SF_FREE_API_KEY
        if (builtinSfKey.isNotBlank() && o.optString(KEY_SF_API_KEY, "") == builtinSfKey) {
            o.put(KEY_SF_API_KEY, "")
        }
    }

    private fun Prefs.exportPersonal(o: org.json.JSONObject) {
        // 统计信息
        o.put(KEY_TOTAL_ASR_CHARS, totalAsrChars)
        // 使用统计（聚合）与首次使用日期
        try {
            o.put(KEY_USAGE_STATS_JSON, getPrefString(KEY_USAGE_STATS_JSON, ""))
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to export usage stats", t)
        }
        // 历史记录纳入备份范围
        // V2 起统一写入完整历史；导入端仍兼容旧版备份格式。
        o.put(KEY_ASR_HISTORY_JSON, AsrHistoryStore(appContext).exportJson())
        try {
            o.put(KEY_FIRST_USE_DATE, firstUseDate)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to export first use date", t)
        }
        // 仅导出固定的剪贴板记录
        o.put(
            KEY_CLIP_PINNED_JSON,
            ClipboardHistoryStore(appContext, this).exportPinnedJson()
        )
    }

    fun importJsonString(prefs: Prefs, jsonString: String): Boolean = ProviderConfigStore.withStoreLock {
        prefs.importJsonStringLocked(jsonString)
    }

    private fun Prefs.importJsonStringLocked(jsonString: String): Boolean = try {
        val o = org.json.JSONObject(jsonString)
        Log.i(TAG, "Starting import of settings from JSON")
        fun optBool(key: String, default: Boolean? = null): Boolean? = if (o.has(key)) o.optBoolean(key) else default
        fun optString(key: String, default: String? = null): String? = if (o.has(key)) o.optString(key) else default
        fun optFloat(key: String, default: Float? = null): Float? = if (o.has(key)) o.optDouble(key).toFloat() else default
        fun optInt(key: String, default: Int? = null): Int? = if (o.has(key)) o.optInt(key) else default

        val historyCandidates = listOfNotNull(
            optString(KEY_ASR_HISTORY_V2_JSON),
            optString(KEY_ASR_HISTORY_JSON)
        )
        val importedHistory = historyCandidates.firstOrNull { candidate ->
            runCatching { AsrHistoryStore(appContext).validateJson(candidate) }.isSuccess
        }
        if (historyCandidates.isNotEmpty() && importedHistory == null) {
            throw IllegalArgumentException("Invalid ASR history backup")
        }

        // 在修改本机 Prefs/配置档案前先完整校验新格式条目与显式 ProviderId，再按导入前快照合并旧配置。
        val providerConfigStore = ProviderConfigStore(appContext)
        val providerConfigImportPlan = ProviderConfigBackup.parseImportPlan(o, providerConfigStore)
        val legacyMergeSelection = LegacyProviderConfigMigrator.mergeLegacyBackup(
            backup = o,
            prefs = this,
            store = providerConfigStore,
            excludedProviderIds = providerConfigImportPlan.excludedProviderIds
        ).selection
        LocalPluginPrefsMigrator.mergeLegacyBackup(
            backup = o,
            prefs = this,
            store = providerConfigStore,
            excludedProviderIds = providerConfigImportPlan.excludedProviderIds
        )
        ProviderConfigBackup.applyImportPlan(providerConfigImportPlan, this, providerConfigStore)

        optString(KEY_APP_KEY)?.let { setPrefString(KEY_APP_KEY, it) }
        optString(KEY_ACCESS_KEY)?.let { setPrefString(KEY_ACCESS_KEY, it) }
        optBool(KEY_TRIM_FINAL_TRAILING_PUNCT)?.let { trimFinalTrailingPunct = it }
        optInt(KEY_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD)?.let { trimFinalTrailingPunctThreshold = it }
        val importedHapticLevel = optInt(KEY_HAPTIC_FEEDBACK_LEVEL)
        if (importedHapticLevel != null) {
            hapticFeedbackLevel = importedHapticLevel
        } else {
            optBool(KEY_MIC_HAPTIC_ENABLED)?.let { micHapticEnabled = it }
        }
        optBool(KEY_MIC_TAP_TOGGLE_ENABLED)?.let { micTapToggleEnabled = it }
        optBool(KEY_AUTO_START_RECORDING_ON_SHOW)?.let { autoStartRecordingOnShow = it }
        optBool(KEY_AUTO_ENTER_AFTER_ASR)?.let { autoEnterAfterAsrEnabled = it }
        optBool(KEY_AUTO_SWITCH_IME_AFTER_ASR)?.let { autoSwitchImeAfterAsrEnabled = it }
        optBool(KEY_CONTINUOUS_CAPTURE_ENABLED)?.let { continuousCaptureEnabled = it }
        optBool(KEY_KEEP_SCREEN_ON_WHILE_RECORDING)?.let { keepScreenOnWhileRecording = it }
        optBool(KEY_DUCK_MEDIA_ON_RECORD)?.let { duckMediaOnRecordEnabled = it }
        optBool(KEY_AUTO_CANCEL_EMPTY_AUDIO_INPUT)?.let { autoCancelEmptyAudioInputEnabled = it }
        optBool(KEY_AUTO_FILTER_SILENT_AUDIO_SEGMENTS)?.let { autoFilterSilentAudioSegmentsEnabled = it }
        if (o.has(KEY_AUDIO_QUALITY_MODE) || o.has(KEY_OFFLINE_DENOISE_ENABLED)) {
            audioQualityMode = AudioQualityMode.fromId(o.optString(KEY_AUDIO_QUALITY_MODE))
                ?: AudioQualityMode.Off
        }
        if (o.has(KEY_VOXLOCK_MODEL)) voxLockModel = com.brycewg.asrkb.asr.VoxLockModel.fromId(o.optString(KEY_VOXLOCK_MODEL))
        optInt(KEY_VOXLOCK_KEEP_ALIVE_MINUTES)?.let { voxLockKeepAliveMinutes = it }
            ?: optBool(KEY_VOXLOCK_KEEP_RESIDENT)?.let { voxLockKeepAliveMinutes = if (it) -1 else 5 }
        optBool(KEY_UPLOAD_AUDIO_COMPRESSION_ENABLED)?.let { uploadAudioCompressionEnabled = it }
        val importedAutoStopMode = optString(KEY_RECORDING_AUTO_STOP_MODE)
        if (importedAutoStopMode != null) {
            recordingAutoStopMode = Prefs.RecordingAutoStopMode.fromId(importedAutoStopMode)
        } else {
            optBool(KEY_AUTO_STOP_ON_SILENCE_ENABLED)?.let { autoStopOnSilenceEnabled = it }
        }
        optInt(KEY_RECORDING_MAX_DURATION_MS)?.let { recordingMaxDurationMs = it }
        optInt(KEY_AUTO_STOP_SILENCE_WINDOW_MS)?.let { autoStopSilenceWindowMs = it }
        optInt(KEY_AUTO_STOP_SILENCE_SENSITIVITY)?.let { autoStopSilenceSensitivity = it }
            ?: optInt(KEY_LEGACY_AUTO_STOP_SILENCE_SENSITIVITY)?.let {
                autoStopSilenceSensitivity = Prefs.DEFAULT_SILENCE_SENSITIVITY
            }
        optInt(KEY_KEYBOARD_HEIGHT_TIER)?.let { keyboardHeightTier = it }
        optInt(KEY_KEYBOARD_BOTTOM_PADDING_DP)?.let { keyboardBottomPaddingDp = it }
        optBool(KEY_IME_TABLET_FLOATING_KEYBOARD_ENABLED)?.let { imeTabletFloatingKeyboardEnabled = it }
        optFloat(KEY_IME_FLOATING_KEYBOARD_X_FRACTION)?.let { imeFloatingKeyboardXFraction = it }
        optFloat(KEY_IME_FLOATING_KEYBOARD_Y_FRACTION)?.let { imeFloatingKeyboardYFraction = it }
        optFloat(KEY_IME_FLOATING_KEYBOARD_WIDTH_SCALE)?.let { imeFloatingKeyboardWidthScale = it }
        optInt(KEY_WAVEFORM_SENSITIVITY)?.let { waveformSensitivity = it }
        optBool(KEY_SWAP_AI_EDIT_IME_SWITCHER)?.let { swapAiEditWithImeSwitcher = it }
        optBool(KEY_FCITX5_RETURN_ON_SWITCHER)?.let { fcitx5ReturnOnImeSwitch = it }
        optBool(KEY_HIDE_RECENT_TASK_CARD)?.let { hideRecentTaskCard = it }
        optString(KEY_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE)?.let {
            keepAliveNotificationClickRoute = it
        }
        optString(KEY_APP_LANGUAGE_TAG)?.let { appLanguageTag = it }
        optString(KEY_ASR_RECOMMENDATION_LANGUAGE_TAG)?.let { asrRecommendationLanguageTag = it }
        optString(KEY_SETTINGS_UI_MODE)?.let { settingsUiMode = it }
        optString(KEY_SETTINGS_THEME_MODE)?.let { settingsThemeMode = it }
        Prefs.TopBarBlurMode.fromId(optString(KEY_SETTINGS_TOP_BAR_BLUR_MODE))?.let { settingsTopBarBlurMode = it }
        optBool(KEY_SETTINGS_FLOATING_BOTTOM_BAR_ENABLED)?.let { settingsFloatingBottomBarEnabled = it }
        optBool(KEY_SETTINGS_PREDICTIVE_BACK_ENABLED)?.let { settingsPredictiveBackEnabled = it }
        optBool(KEY_SETTINGS_SWIPE_BACK_ENABLED)?.let { settingsSwipeBackEnabled = it }
        optFloat(KEY_SETTINGS_PAGE_SCALE)?.takeIf(Float::isFinite)?.let { settingsPageScale = it }
        optString(KEY_APP_ICON_COLOR)?.let { appIconColor = it }
        optString(KEY_APP_ICON_STYLE)?.let { appIconStyle = it }
        optBool(KEY_AUTO_UPDATE_CHECK_ENABLED)?.let { autoUpdateCheckEnabled = it }
        optBool(KEY_TRANSLATION_PRELOAD)?.let { translationPreloadEnabled = it }
        optInt(KEY_TRANSLATION_KEEP_ALIVE)?.let { translationKeepAliveMinutes = it }
        optBool(KEY_TRANSLATION_ENABLED)?.let { translationEnabled = it }
        optString(KEY_TRANSLATION_VENDOR)?.let { translationVendor = it }
        optString(KEY_TRANSLATION_ONLINE_SOURCE)?.let { translationOnlineSourceLanguage = it }
        optString(KEY_TRANSLATION_SOURCE)?.let { translationSourceLanguage = it }
        optString(KEY_TRANSLATION_TARGET)?.let { translationTargetLanguage = it }
        optBool(KEY_POSTPROC_ENABLED)?.let { postProcessEnabled = it }
        optBool(KEY_POSTPROC_INPUT_CONTEXT_ENABLED)?.let { postprocInputContextEnabled = it }
        optBool(KEY_POSTPROC_TYPEWRITER_ENABLED)?.let { postprocTypewriterEnabled = it }
        optBool(KEY_HEADSET_MIC_PRIORITY_ENABLED)?.let { headsetMicPriorityEnabled = it }
        // SiliconFlow 免费/付费 LLM 配置
        optBool(KEY_SF_FREE_LLM_ENABLED)?.let { sfFreeLlmEnabled = it }
        optString(KEY_SF_FREE_LLM_MODEL)?.let { sfFreeLlmModel = it }
        optBool(KEY_SF_FREE_LLM_USE_PAID_KEY)?.let { sfFreeLlmUsePaidKey = it }
        optString(KEY_SF_OMNI_PROMPT)?.let { sfOmniPrompt = it }
        // 外部输入法联动（AIDL）
        optBool(KEY_EXTERNAL_AIDL_ENABLED)?.let { externalAidlEnabled = it }
        // 远程 ASR 服务端：Token 不参与导入，保留本机已生成凭据
        optBool(KEY_REMOTE_ASR_ENABLED)?.let { remoteAsrEnabled = it }
        optBool(KEY_REMOTE_ASR_NOTIFICATION_ENABLED)?.let { remoteAsrNotificationEnabled = it }
        optInt(KEY_REMOTE_ASR_PORT)?.let { remoteAsrPort = it }
        optBool(KEY_REMOTE_ASR_ALLOW_NO_AUTH)?.let { remoteAsrAllowNoAuth = it }
        optBool(KEY_FLOATING_SWITCHER_ENABLED)?.let { floatingSwitcherEnabled = it }
        optFloat(KEY_FLOATING_SWITCHER_ALPHA)?.let {
            floatingSwitcherAlpha =
                it.coerceIn(0.2f, 1.0f)
        }
        optInt(KEY_FLOATING_BALL_SIZE_DP)?.let { floatingBallSizeDp = it.coerceIn(28, 96) }
        optInt(KEY_FLOATING_POS_X)?.let { floatingBallPosX = it }
        optInt(KEY_FLOATING_POS_Y)?.let { floatingBallPosY = it }
        optInt(KEY_FLOATING_DOCK_SIDE)?.let { floatingBallDockSide = it }
        optFloat(KEY_FLOATING_DOCK_FRACTION)?.let { floatingBallDockFraction = it }
        optBool(KEY_FLOATING_DOCK_HIDDEN)?.let { floatingBallDockHidden = it }
        optString(KEY_FLOATING_MENU_LAYOUT)?.let { floatingMenuLayout = FloatingMenuLayout.decode(it) }
        val savedGestures = optString(KEY_FLOATING_BALL_GESTURES)
        if (savedGestures != null) {
            FloatingBallGestureBindings.decode(savedGestures)?.let { floatingBallGestureBindings = it }
        } else {
            val holdToRecord = optBool(KEY_LEGACY_FLOATING_HOLD_TO_RECORD_ENABLED)
            val directDrag = optBool(KEY_LEGACY_FLOATING_DIRECT_DRAG_ENABLED)
            if (holdToRecord != null || directDrag != null) {
                floatingBallGestureBindings = FloatingBallGestureBindings.fromLegacy(
                    holdToRecord = holdToRecord ?: false,
                    directDrag = directDrag ?: true
                )
            }
        }
        optBool(KEY_FLOATING_RECORDING_SCREEN_ANIM)?.let {
            floatingRecordingScreenAnimEnabled = it
        }
        (
            optBool(KEY_FLOATING_RECORDING_STATUS_TOAST)
                ?: optBool(KEY_VOLUME_KEY_STATUS_TOAST_ENABLED)
            )?.let {
            floatingRecordingStatusToastEnabled = it
        }
        val importedFeedbackMode = optString(KEY_FLOATING_RECORDING_FEEDBACK_MODE)
        if (importedFeedbackMode != null) {
            floatingRecordingFeedbackMode = Prefs.RecordingFeedbackMode.fromId(importedFeedbackMode)
        } else {
            (
                optBool(KEY_FLOATING_RECORDING_FEEDBACK)
                    ?: optBool(KEY_SHAKE_RECORDING_SOUND_ENABLED)
                )?.let {
                floatingRecordingFeedbackMode = Prefs.RecordingFeedbackMode.fromLegacyEnabled(it)
            }
        }
        val importedStopOnHidden = optBool(KEY_FLOATING_RECORDING_STOP_ON_IME_HIDDEN)
        val legacyVolumeStop = optBool(KEY_VOLUME_KEY_STOP_ON_IME_HIDDEN)
        val legacyShakeStop = optBool(KEY_SHAKE_RECORDING_STOP_ON_IME_HIDDEN)
        if (importedStopOnHidden != null) {
            floatingRecordingStopOnImeHidden = importedStopOnHidden
        } else if (legacyVolumeStop != null ||
            legacyShakeStop != null
        ) {
            floatingRecordingStopOnImeHidden = (legacyVolumeStop ?: true) && (legacyShakeStop ?: true)
        }
        optBool(KEY_FLOATING_ASR_ENABLED)?.let { floatingAsrEnabled = it }
        optBool(KEY_FLOATING_ONLY_WHEN_IME_VISIBLE)?.let {
            floatingSwitcherOnlyWhenImeVisible =
                it
        }
        optBool(KEY_VOLUME_KEY_RECORDING_ENABLED)?.let { volumeKeyRecordingEnabled = it }
        optString(KEY_VOLUME_KEY_RECORDING_MODE)?.let { volumeKeyRecordingMode = it }
        optBool(KEY_SHAKE_RECORDING_ENABLED)?.let { shakeRecordingEnabled = it }
        optString(KEY_SHAKE_RECORDING_SENSITIVITY)?.let { shakeRecordingSensitivity = it }
        optBool(KEY_FLOATING_KEEP_ALIVE_ENABLED)?.let { floatingKeepAliveEnabled = it }
        optBool(KEY_FLOATING_KEEP_ALIVE_PRIVILEGED_ENABLED)?.let {
            floatingKeepAlivePrivilegedEnabled =
                it
        }

        val importedCompatibilityPackages = optString(KEY_FLOATING_WRITE_COMPATIBILITY_PACKAGES)
        val legacyCompatibilityPackages = optString(KEY_LEGACY_FLOATING_WRITE_COMPAT_PACKAGES)
        val legacyPastePackages = optString(KEY_LEGACY_FLOATING_WRITE_PASTE_PACKAGES)
        if (importedCompatibilityPackages != null) {
            floatingWriteCompatibilityPackages = importedCompatibilityPackages
        } else if (legacyCompatibilityPackages != null || legacyPastePackages != null) {
            floatingWriteCompatibilityPackages =
                mergeLegacyFloatingWritePackages(legacyCompatibilityPackages, legacyPastePackages)
        }
        optBool(KEY_FLOATING_IME_BRIDGE_ENABLED)?.let { floatingImeBridgeEnabled = it }
        optBool(KEY_IME_BRIDGE_PCM_RECORDING_ENABLED)?.let {
            imeBridgePcmRecordingEnabled = it
        }

        optString(KEY_LLM_ENDPOINT)?.let {
            llmEndpoint =
                it.ifBlank { Prefs.DEFAULT_LLM_ENDPOINT }
        }
        optString(KEY_LLM_API_KEY)?.let { llmApiKey = it }
        optString(KEY_LLM_MODEL)?.let { llmModel = it.ifBlank { Prefs.DEFAULT_LLM_MODEL } }
        optFloat(KEY_LLM_TEMPERATURE)?.let { llmTemperature = it.coerceIn(0f, 2f) }
        optBool(KEY_AI_EDIT_DEFAULT_TO_LAST_ASR)?.let { aiEditDefaultToLastAsr = it }
        optBool(KEY_AI_EDIT_NATIVE_ENABLED)?.let { aiEditNativeEnabled = it }
        val importedAiEditCustomPromptEnabled =
            optBool(KEY_AI_EDIT_CUSTOM_SYSTEM_PROMPT_ENABLED)
        importedAiEditCustomPromptEnabled?.let {
            aiEditCustomSystemPromptEnabled = it
        }
        optString(KEY_AI_EDIT_SYSTEM_PROMPT)?.let { prompt ->
            aiEditSystemPrompt = prompt
            if (importedAiEditCustomPromptEnabled == null && prompt.isNotBlank()) {
                aiEditCustomSystemPromptEnabled = true
            }
        }
        optInt(KEY_POSTPROC_SKIP_UNDER_CHARS)?.let { postprocSkipUnderChars = it }
        val importedOpenAiStreaming = optBool(KEY_OA_ASR_STREAMING_ENABLED)
        val importedOpenAiUsePrompt = optBool(KEY_OA_ASR_USE_PROMPT)
        val importedOpenAiUseCompletions = optBool(KEY_OA_ASR_USE_COMPLETIONS)
        val hasOpenAiProviders = o.has(KEY_OA_ASR_PROVIDERS)
        val importedOpenAiProviders = optString(KEY_OA_ASR_PROVIDERS)
        val importedOpenAiActiveId = optString(KEY_OA_ASR_ACTIVE_ID)
        // DashScope：优先读取新模型字段；否则回退旧开关并迁移
        val importedDashModel = optString(KEY_DASH_ASR_MODEL)
        if (importedDashModel != null) {
            setLegacyDashModel(importedDashModel)
        } else {
            val importedDashStreaming = optBool(KEY_DASH_STREAMING_ENABLED)
            val importedDashFunAsr = optBool(KEY_DASH_FUNASR_ENABLED)
            importedDashStreaming?.let { setPrefBoolean(KEY_DASH_STREAMING_ENABLED, it) }
            importedDashFunAsr?.let { setPrefBoolean(KEY_DASH_FUNASR_ENABLED, it) }
            if (importedDashStreaming != null || importedDashFunAsr != null) {
                setLegacyDashModel(deriveDashAsrModelFromLegacyFlagsForBackup())
            }
        }
        optBool(KEY_RETURN_PREV_IME_ON_HIDE)?.let { returnPrevImeOnHide = it }
        optString(KEY_IME_SWITCH_TARGET_ID)?.let { imeSwitchTargetId = it }
        // Soniox（若提供数组则优先；否则回退单值；清掉旧数组避免覆盖导入的单值）
        val importedSonioxLanguages = optString(KEY_SONIOX_LANGUAGES)
        val importedSonioxLanguage = optString(KEY_SONIOX_LANGUAGE)
        if (importedSonioxLanguages != null) {
            setPrefString(KEY_SONIOX_LANGUAGES, importedSonioxLanguages)
            if (importedSonioxLanguage != null) {
                setPrefString(KEY_SONIOX_LANGUAGE, importedSonioxLanguage)
            }
        } else if (importedSonioxLanguage != null) {
            setPrefString(KEY_SONIOX_LANGUAGES, "")
            setPrefString(KEY_SONIOX_LANGUAGE, importedSonioxLanguage)
        }
        optFloat(KEY_ZHIPU_TEMPERATURE)?.let { setPrefFloat(KEY_ZHIPU_TEMPERATURE, it.coerceIn(0f, 1f)) }
        optString(KEY_GEM_PROMPT)?.let { setPrefString(KEY_GEM_PROMPT, it) }
        // 多 LLM 配置（优先于旧字段，仅当存在时覆盖）
        optString(KEY_LLM_PROVIDERS)?.let { llmProvidersJson = it }
        optString(KEY_LLM_ACTIVE_ID)?.let { activeLlmId = it }
        optString(KEY_LLM_REQUEST_MODES)?.let { llmRequestModesJson = it }
        // 兼容：先读新预设；若“未提供”或“提供但为空字符串”，则回退旧单一 Prompt
        val importedPresets = optString(KEY_LLM_PROMPT_PRESETS)
        if (importedPresets != null) {
            promptPresetsJson = importedPresets
        }
        optString(KEY_LLM_PROMPT_ACTIVE_ID)?.let { activePromptId = it }
        if (importedPresets.isNullOrBlank()) {
            optString(KEY_LLM_PROMPT)?.let { llmPrompt = it }
        }
        // 应用专属 Prompt
        optBool(KEY_APP_PROMPT_SWITCH_ENABLED)?.let { appPromptSwitchEnabled = it }
        optString(KEY_APP_PROMPT_MAPPINGS)?.let { appPromptMappingsJson = it }
        // 自动选择提示词（润色模式）
        optBool(KEY_PROMPT_AUTO_SELECT_ENABLED)?.let { promptAutoSelectEnabled = it }
        PromptSelectionStore.importCandidateIdsIfPresent(
            this,
            optString(KEY_PROMPT_SELECT_CANDIDATE_IDS)
        )
        PromptSelectionStore.importModelRefIfPresent(
            this,
            optString(KEY_PROMPT_SELECTOR_MODEL)
        )
        optString(KEY_JEV_TYPESAFE_API_KEY)?.let { jevTypesafeApiKey = it }
        optString(KEY_JEV_PROVIDER)?.let { providerId ->
            JevClassifierProvider.fromId(providerId)?.let { jevClassifierProvider = it }
        }
        o.optDouble(KEY_JEV_CONFIDENCE_THRESHOLD, Double.NaN)
            .takeIf { it.isFinite() }
            ?.let { jevConfidenceThreshold = it.toFloat() }
        optString(KEY_JEV_GEMINI_API_KEY)?.let { jevGeminiApiKey = it }
        optString(KEY_JEV_GEMINI_MODEL)?.let { jevGeminiModel = it }
        optString(KEY_JEV_LIQUID_API_KEY)?.let { jevLiquidApiKey = it }
        optString(KEY_JEV_LIQUID_MODEL)?.let { jevLiquidModel = it }
        optString(KEY_JEV_BASETEN_API_KEY)?.let { jevBasetenApiKey = it }
        optString(KEY_JEV_BASETEN_MODEL)?.let { jevBasetenModel = it }
        optString(KEY_JEV_OPENROUTER_API_KEY)?.let { jevOpenRouterApiKey = it }
        optString(KEY_JEV_OPENROUTER_MODEL)?.let { jevOpenRouterModel = it }
        optString(KEY_JEV_CLOUDFLARE_API_KEY)?.let { jevCloudflareApiKey = it }
        optString(KEY_JEV_CLOUDFLARE_MODEL)?.let { jevCloudflareModel = it }
        optString(KEY_JEV_CLOUDFLARE_ACCOUNT_ID)?.let { jevCloudflareAccountId = it }
        optString(KEY_JEV_CUSTOM_ENDPOINT)?.let { jevCustomEndpoint = it }
        optString(KEY_JEV_CUSTOM_API_KEY)?.let { jevCustomApiKey = it }
        optString(KEY_JEV_CUSTOM_MODEL)?.let { jevCustomModel = it }
        // 语音预设
        optString(KEY_SPEECH_PRESETS)?.let { speechPresetsJson = it }
        optString(KEY_SPEECH_PRESET_ACTIVE_ID)?.let { activeSpeechPresetId = it }

        val importedHiddenProviderIds = o.optJSONArray(KEY_HIDDEN_PROVIDER_IDS)?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    if (!array.isNull(index)) add(array.optString(index))
                }
            }
        }
        optString(KEY_ASR_VENDOR)?.let { raw ->
            AsrVendorRegistry.vendorFromIdOrNull(raw.trim())?.let { asrVendor = it }
        }
        optBool(KEY_BACKUP_ASR_ENABLED)?.let { backupAsrEnabled = it }
        optString(KEY_BACKUP_ASR_VENDOR)?.let { raw ->
            AsrVendorRegistry.vendorFromIdOrNull(raw.trim())?.let { backupAsrVendor = it }
        }
        optInt(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY)?.let { backupAsrTimeoutSensitivity = it }
        optString(KEY_BACKUP_ASR_LOCAL_RESIDENCY)?.let {
            backupAsrLocalResidency = com.brycewg.asrkb.asr.BackupAsrLocalResidency.fromId(it)
        }
        // 供应商设置（通用导入）
        // OpenRouter ASR 字符串字段（endpoint/apiKey/model）在这里随 vendorFields 导入。
        PrefsAsrVendorFields.importFromJson(asVendorFieldStore(), o)
        optString(KEY_VOLC_LANGUAGE)?.let { importedLanguage ->
            val normalized = LegacyProviderConfigMigrator.normalizeVolcLanguage(importedLanguage)
            setPrefString(
                KEY_VOLC_LANGUAGE,
                if (normalized == LegacyProviderConfigFields.Volc.AUTO_LANGUAGE) "" else normalized
            )
        }
        val importedVolcModel = optString(KEY_VOLC_ASR_MODEL)
        val hasImportedVolcLegacyFlags =
            o.has(KEY_VOLC_STREAMING_ENABLED) ||
                o.has(KEY_VOLC_FILE_STANDARD_ENABLED) ||
                o.has(KEY_VOLC_MODEL_V2_ENABLED)
        when {
            !importedVolcModel.isNullOrBlank() -> setLegacyVolcModel(importedVolcModel)
            importedVolcModel != null || hasImportedVolcLegacyFlags -> {
                val modelId = if (hasImportedVolcLegacyFlags) {
                    VolcAsrModelCatalog.fromLegacyFlags(
                        getPrefBoolean(KEY_VOLC_STREAMING_ENABLED, true),
                        getPrefBoolean(KEY_VOLC_FILE_STANDARD_ENABLED, true),
                        getPrefBoolean(KEY_VOLC_MODEL_V2_ENABLED, true)
                    ).id
                } else {
                    VolcAsrModelCatalog.DEFAULT_ID
                }
                setLegacyVolcModel(modelId)
            }
        }
        val legacyProvider = o.has(KEY_OA_ASR_ENDPOINT) || o.has(KEY_OA_ASR_API_KEY) || o.has(KEY_OA_ASR_MODEL)
        val prompts = o.optJSONObject("_openAiPrompts")
        if (hasOpenAiProviders) {
            // 仅导入服务时，保留本机同一渠道的提示词。
            if (o.optBoolean("_omitProviderPrompts")) {
                val local = PrefsOpenAiAsrProviderStore.getOpenAiAsrProviders(this, json)
                    .associate { it.id to it.prompt }
                val incoming = json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(importedOpenAiProviders.orEmpty())
                setPrefString(
                    KEY_OA_ASR_PROVIDERS,
                    json.encodeToString(incoming.map { it.copy(prompt = local[it.id].orEmpty()) })
                )
            } else {
                setPrefString(KEY_OA_ASR_PROVIDERS, importedOpenAiProviders.orEmpty())
            }
            setPrefString(KEY_OA_ASR_ACTIVE_ID, importedOpenAiActiveId.orEmpty())
        } else if (legacyProvider) {
            setPrefString(KEY_OA_ASR_PROVIDERS, "")
            setPrefString(KEY_OA_ASR_ACTIVE_ID, "")
        }
        importedOpenAiStreaming?.let { streaming ->
            PrefsOpenAiAsrProviderStore.updateActiveOpenAiAsrProvider(this, json) { provider ->
                provider.copy(streamingEnabled = streaming)
            }
        }
        importedOpenAiUsePrompt?.let { usePrompt ->
            PrefsOpenAiAsrProviderStore.updateActiveOpenAiAsrProvider(this, json) { provider ->
                provider.copy(usePrompt = usePrompt)
            }
        }
        if (!hasOpenAiProviders) {
            importedOpenAiUseCompletions?.let { useCompletions ->
                PrefsOpenAiAsrProviderStore.updateActiveOpenAiAsrProvider(this, json) { provider ->
                    provider.copy(useCompletions = useCompletions)
                }
            }
        }
        if (!hasOpenAiProviders && prompts != null) {
            val providers = PrefsOpenAiAsrProviderStore.getOpenAiAsrProviders(this, json)
            PrefsOpenAiAsrProviderStore.setOpenAiAsrProviders(
                this,
                json,
                providers.map { provider ->
                    val prompt = when {
                        prompts.has(provider.id) -> prompts.getString(provider.id)
                        provider.id == getPrefString(KEY_OA_ASR_ACTIVE_ID, "") ->
                            optString(KEY_OA_ASR_PROMPT) ?: provider.prompt
                        else -> provider.prompt
                    }
                    provider.copy(prompt = prompt)
                }
            )
        }
        if (hasOpenAiProviders || legacyProvider) {
            PrefsOpenAiAsrProviderStore.syncLegacyFields(
                this,
                PrefsOpenAiAsrProviderStore.getActiveOpenAiAsrProvider(this, json)
            )
        }
        o.optJSONArray(KEY_CUSTOM_DOWNLOAD_MIRRORS)?.let { mirrors ->
            customDownloadMirrors = (0 until mirrors.length())
                .mapNotNull { normalizeDownloadMirrorPrefix(mirrors.getString(it)) }
                .distinct()
        }
        optString(KEY_PUNCT_1)?.let { punct1 = it }
        optString(KEY_PUNCT_2)?.let { punct2 = it }
        optString(KEY_PUNCT_3)?.let { punct3 = it }
        optString(KEY_PUNCT_4)?.let { punct4 = it }
        optBool(KEY_NUMPAD_CN_PUNCT)?.let { numpadCnPunctEnabled = it }
        // 自定义扩展按钮（可选）
        optString(KEY_EXT_BTN_1)?.let {
            extBtn1 =
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(it)
        }
        optString(KEY_EXT_BTN_2)?.let {
            extBtn2 =
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(it)
        }
        optString(KEY_EXT_BTN_3)?.let {
            extBtn3 =
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(it)
        }
        optString(KEY_EXT_BTN_4)?.let {
            extBtn4 =
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(it)
        }
        optString(KEY_CUSTOM_KEYBOARD_LAYOUTS_JSON)?.let { customKeyboardLayoutsJson = it }
        // 统计信息（可选）
        if (o.has(KEY_TOTAL_ASR_CHARS)) {
            // 使用 optLong，若类型为字符串/浮点将尽力转换
            val v = try {
                o.optLong(KEY_TOTAL_ASR_CHARS)
            } catch (_: Throwable) {
                0L
            }
            if (v >= 0L) totalAsrChars = v
        }
        // 使用统计（可选）
        optString(KEY_USAGE_STATS_JSON)?.let { setPrefString(KEY_USAGE_STATS_JSON, it) }
        // 历史记录纳入恢复范围
        importedHistory?.let { AsrHistoryStore(appContext).replaceAllFromJson(it) }
        optString(KEY_FIRST_USE_DATE)?.let { firstUseDate = it }
        optBool(KEY_SHOWN_ONBOARDING_GUIDE_V2_ONCE)?.let { hasShownOnboardingGuideV2Once = it }
        // FireRedASR（本地 ASR）
        (optString(KEY_FR_MODEL_VARIANT) ?: optString(KEY_TS_MODEL_VARIANT))?.let {
            setPrefString(KEY_FR_MODEL_VARIANT, "ctc-int8")
        }
        (optInt(KEY_FR_NUM_THREADS) ?: optInt(KEY_TS_NUM_THREADS))?.let {
            setPrefInt(KEY_FR_NUM_THREADS, it.coerceIn(1, 8))
        }
        (optInt(KEY_FR_KEEP_ALIVE_MINUTES) ?: optInt(KEY_TS_KEEP_ALIVE_MINUTES))?.let {
            setPrefInt(KEY_FR_KEEP_ALIVE_MINUTES, it)
        }
        (optBool(KEY_FR_PRELOAD_ENABLED) ?: optBool(KEY_TS_PRELOAD_ENABLED))?.let {
            setPrefBoolean(KEY_FR_PRELOAD_ENABLED, it)
        }
        (optBool(KEY_FR_USE_ITN) ?: optBool(KEY_TS_USE_ITN))?.let { setPrefBoolean(KEY_FR_USE_ITN, it) }
        (optBool(KEY_FR_PSEUDO_STREAM_ENABLED) ?: optBool(KEY_TS_PSEUDO_STREAM_ENABLED))?.let {
            setPrefBoolean(KEY_FR_PSEUDO_STREAM_ENABLED, it)
        }
        // X-ASR（本地 ASR）
        (optString(KEY_X_ASR_MODEL_VARIANT) ?: optString(LEGACY_KEY_X_ASR_MODEL_VARIANT))?.let {
            setPrefString(KEY_X_ASR_MODEL_VARIANT, it.trim().ifBlank { "x-asr-480ms" })
        }
        (optInt(KEY_X_ASR_NUM_THREADS) ?: optInt(LEGACY_KEY_X_ASR_NUM_THREADS))?.let {
            setPrefInt(KEY_X_ASR_NUM_THREADS, it.coerceIn(1, 8))
        }
        (optInt(KEY_X_ASR_KEEP_ALIVE_MINUTES) ?: optInt(LEGACY_KEY_X_ASR_KEEP_ALIVE_MINUTES))?.let {
            setPrefInt(KEY_X_ASR_KEEP_ALIVE_MINUTES, it)
        }
        (optBool(KEY_X_ASR_PRELOAD_ENABLED) ?: optBool(LEGACY_KEY_X_ASR_PRELOAD_ENABLED))?.let {
            setPrefBoolean(KEY_X_ASR_PRELOAD_ENABLED, it)
        }
        (optBool(KEY_X_ASR_USE_ITN) ?: optBool(LEGACY_KEY_X_ASR_USE_ITN))?.let {
            setPrefBoolean(KEY_X_ASR_USE_ITN, it)
        }
        // GigaAM（本地 ASR）
        optString(KEY_GIGA_AM_MODEL_VARIANT)?.let { setPrefString(KEY_GIGA_AM_MODEL_VARIANT, "giga-v3") }
        optInt(KEY_GIGA_AM_NUM_THREADS)?.let { setPrefInt(KEY_GIGA_AM_NUM_THREADS, it.coerceIn(1, 8)) }
        optBool(KEY_GIGA_AM_PRELOAD_ENABLED)?.let { setPrefBoolean(KEY_GIGA_AM_PRELOAD_ENABLED, it) }
        optInt(KEY_GIGA_AM_KEEP_ALIVE_MINUTES)?.let { setPrefInt(KEY_GIGA_AM_KEEP_ALIVE_MINUTES, it) }
        // SyncClipboard 配置
        optBool(KEY_SC_ENABLED)?.let { syncClipboardEnabled = it }
        optString(KEY_SC_SERVER_BASE)?.let { syncClipboardServerBase = it }
        optString(KEY_SC_USERNAME)?.let { syncClipboardUsername = it }
        optString(KEY_SC_PASSWORD)?.let { syncClipboardPassword = it }
        val importedReceiveMode = optString(KEY_SC_RECEIVE_MODE)
        if (importedReceiveMode != null) {
            syncClipboardReceiveMode = ClipboardSyncReceiveMode.fromId(importedReceiveMode)
            optBool(KEY_SC_KEEP_BACKGROUND_REALTIME)?.let {
                syncClipboardKeepBackgroundRealtimeEnabled = it
            }
        } else {
            // 旧备份：仅有 realtime/auto-pull 时映射到 Receive Mode
            val legacyRealtime = optBool(KEY_SC_REALTIME)
            val legacyAutoPull = optBool(KEY_SC_AUTO_PULL)
            if (legacyRealtime != null || legacyAutoPull != null) {
                val mode = ClipboardSyncReceiveMode.fromLegacy(
                    realtime = legacyRealtime ?: false,
                    autoPull = legacyAutoPull ?: false
                )
                syncClipboardReceiveMode = mode
                if (optBool(KEY_SC_KEEP_BACKGROUND_REALTIME) == null) {
                    syncClipboardKeepBackgroundRealtimeEnabled = false
                }
            }
        }
        optInt(KEY_SC_PULL_INTERVAL_SEC)?.let { syncClipboardPullIntervalSec = it }
        optBool(KEY_SC_SYNC_IMAGES)?.let { syncClipboardImagesEnabled = it }
        optBool(KEY_SC_SYNC_FILES)?.let { syncClipboardFilesEnabled = it }
        optInt(KEY_SC_ATTACHMENT_MAX_SIZE_MB)?.let { syncClipboardAttachmentMaxSizeMb = it }
        optString(KEY_SC_WATCH_TREE_URI)?.let { syncClipboardWatchTreeUri = it }
        // 隐私开关
        optBool(KEY_DISABLE_ASR_HISTORY)?.let { disableAsrHistory = it }
        optInt(KEY_AUDIO_HISTORY_RETENTION_COUNT)?.let { audioHistoryRetentionCount = it }
        optBool(KEY_DISABLE_USAGE_STATS)?.let { disableUsageStats = it }
        optBool(KEY_DATA_COLLECTION_ENABLED)?.let { dataCollectionEnabled = it }
        // WebDAV 备份
        optString(KEY_WD_URL)?.let { webdavUrl = it }
        optString(KEY_WD_USERNAME)?.let { webdavUsername = it }
        optString(KEY_WD_PASSWORD)?.let { webdavPassword = it }
        // 剪贴板固定记录（仅覆盖固定集合；非固定不导入）
        optString(KEY_CLIP_PINNED_JSON)?.let {
            ClipboardHistoryStore(appContext, this).replacePinnedFromJson(it)
        }
        // LLM 供应商选择（新架构）
        optString(KEY_LLM_VENDOR)?.let { llmVendor = LlmVendor.fromId(it) }
        // 内置供应商配置（遍历所有内置供应商）
        for (vendor in LlmVendor.builtinVendors()) {
            val keyPrefix = "llm_vendor_${vendor.id}"
            optString("${keyPrefix}_api_key")?.let { setLlmVendorApiKey(vendor, it) }
            optString("${keyPrefix}_model")?.let { setLlmVendorModel(vendor, it) }
            optFloat("${keyPrefix}_temperature")?.let { setLlmVendorTemperature(vendor, it) }
            val importedThreshold = optInt("${keyPrefix}_reasoning_char_threshold")
            if (importedThreshold != null) {
                setLlmVendorReasoningCharThreshold(vendor, importedThreshold)
            } else {
                optBool("${keyPrefix}_reasoning_enabled")?.let {
                    setLlmVendorReasoningCharThreshold(
                        vendor,
                        LlmReasoningThreshold.fromLegacyEnabled(it)
                    )
                }
            }
            optBool("${keyPrefix}_custom_reasoning_params")?.let {
                setLlmVendorCustomReasoningParamsEnabled(vendor, it)
            }
            optString("${keyPrefix}_reasoning_on_json")?.let {
                setLlmVendorReasoningParamsOnJson(vendor, it)
            }
            optString("${keyPrefix}_reasoning_off_json")?.let {
                setLlmVendorReasoningParamsOffJson(vendor, it)
            }
            optString("${keyPrefix}_models_json")?.let { setLlmVendorModelsJson(vendor, it) }
        }
        applyImportedProviderSelection(providerConfigImportPlan.selection, legacyMergeSelection)
        importedHiddenProviderIds?.let { replaceHiddenProviderIds(it) }
        o.optJSONArray(KEY_PROVIDER_PICKER_ORDER)?.let { order ->
            val providerIds = (0 until order.length()).mapNotNull { index ->
                parseProviderIdOrNull(order.optString(index))
            }
            setProviderPickerOrder(providerIds)
        }
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed to import settings from JSON", e)
        false
    }

    private fun Prefs.applyImportedProviderSelection(
        importedSelection: ProviderConfigBackup.ImportedSelection,
        legacySelection: LegacyProviderConfigMigrator.LegacyProviderSelection
    ) {
        if (importedSelection.primaryProviderId != null) {
            primaryProviderId = importedSelection.primaryProviderId
        } else {
            legacySelection.primaryProviderId?.let { primaryProviderId = it }
        }
        if (importedSelection.backupSpecified) {
            val backup = importedSelection.backupProviderId
            if (backup != null) {
                backupProviderId = backup
            } else {
                clearBackupProviderSelection()
            }
        } else {
            legacySelection.backupProviderId?.let { backupProviderId = it }
        }
    }

    private fun Prefs.exportLegacyGeminiPrompt(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.GEMINI) ?: return
        val prompt = (values[LegacyProviderConfigFields.Gemini.PROMPT] as? ConfigValue.StringValue)?.value ?: ""
        o.put(KEY_GEM_PROMPT, prompt)
    }

    private fun Prefs.exportLegacyDashPrompt(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.DASHSCOPE) ?: return
        val prompt = (values[LegacyProviderConfigFields.DashScope.PROMPT] as? ConfigValue.StringValue)?.value ?: ""
        o.put(KEY_DASH_PROMPT, prompt)
    }

    private fun geminiValueString(
        values: Map<String, ConfigValue>,
        key: String,
        default: String
    ): String = (values[key] as? ConfigValue.StringValue)?.value ?: default

    private fun geminiValueBoolean(
        values: Map<String, ConfigValue>,
        key: String,
        default: Boolean
    ): Boolean = (values[key] as? ConfigValue.BooleanValue)?.value ?: default

    private fun Prefs.exportLegacyGeminiServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.GEMINI) ?: return
        val values = LegacyProviderConfigMigrator.normalizeGeminiProfileValues(rawValues) ?: rawValues
        val mode = GeminiAsrMode.fromId(
            geminiValueString(
                values,
                LegacyProviderConfigFields.Gemini.MODE,
                GeminiAsrMode.Gemini.id
            )
        ).id
        o.put(KEY_GEMINI_ASR_MODE, mode)
        o.put(
            KEY_GEM_ENDPOINT,
            geminiValueString(
                values,
                LegacyProviderConfigFields.Gemini.ENDPOINT,
                Prefs.DEFAULT_GEM_ENDPOINT
            )
        )
        val apiKeys = (values[LegacyProviderConfigFields.Gemini.API_KEY] as? ConfigValue.StringListValue)
            ?.value
            .orEmpty()
        o.put(KEY_GEM_API_KEY, encodeGeminiApiKeys(apiKeys))
        o.put(
            KEY_GEM_MODEL,
            geminiValueString(
                values,
                LegacyProviderConfigFields.Gemini.GEMINI_MODEL,
                Prefs.DEFAULT_GEM_MODEL
            )
        )
        o.put(
            KEY_GEMINI_DISABLE_THINKING,
            geminiValueBoolean(values, LegacyProviderConfigFields.Gemini.DISABLE_THINKING, false)
        )
        o.put(
            KEY_GEM_TRANSCRIBE_API_KEY,
            geminiValueString(values, LegacyProviderConfigFields.Gemini.TRANSCRIBE_API_KEY, "")
        )
        o.put(
            KEY_GEM_TRANSCRIBE_ENDPOINT,
            geminiValueString(
                values,
                LegacyProviderConfigFields.Gemini.TRANSCRIBE_ENDPOINT,
                Prefs.DEFAULT_GEM_ENDPOINT
            )
        )
        val transcribeModel = geminiValueString(
            values,
            LegacyProviderConfigFields.Gemini.TRANSCRIBE_MODEL,
            Prefs.DEFAULT_GEM_TRANSCRIBE_MODEL
        ).trim().ifEmpty { Prefs.DEFAULT_GEM_TRANSCRIBE_MODEL }
        o.put(KEY_GEM_TRANSCRIBE_MODEL, transcribeModel)
        o.put(
            KEY_GEM_TRANSCRIBE_CUSTOM_MODEL,
            GeminiTranscribeModelCatalog.isLegacyCustomModel(transcribeModel)
        )
        o.put(
            KEY_GEM_TRANSCRIBE_LIVE_ENABLED,
            geminiValueBoolean(values, LegacyProviderConfigFields.Gemini.TRANSCRIBE_LIVE_ENABLED, false)
        )
        val languages = (values[LegacyProviderConfigFields.Gemini.TRANSCRIBE_LANGUAGES] as? ConfigValue.StringListValue)
            ?.value
            .orEmpty()
        o.put(KEY_GEM_TRANSCRIBE_LANGUAGE, GeminiTranscribeLanguages.encodeCodes(languages))
        o.put(
            KEY_GEM_TRANSCRIBE_SMART_ENABLED,
            geminiValueBoolean(values, LegacyProviderConfigFields.Gemini.TRANSCRIBE_SMART_ENABLED, false)
        )
    }

    private fun Prefs.exportLegacyTencentServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.TENCENT) ?: return
        val values = LegacyProviderConfigMigrator.normalizeTencentProfileValues(rawValues) ?: rawValues
        writeLegacyConfigString(o, KEY_TENCENT_APP_ID, values, LegacyProviderConfigFields.Tencent.APP_ID)
        writeLegacyConfigString(o, KEY_TENCENT_SECRET_ID, values, LegacyProviderConfigFields.Tencent.SECRET_ID)
        writeLegacyConfigString(o, KEY_TENCENT_SECRET_KEY, values, LegacyProviderConfigFields.Tencent.SECRET_KEY)
        writeLegacyConfigString(
            o,
            KEY_TENCENT_ENGINE_CATEGORY,
            values,
            LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY
        )
        writeLegacyConfigString(
            o,
            KEY_TENCENT_ENGINE_TYPE,
            values,
            LegacyProviderConfigFields.Tencent.ENGINE_TYPE
        )
        val vadEnabled = (values[LegacyProviderConfigFields.Tencent.VAD_ENABLED] as? ConfigValue.BooleanValue)?.value
        if (vadEnabled != null) {
            o.put(KEY_TENCENT_VAD_ENABLED, vadEnabled)
        } else {
            o.remove(KEY_TENCENT_VAD_ENABLED)
        }
    }

    private fun Prefs.exportLegacyDashServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.DASHSCOPE) ?: return
        val values = LegacyProviderConfigMigrator.normalizeDashScopeProfileValues(rawValues) ?: rawValues
        val apiKey = (values[LegacyProviderConfigFields.DashScope.API_KEY] as? ConfigValue.StringValue)?.value.orEmpty()
        o.put(KEY_DASH_API_KEY, apiKey)
        val model = DashScopePrefsCompat.normalizeDashAsrModel(
            (values[LegacyProviderConfigFields.DashScope.MODEL] as? ConfigValue.StringValue)?.value.orEmpty()
        )
        o.put(KEY_DASH_ASR_MODEL, model)
        val language = when (val raw = values[LegacyProviderConfigFields.DashScope.LANGUAGE]) {
            is ConfigValue.StringListValue -> raw.value
            is ConfigValue.StringValue -> DashScopePrefsCompat.parseDashLanguages(raw.value)
            else -> emptyList()
        }
        o.put(KEY_DASH_LANGUAGE, DashScopePrefsCompat.serializeDashLanguages(language))
        val keepDialect = (values[LegacyProviderConfigFields.DashScope.KEEP_DIALECT] as? ConfigValue.BooleanValue)?.value
            ?: false
        o.put(KEY_DASH_KEEP_DIALECT, keepDialect)
        val autoPolish = (values[LegacyProviderConfigFields.DashScope.AUTO_POLISH] as? ConfigValue.BooleanValue)?.value
            ?: true
        o.put(KEY_DASH_AUTO_POLISH, autoPolish)
        val region = (values[LegacyProviderConfigFields.DashScope.REGION] as? ConfigValue.StringValue)?.value
            ?: DashScopePrefsCompat.DASH_REGION_CN
        o.put(KEY_DASH_REGION, region)
        val customEndpoint = (values[LegacyProviderConfigFields.DashScope.CUSTOM_ENDPOINT] as? ConfigValue.StringValue)?.value
            ?: ""
        o.put(KEY_DASH_CUSTOM_ENDPOINT, customEndpoint)
        o.put(KEY_DASH_STREAMING_ENABLED, DashScopePrefsCompat.isStreamingModel(model))
        o.put(
            KEY_DASH_FUNASR_ENABLED,
            model.equals(Prefs.DASH_MODEL_FUN_ASR_REALTIME, ignoreCase = true)
        )
    }

    private fun Prefs.exportLegacyVolcServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.VOLC) ?: return
        val values = LegacyProviderConfigMigrator.normalizeVolcProfileValues(rawValues) ?: rawValues
        fun stringValue(key: String, default: String): String = (values[key] as? ConfigValue.StringValue)?.value ?: default
        fun booleanValue(key: String, default: Boolean): Boolean = (values[key] as? ConfigValue.BooleanValue)?.value ?: default
        val model = LegacyProviderConfigMigrator.normalizeVolcModel(
            stringValue(
                LegacyProviderConfigFields.Volc.MODEL,
                VolcAsrModelCatalog.DEFAULT_ID
            )
        )
        o.put(KEY_VOLC_ASR_MODEL, model)
        o.put(KEY_APP_KEY, stringValue(LegacyProviderConfigFields.Volc.APP_KEY, ""))
        o.put(KEY_ACCESS_KEY, stringValue(LegacyProviderConfigFields.Volc.ACCESS_KEY, ""))
        o.put(KEY_VOLC_API_KEY, stringValue(LegacyProviderConfigFields.Volc.API_KEY, ""))
        val language = LegacyProviderConfigMigrator.normalizeVolcLanguage(
            stringValue(
                LegacyProviderConfigFields.Volc.LANGUAGE,
                LegacyProviderConfigFields.Volc.AUTO_LANGUAGE
            )
        )
        o.put(
            KEY_VOLC_LANGUAGE,
            if (language == LegacyProviderConfigFields.Volc.AUTO_LANGUAGE) "" else language
        )
        o.put(
            KEY_VOLC_DDC_ENABLED,
            booleanValue(LegacyProviderConfigFields.Volc.DDC_ENABLED, true)
        )
        o.put(
            KEY_VOLC_VAD_ENABLED,
            booleanValue(LegacyProviderConfigFields.Volc.VAD_ENABLED, false)
        )
        o.put(
            KEY_VOLC_NONSTREAM_ENABLED,
            booleanValue(LegacyProviderConfigFields.Volc.NONSTREAM_ENABLED, true)
        )
        o.put(
            KEY_VOLC_USE_NEW_AUTH,
            booleanValue(LegacyProviderConfigFields.Volc.USE_NEW_AUTH, false)
        )
        val flags = VolcAsrModelCatalog.legacyFlags(model)
        o.put(KEY_VOLC_STREAMING_ENABLED, flags.streamingEnabled)
        o.put(KEY_VOLC_FILE_STANDARD_ENABLED, flags.fileStandardEnabled)
        o.put(KEY_VOLC_MODEL_V2_ENABLED, flags.modelV2Enabled)
    }

    private fun Prefs.exportLegacyZhipuPrompt(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.ZHIPU)
        val prompt = (values?.get(LegacyProviderConfigFields.Zhipu.PROMPT) as? ConfigValue.StringValue)?.value
        if (prompt != null) {
            o.put(KEY_ZHIPU_PROMPT, prompt)
        } else {
            o.remove(KEY_ZHIPU_PROMPT)
        }
    }

    private fun Prefs.exportLegacyZhipuServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.ZHIPU)
        val apiKey = (values?.get(LegacyProviderConfigFields.Zhipu.API_KEY) as? ConfigValue.StringValue)?.value
        if (apiKey != null) {
            o.put(KEY_ZHIPU_API_KEY, apiKey)
        } else {
            o.remove(KEY_ZHIPU_API_KEY)
        }
        val temperature = values?.get(LegacyProviderConfigFields.Zhipu.TEMPERATURE).asDecimalOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..1.0 }
        if (temperature != null) {
            o.put(KEY_ZHIPU_TEMPERATURE, temperature)
        } else {
            o.remove(KEY_ZHIPU_TEMPERATURE)
        }
    }

    private fun writeLegacyConfigString(
        o: JSONObject,
        legacyKey: String,
        values: Map<String, ConfigValue>,
        fieldKey: String
    ) {
        val value = (values[fieldKey] as? ConfigValue.StringValue)?.value
        if (value != null) {
            o.put(legacyKey, value)
        } else {
            o.remove(legacyKey)
        }
    }

    private fun Prefs.exportLegacyMimoPrompt(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.MIMO) ?: return
        writeLegacyConfigString(o, KEY_MIMO_ASR_PROMPT, values, LegacyProviderConfigFields.MiMo.PROMPT)
    }

    private fun Prefs.exportLegacySiliconFlowPrompt(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.SILICONFLOW) ?: return
        writeLegacyConfigString(o, KEY_SF_OMNI_PROMPT, values, LegacyProviderConfigFields.SiliconFlow.OMNI_PROMPT)
    }

    private fun Prefs.exportLegacyOpenRouterServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.OPENROUTER) ?: return
        writeLegacyConfigString(o, KEY_OPENROUTER_ASR_ENDPOINT, values, LegacyProviderConfigFields.OpenRouter.ENDPOINT)
        writeLegacyConfigString(o, KEY_OPENROUTER_ASR_API_KEY, values, LegacyProviderConfigFields.OpenRouter.API_KEY)
        writeLegacyConfigString(o, KEY_OPENROUTER_ASR_MODEL, values, LegacyProviderConfigFields.OpenRouter.MODEL)
    }

    private fun Prefs.exportLegacyCohereServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.COHERE) ?: return
        writeLegacyConfigString(o, KEY_COHERE_API_KEY, values, LegacyProviderConfigFields.Cohere.API_KEY)
        writeLegacyConfigString(o, KEY_COHERE_ASR_MODEL, values, LegacyProviderConfigFields.Cohere.MODEL)
        writeLegacyConfigString(o, KEY_COHERE_ASR_LANGUAGE, values, LegacyProviderConfigFields.Cohere.LANGUAGE)
    }

    private fun Prefs.exportLegacyDeepSeekServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.DEEPSEEK) ?: return
        writeLegacyConfigString(o, KEY_DEEPSEEK_ASR_API_KEY, values, LegacyProviderConfigFields.DeepSeek.API_KEY)
    }

    private fun Prefs.exportLegacyMimoServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.MIMO) ?: return
        val values = LegacyProviderConfigMigrator.normalizeMiMoLegacyPresetKeyFields(rawValues) ?: rawValues
        writeLegacyConfigString(o, KEY_MIMO_ASR_ENDPOINT_PRESET, values, LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET)
        writeLegacyConfigString(o, KEY_MIMO_ASR_ENDPOINT, values, LegacyProviderConfigFields.MiMo.ENDPOINT)
        writeLegacyConfigString(o, KEY_MIMO_ASR_MODEL, values, LegacyProviderConfigFields.MiMo.MODEL)
        writeLegacyConfigString(o, KEY_MIMO_ASR_LANGUAGE, values, LegacyProviderConfigFields.MiMo.LANGUAGE)
        val disableThinking = (values[LegacyProviderConfigFields.MiMo.DISABLE_THINKING] as? ConfigValue.BooleanValue)?.value
        if (disableThinking != null) {
            o.put(KEY_MIMO_ASR_DISABLE_THINKING, disableThinking)
        } else {
            o.remove(KEY_MIMO_ASR_DISABLE_THINKING)
        }
        val keyFieldsByPreset = LegacyProviderConfigFields.MiMo.apiKeyFieldByPreset
        val preset = (values[LegacyProviderConfigFields.MiMo.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty { Prefs.MIMO_ENDPOINT_PRESET_PAYGO }
        val keys = keyFieldsByPreset.mapNotNull { (presetKey, fieldKey) ->
            val key = (values[fieldKey] as? ConfigValue.StringValue)?.value?.trim().orEmpty()
            if (key.isEmpty()) null else presetKey to key
        }.toMap()
        o.put(
            KEY_MIMO_ASR_API_KEYS_JSON,
            PrefsEndpointPresetApiKeyStore.encodeKeys(keys)
        )
        val currentKey = (values[keyFieldsByPreset[preset]] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
        o.put(KEY_MIMO_ASR_API_KEY, currentKey)
    }

    private fun Prefs.exportLegacySiliconFlowServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.SILICONFLOW) ?: return
        writeLegacyConfigString(o, KEY_SF_API_KEY, values, LegacyProviderConfigFields.SiliconFlow.API_KEY)
        writeLegacyConfigString(o, KEY_SF_MODEL, values, LegacyProviderConfigFields.SiliconFlow.MODEL)
        val model = (values[LegacyProviderConfigFields.SiliconFlow.MODEL] as? ConfigValue.StringValue)?.value.orEmpty()
        if (LegacyProviderConfigFields.SiliconFlow.MODEL in values) {
            o.put(KEY_SF_USE_OMNI, model.startsWith("Qwen/Qwen3-Omni-30B-A3B-"))
        } else {
            o.remove(KEY_SF_USE_OMNI)
        }
    }

    private fun Prefs.exportLegacySonioxServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.SONIOX) ?: return
        writeLegacyConfigString(o, KEY_SONIOX_API_KEY, values, LegacyProviderConfigFields.Soniox.API_KEY)
        val streaming = (values[LegacyProviderConfigFields.Soniox.STREAMING_ENABLED] as? ConfigValue.BooleanValue)?.value
        if (streaming != null) {
            o.put(KEY_SONIOX_STREAMING_ENABLED, streaming)
        } else {
            o.remove(KEY_SONIOX_STREAMING_ENABLED)
        }
        val sensitivity = values[LegacyProviderConfigFields.Soniox.ENDPOINT_SENSITIVITY_LEVEL]
            .asDecimalOrNull()
            ?.takeIf { it.isFinite() }
            ?.roundToInt()
            ?.coerceIn(
                Prefs.SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MIN,
                Prefs.SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MAX
            )
        if (sensitivity != null) {
            o.put(KEY_SONIOX_ENDPOINT_SENSITIVITY_LEVEL, sensitivity)
        } else {
            o.remove(KEY_SONIOX_ENDPOINT_SENSITIVITY_LEVEL)
        }
        val languages = (values[LegacyProviderConfigFields.Soniox.LANGUAGES] as? ConfigValue.StringListValue)?.value
        if (languages != null) {
            val normalized = languages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            o.put(KEY_SONIOX_LANGUAGES, org.json.JSONArray(normalized).toString())
            o.put(KEY_SONIOX_LANGUAGE, normalized.firstOrNull().orEmpty())
        } else {
            o.remove(KEY_SONIOX_LANGUAGES)
            o.remove(KEY_SONIOX_LANGUAGE)
        }
        val strict = (values[LegacyProviderConfigFields.Soniox.LANGUAGE_HINTS_STRICT] as? ConfigValue.BooleanValue)?.value
        if (strict != null) {
            o.put(KEY_SONIOX_LANGUAGE_HINTS_STRICT, strict)
        } else {
            o.remove(KEY_SONIOX_LANGUAGE_HINTS_STRICT)
        }
    }

    private fun Prefs.exportLegacyElevenLabsServiceFields(o: JSONObject) {
        val values = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.ELEVENLABS) ?: return
        writeLegacyConfigString(o, KEY_ELEVEN_API_KEY, values, LegacyProviderConfigFields.ElevenLabs.API_KEY)
        val language = (values[LegacyProviderConfigFields.ElevenLabs.LANGUAGE] as? ConfigValue.StringValue)?.value
        if (language != null) {
            val normalized = language.trim()
            o.put(
                KEY_ELEVEN_LANGUAGE_CODE,
                if (normalized.isEmpty() || normalized.equals(LegacyProviderConfigFields.ElevenLabs.AUTO_LANGUAGE, ignoreCase = true)) {
                    ""
                } else {
                    normalized
                }
            )
        } else {
            o.remove(KEY_ELEVEN_LANGUAGE_CODE)
        }
        val streaming = (values[LegacyProviderConfigFields.ElevenLabs.STREAMING_ENABLED] as? ConfigValue.BooleanValue)?.value
        if (streaming != null) {
            o.put(KEY_ELEVEN_STREAMING_ENABLED, streaming)
        } else {
            o.remove(KEY_ELEVEN_STREAMING_ENABLED)
        }
    }

    private fun Prefs.currentOpenAiConfig(): ProviderConfigProfiles? = LegacyProviderConfigMigrator.currentConfigProfiles(
        prefs = this,
        store = ProviderConfigStore(appContext),
        providerId = ProviderId.OPENAI
    )

    private fun openAiValueString(values: Map<String, ConfigValue>, key: String, default: String): String = (values[key] as? ConfigValue.StringValue)?.value ?: default

    private fun openAiValueBoolean(values: Map<String, ConfigValue>, key: String, default: Boolean): Boolean = (values[key] as? ConfigValue.BooleanValue)?.value ?: default

    private fun openAiLegacyLanguage(language: String): String {
        val normalized = LegacyProviderConfigMigrator.normalizeOpenAiLanguage(language)
        return if (normalized == LegacyProviderConfigFields.OpenAi.AUTO_LANGUAGE) "" else normalized
    }

    private fun openAiLegacyProvider(
        profile: ProviderConfigProfile,
        includePrompt: Boolean
    ): Prefs.OpenAiAsrProvider {
        val values = profile.values
        return Prefs.OpenAiAsrProvider(
            id = profile.id,
            name = profile.name,
            endpoint = openAiValueString(
                values,
                LegacyProviderConfigFields.OpenAi.ENDPOINT,
                Prefs.DEFAULT_OA_ASR_ENDPOINT
            ),
            apiKey = openAiValueString(values, LegacyProviderConfigFields.OpenAi.API_KEY, ""),
            model = openAiValueString(
                values,
                LegacyProviderConfigFields.OpenAi.MODEL,
                Prefs.DEFAULT_OA_ASR_MODEL
            ),
            streamingEnabled = openAiValueBoolean(
                values,
                LegacyProviderConfigFields.OpenAi.STREAMING_ENABLED,
                true
            ),
            useCompletions = openAiValueBoolean(
                values,
                LegacyProviderConfigFields.OpenAi.USE_COMPLETIONS,
                false
            ),
            usePrompt = openAiValueBoolean(values, LegacyProviderConfigFields.OpenAi.USE_PROMPT, false),
            prompt = if (includePrompt) {
                openAiValueString(values, LegacyProviderConfigFields.OpenAi.PROMPT, "")
            } else {
                ""
            },
            language = openAiLegacyLanguage(
                openAiValueString(
                    values,
                    LegacyProviderConfigFields.OpenAi.LANGUAGE,
                    LegacyProviderConfigFields.OpenAi.AUTO_LANGUAGE
                )
            )
        )
    }

    private fun Prefs.exportLegacyOpenAiPrompt(o: JSONObject) {
        val config = currentOpenAiConfig()?.let(LegacyProviderConfigMigrator::normalizeOpenAiConfig) ?: return
        val prompts = JSONObject()
        config.profiles.forEach { profile ->
            prompts.put(
                profile.id,
                openAiValueString(profile.values, LegacyProviderConfigFields.OpenAi.PROMPT, "")
            )
        }
        o.put("_openAiPrompts", prompts)
        val active = config.profiles.firstOrNull { it.id == config.activeProfileId }
            ?: config.profiles.firstOrNull()
        if (active != null) {
            o.put(
                KEY_OA_ASR_PROMPT,
                openAiValueString(active.values, LegacyProviderConfigFields.OpenAi.PROMPT, "")
            )
        }
    }

    private fun Prefs.exportLegacyOpenAiServiceFields(o: JSONObject, includePrompts: Boolean) {
        val config = currentOpenAiConfig()?.let(LegacyProviderConfigMigrator::normalizeOpenAiConfig) ?: return
        val active = config.profiles.firstOrNull { it.id == config.activeProfileId }
            ?: config.profiles.firstOrNull()
        if (active != null) {
            val values = active.values
            o.put(
                KEY_OA_ASR_ENDPOINT,
                openAiValueString(
                    values,
                    LegacyProviderConfigFields.OpenAi.ENDPOINT,
                    Prefs.DEFAULT_OA_ASR_ENDPOINT
                )
            )
            o.put(KEY_OA_ASR_API_KEY, openAiValueString(values, LegacyProviderConfigFields.OpenAi.API_KEY, ""))
            o.put(
                KEY_OA_ASR_MODEL,
                openAiValueString(
                    values,
                    LegacyProviderConfigFields.OpenAi.MODEL,
                    Prefs.DEFAULT_OA_ASR_MODEL
                )
            )
            o.put(
                KEY_OA_ASR_LANGUAGE,
                openAiLegacyLanguage(
                    openAiValueString(
                        values,
                        LegacyProviderConfigFields.OpenAi.LANGUAGE,
                        LegacyProviderConfigFields.OpenAi.AUTO_LANGUAGE
                    )
                )
            )
            o.put(
                KEY_OA_ASR_STREAMING_ENABLED,
                openAiValueBoolean(
                    values,
                    LegacyProviderConfigFields.OpenAi.STREAMING_ENABLED,
                    true
                )
            )
            o.put(
                KEY_OA_ASR_USE_PROMPT,
                openAiValueBoolean(values, LegacyProviderConfigFields.OpenAi.USE_PROMPT, false)
            )
            o.put(
                KEY_OA_ASR_USE_COMPLETIONS,
                openAiValueBoolean(values, LegacyProviderConfigFields.OpenAi.USE_COMPLETIONS, false)
            )
        }
        val providers = config.profiles.map { profile -> openAiLegacyProvider(profile, includePrompts) }
        o.put(KEY_OA_ASR_PROVIDERS, json.encodeToString(providers))
        o.put(KEY_OA_ASR_ACTIVE_ID, config.activeProfileId)
        if (!includePrompts) {
            o.put("_omitProviderPrompts", true)
        }
    }

    private fun Prefs.exportLegacyStepAudioServiceFields(o: JSONObject) {
        val rawValues = ProviderConfigBackup.readCurrentActiveValues(this, ProviderId.STEP_AUDIO) ?: return
        val values = LegacyProviderConfigMigrator.normalizeStepAudioProfileValues(rawValues) ?: rawValues
        writeLegacyConfigString(o, KEY_STEPAUDIO_ENDPOINT_PRESET, values, LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET)
        writeLegacyConfigString(o, KEY_STEPAUDIO_ENDPOINT, values, LegacyProviderConfigFields.StepAudio.ENDPOINT)
        writeLegacyConfigString(o, KEY_STEPAUDIO_STREAM_ENDPOINT, values, LegacyProviderConfigFields.StepAudio.STREAM_ENDPOINT)
        writeLegacyConfigString(o, KEY_STEPAUDIO_MODEL, values, LegacyProviderConfigFields.StepAudio.MODEL)
        val language = (values[LegacyProviderConfigFields.StepAudio.LANGUAGE] as? ConfigValue.StringValue)?.value
        if (language != null) {
            val normalized = LegacyProviderConfigMigrator.normalizeStepAudioLanguage(language)
            o.put(
                KEY_STEPAUDIO_LANGUAGE,
                if (normalized == LegacyProviderConfigFields.StepAudio.AUTO_LANGUAGE) "" else normalized
            )
        } else {
            o.remove(KEY_STEPAUDIO_LANGUAGE)
        }
        val useItn = (values[LegacyProviderConfigFields.StepAudio.USE_ITN] as? ConfigValue.BooleanValue)?.value
        if (useItn != null) {
            o.put(KEY_STEPAUDIO_USE_ITN, useItn)
        } else {
            o.remove(KEY_STEPAUDIO_USE_ITN)
        }
        val model = (values[LegacyProviderConfigFields.StepAudio.MODEL] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifBlank { Prefs.DEFAULT_STEPAUDIO_ASR_MODEL }
        o.put(KEY_STEPAUDIO_CUSTOM_MODEL, model !in Prefs.STEPAUDIO_ASR_MODELS)
        val keyFieldsByPreset = LegacyProviderConfigFields.StepAudio.apiKeyFieldByPreset
        val preset = (values[LegacyProviderConfigFields.StepAudio.ENDPOINT_PRESET] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
            .ifEmpty { Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO }
        val keys = keyFieldsByPreset.mapNotNull { (presetKey, fieldKey) ->
            val key = (values[fieldKey] as? ConfigValue.StringValue)?.value?.trim().orEmpty()
            if (key.isEmpty()) null else presetKey to key
        }.toMap()
        o.put(KEY_STEPAUDIO_API_KEYS_JSON, PrefsEndpointPresetApiKeyStore.encodeKeys(keys))
        val currentKey = (values[keyFieldsByPreset[preset]] as? ConfigValue.StringValue)
            ?.value
            ?.trim()
            .orEmpty()
        o.put(KEY_STEPAUDIO_API_KEY, currentKey)
    }

    private fun Prefs.deriveDashAsrModelFromLegacyFlagsForBackup(): String = DashScopePrefsCompat.deriveDashAsrModelFromLegacyFlags(
        streaming = getPrefBoolean(KEY_DASH_STREAMING_ENABLED, false),
        funAsr = getPrefBoolean(KEY_DASH_FUNASR_ENABLED, false)
    )

    private fun Prefs.setLegacyDashModel(raw: String) {
        val model = DashScopePrefsCompat.normalizeDashAsrModel(raw)
        setPrefString(KEY_DASH_ASR_MODEL, model)
        setPrefBoolean(KEY_DASH_STREAMING_ENABLED, DashScopePrefsCompat.isStreamingModel(model))
        setPrefBoolean(
            KEY_DASH_FUNASR_ENABLED,
            model.equals(Prefs.DASH_MODEL_FUN_ASR_REALTIME, ignoreCase = true)
        )
    }

    private fun Prefs.setLegacyVolcModel(raw: String) {
        val stored = raw.trim().ifEmpty { VolcAsrModelCatalog.DEFAULT_ID }
        val flags = VolcAsrModelCatalog.legacyFlags(VolcAsrModelCatalog.fromIdOrDefault(stored).id)
        setPrefString(KEY_VOLC_ASR_MODEL, stored)
        setPrefBoolean(KEY_VOLC_STREAMING_ENABLED, flags.streamingEnabled)
        setPrefBoolean(KEY_VOLC_FILE_STANDARD_ENABLED, flags.fileStandardEnabled)
        setPrefBoolean(KEY_VOLC_MODEL_V2_ENABLED, flags.modelV2Enabled)
    }

    private fun Prefs.asVendorFieldStore(): VendorFieldStore = object : VendorFieldStore {
        override fun getString(key: String, default: String): String = getPrefString(key, default)

        override fun putString(key: String, value: String) {
            setPrefString(key, value)
        }

        override fun getBoolean(key: String, default: Boolean): Boolean = getPrefBoolean(key, default)

        override fun putBoolean(key: String, value: Boolean) {
            setPrefBoolean(key, value)
        }

        override fun getInt(key: String, default: Int): Int = getPrefInt(key, default)

        override fun putInt(key: String, value: Int) {
            setPrefInt(key, value)
        }
    }
}

/** 手动配置备份的数据范围，归属 store。 */
internal enum class BackupSection {
    Application,
    Prompts,
    Services,
    Personal
}

/** 文件和 WebDAV 共用的配置备份加密格式。 */
internal object BackupCipher {
    private const val FORMAT = "bibi-keyboard-aes256-gcm-v1"

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encode(json: String, password: String): String {
        if (password.isEmpty()) return json
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt))
        val encoder = Base64.getEncoder()
        return JSONObject()
            .put("format", FORMAT)
            .put("salt", encoder.encodeToString(salt))
            .put("iv", encoder.encodeToString(cipher.iv))
            .put("ciphertext", encoder.encodeToString(cipher.doFinal(json.toByteArray())))
            .toString()
    }

    fun isEncrypted(json: String): Boolean {
        val data = JSONObject(json)
        return data.has("format") || data.has("ciphertext")
    }

    fun decrypt(json: String, password: String): String {
        val data = JSONObject(json)
        require(data.getString("format") == FORMAT)
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(data.getString("salt"))
        val iv = decoder.decode(data.getString("iv"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        return cipher.doFinal(decoder.decode(data.getString("ciphertext"))).decodeToString()
    }
}
