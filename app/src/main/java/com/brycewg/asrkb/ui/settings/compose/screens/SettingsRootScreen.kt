/**
 * 设置页 Compose 路由宿主。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.activity.ExperimentalActivityApi
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsRoute
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHighlightTarget
import com.brycewg.asrkb.ui.settings.compose.core.SettingsActionController
import com.brycewg.asrkb.ui.settings.compose.core.SettingsMotion
import com.brycewg.asrkb.ui.settings.compose.state.SettingsHostUiState

@OptIn(ExperimentalActivityApi::class)
@Composable
fun SettingsRootScreen(
    uiState: SettingsHostUiState,
    hasUpdateAvailable: Boolean,
    onSelectTab: (Int) -> Unit,
    onPushRoute: (BibiSettingsRoute) -> Unit,
    onOpenRoute: (BibiSettingsRoute, String?) -> Unit,
    onPopRoute: () -> Boolean,
    onSetUiMode: (BibiUiMode) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetPageScale: (Float) -> Unit,
    actions: SettingsActionController
) {
    val canHandleBack = uiState.backStack.size > 1 || uiState.selectedHomeTab != 0
    fun handleBack() {
        if (!onPopRoute() && uiState.selectedHomeTab != 0) {
            onSelectTab(0)
        }
    }
    PredictiveBackHandler(enabled = canHandleBack) { progress ->
        var completed = false
        try {
            progress.collect { }
            completed = true
        } finally {
            if (completed) {
                handleBack()
            }
        }
    }

    val backStack = uiState.backStack
    val currentRoute = backStack.last()
    val transitionState = remember(currentRoute, backStack.size) {
        SettingsRouteTransitionState(
            route = currentRoute,
            depth = backStack.lastIndex
        )
    }
    // 进入子页后原页面会离开组合，按 route+depth 缓存可保存状态以恢复滚动位置；
    // 页面离开返回栈后再移除，重新进入时从头开始。
    val saveableStateHolder = rememberSaveableStateHolder()
    val trackedStateKeys = remember { mutableSetOf<String>() }
    val routeTransition = updateTransition(targetState = transitionState, label = "SettingsRoute")
    LaunchedEffect(backStack, routeTransition.currentState, routeTransition.isRunning) {
        if (routeTransition.isRunning || routeTransition.currentState != transitionState) {
            return@LaunchedEffect
        }
        val activeStateKeys = backStack.mapIndexed { index, route ->
            settingsRouteStateKey(route, index)
        }.toSet()
        trackedStateKeys
            .filterNot { it in activeStateKeys }
            .forEach { key ->
                saveableStateHolder.removeState(key)
                trackedStateKeys.remove(key)
            }
    }

    routeTransition.AnimatedContent(
        transitionSpec = { settingsRouteTransitionSpec() },
        contentKey = { it.route }
    ) { target ->
        val stateKey = settingsRouteStateKey(target.route, target.depth)
        trackedStateKeys += stateKey
        key(stateKey) {
            saveableStateHolder.SaveableStateProvider(stateKey) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blockRouteInputDuringTransition())
                ) {
                    CompositionLocalProvider(
                        LocalSettingsHighlightTarget provides uiState.highlightTargetId
                    ) {
                        SettingsRouteContent(
                            route = target.route,
                            uiState = uiState,
                            hasUpdateAvailable = hasUpdateAvailable,
                            onSelectTab = onSelectTab,
                            onPushRoute = onPushRoute,
                            onOpenRoute = onOpenRoute,
                            onPopRoute = onPopRoute,
                            onSetUiMode = onSetUiMode,
                            onSetThemeMode = onSetThemeMode,
                            onSetPageScale = onSetPageScale,
                            actions = actions
                        )
                    }
                }
            }
        }
    }
}

private fun AnimatedContentScope.blockRouteInputDuringTransition(): Modifier {
    if (!transition.isRunning) return Modifier
    return Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            }
        }
    }
}

@Composable
private fun SettingsRouteContent(
    route: BibiSettingsRoute,
    uiState: SettingsHostUiState,
    hasUpdateAvailable: Boolean,
    onSelectTab: (Int) -> Unit,
    onPushRoute: (BibiSettingsRoute) -> Unit,
    onOpenRoute: (BibiSettingsRoute, String?) -> Unit,
    onPopRoute: () -> Boolean,
    onSetUiMode: (BibiUiMode) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetPageScale: (Float) -> Unit,
    actions: SettingsActionController
) {
    when (route) {
        BibiSettingsRoute.Home -> SettingsHomeScreen(
            selectedTab = uiState.selectedHomeTab,
            uiMode = uiState.uiMode,
            hasUpdateAvailable = hasUpdateAvailable,
            onSelectTab = onSelectTab,
            onPushRoute = onPushRoute,
            actions = actions
        )

        BibiSettingsRoute.About -> AboutSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenPro = { onPushRoute(BibiSettingsRoute.Paywall) },
            actions = actions
        )

        BibiSettingsRoute.Paywall -> ProPaywallScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.UsageStats -> UsageStatsSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.Backup -> BackupSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            actions = actions
        )

        BibiSettingsRoute.Input -> InputSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            actions = actions
        )

        BibiSettingsRoute.UiSettings -> UiSettingsScreen(
            uiMode = uiState.uiMode,
            themeMode = uiState.themeMode,
            onBack = { onPopRoute() },
            onOpenKeyboardLayout = { onPushRoute(BibiSettingsRoute.KeyboardLayout) },
            onSetUiMode = onSetUiMode,
            onSetThemeMode = onSetThemeMode,
            onSetPageScale = onSetPageScale
        )

        BibiSettingsRoute.KeyboardLayout -> KeyboardLayoutEditorScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.RecordingTest -> RecordingTestScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenAsrSettings = { onPushRoute(BibiSettingsRoute.Asr) }
        )

        BibiSettingsRoute.Floating -> FloatingSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenMenuEditor = { onPushRoute(BibiSettingsRoute.FloatingMenuEditor) },
            onOpenWriteCompatibility = { onPushRoute(BibiSettingsRoute.FloatingWriteCompatibility) },
            actions = actions
        )

        BibiSettingsRoute.FloatingWriteCompatibility -> FloatingWriteCompatibilityScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.FloatingMenuEditor -> FloatingMenuEditorScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.Other -> OtherSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            actions = actions
        )

        BibiSettingsRoute.Translation -> TranslationSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.Ai -> AiSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenPromptSelection = { onPushRoute(BibiSettingsRoute.PromptSelection) },
            actions = actions
        )

        BibiSettingsRoute.PromptSelection -> PromptSelectionSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenPreview = { onPushRoute(BibiSettingsRoute.PromptSelectionPreview) }
        )

        BibiSettingsRoute.PromptSelectionPreview -> PromptSelectionPreviewScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )

        BibiSettingsRoute.Asr -> AsrSettingsScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            actions = actions
        )

        BibiSettingsRoute.Search -> SettingsSearchScreen(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenEntry = { entry ->
                actions.applySearchEntry(entry)
                entry.composeRoute?.let { route -> onOpenRoute(route, entry.targetEntryId) }
            }
        )

        BibiSettingsRoute.History -> SettingsHistoryRoute(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() },
            onOpenApiLog = { onPushRoute(BibiSettingsRoute.ApiLog) }
        )

        BibiSettingsRoute.ApiLog -> SettingsApiLogRoute(
            uiMode = uiState.uiMode,
            onBack = { onPopRoute() }
        )
    }
}

private data class SettingsRouteTransitionState(
    val route: BibiSettingsRoute,
    val depth: Int
)

private fun settingsRouteStateKey(route: BibiSettingsRoute, depth: Int): String = "${route.id}#$depth"

private fun AnimatedContentTransitionScope<SettingsRouteTransitionState>.settingsRouteTransitionSpec(): ContentTransform {
    if (targetState.depth == initialState.depth) {
        return (
            fadeIn(animationSpec = tween(SettingsMotion.ROUTE_REPLACE_FADE_IN_MILLIS)) togetherWith
                fadeOut(animationSpec = tween(SettingsMotion.ROUTE_REPLACE_FADE_OUT_MILLIS))
            ).using(SizeTransform(clip = false) { _, _ -> snap() })
    }

    val forward = targetState.depth > initialState.depth
    val enterTransition = slideInHorizontally(
        animationSpec = SettingsMotion.routeEnterSpatialSpec()
    ) { fullWidth ->
        if (forward) {
            fullWidth
        } else {
            -fullWidth / SettingsMotion.ROUTE_BACKGROUND_OFFSET_DIVISOR
        }
    }
    val exitTransition = slideOutHorizontally(
        animationSpec = SettingsMotion.routeExitSpatialSpec()
    ) { fullWidth ->
        if (forward) {
            -fullWidth / SettingsMotion.ROUTE_BACKGROUND_OFFSET_DIVISOR
        } else {
            fullWidth
        }
    }
    return ContentTransform(
        targetContentEnter = enterTransition,
        initialContentExit = exitTransition,
        targetContentZIndex = if (forward) {
            SettingsMotion.ROUTE_FOREGROUND_Z_INDEX
        } else {
            SettingsMotion.ROUTE_BACKGROUND_Z_INDEX
        },
        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
    )
}
