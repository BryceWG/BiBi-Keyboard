/**
 * Compose 设置单选底部弹层。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:OptIn(ExperimentalLayoutApi::class)
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.annotation.ColorRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalBibiSettingsDark
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.RadioButton as MiuixRadioButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.RadioButtonLocation
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class SettingsChoiceTag(
    val label: String,
    @param:ColorRes val bgColorResId: Int,
    @param:ColorRes val textColorResId: Int
)

internal data class SettingsChoiceItem(
    val title: String,
    val originalIndex: Int,
    val tags: List<SettingsChoiceTag> = emptyList(),
    val recommended: Boolean = false,
    val leadingIcon: (@Composable (BibiUiMode) -> Unit)? = null,
    val subtitle: String? = null
)

internal data class SettingsChoiceGroup(
    val label: String,
    val items: List<SettingsChoiceItem>
)

internal data class SettingsChoiceSheetState(
    val title: String,
    val groups: List<SettingsChoiceGroup>,
    val selectedIndex: Int,
    val onSelected: (Int) -> Unit,
    val header: (@Composable (BibiUiMode) -> Unit)? = null,
    val presentationKey: Any? = null,
    val showSelectionIndicator: Boolean = true
)

/** Reusable state holder for provider -> model and other cascading choice sheets. */
@Stable
internal class SettingsChoiceSheetNavigator {
    var current by mutableStateOf<SettingsChoiceSheetState?>(null)
        private set
    private var next: SettingsChoiceSheetState? = null

    fun show(state: SettingsChoiceSheetState?) {
        next = null
        current = state
    }

    fun showAfterDismiss(state: SettingsChoiceSheetState?) {
        next = state
    }

    fun finishAfterDismiss() {
        next = null
    }

    fun onDismiss() {
        current = next
        next = null
    }
}

@Composable
internal fun rememberSettingsChoiceSheetNavigator(): SettingsChoiceSheetNavigator = remember { SettingsChoiceSheetNavigator() }

internal fun settingsChoiceSheetState(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
): SettingsChoiceSheetState? {
    if (items.isEmpty()) return null
    return SettingsChoiceSheetState(
        title = title,
        groups = listOf(
            SettingsChoiceGroup(
                label = "",
                items = items.mapIndexed { index, label ->
                    SettingsChoiceItem(
                        title = label,
                        originalIndex = index
                    )
                }
            )
        ),
        selectedIndex = selectedIndex.takeIf { it in items.indices } ?: -1,
        onSelected = onSelected
    )
}

@Composable
internal fun SettingsChoiceSheet(
    state: SettingsChoiceSheetState?,
    uiMode: BibiUiMode,
    onDismiss: () -> Unit
) {
    val visibleState = state?.takeIf { sheetState ->
        sheetState.groups.any { it.items.isNotEmpty() }
    } ?: return
    when (uiMode) {
        BibiUiMode.Material -> MaterialChoiceSheet(
            state = visibleState,
            onDismiss = onDismiss
        )

        BibiUiMode.Miuix -> MiuixChoiceSheet(
            state = visibleState,
            onDismiss = onDismiss
        )
    }
}

@Composable
private fun MaterialChoiceSheet(
    state: SettingsChoiceSheetState?,
    onDismiss: () -> Unit
) {
    if (state == null) return
    key(state.presentationKey ?: Triple(state.title, state.groups, state.selectedIndex)) {
        MaterialSettingsSheetScaffold(
            title = state.title,
            onDismiss = onDismiss,
            bottomPadding = 0.dp
        ) { dismissSheet ->
            ChoiceSheetList(
                state = state,
                uiMode = BibiUiMode.Material,
                onDismiss = dismissSheet
            )
        }
    }
}

@Composable
private fun MiuixChoiceSheet(
    state: SettingsChoiceSheetState?,
    onDismiss: () -> Unit
) {
    if (state == null) return
    val presentationKey = state.presentationKey ?: state
    var show by remember(presentationKey) { mutableStateOf(true) }
    var afterDismiss by remember(presentationKey) { mutableStateOf<(() -> Unit)?>(null) }
    val currentState by rememberUpdatedState(state)
    // insideMargin 是上下对称的；为避免底部空白挡住列表，这里改为 0，
    // 标题顶部留白改由下方自绘标题承担。
    OverlayDialog(
        show = show,
        onDismissRequest = { show = false },
        onDismissFinished = {
            afterDismiss?.invoke()
            onDismiss()
        },
        insideMargin = DpSize(0.dp, 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MiuixDialogTitle(
                text = currentState.title,
                topPadding = SettingsLayoutMetrics.SheetDialogTitleTopPadding,
                horizontalPadding = SettingsLayoutMetrics.ComponentSpacing
            )
            ChoiceSheetList(
                state = currentState,
                uiMode = BibiUiMode.Miuix,
                onDismiss = { action ->
                    afterDismiss = action
                    show = false
                }
            )
        }
    }
}

