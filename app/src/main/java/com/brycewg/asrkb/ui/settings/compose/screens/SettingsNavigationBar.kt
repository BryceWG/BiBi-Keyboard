/**
 * 设置首页固定与悬浮底部导航栏。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@Composable
internal fun SettingsNavigationBar(
    uiMode: BibiUiMode,
    floating: Boolean,
    tabs: List<SettingsHomeTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    if (uiMode == BibiUiMode.Material) {
        val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val themeController = remember(isDark) {
            ThemeController(
                if (isDark) ColorSchemeMode.Dark else ColorSchemeMode.Light,
                isDark = isDark
            )
        }
        MiuixTheme(controller = themeController) {
            MiuixSettingsNavigationBar(
                uiMode = uiMode,
                floating = floating,
                tabs = tabs,
                selectedIndex = selectedIndex,
                onSelect = onSelect
            )
        }
    } else {
        MiuixSettingsNavigationBar(
            uiMode = uiMode,
            floating = floating,
            tabs = tabs,
            selectedIndex = selectedIndex,
            onSelect = onSelect
        )
    }
}

@Composable
private fun MiuixSettingsNavigationBar(
    uiMode: BibiUiMode,
    floating: Boolean,
    tabs: List<SettingsHomeTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val itemColors = NavigationBarDefaults.navigationBarItemColors(
        unselectedContentColor = if (uiMode == BibiUiMode.Material) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MiuixTheme.colorScheme.onSurfaceContainer
        },
        selectedContentColor = if (uiMode == BibiUiMode.Material) {
            MaterialTheme.colorScheme.primary
        } else {
            MiuixTheme.colorScheme.primary
        }
    )

    if (floating) {
        FloatingNavigationBar(
            color = if (uiMode == BibiUiMode.Material) {
                MaterialTheme.colorScheme.surfaceContainer
            } else {
                MiuixTheme.colorScheme.surfaceContainer
            }
        ) {
            tabs.forEachIndexed { index, tab ->
                FloatingNavigationBarItem(
                    selected = selectedIndex == index,
                    onClick = { if (selectedIndex != index) onSelect(index) },
                    icon = tab.icon(uiMode, selectedIndex == index),
                    label = stringResource(tab.titleRes),
                    colors = itemColors
                )
            }
        }
    } else {
        NavigationBar(
            color = if (uiMode == BibiUiMode.Material) {
                MaterialTheme.colorScheme.surfaceColorAtElevation(SettingsLayoutMetrics.BottomBarElevation)
            } else {
                MiuixTheme.colorScheme.surface
            },
            showDivider = false,
            mode = NavigationBarDisplayMode.IconAndText
        ) {
            tabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                    selected = selectedIndex == index,
                    onClick = { if (selectedIndex != index) onSelect(index) },
                    icon = tab.icon(uiMode, selectedIndex == index),
                    label = stringResource(tab.titleRes),
                    colors = itemColors
                )
            }
        }
    }
}

private fun SettingsHomeTab.icon(uiMode: BibiUiMode, selected: Boolean) = when (uiMode) {
    BibiUiMode.Material -> if (selected) materialSelectedIcon else materialUnselectedIcon
    BibiUiMode.Miuix -> miuixIcon
}
