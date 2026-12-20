/**
 * 界面缩放精确百分比输入弹窗（Material / Miuix 双风格）。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsAlertDialog
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsDialogExitEffect
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsTextField
import com.brycewg.asrkb.ui.settings.compose.components.animateSettingsDialogExitAlpha
import com.brycewg.asrkb.ui.settings.compose.components.rememberSettingsDialogExitController
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
internal fun UiScaleDialog(
    uiMode: BibiUiMode,
    initialPercent: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val minPercent = (Prefs.SETTINGS_PAGE_SCALE_MIN * 100f).roundToInt()
    val maxPercent = (Prefs.SETTINGS_PAGE_SCALE_MAX * 100f).roundToInt()
    var draft by rememberSaveable(initialPercent) {
        mutableStateOf(initialPercent.coerceIn(minPercent, maxPercent).toString())
    }
    val title = stringResource(R.string.settings_page_scale)
    val exit = rememberSettingsDialogExitController()
    val onDraftChange: (String) -> Unit = { raw ->
        draft = raw.filter(Char::isDigit).take(3)
    }
    fun confirm() {
        val parsed = draft.toIntOrNull() ?: initialPercent
        val percent = parsed.coerceIn(minPercent, maxPercent)
        exit.dismiss {
            onConfirm(percent)
            onDismiss()
        }
    }
    val actions = listOf(
        SettingsDialogAction(
            text = stringResource(android.R.string.cancel),
            onClick = { exit.dismiss(onDismiss) }
        ),
        SettingsDialogAction(
            text = stringResource(android.R.string.ok),
            primary = true,
            onClick = ::confirm
        )
    )

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "UiScaleDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss(onDismiss) },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                text = {
                    SettingsTextField(
                        uiMode = uiMode,
                        value = draft,
                        onValueChange = onDraftChange,
                        label = stringResource(R.string.settings_page_scale_dialog_label),
                        helper = stringResource(R.string.settings_page_scale_range),
                        keyboardType = KeyboardType.Number,
                        materialContainer = false,
                        applyEdgePadding = false,
                        contentPadding = PaddingValues(0.dp)
                    )
                },
                buttons = {
                    SettingsDialogActionRow(uiMode = uiMode, actions = actions)
                }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = { exit.dismiss(onDismiss) },
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            MiuixDialogTitle(
                text = title,
                horizontalPadding = SettingsLayoutMetrics.ComponentSpacing
            )
            SettingsTextField(
                uiMode = uiMode,
                value = draft,
                onValueChange = onDraftChange,
                label = stringResource(R.string.settings_page_scale_dialog_label),
                helper = stringResource(R.string.settings_page_scale_range),
                keyboardType = KeyboardType.Number,
                modifier = Modifier.padding(horizontal = SettingsLayoutMetrics.ComponentSpacing),
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(bottom = SettingsLayoutMetrics.ComponentSpacing)
            )
            SettingsDialogActionRow(
                uiMode = uiMode,
                actions = actions,
                contentPadding = PaddingValues(horizontal = SettingsLayoutMetrics.ComponentSpacing)
            )
        }
    }
}
