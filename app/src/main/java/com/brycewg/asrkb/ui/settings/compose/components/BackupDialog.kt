/** 配置备份的导出选择与文件解密弹窗。 */
package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.BackupSection
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
internal fun BackupDialog(
    uiMode: BibiUiMode,
    exporting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<BackupSection>, String) -> Unit
) {
    var selected by remember { mutableStateOf(setOf(BackupSection.Application)) }
    var password by remember { mutableStateOf("") }
    val spacing = SettingsLayoutMetrics.ComponentSpacing
    val horizontalInset = spacing
    val exit = rememberSettingsDialogExitController()
    val title = stringResource(if (exporting) R.string.btn_export_to_file else R.string.backup_unlock)
    val cancel = SettingsDialogAction(stringResource(R.string.btn_cancel), { exit.dismiss(onDismiss) })
    val confirm = SettingsDialogAction(
        text = stringResource(android.R.string.ok),
        enabled = if (exporting) selected.isNotEmpty() else password.isNotEmpty(),
        primary = true,
        onClick = { exit.dismiss { onConfirm(selected, password) } }
    )

    @Composable
    fun Content(modifier: Modifier = Modifier) {
        Column(modifier.verticalScroll(rememberScrollState())) {
            if (exporting) {
                BackupSection.entries.forEachIndexed { index, section ->
                    val label = when (section) {
                        BackupSection.Application -> R.string.backup_application
                        BackupSection.Prompts -> R.string.backup_prompts
                        BackupSection.Services -> R.string.backup_services
                        BackupSection.Personal -> R.string.backup_personal
                    }
                    SettingsMultiChoiceRow(
                        uiMode,
                        stringResource(label),
                        section in selected,
                        index,
                        BackupSection.entries.size,
                        miuixInsideMargin = PaddingValues(
                            start = horizontalInset,
                            end = horizontalInset,
                            top = BasicComponentDefaults.InsideMargin.calculateTopPadding(),
                            bottom = BasicComponentDefaults.InsideMargin.calculateBottomPadding()
                        )
                    ) { checked ->
                        selected = if (checked) selected + section else selected - section
                    }
                }
            }
            SettingsTextField(
                uiMode = uiMode,
                value = password,
                onValueChange = { password = it },
                label = stringResource(if (exporting) R.string.backup_password else R.string.backup_unlock),
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(
                    start = horizontalInset,
                    end = horizontalInset,
                    top = if (exporting) spacing else 0.dp,
                    bottom = if (uiMode == BibiUiMode.Miuix) spacing else 0.dp
                ),
                keyboardType = KeyboardType.Password,
                password = true,
                visualTransformation = null
            )
        }
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(show = exit.show)
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = cancel.onClick,
                modifier = Modifier.graphicsLayer(alpha = alpha),
                text = { Content() },
                contentHorizontalPadding = 0.dp,
                buttons = { SettingsDialogActionRow(uiMode, listOf(cancel, confirm), spacing = spacing) }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = cancel.onClick,
            insideMargin = DpSize(0.dp, spacing),
            onDismissFinished = exit::finish
        ) {
            Column {
                MiuixDialogTitle(
                    text = title,
                    horizontalPadding = horizontalInset
                )
                Content(Modifier.weight(1f, fill = false))
                SettingsDialogActionRow(
                    uiMode,
                    listOf(cancel, confirm),
                    contentPadding = PaddingValues(horizontal = horizontalInset),
                    spacing = spacing
                )
            }
        }
    }
}
