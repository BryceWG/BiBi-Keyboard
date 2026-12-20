/**
 * 设置页外观偏好状态（顶栏模糊模式、悬浮底栏）。
 *
 * 归属模块：ui/settings/compose/core
 */
package com.brycewg.asrkb.ui.settings.compose.core

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.Prefs.TopBarBlurMode
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

internal data class SettingsAppearance(
    val topBarBlurMode: TopBarBlurMode = TopBarBlurMode.Frosted,
    val floatingBottomBarEnabled: Boolean = false,
    val blurEffectsSupported: Boolean = false
) {
    val effectiveTopBarBlur: Boolean
        get() = topBarBlurMode != TopBarBlurMode.Off && blurEffectsSupported

    val needsPageBackdrop: Boolean
        get() = effectiveTopBarBlur
}

@Composable
internal fun rememberSettingsAppearance(): SettingsAppearance {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val prefs = remember(appContext) { Prefs(appContext) }
    fun load(): SettingsAppearance = SettingsAppearance(
        topBarBlurMode = prefs.settingsTopBarBlurMode,
        floatingBottomBarEnabled = prefs.settingsFloatingBottomBarEnabled,
        blurEffectsSupported = supportsBlurEffects()
    )
    var appearance by remember(appContext) { mutableStateOf(load()) }
    DisposableEffect(appContext) {
        val stopObserving = prefs.observeSettingsAppearance { appearance = load() }
        onDispose(stopObserving)
    }
    return appearance
}

private fun supportsBlurEffects(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRuntimeShaderSupported()