@Composable
private fun ChoiceSheetList(
    state: SettingsChoiceSheetState,
    uiMode: BibiUiMode,
    onDismiss: (afterDismiss: () -> Unit) -> Unit
) {
    var selectionHandled by remember(state.presentationKey ?: state) { mutableStateOf(false) }
    val hapticTap = LocalSettingsHapticTap.current
    val visibleGroups = state.groups.filter { it.items.isNotEmpty() }
    if (visibleGroups.isEmpty()) return
    SettingsSheetLazyColumn(
        uiMode = uiMode,
        contentPadding = PaddingValues(bottom = SettingsLayoutMetrics.SheetBottomPadding)
    ) {
        state.header?.let { header ->
            item("choice-header") { header(uiMode) }
        }
        visibleGroups.forEach { group ->
            if (group.label.isNotBlank()) {
                item("header-${group.label}") {
                    ChoiceGroupHeader(label = group.label, uiMode = uiMode)
                }
            }
            itemsIndexed(
                items = group.items,
                key = { _, item -> item.originalIndex }
            ) { index, item ->
                SettingsChoiceItemRow(
                    item = item,
                    selected = state.showSelectionIndicator && item.originalIndex == state.selectedIndex,
                    uiMode = uiMode,
                    index = index,
                    count = group.items.size,
                    showSelectionIndicator = state.showSelectionIndicator,
                    onClick = {
                        if (selectionHandled) return@SettingsChoiceItemRow
                        selectionHandled = true
                        hapticTap()
                        onDismiss { state.onSelected(item.originalIndex) }
                    }
                )
            }
        }
    }
}

@Composable
private fun ChoiceGroupHeader(label: String, uiMode: BibiUiMode) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialText(
            text = label,
            modifier = Modifier.padding(
                horizontal = SettingsLayoutMetrics.SheetGroupHeaderHorizontalPadding,
                vertical = SettingsLayoutMetrics.SheetGroupHeaderVerticalPadding
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge
        )

        BibiUiMode.Miuix -> MiuixText(
            text = label,
            modifier = Modifier.padding(
                horizontal = SettingsLayoutMetrics.SheetGroupHeaderHorizontalPadding,
                vertical = SettingsLayoutMetrics.SheetGroupHeaderVerticalPadding
            ),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1
        )
    }
}

@Composable
internal fun SettingsChoiceItemRow(
    item: SettingsChoiceItem,
    selected: Boolean,
    uiMode: BibiUiMode,
    index: Int,
    count: Int,
    miuixInsideMargin: PaddingValues = SettingsLayoutMetrics.PreferenceRowInsideMargin,
    onClick: () -> Unit,
    showSelectionIndicator: Boolean = true
) {
    when (uiMode) {
        BibiUiMode.Material -> {
            MaterialChoiceSurface(
                index = index,
                count = count,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(SettingsLayoutMetrics.MaterialSectionElevation),
                selection = if (showSelectionIndicator) {
                    Modifier.selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = onClick
                    )
                } else {
                    Modifier.clickable(
                        role = Role.Button,
                        onClick = onClick
                    )
                }
            ) { itemModifier ->
                Column(
                    modifier = itemModifier
                        .fillMaxWidth()
                        .heightIn(min = SettingsLayoutMetrics.SettingsPreferenceMinHeight)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item.leadingIcon?.let { leadingIcon ->
                            leadingIcon(BibiUiMode.Material)
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                                CompositionLocalProvider(
                                    LocalContentColor provides MaterialTheme.colorScheme.onSurface
                                ) {
                                    ChoiceTitle(item = item, uiMode = uiMode, selected = selected)
                                }
                            }
                        }
                        if (showSelectionIndicator) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                        }
                    }
                    item.tags.takeIf { it.isNotEmpty() }?.let { tags ->
                        ChoiceTags(
                            tags = tags,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        BibiUiMode.Miuix -> {
            val tags: (@Composable () -> Unit)? = if (item.tags.isNotEmpty()) {
                { ChoiceTags(tags = item.tags) }
            } else {
                null
            }
            if (!showSelectionIndicator) {
                BasicComponent(
                    insideMargin = miuixInsideMargin,
                    startAction = item.leadingIcon?.let { leadingIcon ->
                        { leadingIcon(BibiUiMode.Miuix) }
                    },
                    onClick = onClick,
                    role = Role.Button,
                    bottomAction = tags
                ) {
                    ChoiceTitle(item = item, uiMode = uiMode, selected = false)
                }
            } else if (item.recommended) {
                BasicComponent(
                    modifier = Modifier.semantics { this.selected = selected },
                    insideMargin = miuixInsideMargin,
                    startAction = item.leadingIcon?.let { leadingIcon ->
                        { leadingIcon(BibiUiMode.Miuix) }
                    },
                    onClick = onClick,
                    role = Role.RadioButton,
                    endActions = { MiuixRadioButton(selected = selected, onClick = null) },
                    bottomAction = tags
                ) {
                    ChoiceTitle(item = item, uiMode = uiMode, selected = selected)
                }
            } else {
                RadioButtonPreference(
                    title = item.title,
                    summary = item.subtitle?.takeIf { it.isNotBlank() },
                    insideMargin = miuixInsideMargin,
                    selected = selected,
                    onClick = onClick,
                    radioButtonLocation = RadioButtonLocation.End,
                    startAction = item.leadingIcon?.let { leadingIcon ->
                        { leadingIcon(BibiUiMode.Miuix) }
                    },
                    bottomAction = tags
                )
            }
        }
    }
}

@Composable
private fun ChoiceTitle(item: SettingsChoiceItem, uiMode: BibiUiMode, selected: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (uiMode) {
                BibiUiMode.Material -> MaterialText(item.title, modifier = Modifier.weight(1f, fill = false))
                BibiUiMode.Miuix -> MiuixText(
                    text = item.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MiuixTheme.textStyles.headline1,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
                )
            }
            if (item.recommended) {
                AsrRecommendationStar(uiMode)
            }
        }
        item.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
            when (uiMode) {
                BibiUiMode.Material -> MaterialText(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )

                BibiUiMode.Miuix -> MiuixText(
                    text = subtitle,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.body2
                )
            }
        }
    }
}

