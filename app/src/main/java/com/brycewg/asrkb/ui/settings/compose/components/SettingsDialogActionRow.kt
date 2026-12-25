/**
 * Compose 设置弹窗操作按钮行，统一 Material 与 Miuix 的 action 布局。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class SettingsDialogAction(
    val text: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val primary: Boolean = false,
    val destructive: Boolean = false
)

@Composable
internal fun SettingsDialogActionRow(
    uiMode: BibiUiMode,
    actions: List<SettingsDialogAction>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    spacing: Dp = SettingsLayoutMetrics.DialogActionButtonSpacing
) {
    if (actions.isEmpty()) return
    val rowModifier = modifier
        .fillMaxWidth()
        .padding(contentPadding)
    if (actions.size > 2) {
        Column(
            modifier = rowModifier,
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ActionButtonSpacing)
        ) {
            actions.forEach { action ->
                SettingsDialogActionButton(
                    uiMode = uiMode,
                    action = action,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        return
    }
    val twoActions = actions.size == 2
    Row(
        modifier = if (twoActions) {
            rowModifier.height(IntrinsicSize.Min)
        } else {
            rowModifier
        },
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        actions.forEach { action ->
            SettingsDialogActionButton(
                uiMode = uiMode,
                action = action,
                modifier = if (twoActions) {
                    Modifier.weight(1f).fillMaxHeight()
                } else {
                    Modifier.weight(1f)
                }
            )
        }
    }
}

@Composable
private fun SettingsDialogActionButton(
    uiMode: BibiUiMode,
    action: SettingsDialogAction,
    modifier: Modifier
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        action.onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> MaterialDialogActionButton(action, modifier, clickWithHaptic)

        BibiUiMode.Miuix -> {
            val colors = when {
                action.destructive && action.primary -> MiuixButtonDefaults.buttonColors(
                    color = MiuixTheme.colorScheme.error,
                    disabledColor = MiuixTheme.colorScheme.disabledPrimaryButton,
                    contentColor = MiuixTheme.colorScheme.onError,
                    disabledContentColor = MiuixTheme.colorScheme.disabledOnPrimaryButton
                )

                action.primary -> MiuixButtonDefaults.buttonColorsPrimary()

                action.destructive -> MiuixButtonDefaults.buttonColors(
                    contentColor = MiuixTheme.colorScheme.error,
                    disabledContentColor = MiuixTheme.colorScheme.disabledOnSecondaryVariant
                )

                else -> MiuixButtonDefaults.buttonColors()
            }
            MiuixButton(
                onClick = clickWithHaptic,
                enabled = action.enabled,
                modifier = modifier,
                cornerRadius = SettingsLayoutMetrics.ActionButtonCorner,
                minHeight = SettingsLayoutMetrics.ActionButtonMinHeight,
                colors = colors,
                insideMargin = PaddingValues(
                    horizontal = SettingsLayoutMetrics.ActionButtonInsideHorizontalPadding,
                    vertical = SettingsLayoutMetrics.ActionButtonInsideVerticalPadding
                )
            ) {
                MiuixText(
                    text = action.text,
                    modifier = Modifier.fillMaxWidth(),
                    style = MiuixTheme.textStyles.button,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun MaterialDialogActionButton(
    action: SettingsDialogAction,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val buttonModifier = modifier.heightIn(min = SettingsLayoutMetrics.ActionButtonMinHeight)
    val shape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner)
    val contentPadding = PaddingValues(
        horizontal = SettingsLayoutMetrics.ActionButtonInsideHorizontalPadding,
        vertical = SettingsLayoutMetrics.ActionButtonInsideVerticalPadding
    )
    val content: @Composable () -> Unit = {
        Text(
            text = action.text,
            color = when {
                !action.enabled && !action.primary ->
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)

                action.destructive && !action.primary && action.enabled ->
                    MaterialTheme.colorScheme.error

                else -> Color.Unspecified
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
    if (action.primary) {
        val colors = if (action.destructive) {
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            )
        } else {
            ButtonDefaults.buttonColors()
        }
        Button(
            onClick = onClick,
            enabled = action.enabled,
            modifier = buttonModifier,
            shape = shape,
            colors = colors,
            contentPadding = contentPadding
        ) {
            content()
        }
    } else {
        TextButton(
            onClick = onClick,
            enabled = action.enabled,
            modifier = buttonModifier,
            shape = shape,
            contentPadding = contentPadding
        ) {
            content()
        }
    }
}
