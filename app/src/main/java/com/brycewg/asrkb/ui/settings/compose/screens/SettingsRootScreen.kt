/**
 * 设置页 Compose 路由宿主。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsRoute
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHighlightTarget
import com.brycewg.asrkb.ui.settings.compose.core.SettingsActionController
import com.brycewg.asrkb.ui.settings.compose.state.SettingsHostUiState
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

private data class SettingsNavKey(val route: BibiSettingsRoute, val depth: Int) : NavKey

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
    onSetPredictiveBack: (Boolean) -> Unit,
    onSetSwipeBack: (Boolean) -> Unit,
    actions: SettingsActionController
) {
    val backStack = remember(uiState.backStack) {
        uiState.backStack.mapIndexed { depth, route -> SettingsNavKey(route, depth) }.toMutableStateList<NavKey>()
    }
    val swipeDismiss = if (uiState.swipeBackEnabled) NavSwipeDirection.LeftToRight else NavSwipeDirection.None
    val content = rememberUpdatedState<@Composable (BibiSettingsRoute) -> Unit> { route ->
        CompositionLocalProvider(LocalSettingsHighlightTarget provides uiState.highlightTargetId) {
            SettingsRouteContent(
                route = route,
                uiState = uiState,
                hasUpdateAvailable = hasUpdateAvailable,
                onSelectTab = onSelectTab,
                onPushRoute = onPushRoute,
                onOpenRoute = onOpenRoute,
                onPopRoute = onPopRoute,
                onSetUiMode = onSetUiMode,
                onSetThemeMode = onSetThemeMode,
                onSetPageScale = onSetPageScale,
                onSetPredictiveBack = onSetPredictiveBack,
                onSetSwipeBack = onSetSwipeBack,
                actions = actions
            )
        }
    }

    BackHandler(enabled = backStack.size == 1 && uiState.selectedHomeTab != 0) {
        onSelectTab(0)
    }
    NavDisplay(
        backStack = backStack,
        modifier = Modifier.fillMaxSize(),
        effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
        onBack = { onPopRoute() }
    ) {
        entry<SettingsNavKey>(swipeDismiss = swipeDismiss) { entry -> content.value(entry.route) }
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
    onSetPredictiveBack: (Boolean) -> Unit,
    onSetSwipeBack: (Boolean) -> Unit,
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
            onSetPageScale = onSetPageScale,
            onSetPredictiveBack = onSetPredictiveBack,
            onSetSwipeBack = onSetSwipeBack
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
