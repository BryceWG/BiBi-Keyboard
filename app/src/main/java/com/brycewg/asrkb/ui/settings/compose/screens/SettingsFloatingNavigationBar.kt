/**
 * 设置首页悬浮底栏，参考 KernelSU Manager 的胶囊布局和拖动交互。
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val BarHeight = 64.dp
private val IndicatorInset = 4.dp
private val TabWidth = 76.dp

@Composable
internal fun SettingsFloatingNavigationBar(
    uiMode: BibiUiMode,
    tabs: List<SettingsHomeTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val material = uiMode == BibiUiMode.Material
    val background = if (material) MaterialTheme.colorScheme.surfaceContainer else MiuixTheme.colorScheme.surfaceContainer
    val foreground = if (material) MaterialTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurface
    val accent = if (material) MaterialTheme.colorScheme.primary else MiuixTheme.colorScheme.primary
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentSelection by rememberUpdatedState(selectedIndex)
    val selectTab by rememberUpdatedState(onSelect)
    var pressedIndex by remember { mutableStateOf<Float?>(null) }
    var panelDrag by remember { mutableFloatStateOf(0f) }

    val position by animateFloatAsState(
        targetValue = pressedIndex ?: selectedIndex.toFloat(),
        animationSpec = spring(1f, 1000f, 0.001f),
        label = "floating selection"
    )
    val press by animateFloatAsState(
        targetValue = if (pressedIndex == null) 0f else 1f,
        animationSpec = spring(0.6f, 250f, 0.001f),
        label = "floating press"
    )
    val panelOffset by animateFloatAsState(
        targetValue = panelDrag,
        animationSpec = spring(1f, if (pressedIndex == null) 300f else 1000f, 0.001f),
        label = "floating bar offset"
    )

    val barInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout).union(WindowInsets.captionBar)
    val bottom = barInsets.asPaddingValues().calculateBottomPadding()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Horizontal))
            .padding(start = 28.dp, end = 28.dp, bottom = if (bottom == 0.dp) 28.dp else bottom + 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = TabWidth * tabs.size + IndicatorInset * 2)
                .fillMaxWidth()
                .height(BarHeight)
                .graphicsLayer {
                    translationX = 4.dp.toPx() * panelOffset.sign * EaseOut.transform(abs(panelOffset).coerceAtMost(1f))
                    val scale = 1f + press * 16.dp.toPx() / size.width
                    scaleX = scale
                    scaleY = scale
                }
                .dropShadow(
                    shape = CircleShape,
                    shadow = Shadow(
                        radius = 10.dp,
                        alpha = if (background.luminance() < 0.5f) 0.2f else 0.1f
                    )
                )
                .background(background, CircleShape)
                .pointerInput(tabs.size, rtl) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val inset = IndicatorInset.toPx()
                        val tabWidth = (size.width - inset * 2f) / tabs.size
                        val logicalX = if (rtl) size.width - down.position.x else down.position.x
                        var target = ((logicalX - inset) / tabWidth).toInt().coerceIn(tabs.indices).toFloat()
                        val direction = if (rtl) -1f else 1f
                        var dragDistance = 0f
                        pressedIndex = target
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                                if (!change.pressed) {
                                    if (change.changedToUpIgnoreConsumed()) {
                                        change.consume()
                                        val index = target.roundToInt()
                                        if (index != currentSelection) selectTab(index)
                                    }
                                    break
                                }
                                val delta = change.positionChangeIgnoreConsumed()
                                if (delta.x == 0f && delta.y == 0f) continue
                                change.consume()
                                if (change.position.x in 0f..size.width.toFloat()) {
                                    target = (target + direction * delta.x / tabWidth).coerceIn(0f, tabs.lastIndex.toFloat())
                                    pressedIndex = target
                                }
                                dragDistance += delta.x
                                panelDrag = dragDistance / size.width
                            }
                        } finally {
                            pressedIndex = null
                            panelDrag = 0f
                        }
                    }
                }
                .selectableGroup()
                .padding(IndicatorInset)
        ) {
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { index, tab ->
                    val selected = selectedIndex == index
                    FloatingTabContent(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = selected,
                                interactionSource = null,
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (!selected) onSelect(index) }
                            ),
                        icon = tab.icon(uiMode, selected),
                        label = stringResource(tab.titleRes),
                        tint = foreground,
                        press = { press }
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val tabWidth = size.width / tabs.size
                        val halfHeight = size.height / 2f
                        val outline = Path()
                        val indicatorColor = accent.copy(alpha = 0.15f)
                        onDrawWithContent {
                            val slot = if (rtl) tabs.lastIndex - position else position
                            // 同一内边距让首尾选中圆弧与外胶囊同心。
                            val left = slot * tabWidth
                            outline.rewind()
                            outline.addRoundRect(
                                RoundRect(Rect(left, 0f, left + tabWidth, size.height), CornerRadius(halfHeight))
                            )
                            clipPath(outline) {
                                drawRect(indicatorColor)
                                this@onDrawWithContent.drawContent()
                            }
                        }
                    }
            ) {
                tabs.forEachIndexed { index, tab ->
                    FloatingTabContent(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        icon = tab.icon(uiMode, selectedIndex == index),
                        label = stringResource(tab.titleRes),
                        tint = accent,
                        press = { press }
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingTabContent(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    tint: Color,
    press: () -> Float
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                val scale = 1f + 0.2f * press()
                scaleX = scale
                scaleY = scale
            },
            verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
            Text(
                text = label,
                color = tint,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
