/**
 * Compose 设置分区容器，统一 Material 与 Miuix 的标题、间距和卡片布局。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SettingsSectionContainer(
    uiMode: BibiUiMode,
    @StringRes titleRes: Int? = null,
    titleAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        if (titleAction != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SettingsLayoutMetrics.DetailSectionTitleHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (titleRes != null) {
                    Box(modifier = Modifier.weight(1f)) {
                        SettingsSectionTitle(stringResource(titleRes), uiMode, modifier = Modifier)
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                titleAction()
            }
        } else {
            titleRes?.let { SettingsSectionTitle(stringResource(it), uiMode) }
        }
        when (uiMode) {
            BibiUiMode.Material -> CompositionLocalProvider(
                LocalSettingsMaterialSectionActive provides true
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.MaterialSectionItemSpacing),
                    content = content
                )
            }

            BibiUiMode.Miuix -> MiuixCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(vertical = SettingsLayoutMetrics.SectionContainerVerticalPadding),
                    content = content
                )
            }
        }
    }
}

@Composable
internal fun SettingsSectionTitle(
    text: String,
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier.padding(
        horizontal = SettingsLayoutMetrics.DetailSectionTitleHorizontalPadding,
        vertical = SettingsLayoutMetrics.DetailSectionTitleVerticalPadding
    )
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = modifier
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1
        )
    }
}

@Composable
internal fun SettingsSectionTextAction(
    uiMode: BibiUiMode,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> TextButton(
            onClick = clickWithHaptic,
            modifier = modifier.heightIn(min = SettingsLayoutMetrics.ActionButtonMinHeight),
            shape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner),
            contentPadding = PaddingValues(
                horizontal = SettingsLayoutMetrics.ActionButtonInsideHorizontalPadding,
                vertical = 0.dp
            )
        ) {
            Text(text = text)
        }

        BibiUiMode.Miuix -> MiuixTextButton(
            text = text,
            onClick = clickWithHaptic,
            modifier = modifier,
            colors = MiuixButtonDefaults.textButtonColorsPrimary()
        )
    }
}

/** 分区中的独立行由卡片提供内边距。已在卡片内的内容只需保留自身间距。 */
@Composable
internal fun SettingsSectionItem(
    uiMode: BibiUiMode,
    index: Int,
    count: Int,
    topPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit
) {
    if (uiMode == BibiUiMode.Material && LocalSettingsMaterialSectionActive.current) {
        SettingsMaterialItemSurface(modifier = modifier, index = index, count = count) {
            content(Modifier.padding(SettingsLayoutMetrics.PreferenceRowInsideMargin))
        }
    } else {
        content(
            modifier
                .padding(horizontal = SettingsLayoutMetrics.ComponentSpacing)
                .padding(top = topPadding, bottom = bottomPadding)
        )
    }
}

@Composable
internal fun SettingsSectionBodyText(
    uiMode: BibiUiMode,
    text: String,
    index: Int,
    count: Int,
    topPadding: Dp,
    bottomPadding: Dp,
    compact: Boolean = false,
    color: Color? = null,
    strong: Boolean = false
) {
    SettingsSectionItem(uiMode, index, count, topPadding, bottomPadding) { modifier ->
        when (uiMode) {
            BibiUiMode.Material -> Text(
                text = text,
                modifier = modifier,
                color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                fontWeight = if (strong) FontWeight.SemiBold else null
            )

            BibiUiMode.Miuix -> MiuixText(
                text = text,
                modifier = modifier,
                color = color ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = if (compact) MiuixTheme.textStyles.body2 else MiuixTheme.textStyles.footnote1
            )
        }
    }
}
