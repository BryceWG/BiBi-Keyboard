/**
 * 设置页顶栏模糊与背景采样辅助。
 *
 * 归属模块：ui/settings/compose/components
 */
package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

@Composable
internal fun rememberSettingsBackdrop(enabled: Boolean): LayerBackdrop? {
    if (!enabled) return null
    return rememberLayerBackdrop()
}

@Composable
internal fun SettingsRecordedContent(
    backdrop: LayerBackdrop?,
    backgroundColor: Color,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
            .background(backgroundColor)
    ) {
        content()
    }
}

internal fun Modifier.settingsTopBarBlur(
    backdrop: LayerBackdrop?,
    enabled: Boolean,
    surfaceColor: Color
): Modifier {
    if (!enabled || backdrop == null) return this
    return drawBackdrop(
        backdrop = backdrop,
        shape = { RectangleShape },
        effects = {
            blur(24.dp.toPx(), 24.dp.toPx())
        },
        onDrawSurface = {
            drawRect(surfaceColor.copy(alpha = 0.8f))
        }
    )
}

internal fun Modifier.settingsProgressiveTopBarBlur(
    backdrop: LayerBackdrop?,
    surfaceColor: Color
): Modifier {
    if (backdrop == null) return this
    return background(
        Brush.verticalGradient(
            listOf(surfaceColor.copy(alpha = 0.86f), surfaceColor.copy(alpha = 0.28f), Color.Transparent)
        )
    ).progressiveTextureBlur(
        backdrop = backdrop,
        shape = RectangleShape,
        blurRadius = 24f,
        gradient = ProgressiveBlur.Top
    )
}
