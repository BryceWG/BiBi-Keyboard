/**
 * 设置页 Compose 宿主状态。
 *
 * 归属模块：ui/settings/compose/state
 */
package com.brycewg.asrkb.ui.settings.compose.state

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import com.brycewg.asrkb.ime.AsrKeyboardService
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.PredictiveBackCompat
import com.brycewg.asrkb.ui.floating.FloatingAsrService
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsRoute
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SettingsHostUiState(
    val uiMode: BibiUiMode = BibiUiMode.Miuix,
    val themeMode: String = "system",
    val pageScale: Float = Prefs.DEFAULT_SETTINGS_PAGE_SCALE,
    val predictiveBackEnabled: Boolean = true,
    val swipeBackEnabled: Boolean = true,
    val selectedHomeTab: Int = 0,
    val highlightTargetId: String? = null,
    val backStack: List<BibiSettingsRoute> = listOf(BibiSettingsRoute.Home)
)

class SettingsHostViewModel(
    application: Application,
    initialRoute: BibiSettingsRoute? = null
) : AndroidViewModel(application) {
    private val prefs = Prefs(application)
    private val _uiState = MutableStateFlow(
        SettingsHostUiState(
            uiMode = BibiUiMode.fromId(prefs.settingsUiMode),
            themeMode = prefs.settingsThemeMode,
            pageScale = prefs.settingsPageScale,
            predictiveBackEnabled = prefs.settingsPredictiveBackEnabled,
            swipeBackEnabled = prefs.settingsSwipeBackEnabled
        ).let { state ->
            if (initialRoute == null) state else state.openedFromOutside(initialRoute)
        }
    )
    val uiState: StateFlow<SettingsHostUiState> = _uiState.asStateFlow()

    private val stopObservingPageScale = prefs.observeSettingsPageScale {
        _uiState.update { it.copy(pageScale = prefs.settingsPageScale) }
    }
    private val stopObservingBackGestures = prefs.observeSettingsBackGestures(::syncBackGesturePreferences)

    override fun onCleared() {
        stopObservingPageScale()
        stopObservingBackGestures()
        super.onCleared()
    }

    fun setUiMode(mode: BibiUiMode) {
        prefs.settingsUiMode = mode.id
        _uiState.update { it.copy(uiMode = mode) }
        refreshInputSurfaces()
    }

    fun setThemeMode(mode: String) {
        prefs.settingsThemeMode = mode
        _uiState.update { it.copy(themeMode = prefs.settingsThemeMode) }
        refreshInputSurfaces()
    }

    fun setPageScale(scale: Float) {
        prefs.settingsPageScale = scale
    }

    fun setPredictiveBackEnabled(enabled: Boolean) {
        prefs.settingsPredictiveBackEnabled = enabled
        syncBackGesturePreferences()
    }

    fun setSwipeBackEnabled(enabled: Boolean) {
        prefs.settingsSwipeBackEnabled = enabled
        syncBackGesturePreferences()
    }

    private fun syncBackGesturePreferences() {
        val predictiveBackEnabled = prefs.settingsPredictiveBackEnabled
        val swipeBackEnabled = prefs.settingsSwipeBackEnabled
        if (_uiState.value.predictiveBackEnabled != predictiveBackEnabled) {
            PredictiveBackCompat.apply(getApplication(), predictiveBackEnabled)
        }
        _uiState.update {
            it.copy(
                predictiveBackEnabled = predictiveBackEnabled,
                swipeBackEnabled = swipeBackEnabled
            )
        }
    }

    fun selectHomeTab(index: Int) {
        _uiState.update { it.copy(selectedHomeTab = index.coerceIn(0, 2)) }
    }

    fun push(route: BibiSettingsRoute) {
        _uiState.update { state ->
            if (state.backStack.lastOrNull() == route) {
                state
            } else {
                state.copy(backStack = state.backStack + route)
            }
        }
    }

    fun openRoute(route: BibiSettingsRoute) {
        openRoute(route, highlightTargetId = null)
    }

    fun openRoute(route: BibiSettingsRoute, highlightTargetId: String?) {
        _uiState.update { it.openedFromOutside(route).copy(highlightTargetId = highlightTargetId) }
    }

    /**
     * 通知、系统入口等外部跳转。
     *
     * 丢掉当前所在页面，按目标页自己的上级重建返回栈。
     * 例如后台停在 AI 设置时点进识别历史，返回落到「智能」而不是 AI 设置。
     */
    fun openExternalRoute(route: BibiSettingsRoute) {
        _uiState.update { it.openedFromOutside(route) }
    }

    private fun SettingsHostUiState.openedFromOutside(route: BibiSettingsRoute): SettingsHostUiState {
        if (route == BibiSettingsRoute.Home) {
            return copy(
                highlightTargetId = null,
                backStack = listOf(BibiSettingsRoute.Home)
            )
        }
        return copy(
            selectedHomeTab = route.homeTabIndex(),
            highlightTargetId = null,
            backStack = when (route) {
                BibiSettingsRoute.FloatingWriteCompatibility,
                BibiSettingsRoute.FloatingMenuEditor -> listOf(BibiSettingsRoute.Home, BibiSettingsRoute.Floating, route)
                BibiSettingsRoute.RemoteAsr -> listOf(
                    BibiSettingsRoute.Home,
                    BibiSettingsRoute.Input,
                    route
                )
                BibiSettingsRoute.AsrProviderManager -> listOf(
                    BibiSettingsRoute.Home,
                    BibiSettingsRoute.Asr,
                    route
                )

                is BibiSettingsRoute.AsrPluginEditor -> listOf(
                    BibiSettingsRoute.Home,
                    BibiSettingsRoute.Asr,
                    BibiSettingsRoute.AsrProviderManager,
                    route
                )

                BibiSettingsRoute.AsrPluginMarket -> listOf(
                    BibiSettingsRoute.Home,
                    BibiSettingsRoute.Asr,
                    route
                )

                else -> listOf(BibiSettingsRoute.Home, route)
            }
        )
    }

    fun pop(): Boolean {
        val state = _uiState.value
        if (state.backStack.size <= 1) return false
        _uiState.value = state.copy(backStack = state.backStack.dropLast(1))
        return true
    }

    private fun BibiSettingsRoute.homeTabIndex(): Int = when (this) {
        BibiSettingsRoute.Input,
        BibiSettingsRoute.UiSettings,
        BibiSettingsRoute.KeyboardLayout,
        BibiSettingsRoute.RecordingTest,
        BibiSettingsRoute.RemoteAsr,
        BibiSettingsRoute.Floating,
        BibiSettingsRoute.FloatingMenuEditor,
        BibiSettingsRoute.FloatingWriteCompatibility -> 0

        BibiSettingsRoute.Asr,
        BibiSettingsRoute.AsrProviderManager,
        is BibiSettingsRoute.AsrPluginEditor,
        BibiSettingsRoute.AsrPluginMarket,
        BibiSettingsRoute.Ai,
        BibiSettingsRoute.Translation,
        BibiSettingsRoute.PromptSelection,
        BibiSettingsRoute.PromptSelectionPreview,
        BibiSettingsRoute.History,
        BibiSettingsRoute.ApiLog -> 1

        BibiSettingsRoute.Backup,
        BibiSettingsRoute.Other,
        BibiSettingsRoute.About,
        BibiSettingsRoute.Paywall,
        BibiSettingsRoute.UsageStats,
        is BibiSettingsRoute.AnnualReport,
        BibiSettingsRoute.Search,
        BibiSettingsRoute.Home -> 2
    }

    private fun refreshInputSurfaces() {
        val app = getApplication<Application>()
        app.sendBroadcast(
            Intent(AsrKeyboardService.ACTION_REFRESH_IME_UI).setPackage(app.packageName)
        )
        if (prefs.floatingAsrEnabled) {
            app.startService(
                Intent(app, FloatingAsrService::class.java).apply {
                    action = FloatingAsrService.ACTION_REFRESH_UI
                }
            )
        }
    }
}
