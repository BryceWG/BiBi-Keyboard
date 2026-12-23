/**
 * 动态 Schema 配置表单中的复合字段行（整数步进、密钥列表）。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SchemaIntFieldRow(
    uiMode: BibiUiMode,
    title: String,
    description: String?,
    value: Int,
    min: Int?,
    max: Int?,
    step: Int?,
    enabled: Boolean,
    index: Int,
    count: Int,
    onValueChange: (Int) -> Unit
) {
    val normalizedStep = step?.takeIf { it > 0 } ?: 1
    val validRange = min == null || max == null || min <= max
    val lower = if (validRange) (min ?: Int.MIN_VALUE).toLong() else Int.MIN_VALUE.toLong()
    val upper = if (validRange) (max ?: Int.MAX_VALUE).toLong() else Int.MAX_VALUE.toLong()
    val current = value.toLong()
    val decrementTarget = when {
        current > upper -> upper
        current > lower -> (current - normalizedStep).coerceAtLeast(lower)
        else -> null
    }?.takeIf { it != current }
    val incrementTarget = when {
        current < lower -> lower
        current < upper -> (current + normalizedStep).coerceAtMost(upper)
        else -> null
    }?.takeIf { it != current }

    val decreaseLabel = stringResource(R.string.plugin_config_decrease)
    val increaseLabel = stringResource(R.string.plugin_config_increase)

    SettingsSectionContent(
        uiMode = uiMode,
        index = index,
        count = count,
        contentPadding = SettingsLayoutMetrics.PreferenceRowInsideMargin
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing / 2)
        ) {
            SchemaFieldHeader(
                uiMode = uiMode,
                title = title,
                description = description,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                SchemaStepButton(
                    uiMode = uiMode,
                    symbol = "−",
                    contentDescription = decreaseLabel,
                    enabled = enabled && decrementTarget != null,
                    onClick = { decrementTarget?.let { onValueChange(it.toInt()) } }
                )
                Box(
                    modifier = Modifier.widthIn(min = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (uiMode) {
                        BibiUiMode.Material -> MaterialText(
                            text = value.toString(),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )

                        BibiUiMode.Miuix -> MiuixText(
                            text = value.toString(),
                            color = MiuixTheme.colorScheme.onSurface,
                            style = MiuixTheme.textStyles.headline1,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                SchemaStepButton(
                    uiMode = uiMode,
                    symbol = "+",
                    contentDescription = increaseLabel,
                    enabled = enabled && incrementTarget != null,
                    onClick = { incrementTarget?.let { onValueChange(it.toInt()) } }
                )
            }
        }
    }
}

@Composable
internal fun SchemaSecretListFieldRow(
    uiMode: BibiUiMode,
    title: String,
    description: String?,
    placeholder: String?,
    values: List<String>,
    enabled: Boolean,
    index: Int,
    count: Int,
    onValuesChange: (List<String>) -> Unit
) {
    val addLabel = stringResource(R.string.plugin_config_secret_list_add)
    SettingsSectionContent(
        uiMode = uiMode,
        index = index,
        count = count,
        contentPadding = SettingsLayoutMetrics.PreferenceRowInsideMargin
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SchemaFieldHeader(
                uiMode = uiMode,
                title = title,
                description = description
            )
            values.forEachIndexed { itemIndex, itemValue ->
                key(values.size, itemIndex) {
                    val removeLabel = stringResource(
                        R.string.plugin_config_secret_list_remove_item,
                        itemIndex + 1
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsTextField(
                            uiMode = uiMode,
                            value = itemValue,
                            onValueChange = { updated ->
                                val list = values.toMutableList()
                                if (itemIndex in list.indices) {
                                    list[itemIndex] = updated
                                }
                                onValuesChange(list)
                            },
                            label = stringResource(
                                R.string.plugin_config_secret_list_item,
                                title,
                                itemIndex + 1
                            ),
                            modifier = Modifier.weight(1f),
                            enabled = enabled,
                            password = true,
                            placeholder = placeholder,
                            singleLine = true,
                            materialContainer = false,
                            applyEdgePadding = false,
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                        )
                        SchemaDeleteButton(
                            uiMode = uiMode,
                            enabled = enabled,
                            contentDescription = removeLabel,
                            onClick = {
                                val list = values.toMutableList()
                                if (itemIndex in list.indices) {
                                    list.removeAt(itemIndex)
                                }
                                onValuesChange(list)
                            }
                        )
                    }
                }
            }
            SettingsActionButton(
                uiMode = uiMode,
                text = addLabel,
                onClick = { onValuesChange(values + "") },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                leadingIcon = Icons.Rounded.Add
            )
        }
    }
}

@Composable
private fun SchemaFieldHeader(
    uiMode: BibiUiMode,
    title: String,
    description: String?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (uiMode) {
            BibiUiMode.Material -> MaterialText(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )

            BibiUiMode.Miuix -> MiuixText(
                text = title,
                color = MiuixTheme.colorScheme.onSurface,
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.Medium
            )
        }
        if (!description.isNullOrBlank()) {
            when (uiMode) {
                BibiUiMode.Material -> MaterialText(
                    text = description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )

                BibiUiMode.Miuix -> MiuixText(
                    text = description,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.body2
                )
            }
        }
    }
}

@Composable
private fun SchemaStepButton(
    uiMode: BibiUiMode,
    symbol: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> MaterialIconButton(
            onClick = clickWithHaptic,
            enabled = enabled,
            modifier = Modifier.size(40.dp)
        ) {
            MaterialText(
                text = symbol,
                modifier = Modifier.clearAndSetSemantics {
                    this.contentDescription = contentDescription
                },
                style = MaterialTheme.typography.titleMedium
            )
        }

        BibiUiMode.Miuix -> MiuixIconButton(
            onClick = clickWithHaptic,
            enabled = enabled,
            modifier = Modifier.size(40.dp),
            minWidth = 40.dp,
            minHeight = 40.dp
        ) {
            MiuixText(
                text = symbol,
                modifier = Modifier.clearAndSetSemantics {
                    this.contentDescription = contentDescription
                },
                style = MiuixTheme.textStyles.button
            )
        }
    }
}

@Composable
private fun SchemaDeleteButton(
    uiMode: BibiUiMode,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> MaterialIconButton(
            onClick = clickWithHaptic,
            enabled = enabled,
            modifier = Modifier.size(40.dp)
        ) {
            MaterialIcon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        BibiUiMode.Miuix -> MiuixIconButton(
            onClick = clickWithHaptic,
            enabled = enabled,
            modifier = Modifier.size(40.dp),
            minWidth = 40.dp,
            minHeight = 40.dp
        ) {
            MiuixIcon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions
            )
        }
    }
}
