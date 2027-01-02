/**
 * 设置搜索索引构建与缓存。
 *
 * 归属模块：ui/settings/search
 */
package com.brycewg.asrkb.ui.settings.search

import android.content.Context
import androidx.annotation.StringRes
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsRoute
import java.util.Locale

object SettingsSearchIndex {

    @Volatile
    private var cachedLocaleTag: String? = null

    @Volatile
    private var cachedEntries: List<SettingsSearchEntry>? = null

    fun get(context: Context): List<SettingsSearchEntry> {
        val localeTag = context.resources.configuration.locales[0]?.toLanguageTag() ?: ""
        val existing = cachedEntries
        if (existing != null && cachedLocaleTag == localeTag) {
            return existing
        }
        synchronized(this) {
            val existing2 = cachedEntries
            if (existing2 != null && cachedLocaleTag == localeTag) {
                return existing2
            }
            val built = buildIndex(context)
            cachedLocaleTag = localeTag
            cachedEntries = built
            return built
        }
    }

    private fun buildIndex(context: Context): List<SettingsSearchEntry> {
        val unique = LinkedHashMap<String, SettingsSearchEntry>()
        fun add(entry: SettingsSearchEntry) {
            unique.putIfAbsent(entry.uniqueKey(), entry)
        }

        baseEntries().forEach { add(it.toSearchEntry(context)) }
        asrProviderEntries(context).forEach(::add)
        providerConfigEntries(context).forEach(::add)
        localPluginEntries(context).forEach(::add)
        localPluginConfigEntries(context).forEach(::add)
        llmVendorEntries(context).forEach(::add)

        return unique.values.toList()
    }

    private data class DeclarativeEntry(
        @param:StringRes @field:StringRes val titleRes: Int,
        @param:StringRes @field:StringRes val screenTitleRes: Int,
        val route: BibiSettingsRoute,
        @param:StringRes @field:StringRes val sectionTitleRes: Int? = null,
        val keywords: List<String> = emptyList(),
        val targetEntryId: String? = null,
        val forceLlmVendorId: String? = null
    ) {
        fun toSearchEntry(context: Context): SettingsSearchEntry = SettingsSearchEntry(
            title = context.getString(titleRes),
            sectionPath = sectionTitleRes?.let { listOf(context.getString(it)) }.orEmpty(),
            screenTitleResId = screenTitleRes,
            composeRoute = route,
            targetEntryId = targetEntryId ?: context.resources.getResourceEntryName(titleRes).toTargetEntryId(),
            keywords = keywords,
            forceLlmVendorId = forceLlmVendorId
        )
    }

    private fun baseEntries(): List<DeclarativeEntry> = buildList {
        add(DeclarativeEntry(R.string.btn_one_click_setup, R.string.settings_title, BibiSettingsRoute.Home))
        add(DeclarativeEntry(R.string.btn_test_input, R.string.settings_title, BibiSettingsRoute.Home))
        add(DeclarativeEntry(R.string.title_input_settings, R.string.settings_title, BibiSettingsRoute.Input))
        add(DeclarativeEntry(R.string.title_floating_settings, R.string.settings_title, BibiSettingsRoute.Floating))
        add(DeclarativeEntry(R.string.title_asr_settings, R.string.settings_title, BibiSettingsRoute.Asr))
        add(DeclarativeEntry(R.string.title_ai_settings, R.string.settings_title, BibiSettingsRoute.Ai))
        add(DeclarativeEntry(R.string.btn_open_asr_history, R.string.settings_title, BibiSettingsRoute.History))
        add(DeclarativeEntry(R.string.btn_check_update, R.string.settings_title, BibiSettingsRoute.Home))
        add(DeclarativeEntry(R.string.title_backup_settings, R.string.settings_title, BibiSettingsRoute.Backup))
        add(DeclarativeEntry(R.string.title_other_settings, R.string.settings_title, BibiSettingsRoute.Other))
        add(DeclarativeEntry(R.string.about_title, R.string.settings_title, BibiSettingsRoute.About))
        add(DeclarativeEntry(R.string.about_stats_title, R.string.about_stats_title, BibiSettingsRoute.UsageStats))

        listOf(
            R.string.title_translation_settings,
            R.string.label_translation_enabled,
            R.string.translation_vendor,
            R.string.translation_source_language,
            R.string.translation_target_language,
            R.string.translation_packages,
            R.string.translation_preload,
            R.string.translation_keep_alive,
            R.string.translation_test,
            R.string.translation_manage_packages
        ).forEach { title ->
            add(DeclarativeEntry(title, R.string.title_translation_settings, BibiSettingsRoute.Translation, keywords = listOf("Foxlet", "离线翻译", "translation")))
        }
        com.brycewg.asrkb.translation.TranslationVendor.entries.forEach { vendor ->
            add(DeclarativeEntry(vendor.titleRes, R.string.title_translation_settings, BibiSettingsRoute.Translation, keywords = listOf("translation", "翻译")))
        }
        addInputEntries()
        addRemoteAsrEntries()
        addFloatingEntries()
        addAsrEntries()
        addAiEntries()
        addOtherEntries()
        addBackupEntries()
        addAboutEntries()
        addUsageStatsEntries()
        addUiSettingsEntries()
    }

