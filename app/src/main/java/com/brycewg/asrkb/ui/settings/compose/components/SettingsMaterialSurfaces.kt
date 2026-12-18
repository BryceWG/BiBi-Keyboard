/**
 * Material 设置项背景容器，用于补齐非标准 Preference 控件的分区外观。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.core.settingsSegmentedItemShape

/** 标记当前是否位于 Material 设置分区的直接内容槽中，用于让非 Preference 共享内容自动补齐卡片背景。 */
internal val LocalSettingsMaterialSectionActive = compositionLocalOf { false }

@Composable
internal fun SettingsMaterialItemSurface(
    modifier: Modifier = Modifier,
    index: Int = 0,
    count: Int = 1,
    shape: Shape = settingsSegmentedItemShape(index, count),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(SettingsLayoutMetrics.MaterialSectionElevation),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        CompositionLocalProvider(
            LocalSettingsMaterialSectionActive provides false
        ) {
            Column(content = { content() })
        }
    }
}

/** 在设置分区内为自定义内容提供 Material 分段卡片；Miuix 保持直接渲染。 */
@Composable
internal fun SettingsSectionContent(
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier,
    index: Int = 0,
    count: Int = 1,
    contentPadding: PaddingValues = PaddingValues(),
    content: @Composable ColumnScope.() -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> SettingsMaterialItemSurface(
            modifier = modifier,
            index = index,
            count = count
        ) {
            Column(
                modifier = Modifier.padding(contentPadding),
                content = content
            )
        }

        BibiUiMode.Miuix -> Column(
            modifier = modifier.padding(contentPadding),
            content = content
        )
    }
}

/** 仅包裹 Material 内容卡片；Miuix 直接渲染内容，适用于已自行处理内边距的自定义区块。 */
@Composable
internal fun SettingsSectionContentSurface(
    uiMode: BibiUiMode,
    index: Int = 0,
    count: Int = 1,
    content: @Composable () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> SettingsMaterialItemSurface(index = index, count = count, content = content)
        BibiUiMode.Miuix -> content()
    }
}

/** 选择项的留白在卡片外，点击和按压反馈仅覆盖卡片自身。 */
@Composable
internal fun MaterialChoiceSurface(
    index: Int,
    count: Int,
    color: Color,
    selection: Modifier,
    content: @Composable (Modifier) -> Unit
) {
    val shape = settingsSegmentedItemShape(index, count)
    Surface(
        modifier = Modifier
            .padding(horizontal = SettingsLayoutMetrics.ComponentSpacing)
            .padding(bottom = if (index < count - 1) SettingsLayoutMetrics.MaterialSectionItemSpacing else 0.dp)
            .fillMaxWidth()
            .clip(shape)
            .then(selection),
        shape = shape,
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        content(
            Modifier
                .heightIn(min = SettingsLayoutMetrics.SettingsPreferenceMinHeight)
                .padding(horizontal = SettingsLayoutMetrics.MaterialListItemHorizontalAdjustment)
        )
    }
}
