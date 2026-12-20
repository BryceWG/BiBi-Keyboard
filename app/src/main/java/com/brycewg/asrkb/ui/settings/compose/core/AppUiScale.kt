/**
 * 应用界面缩放：按全局显示比例包装 Compose 密度。
 *
 * 归属模块：ui/settings/compose/core
 */
package com.brycewg.asrkb.ui.settings.compose.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

@Composable
internal fun ProvideAppUiScale(
    scale: Float,
    content: @Composable () -> Unit
) {
    val systemDensity = LocalDensity.current
    val scaledDensity = remember(systemDensity, scale) {
        Density(
            density = systemDensity.density * scale,
            fontScale = systemDensity.fontScale
        )
    }
    CompositionLocalProvider(LocalDensity provides scaledDensity, content = content)
}