@Composable
internal fun AsrRecommendationStar(uiMode: BibiUiMode) {
    val description = stringResource(R.string.asr_vendor_tag_recommended)
    when (uiMode) {
        BibiUiMode.Material -> Icon(
            imageVector = Icons.Rounded.Star,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        BibiUiMode.Miuix -> MiuixIcon(
            imageVector = Icons.Rounded.Star,
            contentDescription = description,
            tint = MiuixTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun ChoiceTags(
    tags: List<SettingsChoiceTag>,
    modifier: Modifier = Modifier
) {
    val isDark = LocalBibiSettingsDark.current
    FlowRow(
        modifier = modifier.padding(top = SettingsLayoutMetrics.ChoiceTagTopPadding),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(SettingsLayoutMetrics.ChoiceTagSpacing),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(SettingsLayoutMetrics.ChoiceTagSpacing)
    ) {
        tags.forEach { tag ->
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = asrTagColor(tag.bgColorResId, isDark),
                contentColor = asrTagColor(tag.textColorResId, isDark)
            ) {
                MaterialText(
                    text = tag.label,
                    modifier = Modifier.padding(
                        horizontal = SettingsLayoutMetrics.ChoiceTagHorizontalPadding,
                        vertical = SettingsLayoutMetrics.ChoiceTagVerticalPadding
                    ),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private fun asrTagColor(@ColorRes colorResId: Int, isDark: Boolean): Color = when (colorResId) {
    R.color.asr_tag_bg_online -> if (isDark) Color(0xFF1E2B3A) else Color(0xFFE3EBF4)
    R.color.asr_tag_fg_online -> if (isDark) Color(0xFFBBD4F4) else Color(0xFF2F4A67)
    R.color.asr_tag_bg_local -> if (isDark) Color(0xFF1D3328) else Color(0xFFE2EEE7)
    R.color.asr_tag_fg_local -> if (isDark) Color(0xFFBFE6D2) else Color(0xFF2E5A45)
    R.color.asr_tag_bg_recommended -> if (isDark) Color(0xFF382419) else Color(0xFFF8EBE2)
    R.color.asr_tag_fg_recommended -> if (isDark) Color(0xFFFFCCA6) else Color(0xFF844C27)
    R.color.asr_tag_bg_streaming -> if (isDark) Color(0xFF3A321E) else Color(0xFFF2EBD9)
    R.color.asr_tag_fg_streaming -> if (isDark) Color(0xFFFFE7B6) else Color(0xFF6B5630)
    R.color.asr_tag_bg_non_streaming -> if (isDark) Color(0xFF263233) else Color(0xFFE6EDEC)
    R.color.asr_tag_fg_non_streaming -> if (isDark) Color(0xFFCBE0E0) else Color(0xFF3E5B5C)
    R.color.asr_tag_bg_pseudo_streaming -> if (isDark) Color(0xFF322B1A) else Color(0xFFEFE2C8)
    R.color.asr_tag_fg_pseudo_streaming -> if (isDark) Color(0xFFFFE7B6) else Color(0xFF6B5630)
    R.color.asr_tag_bg_custom -> if (isDark) Color(0xFF2B2035) else Color(0xFFEAE4F1)
    R.color.asr_tag_fg_custom -> if (isDark) Color(0xFFE0C9F2) else Color(0xFF5B3E73)
    R.color.asr_tag_bg_cn_dialect -> if (isDark) Color(0xFF3A1F28) else Color(0xFFF0DEE4)
    R.color.asr_tag_fg_cn_dialect -> if (isDark) Color(0xFFFFB8C8) else Color(0xFF6A3D4A)
    R.color.asr_tag_bg_accurate -> if (isDark) Color(0xFF2A2F38) else Color(0xFFE5E8EF)
    R.color.asr_tag_fg_accurate -> if (isDark) Color(0xFFD8E0EF) else Color(0xFF3B4557)
    else -> Color.Unspecified
}
