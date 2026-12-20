/**
 * 设置首页固定与悬浮底部导航栏。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar as MaterialNavigationBar
import androidx.compose.material3.NavigationBarItem as MaterialNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsNavigationBar(
    uiMode: BibiUiMode,
    floating: Boolean,
    tabs: List<SettingsHomeTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    if (floating) {
        SettingsFloatingNavigationBar(uiMode, tabs, selectedIndex, onSelect)
    } else if (uiMode == BibiUiMode.Material) {
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            MaterialNavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(SettingsLayoutMetrics.BottomBarElevation)
            ) {
                tabs.forEachIndexed { index, tab ->
                    MaterialNavigationBarItem(
                        modifier = Modifier.offset(y = 4.dp),
                        selected = selectedIndex == index,
                        onClick = { if (selectedIndex != index) onSelect(index) },
                        icon = {
                            Icon(
                                imageVector = tab.icon(uiMode, selectedIndex == index),
                                contentDescription = null
                            )
                        },
                        label = { Text(stringResource(tab.titleRes)) },
                        alwaysShowLabel = true
                    )
                }
            }
        }
    } else {
        val colors = NavigationBarDefaults.navigationBarItemColors(
            selectedContentColor = MiuixTheme.colorScheme.primary
        )
        NavigationBar(
            showDivider = false,
            mode = NavigationBarDisplayMode.IconAndText
        ) {
            tabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                    modifier = Modifier.offset(y = 6.dp),
                    selected = selectedIndex == index,
                    onClick = { if (selectedIndex != index) onSelect(index) },
                    icon = tab.icon(uiMode, selectedIndex == index),
                    label = stringResource(tab.titleRes),
                    colors = colors
                )
            }
        }
    }
}

internal fun SettingsHomeTab.icon(uiMode: BibiUiMode, selected: Boolean) = when (uiMode) {
    BibiUiMode.Material -> if (selected) materialSelectedIcon else materialUnselectedIcon
    BibiUiMode.Miuix -> miuixIcon
}
