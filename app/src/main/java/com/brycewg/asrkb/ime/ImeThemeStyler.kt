/**
 * IME View 主题色与系统栏同步工具。
 *
 * 归属模块：ime
 */
package com.brycewg.asrkb.ime

import android.content.Context
import android.os.Build
import android.view.View
import android.view.Window
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.BibiViewThemes

internal class ImeThemeStyler(private val prefs: Prefs) {

    fun applyKeyboardBackgroundColor(root: View) {
        ImeKeyboardViewFactory.applyKeyboardPanelBackground(root, prefs, floating = false)
    }

    fun resolveKeyboardBackgroundColor(ctx: Context): Int = BibiViewThemes.resolve(ctx, prefs).keyboardBackground

    fun syncSystemBarsToKeyboardBackground(
        window: Window,
        anchorView: View?,
        ctx: Context = window.context
    ) {
        val color = resolveKeyboardBackgroundColor(ctx)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val isLight = ColorUtils.calculateLuminance(color) > 0.5
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            syncNavigationBarIcons(window.decorView, isLight)
        } else {
            val controller = WindowInsetsControllerCompat(window, anchorView ?: window.decorView)
            controller.isAppearanceLightNavigationBars = isLight
        }
    }

    // 部分输入法工具栏只读取 DecorView 的明暗标记。API 35 起 AndroidX 不再写入它，
    // 由系统将该标记映射为导航栏外观，避免同一窗口再用 InsetsController 接管同一位。
    @Suppress("DEPRECATION")
    private fun syncNavigationBarIcons(decor: View, lightBackground: Boolean) {
        val flag = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val flags = decor.systemUiVisibility
        if ((flags and flag != 0) == lightBackground) return
        decor.systemUiVisibility = if (lightBackground) flags or flag else flags and flag.inv()
    }

    fun installKeyboardInsetsListener(
        rootView: View,
        onSystemBarsBottomInsetChanged: (bottom: Int) -> Unit
    ) {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, windowInsets ->
            val safe = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = safe.left, right = safe.right)
            val bottom = ImeInsetsResolver.resolveBottomInset(windowInsets, rootView.resources)
            onSystemBarsBottomInsetChanged(bottom)
            windowInsets
        }
    }
}
