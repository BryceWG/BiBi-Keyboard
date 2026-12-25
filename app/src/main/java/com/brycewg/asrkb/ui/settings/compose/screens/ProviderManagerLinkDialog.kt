// Lets the user review an HTTPS script URL before requesting the download.
package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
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
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
internal fun ProviderManagerLinkDialog(
    uiMode: BibiUiMode,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var link by rememberSaveable { mutableStateOf("") }
    val title = stringResource(R.string.asr_provider_manager_import_from_link)
    val exit = rememberSettingsDialogExitController()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(160)
        focusRequester.requestFocus()
        keyboardController?.show()
    }
    val actions = listOf(
        SettingsDialogAction(
            text = stringResource(R.string.btn_cancel),
            onClick = { exit.dismiss(onDismiss) }
        ),
        SettingsDialogAction(
            text = stringResource(R.string.asr_provider_manager_link_download),
            enabled = link.isNotBlank(),
            primary = true,
            onClick = {
                val submittedLink = link.trim()
                if (submittedLink.isNotEmpty()) {
                    exit.dismiss {
                        onDismiss()
                        onSubmit(submittedLink)
                    }
                }
            }
        )
    )
    val field: @Composable (Modifier) -> Unit = { modifier ->
        SettingsTextField(
            uiMode = uiMode,
            value = link,
            onValueChange = { link = it },
            label = stringResource(R.string.asr_provider_manager_link_label),
            modifier = modifier,
            keyboardType = KeyboardType.Uri,
            materialContainer = false,
            applyEdgePadding = false,
            contentPadding = PaddingValues(0.dp)
        )
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(exit.show, label = "ProviderManagerLinkDialogAlpha")
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss(onDismiss) },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                text = { field(Modifier.focusRequester(focusRequester)) },
                buttons = { SettingsDialogActionRow(uiMode = uiMode, actions = actions) }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = { exit.dismiss(onDismiss) },
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            val spacing = SettingsLayoutMetrics.ComponentSpacing
            MiuixDialogTitle(text = title, horizontalPadding = spacing)
            field(
                Modifier
                    .padding(start = spacing, end = spacing, bottom = spacing)
                    .focusRequester(focusRequester)
            )
            SettingsDialogActionRow(
                uiMode = uiMode,
                actions = actions,
                contentPadding = PaddingValues(horizontal = spacing)
            )
        }
    }
}