    private fun MutableList<DeclarativeEntry>.addInputEntries() {
        val route = BibiSettingsRoute.Input
        val screen = R.string.title_input_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.label_trim_trailing_punct, R.string.section_input_behavior)
        item(R.string.label_mic_tap_toggle, R.string.section_input_behavior)
        item(R.string.label_auto_start_recording_on_show, R.string.section_input_behavior)
        item(R.string.label_continuous_capture, R.string.section_input_behavior)
        item(
            R.string.label_keep_screen_on_while_recording,
            R.string.section_input_behavior,
            "常亮",
            "息屏",
            "亮屏",
            "screen",
            "wake"
        )
        item(R.string.label_auto_enter_after_asr, R.string.section_input_behavior, "enter", "回车", "发送")
        item(R.string.label_auto_switch_ime_after_asr, R.string.section_input_behavior, "ime", "输入法", "二次编辑")
        item(R.string.label_fcitx5_return_on_switcher, R.string.section_input_behavior, "fcitx5")
        item(R.string.label_return_prev_ime_on_hide, R.string.section_input_behavior)
        item(R.string.label_ime_switch_target, R.string.section_input_behavior)
        item(R.string.label_audio_ducking_on_record, R.string.section_audio_and_link)
        item(R.string.audio_quality_mode, R.string.section_audio_and_link)
        item(R.string.voxlock_settings, R.string.section_audio_and_link)
        item(R.string.label_auto_cancel_empty_audio_input, R.string.section_audio_and_link)
        item(R.string.label_auto_filter_silent_audio_segments, R.string.section_audio_and_link)
        item(R.string.label_upload_audio_compression, R.string.section_audio_and_link)
        item(R.string.label_headset_mic_priority, R.string.section_audio_and_link)
        item(R.string.label_external_ime_link_aidl, R.string.section_audio_and_link, "aidl")
    }

    private fun MutableList<DeclarativeEntry>.addRemoteAsrEntries() {
        val route = BibiSettingsRoute.RemoteAsr
        val screen = R.string.remote_asr_title
        fun item(@StringRes title: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, keywords = keywords.toList()))
        }
        item(
            R.string.remote_asr_title,
            "remote",
            "asr",
            "server",
            "http",
            "websocket",
            "远程",
            "语音服务",
            "服务端",
            "遠端",
            "リモート",
            "خادم"
        )
        item(
            R.string.remote_asr_port_title,
            "port",
            "listen",
            "端口",
            "监听",
            "監聽",
            "ポート",
            "منفذ"
        )
        item(
            R.string.remote_asr_token_title,
            "token",
            "auth",
            "bearer",
            "令牌",
            "访问令牌",
            "金鑰",
            "トークン",
            "رمز"
        )
        item(
            R.string.remote_asr_allow_no_auth_title,
            "no auth",
            "noauth",
            "without token",
            "unauthenticated",
            "无鉴权",
            "免鉴权",
            "認証なし",
            "بدون مصادقة"
        )
        item(
            R.string.remote_asr_notification_title,
            "notification",
            "notifications",
            "foreground",
            "persistent",
            "keep alive",
            "常驻通知",
            "通知",
            "前台保活",
            "通知栏",
            "常駐通知",
            "通知欄",
            "通知バー",
            "バックグラウンド",
            "إشعار",
            "دائم"
        )
    }

    private fun MutableList<DeclarativeEntry>.addUiSettingsEntries() {
        val route = BibiSettingsRoute.UiSettings
        val screen = R.string.section_ui_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.label_language, R.string.section_main_ui)
        item(R.string.settings_ui_mode, R.string.section_main_ui)
        item(
            R.string.settings_top_bar_blur,
            R.string.section_ui_features,
            "blur",
            "top bar",
            "frosted",
            "progressive",
            "模糊",
            "顶栏",
            "毛玻璃",
            "磨砂",
            "渐进式模糊"
        )
        item(
            R.string.settings_floating_bottom_bar,
            R.string.section_ui_features,
            "floating",
            "bottom bar",
            "悬浮",
            "底栏",
            "导航栏"
        )
        item(
            R.string.settings_swipe_back,
            R.string.section_ui_features,
            "swipe",
            "edge",
            "横移",
            "侧滑",
            "返回"
        )
        item(
            R.string.settings_page_scale,
            R.string.section_ui_features,
            "scale",
            "dpi",
            "缩放",
            "比例"
        )
        item(R.string.settings_theme_mode, R.string.section_main_ui)
        item(R.string.settings_app_icon_style, R.string.section_main_ui)
        item(R.string.settings_app_icon_color, R.string.section_main_ui)
        item(R.string.label_hide_recent_task_card, R.string.section_main_ui)
        item(R.string.label_keyboard_height, R.string.section_keyboard_ui)
        item(R.string.label_ime_tablet_floating_keyboard, R.string.section_keyboard_ui)
        item(R.string.label_haptic_feedback_strength, R.string.section_keyboard_ui)
        item(R.string.label_keyboard_bottom_padding, R.string.section_keyboard_ui)
        item(R.string.label_extension_buttons, R.string.section_keyboard_ui)
    }

    private fun MutableList<DeclarativeEntry>.addFloatingEntries() {
        val route = BibiSettingsRoute.Floating
        val screen = R.string.title_floating_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.label_floating_asr, R.string.section_floating_basic)
        item(R.string.label_floating_only_when_ime_visible, R.string.section_floating_basic)
        add(
            DeclarativeEntry(
                R.string.label_floating_menu_editor,
                screen,
                BibiSettingsRoute.FloatingMenuEditor,
                R.string.section_floating_basic,
                listOf("menu", "customize", "order", "菜单", "排序")
            )
        )
        item(
            R.string.label_floating_hold_to_record,
            R.string.section_floating_basic,
            "tap",
            "single tap",
            "double tap",
            "hold",
            "long press",
            "单击",
            "双击",
            "长按",
            "單擊",
            "長按",
            "タップ",
            "長押し"
        )
        item(R.string.label_floating_ai_edit_gesture, R.string.section_floating_basic, "AI", "edit", "编辑")
        item(R.string.label_floating_menu_gestures, R.string.section_floating_basic, "menu", "swipe", "菜单", "滑动")
        item(R.string.label_floating_direct_drag, R.string.section_floating_basic, "drag", "move", "拖动", "移动")
        item(
            R.string.label_floating_recording_screen_anim,
            R.string.section_floating_recording_shared,
            "animation",
            "ribbon",
            "动画",
            "丝带"
        )
        item(R.string.label_floating_alpha, R.string.section_floating_basic)
        item(R.string.label_floating_size, R.string.section_floating_basic)
        item(R.string.label_reset_floating_position, R.string.section_floating_basic)
        item(R.string.label_volume_key_recording, R.string.section_volume_key_recording, "volume", "音量")
        item(R.string.label_volume_key_recording_mode, R.string.section_volume_key_recording, "volume+", "volume-", "音量+", "音量-")
        item(R.string.label_floating_recording_status_toast, R.string.section_floating_recording_shared, "toast", "提醒")
        item(R.string.label_floating_recording_stop_on_ime_hidden, R.string.section_floating_recording_shared, "键盘", "消失")
        item(R.string.label_shake_recording, R.string.section_shake_recording, "shake", "摇一摇", "振って")
        item(R.string.label_shake_recording_sensitivity, R.string.section_shake_recording, "shake", "灵敏度", "感度")
        item(R.string.label_floating_recording_feedback, R.string.section_floating_recording_shared, "sound", "声音", "提示音", "反馈", "震动", "haptic", "feedback")
        add(
            DeclarativeEntry(
                R.string.label_floating_write_compatibility_apps,
                screen,
                BibiSettingsRoute.FloatingWriteCompatibility,
                R.string.section_floating_compat,
                listOf("commitText", "compatible writing", "白名单", "兼容写入")
            )
        )
    }

    private fun MutableList<DeclarativeEntry>.addAsrEntries() {
        val route = BibiSettingsRoute.Asr
        val screen = R.string.title_asr_settings
        fun item(
            @StringRes title: Int,
            @StringRes section: Int,
            vararg keywords: String
        ) {
            add(
                DeclarativeEntry(
                    title,
                    screen,
                    route,
                    section,
                    keywords.toList()
                )
            )
        }
        add(
            DeclarativeEntry(
                titleRes = R.string.label_asr_input_context_enabled,
                screenTitleRes = screen,
                route = route,
                sectionTitleRes = R.string.label_asr_vendor,
                keywords = listOf(
                    "input context",
                    "context",
                    "recognition context",
                    "asr context",
                    "输入框上下文",
                    "辅助识别",
                    "识别上下文",
                    "輸入框上下文",
                    "輔助辨識",
                    "辨識上下文",
                    "入力欄のコンテキスト",
                    "認識を補助",
                    "認識コンテキスト",
                    "سياق حقل الإدخال",
                    "دعم التعرّف"
                )
            )
        )
        item(R.string.label_recording_auto_stop_mode, R.string.section_silence_autostop, "auto stop", "判停")
        item(R.string.label_auto_stop_silence, R.string.label_auto_stop_silence)
        item(R.string.label_silence_window_ms, R.string.label_auto_stop_silence)
        item(R.string.label_silence_sensitivity, R.string.label_auto_stop_silence, "vad", "判停", "灵敏度")
        item(R.string.label_recording_max_duration, R.string.section_silence_autostop, "maximum duration", "最长")
        item(
            R.string.asr_provider_manager_entry,
            R.string.asr_provider_manager_section,
            "plugins",
            "provider order",
            "插件",
            "供应商管理"
        )
        add(
            DeclarativeEntry(
                titleRes = R.string.asr_plugin_market_title,
                screenTitleRes = R.string.title_asr_settings,
                route = BibiSettingsRoute.AsrPluginMarket,
                sectionTitleRes = R.string.asr_provider_manager_section,
                keywords = listOf("plugin", "plugins", "market", "插件", "插件市场", "市场")
            )
        )
        item(R.string.label_asr_vendor, R.string.label_asr_vendor, "recommendation", "language", "推荐", "语言", "星标")
        item(
            R.string.local_model_section_title,
            R.string.label_asr_vendor,
            "local model",
            "offline",
            "本地模型",
            "离线",
            "plugin"
        )
        item(
            R.string.local_model_variant_label,
            R.string.label_asr_vendor,
            "variant",
            "model version",
            "模型版本",
            "变体"
        )
        item(
            R.string.local_model_status_label,
            R.string.label_asr_vendor,
            "download",
            "import",
            "zip",
            "下载",
            "导入",
            "模型状态"
        )
        item(
            R.string.local_model_download,
            R.string.label_asr_vendor,
            "download",
            "model",
            "下载模型"
        )
        item(
            R.string.local_model_import,
            R.string.label_asr_vendor,
            "import",
            "zip",
            "导入模型"
        )
        item(
            R.string.local_model_clear,
            R.string.label_asr_vendor,
            "clear",
            "delete",
            "清除模型",
            "删除"
        )
        item(R.string.label_backup_asr_vendor, R.string.label_backup_asr_engine)
        item(R.string.label_backup_asr_timeout_sensitivity, R.string.label_backup_asr_engine)
        item(R.string.label_backup_asr_local_residency, R.string.label_backup_asr_engine)
    }

    private fun MutableList<DeclarativeEntry>.addAiEntries() {
        val route = BibiSettingsRoute.Ai
        val screen = R.string.title_ai_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.label_ai_post_process_enabled, R.string.section_post_process_scope)
        item(R.string.label_postproc_typewriter_enabled, R.string.section_post_process_scope)
        add(
            DeclarativeEntry(
                titleRes = R.string.label_postproc_input_context_enabled,
                screenTitleRes = screen,
                route = route,
                sectionTitleRes = R.string.section_post_process_scope,
                keywords = listOf(
                    "input context",
                    "context",
                    "polishing",
                    "输入框上下文",
                    "辅助润色",
                    "润色",
                    "輸入框上下文",
                    "輔助潤飾",
                    "入力欄のコンテキスト",
                    "推敲を補助",
                    "整形",
                    "سياق حقل الإدخال",
                    "دعم التنميق"
                ),
                targetEntryId = "postproc_input_context"
            )
        )
        add(
            DeclarativeEntry(
                titleRes = R.string.label_app_prompt_switch,
                screenTitleRes = screen,
                route = route,
                sectionTitleRes = R.string.section_post_process_scope,
                keywords = listOf(
                    "app prompt",
                    "app-specific prompt",
                    "per-app prompt",
                    "应用专属Prompt",
                    "应用专属 Prompt",
                    "應用專屬 Prompt",
                    "アプリ専用プロンプト",
                    "موجّه خاص بالتطبيق",
                    "remote app",
                    "远程语音",
                    "桌面应用"
                ),
                targetEntryId = "app_prompt_settings"
            )
        )
        item(R.string.title_ai_skip_under, R.string.section_post_process_scope)
        item(R.string.label_ai_edit_default_use_last_asr, R.string.section_ai_edit)
        item(R.string.label_ai_edit_native_enabled, R.string.section_ai_edit, "Gemini", "Transcribe")
        item(R.string.label_ai_edit_custom_prompt_enabled, R.string.section_ai_edit, "prompt")
        item(R.string.label_ai_edit_system_prompt, R.string.section_ai_edit, "prompt")
        item(R.string.label_llm_vendor, R.string.section_post_process_model, "llm")
        item(
            R.string.llm_vendor_decision_models,
            R.string.section_post_process_model,
            "Gemini",
            "gemini-decision-1",
            "Liquid",
            "Baseten",
            "TypeSafe"
        )
        item(R.string.label_llm_choose_profile, R.string.section_post_process_model)
        item(R.string.label_llm_model_select, R.string.section_post_process_model)
        item(
            R.string.title_ai_reasoning_threshold,
            R.string.section_post_process_model,
            "reasoning",
            "深度思考",
            "启用深度思考",
            "Enable Deep Thinking"
        )
        item(R.string.label_custom_reasoning_params, R.string.section_post_process_model)
        item(R.string.label_llm_prompt_presets, R.string.label_llm_prompt_presets)
        item(R.string.label_llm_prompt_skill, R.string.label_llm_prompt_presets, "skill", "prompt")
        addPromptSelectionEntries()
    }

    private fun MutableList<DeclarativeEntry>.addPromptSelectionEntries() {
        val route = BibiSettingsRoute.PromptSelection
        val screen = R.string.title_prompt_selection
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.title_prompt_selection, R.string.section_prompt_selection_switch)
        add(
            DeclarativeEntry(
                R.string.title_prompt_selection_preview,
                R.string.title_prompt_selection,
                BibiSettingsRoute.PromptSelectionPreview,
                R.string.section_prompt_selection_preview,
                listOf("preview", "效果预览", "分类效果")
            )
        )
        item(
            R.string.label_prompt_auto_select_enabled,
            R.string.section_prompt_selection_switch,
            "auto select",
            "自动选择",
            "分类"
        )
        item(
            R.string.label_prompt_selection_candidates,
            R.string.section_prompt_selection_candidates,
            "candidates",
            "候选"
        )
        item(
            R.string.label_prompt_selection_model,
            R.string.section_prompt_selection_model,
            "selector model",
            "选择模型"
        )
        add(
            DeclarativeEntry(
                titleRes = R.string.label_prompt_selection_jev_threshold,
                screenTitleRes = screen,
                route = route,
                sectionTitleRes = R.string.section_prompt_selection_model,
                keywords = listOf("threshold", "confidence", "jev", "阈值", "置信度", "决策模型"),
                targetEntryId = "prompt_selection_jev_threshold"
            )
        )
    }

    private fun MutableList<DeclarativeEntry>.addOtherEntries() {
        val route = BibiSettingsRoute.Other
        val screen = R.string.title_other_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.label_floating_keep_alive_foreground, R.string.section_general)
        item(
            R.string.label_keep_alive_notification_click,
            R.string.section_general,
            "notification",
            "keep-alive",
            "常驻通知",
            "保活"
        )
        item(R.string.label_floating_keep_alive_privileged, R.string.section_general, "porter", "shizuku", "root", "保活", "后台", "无障碍", "accessibility")
        item(R.string.label_request_battery_whitelist, R.string.section_general)
        item(
            R.string.download_mirrors_section,
            R.string.download_mirrors_section,
            "github", "mirror", "download", "镜像", "下載", "下载", "ミラー", "مرآة"
        )
        item(R.string.label_disable_asr_history, R.string.section_data_retention)
        item(R.string.label_disable_usage_stats, R.string.section_data_retention)
        item(R.string.label_data_collection, R.string.section_data_retention)
        item(R.string.label_custom_punct_1, R.string.custom_punct_section_title)
        item(R.string.label_custom_punct_2, R.string.custom_punct_section_title)
        item(R.string.label_custom_punct_3, R.string.custom_punct_section_title)
        item(R.string.label_custom_punct_4, R.string.custom_punct_section_title)
        item(R.string.label_speech_preset_section, R.string.label_speech_preset_section)
        item(R.string.section_sync_clipboard, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_enable_sync_clipboard, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_server_base, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_username, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_password, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_auto_receive, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_pull_interval, R.string.section_sync_clipboard, "syncclipboard")
        item(R.string.label_sc_sync_images, R.string.section_sync_clipboard, "syncclipboard", "image")
        item(R.string.label_sc_sync_files, R.string.section_sync_clipboard, "syncclipboard", "file")
        item(R.string.label_sc_attachment_max_size, R.string.section_sync_clipboard, "syncclipboard", "attachment")
        item(R.string.btn_sc_choose_watch_tree, R.string.section_sync_clipboard, "syncclipboard", "folder")
    }

    private fun MutableList<DeclarativeEntry>.addBackupEntries() {
        val route = BibiSettingsRoute.Backup
        val screen = R.string.title_backup_settings
        fun item(@StringRes title: Int, @StringRes section: Int, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.btn_export_to_file, R.string.section_file_backup)
        item(R.string.btn_import_from_file, R.string.section_file_backup)
        item(R.string.hint_webdav_url, R.string.section_webdav_sync, "webdav")
        item(R.string.hint_webdav_username, R.string.section_webdav_sync, "webdav")
        item(R.string.backup_password, R.string.section_webdav_sync, "webdav")
        item(R.string.hint_webdav_password, R.string.section_webdav_sync, "webdav")
        item(R.string.btn_webdav_upload, R.string.section_webdav_sync, "webdav")
        item(R.string.btn_webdav_download, R.string.section_webdav_sync, "webdav")
    }

    private fun MutableList<DeclarativeEntry>.addAboutEntries() {
        val route = BibiSettingsRoute.About
        val screen = R.string.about_title
        fun item(@StringRes title: Int, @StringRes section: Int? = null, vararg keywords: String) {
            add(DeclarativeEntry(title, screen, route, section, keywords.toList()))
        }
        item(R.string.about_auto_update_check)
        item(R.string.about_contact_author, null, "contact", "feedback", "email", "反馈", "邮箱", "回饋", "電子郵件", "メール", "البريد")
        item(R.string.about_open_github)
        item(R.string.about_open_website)
        item(R.string.about_open_docs)
        item(R.string.about_btn_learn_pro, null, "pro")
        item(R.string.about_view_full_licenses, R.string.about_acknowledgements_title)
        item(R.string.btn_debug_export, R.string.about_debug_title)
    }

    private fun MutableList<DeclarativeEntry>.addUsageStatsEntries() {
        val route = BibiSettingsRoute.UsageStats
        val screen = R.string.about_stats_title
        fun item(@StringRes title: Int, vararg keywords: String) {
            add(
                DeclarativeEntry(
                    titleRes = title,
                    screenTitleRes = screen,
                    route = route,
                    sectionTitleRes = R.string.about_stats_title,
                    keywords = keywords.toList()
                )
            )
        }
        item(R.string.about_stats_overview, "overview", "总览", "概要")
        item(R.string.about_stats_share, "share", "分享", "导出")
        item(R.string.about_by_vendor, "provider", "vendor", "供应商")
        item(R.string.about_online_asr_failure_title, "failure", "错误", "失败")
        item(R.string.about_last_7_days, "daily", "每日", "最近")
    }

    private fun asrProviderEntries(context: Context): List<SettingsSearchEntry> {
        val section = context.getString(R.string.label_asr_vendor)
        return AsrProviderRegistry.descriptors.map { descriptor ->
            val isLocal = descriptor.isLocalSherpaProvider ||
                ProviderCapability.LOCAL in descriptor.capabilities
            val keywords = buildList {
                add(descriptor.id.value)
                descriptor.legacyIds.forEach(::add)
                LegacyVendorIdMapper.legacyVendorFor(descriptor.id)?.let { add(it.id) }
                if (isLocal) {
                    add("local")
                    add("offline")
                    add("本地")
                    add("离线")
                    add("plugin")
                }
            }
            SettingsSearchEntry(
                title = descriptor.displayName.resolveText(context)
                    .ifBlank { descriptor.id.value },
                sectionPath = listOf(section),
                screenTitleResId = R.string.title_asr_settings,
                composeRoute = BibiSettingsRoute.Asr,
                targetEntryId = "asr_vendor",
                keywords = keywords,
                forceProviderId = descriptor.id.value
            )
        }
    }

    private fun providerConfigEntries(context: Context): List<SettingsSearchEntry> {
        val vendorSection = context.getString(R.string.label_asr_vendor)
        return AsrProviderRegistry.descriptors
            .filterNot { it.isLocalSherpaProvider }
            .flatMap { descriptor ->
                val pluginName = descriptor.displayName.resolveText(context)
                    .ifBlank { descriptor.id.value }
                val fields = (descriptor.configUi as? ProviderConfigUi.Schema)
                    ?.fields
                    .orEmpty()
                fields.mapNotNull { field ->
                    if (field.type == ConfigFieldType.ACTION_LINK) return@mapNotNull null
                    val title = field.label.resolveText(context)
                    if (title.isBlank()) return@mapNotNull null
                    val keywords = buildList {
                        add(field.key)
                        add(descriptor.id.value)
                        addAll(descriptor.legacyIds)
                        field.description?.resolveText(context)?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                    SettingsSearchEntry(
                        title = title,
                        sectionPath = listOf(vendorSection, pluginName),
                        screenTitleResId = R.string.title_asr_settings,
                        composeRoute = BibiSettingsRoute.Asr,
                        targetEntryId = "asr_vendor",
                        keywords = keywords,
                        forceProviderId = descriptor.id.value
                    )
                }
            }
    }

    private fun localPluginEntries(context: Context): List<SettingsSearchEntry> {
        val section = context.getString(R.string.label_asr_vendor)
        return AsrProviderRegistry.descriptors
            .filter { descriptor ->
                descriptor.isLocalSherpaProvider &&
                    LegacyVendorIdMapper.legacyVendorFor(descriptor.id) == null
            }
            .map { descriptor ->
                SettingsSearchEntry(
                    title = descriptor.displayName.resolveText(context)
                        .ifBlank { descriptor.id.value },
                    sectionPath = listOf(section),
                    screenTitleResId = R.string.title_asr_settings,
                    composeRoute = BibiSettingsRoute.Asr,
                    targetEntryId = "asr_vendor",
                    keywords = listOf(descriptor.id.value, "local", "offline", "本地", "离线", "plugin"),
                    forceProviderId = descriptor.id.value
                )
            }
    }

    private fun localPluginConfigEntries(context: Context): List<SettingsSearchEntry> {
        val vendorSection = context.getString(R.string.label_asr_vendor)
        return AsrProviderRegistry.descriptors
            .filter { it.isLocalSherpaProvider }
            .flatMap { descriptor ->
                val pluginName = descriptor.displayName.resolveText(context)
                    .ifBlank { descriptor.id.value }
                val fields = (descriptor.configUi as? ProviderConfigUi.LocalSherpaSchema)
                    ?.fields
                    .orEmpty()
                fields.mapNotNull { field ->
                    val title = field.label.resolveText(context)
                    if (title.isBlank()) return@mapNotNull null
                    val keywords = buildList {
                        add(field.key)
                        add(descriptor.id.value)
                        add("local")
                        add("本地")
                        field.description?.resolveText(context)?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                    SettingsSearchEntry(
                        title = title,
                        sectionPath = listOf(vendorSection, pluginName),
                        screenTitleResId = R.string.title_asr_settings,
                        composeRoute = BibiSettingsRoute.Asr,
                        targetEntryId = "asr_vendor",
                        keywords = keywords,
                        forceProviderId = descriptor.id.value
                    )
                }
            }
    }

    private fun llmVendorEntries(context: Context): List<SettingsSearchEntry> {
        val section = context.getString(R.string.section_post_process_model)
        return LlmVendor.allVendors().map { vendor ->
            SettingsSearchEntry(
                title = context.getString(vendor.displayNameResId),
                sectionPath = listOf(section),
                screenTitleResId = R.string.title_ai_settings,
                composeRoute = BibiSettingsRoute.Ai,
                targetEntryId = "llm_vendor",
                keywords = listOf(vendor.id),
                forceLlmVendorId = vendor.id
            )
        }
    }

    private fun SettingsSearchEntry.uniqueKey(): String = buildString {
        append(composeRoute?.id.orEmpty())
        append('#')
        append(title.lowercase(Locale.ROOT))
        if (sectionPath.isNotEmpty()) {
            append('#')
            append(sectionPath.joinToString(">").lowercase(Locale.ROOT))
        }
        if (!forceProviderId.isNullOrBlank()) {
            append("#provider=")
            append(forceProviderId.lowercase(Locale.ROOT))
        }
        if (!forceLlmVendorId.isNullOrBlank()) {
            append("#llm=")
            append(forceLlmVendorId.lowercase(Locale.ROOT))
        }
    }
}

private fun String.toTargetEntryId(): String = removePrefix("label_")
    .removePrefix("btn_")
    .removePrefix("title_")
    .removePrefix("hint_")
