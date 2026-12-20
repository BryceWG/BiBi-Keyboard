/**
 * Compose 设置详情页脚手架，统一 Material 与 Miuix 的顶栏、返回按钮和 insets。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs.TopBarBlurMode
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.core.rememberSettingsAppearance
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun SettingsDetailScaffold(
    uiMode: BibiUiMode,
    @StringRes titleRes: Int,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues, Modifier) -> Unit
) {
    val backLabel = stringResource(R.string.cd_clipboard_back)
    val hapticTap = LocalSettingsHapticTap.current
    val backWithHaptic = {
        hapticTap()
        onBack()
    }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val appearance = rememberSettingsAppearance()
    val backdrop = rememberSettingsBackdrop(appearance.needsPageBackdrop)
    val topBarBlur = appearance.effectiveTopBarBlur && backdrop != null

    when (uiMode) {
        BibiUiMode.Material -> {
            val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
            val containerColor = MaterialTheme.colorScheme.background
            val topBarColor = MaterialTheme.colorScheme.surface
            Scaffold(
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                containerColor = containerColor,
                topBar = {
                    TopAppBar(
                        modifier = if (topBarBlur) {
                            if (appearance.topBarBlurMode == TopBarBlurMode.Progressive) {
                                Modifier.settingsProgressiveTopBarBlur(backdrop, topBarColor)
                            } else {
                                Modifier.settingsTopBarBlur(backdrop, enabled = true, surfaceColor = topBarColor)
                            }
                        } else {
                            Modifier
                        },
                        title = { Text(stringResource(titleRes)) },
                        navigationIcon = {
                            IconButton(onClick = backWithHaptic) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = backLabel
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = if (topBarBlur) Color.Transparent else topBarColor,
                            scrolledContainerColor = if (topBarBlur) {
                                Color.Transparent
                            } else {
                                MaterialTheme.colorScheme.surfaceColorAtElevation(
                                    SettingsLayoutMetrics.TopBarElevation
                                )
                            }
                        ),
                        actions = { actions() },
                        scrollBehavior = scrollBehavior
                    )
                },
                bottomBar = bottomBar,
                contentWindowInsets = insets,
                content = { innerPadding ->
                    SettingsRecordedContent(
                        backdrop = backdrop,
                        backgroundColor = containerColor
                    ) {
                        content(innerPadding, Modifier)
                    }
                }
            )
        }

        BibiUiMode.Miuix -> {
            val scrollBehavior = MiuixScrollBehavior()
            val containerColor = MiuixTheme.colorScheme.surface
            val topBarColor = MiuixTheme.colorScheme.surface
            MiuixScaffold(
                containerColor = containerColor,
                topBar = {
                    if (topBarBlur && appearance.topBarBlurMode == TopBarBlurMode.Progressive) {
                        GlassTopAppBar(
                            title = stringResource(titleRes),
                            expandable = false,
                            backdrop = backdrop,
                            progressiveBlur = true,
                            scrollBehavior = scrollBehavior,
                            navigationIcon = {
                                MiuixIconButton(onClick = backWithHaptic) {
                                    MiuixIcon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = backLabel
                                    )
                                }
                            },
                            actions = { actions() }
                        )
                    } else {
                        SmallTopAppBar(
                            title = stringResource(titleRes),
                            modifier = if (topBarBlur) {
                                Modifier.settingsTopBarBlur(backdrop, enabled = true, surfaceColor = topBarColor)
                            } else {
                                Modifier
                            },
                            color = if (topBarBlur) Color.Transparent else topBarColor,
                            scrollBehavior = scrollBehavior,
                            navigationIcon = {
                                MiuixIconButton(onClick = backWithHaptic) {
                                    MiuixIcon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = backLabel
                                    )
                                }
                            },
                            actions = { actions() }
                        )
                    }
                },
                bottomBar = bottomBar,
                popupHost = { },
                contentWindowInsets = insets,
                content = { innerPadding ->
                    SettingsRecordedContent(
                        backdrop = backdrop,
                        backgroundColor = containerColor
                    ) {
                        content(
                            innerPadding,
                            Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
                        )
                    }
                }
            )
        }
    }
}
