/**
 * Material 风格设置弹窗公共外壳。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.core.settingsDialogShape

internal data class MaterialSettingsDialogAction(
    val text: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val primary: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaterialSettingsAlertDialog(
    title: String? = null,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = SettingsLayoutMetrics.DialogMaxWidth,
    text: @Composable (() -> Unit)? = null,
    titleContent: @Composable (() -> Unit)? = title?.let { { Text(it) } },
    contentHorizontalPadding: Dp = SettingsLayoutMetrics.ComponentSpacing,
    hasButtons: Boolean = true,
    buttons: @Composable () -> Unit
) {
    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(max = maxWidth)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = settingsDialogShape(),
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = SettingsLayoutMetrics.ComponentSpacing)
            ) {
                titleContent?.let { title ->
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = SettingsLayoutMetrics.ComponentSpacing)
                                    .padding(
                                        bottom = if (text != null || hasButtons) {
                                            SettingsLayoutMetrics.ComponentSpacing
                                        } else {
                                            0.dp
                                        }
                                    )
                            ) { title() }
                        }
                    }
                }
                text?.let { body ->
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .padding(horizontal = contentHorizontalPadding)
                                    .padding(
                                        bottom = if (hasButtons) {
                                            SettingsLayoutMetrics.ComponentSpacing
                                        } else {
                                            0.dp
                                        }
                                    )
                            ) { body() }
                        }
                    }
                }
                if (hasButtons) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SettingsLayoutMetrics.ComponentSpacing)
                    ) { buttons() }
                }
            }
        }
    }
}

@Composable
internal fun MaterialSettingsDialogButtonRow(
    actions: List<MaterialSettingsDialogAction>
) {
    val hasPrimaryAction = actions.any { it.primary }
    SettingsDialogActionRow(
        uiMode = BibiUiMode.Material,
        actions = actions.mapIndexed { index, action ->
            SettingsDialogAction(
                text = action.text,
                onClick = action.onClick,
                enabled = action.enabled,
                primary = action.primary || (!hasPrimaryAction && index == actions.lastIndex)
            )
        }
    )
}
