/**
 * Compose 设置详情页脚手架，统一 Material 与 Miuix 的顶栏、返回按钮和 insets。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults as MiuixTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun SettingsDetailScaffold(
    uiMode: BibiUiMode,
    @StringRes titleRes: Int,
    onBack: () -> Unit,
    centerMiuixTitle: Boolean = false,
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
            val title = stringResource(titleRes)
            val progressiveGlass = topBarBlur && appearance.topBarBlurMode == TopBarBlurMode.Progressive
            var navigationWidthPx by remember { mutableIntStateOf(0) }
            var actionsWidthPx by remember { mutableIntStateOf(0) }
            val navigationIcon: @Composable () -> Unit = {
                Box(
                    modifier = if (centerMiuixTitle) {
                        Modifier.onSizeChanged { navigationWidthPx = it.width }
                    } else {
                        Modifier
                    }
                ) {
                    MiuixIconButton(onClick = backWithHaptic) {
                        MiuixIcon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = backLabel
                        )
                    }
                }
            }
            val actionButtons: @Composable RowScope.() -> Unit = {
                Row(
                    modifier = if (centerMiuixTitle) {
                        Modifier.onSizeChanged { actionsWidthPx = it.width }
                    } else {
                        Modifier
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    actions()
                }
            }
            MiuixScaffold(
                containerColor = containerColor,
                topBar = {
                    if (centerMiuixTitle) {
                        Box(Modifier.fillMaxWidth()) {
                            if (progressiveGlass) {
                                GlassTopAppBar(
                                    title = "",
                                    expandable = false,
                                    backdrop = backdrop,
                                    progressiveBlur = true,
                                    scrollBehavior = scrollBehavior,
                                    navigationIcon = navigationIcon,
                                    actions = actionButtons
                                )
                            } else {
                                SmallTopAppBar(
                                    title = "",
                                    modifier = if (topBarBlur) {
                                        Modifier.settingsTopBarBlur(
                                            backdrop,
                                            enabled = true,
                                            surfaceColor = topBarColor
                                        )
                                    } else {
                                        Modifier
                                    },
                                    color = if (topBarBlur) Color.Transparent else topBarColor,
                                    scrollBehavior = scrollBehavior,
                                    navigationIcon = navigationIcon,
                                    actions = actionButtons
                                )
                            }
                            MiuixCenteredTitleOverlay(
                                title = title,
                                navigationWidthPx = navigationWidthPx,
                                actionsWidthPx = actionsWidthPx,
                                progressiveGlass = progressiveGlass
                            )
                        }
                    } else if (progressiveGlass) {
                        GlassTopAppBar(
                            title = title,
                            expandable = false,
                            backdrop = backdrop,
                            progressiveBlur = true,
                            scrollBehavior = scrollBehavior,
                            navigationIcon = navigationIcon,
                            actions = actionButtons
                        )
                    } else {
                        SmallTopAppBar(
                            title = title,
                            modifier = if (topBarBlur) {
                                Modifier.settingsTopBarBlur(backdrop, enabled = true, surfaceColor = topBarColor)
                            } else {
                                Modifier
                            },
                            color = if (topBarBlur) Color.Transparent else topBarColor,
                            scrollBehavior = scrollBehavior,
                            navigationIcon = navigationIcon,
                            actions = actionButtons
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

@Composable
private fun MiuixCenteredTitleOverlay(
    title: String,
    navigationWidthPx: Int,
    actionsWidthPx: Int,
    progressiveGlass: Boolean
) {
    val density = LocalDensity.current
    val navigationStartPadding = if (progressiveGlass) {
        GlassTopAppBarDefaults.HorizontalPadding
    } else {
        MiuixTopAppBarDefaults.NavigationIconPadding
    }
    val actionEndPadding = if (progressiveGlass) {
        GlassTopAppBarDefaults.HorizontalPadding
    } else {
        MiuixTopAppBarDefaults.ActionIconPadding
    }
    val centerHeight = if (progressiveGlass) {
        MiuixTopAppBarDefaults.CollapsedHeight
    } else {
        MiuixTopAppBarDefaults.SmallTopAppBarCenterHeight
    }
    val controlsGap = 2.dp
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top))
            .height(centerHeight),
        contentAlignment = Alignment.Center
    ) {
        val navigationWidth = with(density) { navigationWidthPx.toDp() }
        val actionsWidth = with(density) { actionsWidthPx.toDp() }
        val center = maxWidth / 2
        val leftHalfWidth = center - navigationWidth - navigationStartPadding - controlsGap
        val rightHalfWidth = (maxWidth - actionsWidth - actionEndPadding - controlsGap) - center
        val maxTitleWidth = (minOf(leftHalfWidth, rightHalfWidth) * 2).coerceAtLeast(0.dp)
        MiuixText(
            text = title,
            color = MiuixTheme.colorScheme.onSurface,
            fontSize = MiuixTheme.textStyles.title3.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = maxTitleWidth)
        )
    }
}
