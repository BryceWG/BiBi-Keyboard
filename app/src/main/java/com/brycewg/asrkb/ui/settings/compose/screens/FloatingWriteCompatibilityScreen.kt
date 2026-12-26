/**
 * 悬浮球设置的兼容写入白名单子页面。
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.floatingWritePackageNames
import com.brycewg.asrkb.ui.settings.compose.components.SettingsAppMultiSelectScreen
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode

@Composable
internal fun FloatingWriteCompatibilityScreen(uiMode: BibiUiMode, onBack: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val prefs = remember(appContext) { Prefs(appContext) }
    val initialPackages = remember(prefs) { floatingWritePackageNames(prefs.floatingWriteCompatibilityPackages) }
    SettingsAppMultiSelectScreen(
        uiMode = uiMode,
        titleRes = R.string.label_floating_write_compatibility_apps,
        selectedOnOpen = initialPackages,
        onBack = onBack,
        onSave = { addedApps, removedPackages ->
            val current = floatingWritePackageNames(prefs.floatingWriteCompatibilityPackages)
            prefs.floatingWriteCompatibilityPackages = (current - removedPackages + addedApps.keys).joinToString("\n")
            onBack()
        },
        descriptionRes = R.string.desc_floating_write_compatibility_apps
    )
}
