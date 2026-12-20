/**
 * 设置首页悬浮底部导航栏。
 *
 * 归属模块：ui/settings/compose/components
 */
package com.brycewg.asrkb.ui.settings.compose.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class SettingsBottomBarTab(
    @StringRes val titleRes: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon
)

private val SettingsBottomBarHeight = 64.dp
private val SettingsBottomBarInset = 4.dp
private val SettingsBottomBarHorizontalPadding = 18.dp

/** 外层胶囊与内层 Tab 遮罩共用百分比圆角：64dp 高外圆角 32dp，56dp 高内遮罩 28dp，4dp 内缩后同心对齐。 */
private val SettingsBottomBarPillShape = RoundedCornerShape(50)

@Composable
internal fun SettingsFloatingBottomBar(
    uiMode: BibiUiMode,
    tabs: List<SettingsBottomBarTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier
) {
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceContainer
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.surfaceContainer
    }
    val selectedColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.primary
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.primary
    }
    val unselectedColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val surfaceModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { SettingsBottomBarPillShape },
            effects = {
                blur(6.dp.toPx(), 6.dp.toPx())
            },
            onDrawSurface = {
                drawRect(containerColor.copy(alpha = 0.42f))
            }
        )
    } else {
        Modifier.background(containerColor.copy(alpha = 0.96f), SettingsBottomBarPillShape)
    }
    val indicatorColor = selectedColor.copy(alpha = 0.14f)
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomPadding = if (navBarBottom > 0.dp) navBarBottom + 8.dp else 24.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.systemBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal)
            )
            .padding(
                start = SettingsBottomBarHorizontalPadding,
                end = SettingsBottomBarHorizontalPadding,
                bottom = bottomPadding
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .shadow(elevation = 10.dp, shape = SettingsBottomBarPillShape, clip = false)
                .clip(SettingsBottomBarPillShape)
                .then(surfaceModifier)
        ) {
            SettingsBottomBarContent(
                uiMode = uiMode,
                tabs = tabs,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
                selectedColor = selectedColor,
                unselectedColor = unselectedColor,
                indicatorColor = indicatorColor
            )
        }
    }
}

@Composable
private fun SettingsBottomBarContent(
    uiMode: BibiUiMode,
    tabs: List<SettingsBottomBarTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    selectedColor: Color,
    unselectedColor: Color,
    indicatorColor: Color
) {
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val direction = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
    val lastIndex = tabs.lastIndex.toFloat()
    var dragPosition by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (dragging) dragPosition.coerceIn(0f, lastIndex) else selectedIndex.toFloat(),
        animationSpec = if (dragging) {
            spring(dampingRatio = 1f, stiffness = 1_600f)
        } else {
            spring(dampingRatio = 0.76f, stiffness = 480f)
        },
        label = "SettingsBottomBarSelection"
    )
    val pressProgress by animateFloatAsState(
        targetValue = if (pressed || dragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "SettingsBottomBarPress"
    )
    val overshoot by animateFloatAsState(
        targetValue = if (dragging) dragPosition - dragPosition.coerceIn(0f, lastIndex) else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "SettingsBottomBarOvershoot"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(SettingsBottomBarHeight)
            .padding(SettingsBottomBarInset)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val itemWidth = maxWidth / tabs.size
            val itemWidthPx = with(density) { itemWidth.toPx() }
            val dragState = rememberDraggableState { delta ->
                dragPosition = (dragPosition + direction * delta / itemWidthPx)
                    .coerceIn(-0.24f, lastIndex + 0.24f)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            pressed = true
                            try {
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                } while (event.changes.any { it.pressed })
                            } finally {
                                pressed = false
                            }
                        }
                    }
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStarted = { position ->
                            val logicalX = if (direction > 0f) position.x else itemWidthPx * tabs.size - position.x
                            dragPosition = (logicalX / itemWidthPx).toInt().coerceIn(0, tabs.lastIndex).toFloat()
                            dragging = true
                        },
                        onDragStopped = { velocity ->
                            val projectedTravel = (direction * velocity / itemWidthPx * 0.055f).coerceIn(-0.32f, 0.32f)
                            val index = (dragPosition + projectedTravel).roundToInt().coerceIn(0, tabs.lastIndex)
                            dragging = false
                            if (index != selectedIndex) onSelect(index)
                        }
                    )
            ) {
                Box(
                    modifier = Modifier
                        .width(itemWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val position = progress.coerceIn(0f, lastIndex)
                            val stretch = abs(overshoot).coerceAtMost(0.24f)
                            translationX = direction * (position * itemWidthPx + overshoot * 12.dp.toPx())
                            transformOrigin = TransformOrigin(
                                pivotFractionX = (0.5f + direction * (position / lastIndex - 0.5f))
                                    .coerceIn(0f, 1f),
                                pivotFractionY = 0.5f
                            )
                            scaleX = 1f + pressProgress * 0.06f + stretch * 0.15f
                            scaleY = 1f + pressProgress * 0.10f - stretch * 0.13f
                        }
                        .background(indicatorColor, SettingsBottomBarPillShape)
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    tabs.forEachIndexed { index, tab ->
                        val selected = selectedIndex == index
                        val emphasis = (1f - abs(progress - index)).coerceIn(0f, 1f)
                        val contentColor = lerp(unselectedColor, selectedColor, emphasis)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    val scale = 1f + emphasis * pressProgress * 0.07f
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .clip(SettingsBottomBarPillShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = null,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { if (!selected) onSelect(index) }
                                )
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            val icon = if (selected) tab.selectedIcon else tab.icon
                            when (uiMode) {
                                BibiUiMode.Material -> {
                                    MaterialIcon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = contentColor
                                    )
                                    Spacer(modifier = Modifier.height(1.dp))
                                    MaterialText(
                                        text = stringResource(tab.titleRes),
                                        color = contentColor,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                BibiUiMode.Miuix -> {
                                    MiuixIcon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = contentColor
                                    )
                                    Spacer(modifier = Modifier.height(1.dp))
                                    MiuixText(
                                        text = stringResource(tab.titleRes),
                                        color = contentColor,
                                        style = MiuixTheme.textStyles.footnote2,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
