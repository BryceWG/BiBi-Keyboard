/**
 * 应用图标背景色预设与 launcher alias 应用。
 *
 * 归属模块：ui/icon
 * 默认 alias 保留旧 SettingsActivity 组件名以兼容图标包；造型 × 背景色每个组合对应一个 alias。
 * 切换时只启用选中的组合，其余禁用（见 [applyAppIconStyle]）。
 */
package com.brycewg.asrkb.ui.icon

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs

internal enum class AppIconColor(
    val id: String,
    val aliasClass: String,
    val aliasSuffix: String,
    @param:StringRes val labelRes: Int
) {
    System(
        Prefs.APP_ICON_COLOR_SYSTEM,
        "com.brycewg.asrkb.ui.SettingsActivity",
        "System",
        R.string.settings_app_icon_color_system
    ),
    Blue("blue", "com.brycewg.asrkb.ui.icon.IconBlue", "Blue", R.string.settings_app_icon_color_blue),
    Green(
        "green",
        "com.brycewg.asrkb.ui.icon.IconGreen",
        "Green",
        R.string.settings_app_icon_color_green
    ),
    Orange(
        "orange",
        "com.brycewg.asrkb.ui.icon.IconOrange",
        "Orange",
        R.string.settings_app_icon_color_orange
    ),
    Red("red", "com.brycewg.asrkb.ui.icon.IconRed", "Red", R.string.settings_app_icon_color_red),
    Purple(
        "purple",
        "com.brycewg.asrkb.ui.icon.IconPurple",
        "Purple",
        R.string.settings_app_icon_color_purple
    ),
    Slate(
        "slate",
        "com.brycewg.asrkb.ui.icon.IconSlate",
        "Slate",
        R.string.settings_app_icon_color_slate
    ),
    White(
        "white",
        "com.brycewg.asrkb.ui.icon.IconWhite",
        "White",
        R.string.settings_app_icon_color_white
    ),
    Black(
        "black",
        "com.brycewg.asrkb.ui.icon.IconBlack",
        "Black",
        R.string.settings_app_icon_color_black
    );

    companion object {
        fun fromId(id: String): AppIconColor = entries.firstOrNull { it.id == id } ?: System
    }
}

/** 造型 + 背景色组合对应的 launcher alias 组件类名。 */
internal fun AppIconStyle.aliasClass(color: AppIconColor): String = if (this == AppIconStyle.Classic) {
    color.aliasClass
} else {
    "com.brycewg.asrkb.ui.icon.Icon$aliasSuffix${color.aliasSuffix}"
}

/**
 * 只启用 [styleId] + [colorId] 对应的 alias。
 *
 * 先启用目标再禁用其余，避免中途被杀进程后出现“一个都没启用、桌面图标消失”。
 */
@Suppress("DEPRECATION") // queryIntentActivities 跨 API 只有 int flags 重载
internal fun applyAppIconStyle(context: Context, styleId: String, colorId: String) {
    val selectedStyle = AppIconStyle.fromId(styleId)
    val selectedColor = AppIconColor.fromId(colorId)
    val pm = context.packageManager
    // 一次查询拿到当前启用的 launcher alias（含 manifest 默认启用的那个）；禁用项不会出现在结果里，
    // 所以不需要 MATCH_DISABLED_COMPONENTS。
    val launcherIntent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setPackage(context.packageName)
    val enabledAliases = pm.queryIntentActivities(launcherIntent, 0)
        .mapTo(HashSet()) { it.activityInfo.name }
    val pending = buildList {
        for (style in AppIconStyle.entries) {
            for (color in AppIconColor.entries) {
                val alias = style.aliasClass(color)
                val enabled = style == selectedStyle && color == selectedColor
                // 现状已符合目标时不写入，避免未换图标的用户触发桌面组件刷新。
                if ((alias in enabledAliases) != enabled) {
                    add(ComponentName(context.packageName, alias) to enabled)
                }
            }
        }
    }
    if (pending.isEmpty()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setComponentEnabledSettings(pm, pending)
    } else {
        pending.sortedByDescending { it.second }.forEach { (component, enabled) ->
            pm.setComponentEnabledSetting(
                component,
                componentState(enabled),
                PackageManager.DONT_KILL_APP
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun setComponentEnabledSettings(
    pm: PackageManager,
    pending: List<Pair<ComponentName, Boolean>>
) {
    pm.setComponentEnabledSettings(
        pending.map { (component, enabled) ->
            PackageManager.ComponentEnabledSetting(
                component,
                componentState(enabled),
                PackageManager.DONT_KILL_APP
            )
        }
    )
}

private fun componentState(enabled: Boolean): Int = if (enabled) {
    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
} else {
    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
}
