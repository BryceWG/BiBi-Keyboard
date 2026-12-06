/**
 * ASR 配置教程链接构造：统一站点根、中英文页面选择与章节锚点。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import com.brycewg.asrkb.LocaleHelper

internal object AsrGuideDocs {
    private const val SITE_ROOT = "https://bibi.brycewg.com/docs"
    private const val PROVIDER_PAGE = "getting-started/asr-providers"

    /** 文档只发布中英文两版，非中文界面统一落到英文页。 */
    fun section(context: Context, anchor: String): String {
        val languagePrefix = if (LocaleHelper.locale(context).language == "zh") "" else "en/"
        return "$SITE_ROOT/$languagePrefix$PROVIDER_PAGE#$anchor"
    }
}
