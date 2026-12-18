/** 悬浮球菜单显示与排序设置。 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.FloatingBallGestureBindings
import com.brycewg.asrkb.store.FloatingMenuAction
import com.brycewg.asrkb.store.FloatingMenuLayout
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FloatingMenuEditorScreen(uiMode: BibiUiMode, onBack: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val prefs = remember(appContext) { Prefs(appContext) }
    val initialLayout = rememberSaveable { prefs.floatingMenuLayout.encode() }
    val initialBindings = rememberSaveable { prefs.floatingBallGestureBindings.encode() }
    var layoutValue by rememberSaveable { mutableStateOf(initialLayout) }
    var bindingsValue by rememberSaveable { mutableStateOf(initialBindings) }
    val layout = remember(layoutValue) { FloatingMenuLayout.decode(layoutValue) }
    val bindings = remember(bindingsValue) { requireNotNull(FloatingBallGestureBindings.decode(bindingsValue)) }
    val listState = rememberLazyListState()
    val drag = remember(listState) { MenuItemDrag(listState) }
    val hapticTap = LocalSettingsHapticTap.current
    val edgeSize = with(LocalDensity.current) { 56.dp.toPx() }

    fun move(action: FloatingMenuAction, offset: Int): Boolean {
        val current = FloatingMenuLayout.decode(layoutValue)
        val from = current.order.indexOf(action)
        val to = from + offset
        if (to !in current.order.indices || from == to) return false
        val order = current.order.toMutableList()
        order.add(to, order.removeAt(from))
        layoutValue = current.copy(order = order).encode()
        return true
    }
    val moveItem by rememberUpdatedState(::move)
    val reorderDraggedItem by rememberUpdatedState<(FloatingMenuAction) -> Unit> { action ->
        val index = FloatingMenuLayout.decode(layoutValue).order.indexOf(action)
        val offset = drag.reorderOffset(index)
        if (offset != 0) move(action, offset)
    }

    LaunchedEffect(drag.action, edgeSize) {
        val action = drag.action ?: return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (drag.action == action) {
            val frame = withFrameNanos { it }
            val seconds = (frame - lastFrame).coerceAtMost(50_000_000L) / 1_000_000_000f
            lastFrame = frame
            val speed = drag.scrollSpeed(edgeSize)
            if (speed != 0f) listState.scrollBy(speed * seconds)
            reorderDraggedItem(action)
        }
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.label_floating_menu_editor,
        onBack = onBack,
        bottomBar = {
            val background = when (uiMode) {
                BibiUiMode.Material -> MaterialTheme.colorScheme.background
                BibiUiMode.Miuix -> MiuixTheme.colorScheme.background
            }
            SettingsActionButtonRow(
                uiMode = uiMode,
                modifier = Modifier
                    .background(background)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(top = SettingsLayoutMetrics.ComponentSpacing),
                bottomPadding = SettingsLayoutMetrics.ComponentSpacing
            ) {
                SettingsActionButton(
                    uiMode = uiMode,
                    text = stringResource(R.string.btn_save),
                    enabled = layoutValue != initialLayout || bindingsValue != initialBindings,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        prefs.saveFloatingMenuLayout(layout, bindings)
                        onBack()
                    }
                )
            }
        }
    ) { innerPadding, scrollModifier ->
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.PageContentPadding,
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing),
            state = listState
        ) {
            itemsIndexed(layout.order, key = { _, action -> action.id }) { index, action ->
                val required = action.isRequiredBy(bindings)
                val label = stringResource(action.labelRes)
                val moveUp = stringResource(R.string.floating_menu_move_up)
                val moveDown = stringResource(R.string.floating_menu_move_down)
                val dragLabel = stringResource(R.string.floating_menu_drag_item, label)
                val dragging = drag.action == action
                FloatingMenuEditorRow(
                    uiMode = uiMode,
                    action = action,
                    label = label,
                    checked = layout.isEnabled(action, bindings),
                    required = required,
                    modifier = Modifier
                        .then(if (dragging) Modifier.zIndex(1f) else Modifier.animateItem())
                        .graphicsLayer { translationY = drag.translationFor(action) },
                    onToggle = { checked ->
                        hapticTap()
                        if (action.menuTrigger != null) {
                            bindingsValue = action.setEnabledIn(bindings, checked).encode()
                        } else {
                            val hidden = if (checked) layout.hidden - action else layout.hidden + action
                            layoutValue = layout.copy(hidden = hidden).encode()
                        }
                    },
                    dragModifier = Modifier
                        .semantics {
                            contentDescription = dragLabel
                            customActions = buildList {
                                if (index > 0) add(CustomAccessibilityAction(moveUp) { moveItem(action, -1) })
                                if (index < layout.order.lastIndex) add(CustomAccessibilityAction(moveDown) { moveItem(action, 1) })
                            }
                        }
                        .pointerInput(action, drag) {
                            detectDragGestures(
                                onDragStart = { drag.start(action) },
                                onDragEnd = { drag.finish() },
                                onDragCancel = { drag.finish() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    drag.dragBy(amount.y)
                                    reorderDraggedItem(action)
                                }
                            )
                        }
                )
            }
        }
    }
}

@Composable
private fun FloatingMenuEditorRow(
    uiMode: BibiUiMode,
    action: FloatingMenuAction,
    label: String,
    checked: Boolean,
    required: Boolean,
    modifier: Modifier,
    onToggle: (Boolean) -> Unit,
    dragModifier: Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .indication(interactionSource, LocalIndication.current)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = SettingsLayoutMetrics.SettingsPreferenceMinHeight)
                    .toggleable(
                        value = checked,
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = !required,
                        role = Role.Checkbox,
                        onValueChange = onToggle
                    )
                    .padding(
                        start = SettingsLayoutMetrics.SettingsPreferenceHorizontalPadding,
                        end = 8.dp,
                        top = SettingsLayoutMetrics.SettingsPreferenceVerticalPadding,
                        bottom = SettingsLayoutMetrics.SettingsPreferenceVerticalPadding
                    ),
                horizontalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SettingsPreferenceIconSpacing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val painter = painterResource(action.iconRes)
                val iconModifier = Modifier.size(SettingsLayoutMetrics.SettingsPreferenceIconSize)
                when (uiMode) {
                    BibiUiMode.Material -> {
                        Icon(painter, contentDescription = null, modifier = iconModifier)
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            if (required) {
                                Text(
                                    stringResource(R.string.floating_menu_required_trigger),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Checkbox(checked = checked, onCheckedChange = null, enabled = !required)
                    }
                    BibiUiMode.Miuix -> {
                        MiuixIcon(painter, contentDescription = null, modifier = iconModifier)
                        Column(Modifier.weight(1f)) {
                            MiuixText(label, style = MiuixTheme.textStyles.body1)
                            if (required) {
                                MiuixText(
                                    stringResource(R.string.floating_menu_required_trigger),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                        }
                        MiuixCheckbox(
                            state = if (checked) ToggleableState.On else ToggleableState.Off,
                            onClick = null,
                            enabled = !required,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                }
            }
            Box(modifier = dragModifier.size(48.dp), contentAlignment = Alignment.Center) {
                when (uiMode) {
                    BibiUiMode.Material -> Icon(Icons.Rounded.DragIndicator, contentDescription = null)
                    BibiUiMode.Miuix -> MiuixIcon(Icons.Rounded.DragIndicator, contentDescription = null)
                }
            }
        }
    }
    when (uiMode) {
        BibiUiMode.Material -> Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            content = { content() }
        )
        BibiUiMode.Miuix -> MiuixCard(modifier = modifier.fillMaxWidth()) { content() }
    }
}

private class MenuItemDrag(private val list: LazyListState) {
    var action by mutableStateOf<FloatingMenuAction?>(null)
        private set
    private var center by mutableStateOf(0f)

    fun dragBy(delta: Float) {
        center += delta
    }

    fun start(action: FloatingMenuAction) {
        val row = list.layoutInfo.visibleItemsInfo.first { it.key == action.id }
        center = row.offset + row.size / 2f
        this.action = action
    }

    fun finish() {
        action = null
    }

    fun translationFor(action: FloatingMenuAction): Float {
        if (this.action != action) return 0f
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == action.id } ?: return 0f
        return center - (row.offset + row.size / 2f)
    }

    fun reorderOffset(currentIndex: Int): Int {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == action?.id } ?: return 0
        if (row.index != currentIndex) return 0
        val rowCenter = row.offset + row.size / 2f
        val target = if (center > rowCenter) {
            info.visibleItemsInfo.lastOrNull { it.index > row.index && center >= it.offset + it.size / 2f }
        } else {
            info.visibleItemsInfo.firstOrNull { it.index < row.index && center <= it.offset + it.size / 2f }
        }
        return target?.let { it.index - row.index } ?: 0
    }

    fun scrollSpeed(edgeSize: Float): Float {
        val info = list.layoutInfo
        val start = info.viewportStartOffset + edgeSize
        val end = info.viewportEndOffset - edgeSize
        val distance = when {
            center < start && list.canScrollBackward -> center - start
            center > end && list.canScrollForward -> center - end
            else -> 0f
        }
        return distance.coerceIn(-edgeSize, edgeSize) * 10f
    }
}
