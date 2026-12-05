/**
 * 界面设置页「应用图标样式」下拉项。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.icon.AppIconStyle
import com.brycewg.asrkb.ui.icon.applyAppIconStyle
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.model.DropdownOption
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry

@Composable
internal fun InputAppIconStylePreference(
    prefs: Prefs,
    index: Int,
    count: Int
) {
    val context = LocalContext.current
    // 下拉框标签读的是 prefs，prefs 变化不会触发重组，本地留一份用于即时回显
    var iconStyleId by remember { mutableStateOf(AppIconStyle.fromId(prefs.appIconStyle).id) }
    val options = AppIconStyle.entries.map {
        DropdownOption(it.id, stringResource(it.labelRes))
    }
    SettingsPreference(
        entry = SettingsEntry.Dropdown(
            id = "settings_app_icon_style",
            titleRes = R.string.settings_app_icon_style,
            summaryRes = R.string.settings_app_icon_style_summary,
            options = options,
            selectedOptionId = iconStyleId,
            onSelectedOptionChange = { id ->
                iconStyleId = id
                if (id != prefs.appIconStyle) {
                    prefs.appIconStyle = id
                    applyAppIconStyle(context, id, prefs.appIconColor)
                }
            }
        ),
        index = index,
        count = count
    )
}
