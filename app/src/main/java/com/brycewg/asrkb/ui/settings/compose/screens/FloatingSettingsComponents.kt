/**
 * Compose 悬浮球设置页的纯 UI 组件。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContainer
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSliderPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsValuePreference
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import kotlin.math.roundToInt

@Composable
internal fun FloatingScaffold(
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    content: @Composable (PaddingValues, Modifier) -> Unit
) {
    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.title_floating_settings,
        onBack = onBack,
        content = content
    )
}

@Composable
internal fun FloatingSection(
    uiMode: BibiUiMode,
    titleRes: Int,
    content: @Composable () -> Unit
) {
    SettingsSectionContainer(uiMode = uiMode, titleRes = titleRes) {
        content()
    }
}

@Composable
internal fun FloatingExplainedSwitch(
    id: String,
    titleRes: Int,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    index: Int = 0,
    count: Int = 1
) {
    SettingsPreference(
        entry = SettingsEntry.Switch(
            id = id,
            titleRes = titleRes,
            checked = checked,
            onCheckedChange = onToggle
        ),
        index = index,
        count = count
    )
}

@Composable
internal fun FloatingSliderPreference(
    titleRes: Int,
    valueLabel: (Float) -> String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Int,
    uiMode: BibiUiMode,
    showKeyPoints: Boolean = (((valueRange.endInclusive - valueRange.start) / step).toInt() - 1) in 1..10,
    index: Int = 0,
    count: Int = 1,
    topPadding: androidx.compose.ui.unit.Dp? = null,
    bottomPadding: androidx.compose.ui.unit.Dp? = null,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (Float) -> Unit = { _ -> }
) {
    val steps = (((valueRange.endInclusive - valueRange.start) / step).toInt() - 1).coerceAtLeast(0)
    SettingsSliderPreference(
        uiMode = uiMode,
        title = stringResource(titleRes),
        valueLabel = valueLabel,
        value = value,
        valueRange = valueRange,
        steps = steps,
        showKeyPoints = showKeyPoints,
        index = index,
        count = count,
        topPadding = topPadding,
        bottomPadding = bottomPadding,
        onValueChange = { onValueChange(it.roundFloatingToStep(step)) },
        onValueChangeFinished = onValueChangeFinished
    )
}

@Composable
internal fun FloatingValuePreference(
    titleRes: Int,
    value: String,
    uiMode: BibiUiMode,
    index: Int = 0,
    count: Int = 1,
    onClick: () -> Unit
) {
    SettingsValuePreference(
        titleRes = titleRes,
        value = value,
        uiMode = uiMode,
        index = index,
        count = count,
        onClick = onClick
    )
}

@Composable
internal fun FloatingResetButton(
    uiMode: BibiUiMode,
    index: Int = 0,
    count: Int = 1,
    onClick: () -> Unit
) {
    SettingsActionButtonRow(uiMode = uiMode, index = index, count = count) {
        SettingsActionButton(
            uiMode = uiMode,
            text = stringResource(R.string.label_reset_floating_position),
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = Icons.Rounded.RestartAlt
        )
    }
}

@Composable
internal fun FloatingSubsectionGap(compact: Boolean = false) {
    val height = if (compact) {
        SettingsLayoutMetrics.ComponentSpacing / 2
    } else {
        SettingsLayoutMetrics.ComponentSpacing - SettingsLayoutMetrics.MaterialSectionItemSpacing
    }
    Spacer(Modifier.height(height))
}

internal fun Float.roundFloatingToStep(step: Int): Float = (this / step.toFloat()).roundToInt().coerceAtLeast(0) * step.toFloat()
