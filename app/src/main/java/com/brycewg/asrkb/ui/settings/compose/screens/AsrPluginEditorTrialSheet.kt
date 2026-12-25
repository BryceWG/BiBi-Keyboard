/**
 * Isolated in-memory trial panel for the ASR plugin editor: permission disclosure, sample or
 * tap-to-record PCM input, stop/clear controls, and bounded host/HTTP debug events.
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.plugin.AsrPluginTrialDebugEvent
import com.brycewg.asrkb.asr.plugin.AsrPluginTrialLogLevel
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsSheetScaffold
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSheetLazyColumn
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ProviderEditorTrialSheet(
    requestKey: Long,
    uiMode: BibiUiMode,
    candidate: AsrPluginEditorCandidateInfo?,
    trial: AsrPluginEditorTrialState,
    micPermissionDenied: Boolean,
    onDismiss: () -> Unit,
    onStartSample: () -> Unit,
    onToggleRecording: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialTrialSheet(
            requestKey = requestKey,
            candidate = candidate,
            trial = trial,
            micPermissionDenied = micPermissionDenied,
            onDismiss = onDismiss,
            onStartSample = onStartSample,
            onToggleRecording = onToggleRecording,
            onStop = onStop,
            onClear = onClear
        )

        BibiUiMode.Miuix -> MiuixTrialSheet(
            requestKey = requestKey,
            candidate = candidate,
            trial = trial,
            micPermissionDenied = micPermissionDenied,
            onDismiss = onDismiss,
            onStartSample = onStartSample,
            onToggleRecording = onToggleRecording,
            onStop = onStop,
            onClear = onClear
        )
    }
}

@Composable
private fun MaterialTrialSheet(
    requestKey: Long,
    candidate: AsrPluginEditorCandidateInfo?,
    trial: AsrPluginEditorTrialState,
    micPermissionDenied: Boolean,
    onDismiss: () -> Unit,
    onStartSample: () -> Unit,
    onToggleRecording: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit
) {
    MaterialSettingsSheetScaffold(
        title = null,
        onDismiss = onDismiss,
        bottomPadding = 0.dp
    ) { dismissSheet ->
        TrialSheetHeader(
            uiMode = BibiUiMode.Material,
            title = stringResource(R.string.asr_plugin_editor_trial_title),
            onClose = { dismissSheet {} }
        )
        TrialSheetContent(
            requestKey = requestKey,
            uiMode = BibiUiMode.Material,
            candidate = candidate,
            trial = trial,
            micPermissionDenied = micPermissionDenied,
            onStartSample = onStartSample,
            onToggleRecording = onToggleRecording,
            onStop = onStop,
            onClear = onClear
        )
    }
}

@Composable
private fun MiuixTrialSheet(
    requestKey: Long,
    candidate: AsrPluginEditorCandidateInfo?,
    trial: AsrPluginEditorTrialState,
    micPermissionDenied: Boolean,
    onDismiss: () -> Unit,
    onStartSample: () -> Unit,
    onToggleRecording: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit
) {
    var show by remember(requestKey) { mutableStateOf(true) }
    OverlayDialog(
        show = show,
        onDismissRequest = { show = false },
        onDismissFinished = { onDismiss() },
        insideMargin = DpSize(0.dp, 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            TrialSheetHeader(
                uiMode = BibiUiMode.Miuix,
                title = stringResource(R.string.asr_plugin_editor_trial_title),
                onClose = { show = false }
            )
            TrialSheetContent(
                requestKey = requestKey,
                uiMode = BibiUiMode.Miuix,
                candidate = candidate,
                trial = trial,
                micPermissionDenied = micPermissionDenied,
                onStartSample = onStartSample,
                onToggleRecording = onToggleRecording,
                onStop = onStop,
                onClear = onClear
            )
        }
    }
}

@Composable
private fun TrialSheetHeader(
    uiMode: BibiUiMode,
    title: String,
    onClose: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val closeLabel = stringResource(R.string.btn_close)
    val closeWithHaptic = {
        hapticTap()
        onClose()
    }
    when (uiMode) {
        BibiUiMode.Material -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = SettingsLayoutMetrics.SheetHorizontalPadding,
                    end = 6.dp,
                    bottom = 8.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MaterialText(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge
            )
            IconButton(onClick = closeWithHaptic) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = closeLabel
                )
            }
        }

        BibiUiMode.Miuix -> Box(modifier = Modifier.fillMaxWidth()) {
            MiuixDialogTitle(
                text = title,
                topPadding = SettingsLayoutMetrics.SheetDialogTitleTopPadding,
                horizontalPadding = SettingsLayoutMetrics.ComponentSpacing + 32.dp
            )
            MiuixIconButton(
                onClick = closeWithHaptic,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 6.dp)
            ) {
                MiuixIcon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = closeLabel
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.TrialSheetContent(
    requestKey: Long,
    uiMode: BibiUiMode,
    candidate: AsrPluginEditorCandidateInfo?,
    trial: AsrPluginEditorTrialState,
    micPermissionDenied: Boolean,
    onStartSample: () -> Unit,
    onToggleRecording: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val hasTrialOutput = trial.events.isNotEmpty() ||
        trial.result != null ||
        trial.cancelled
    val clearEnabled = !trial.running && !trial.recording && hasTrialOutput
    TrialPermissionBlock(
        uiMode = uiMode,
        candidate = candidate
    )
    TrialInputBlock(
        uiMode = uiMode,
        trial = trial,
        inputEnabled = candidate?.trialSupported == true,
        micPermissionDenied = micPermissionDenied,
        onStartSample = onStartSample,
        onToggleRecording = onToggleRecording,
        onStop = onStop
    )
    SettingsSheetLazyColumn(
        uiMode = uiMode,
        modifier = Modifier.weight(1f, fill = false),
        contentPadding = PaddingValues(bottom = SettingsLayoutMetrics.SheetBottomPadding)
    ) {
        if (trial.cancelled && !trial.running && !trial.recording) {
            item("trial_cancelled") {
                TrialSheetText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_stopped),
                    modifier = Modifier.padding(
                        start = SettingsLayoutMetrics.SheetHorizontalPadding,
                        end = SettingsLayoutMetrics.SheetHorizontalPadding,
                        top = 12.dp
                    ),
                    kind = TrialTextKind.SMALL
                )
            }
        }
        trial.result?.let { result ->
            item("trial_result") {
                TrialResultBlock(
                    uiMode = uiMode,
                    result = result
                )
            }
        }
        item("trial_debug_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = SettingsLayoutMetrics.SheetHorizontalPadding,
                        end = 8.dp,
                        top = 16.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrialSheetText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_debug_title),
                    modifier = Modifier.weight(1f),
                    kind = TrialTextKind.TITLE
                )
                ProviderTopBarTextAction(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_clear),
                    enabled = clearEnabled,
                    onClick = {
                        hapticTap()
                        onClear()
                    }
                )
            }
        }
        if (trial.events.isEmpty()) {
            item("trial_debug_empty") {
                TrialSheetText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_debug_empty),
                    modifier = Modifier.padding(horizontal = SettingsLayoutMetrics.SheetHorizontalPadding),
                    kind = TrialTextKind.SMALL
                )
            }
        } else {
            itemsIndexed(
                items = trial.events,
                key = { index, _ -> "trial_event_$index" }
            ) { _, event ->
                TrialDebugEventRow(
                    uiMode = uiMode,
                    event = event
                )
            }
        }
    }
}

@Composable
private fun TrialPermissionBlock(
    uiMode: BibiUiMode,
    candidate: AsrPluginEditorCandidateInfo?
) {
    val domainsText = if (candidate == null || candidate.allowedDomains.isEmpty()) {
        stringResource(R.string.asr_provider_manager_install_domains_none)
    } else {
        candidate.allowedDomains.sorted().joinToString(", ")
    }
    val endpointText = stringResource(
        if (candidate?.allowUserConfiguredEndpointHost == true) {
            R.string.asr_provider_manager_install_endpoint_allowed
        } else {
            R.string.asr_provider_manager_install_endpoint_blocked
        }
    )
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SettingsLayoutMetrics.SheetHorizontalPadding,
                end = SettingsLayoutMetrics.SheetHorizontalPadding,
                top = 4.dp
            )
            .clip(shape)
            .background(trialCardBackground(uiMode))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TrialSheetText(
            uiMode = uiMode,
            text = stringResource(R.string.asr_plugin_editor_trial_disclosure),
            kind = TrialTextKind.BODY
        )
        if (candidate != null) {
            val savedConfigText = stringResource(
                when {
                    !candidate.trialCarriesSavedConfig ->
                        R.string.asr_plugin_editor_trial_saved_config_none
                    candidate.trialStripsSavedCredentials ->
                        R.string.asr_plugin_editor_trial_saved_config_credentials_stripped
                    else -> R.string.asr_plugin_editor_trial_saved_config_used
                }
            )
            TrialSheetText(
                uiMode = uiMode,
                text = savedConfigText,
                kind = TrialTextKind.SMALL
            )
            TrialSheetText(
                uiMode = uiMode,
                text = stringResource(
                    R.string.asr_provider_manager_install_confirm_domains,
                    domainsText
                ),
                kind = TrialTextKind.SMALL
            )
            TrialSheetText(
                uiMode = uiMode,
                text = stringResource(
                    R.string.asr_provider_manager_install_confirm_saved_endpoint,
                    endpointText
                ),
                kind = TrialTextKind.SMALL
            )
        }
    }
}

@Composable
private fun TrialInputBlock(
    uiMode: BibiUiMode,
    trial: AsrPluginEditorTrialState,
    inputEnabled: Boolean,
    micPermissionDenied: Boolean,
    onStartSample: () -> Unit,
    onToggleRecording: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SettingsLayoutMetrics.SheetHorizontalPadding,
                end = SettingsLayoutMetrics.SheetHorizontalPadding,
                top = 12.dp
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (trial.running) {
            TrialSheetText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_editor_trial_running),
                kind = TrialTextKind.BODY
            )
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_editor_trial_stop),
                onClick = onStop,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_editor_trial_input_sample),
                onClick = onStartSample,
                enabled = inputEnabled && !trial.recording,
                modifier = Modifier.fillMaxWidth()
            )
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(
                    if (trial.recording) {
                        R.string.asr_plugin_editor_trial_recording
                    } else {
                        R.string.asr_plugin_editor_trial_input_record
                    }
                ),
                onClick = onToggleRecording,
                enabled = inputEnabled,
                modifier = Modifier.fillMaxWidth()
            )
            if (trial.recording) {
                TrialSheetText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_recording_hint),
                    kind = TrialTextKind.SMALL
                )
            } else if (micPermissionDenied) {
                TrialSheetText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_mic_permission),
                    kind = TrialTextKind.SMALL,
                    color = trialErrorColor(uiMode)
                )
            }
        }
    }
}

@Composable
private fun TrialResultBlock(
    uiMode: BibiUiMode,
    result: AsrPluginEditorTrialResultUi
) {
    val shape = RoundedCornerShape(12.dp)
    val title = stringResource(
        if (result.success) {
            R.string.asr_plugin_editor_trial_result_title
        } else {
            R.string.asr_plugin_editor_trial_error_title
        }
    )
    val meta = buildList {
        result.code?.takeIf { it.isNotBlank() }?.let { code ->
            add(
                stringResource(
                    R.string.asr_plugin_editor_trial_error_code,
                    code
                )
            )
        }
        add(stringResource(R.string.asr_plugin_editor_trial_elapsed, result.elapsedMs))
    }.joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = SettingsLayoutMetrics.SheetHorizontalPadding,
                end = SettingsLayoutMetrics.SheetHorizontalPadding,
                top = 12.dp
            )
            .clip(shape)
            .background(trialCardBackground(uiMode))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TrialSheetText(
            uiMode = uiMode,
            text = title,
            kind = TrialTextKind.TITLE,
            color = if (result.success) {
                null
            } else {
                trialErrorColor(uiMode)
            }
        )
        if (result.success) {
            TrialSheetText(
                uiMode = uiMode,
                text = result.text.orEmpty(),
                kind = TrialTextKind.BODY
            )
        } else {
            result.message?.takeIf { it.isNotBlank() }?.let { message ->
                TrialSheetText(
                    uiMode = uiMode,
                    text = message,
                    kind = TrialTextKind.BODY,
                    color = trialErrorColor(uiMode)
                )
            }
        }
        TrialSheetText(
            uiMode = uiMode,
            text = meta,
            kind = TrialTextKind.SMALL
        )
    }
}

@Composable
private fun TrialDebugEventRow(
    uiMode: BibiUiMode,
    event: AsrPluginTrialDebugEvent
) {
    when (event) {
        is AsrPluginTrialDebugEvent.HostLog -> TrialHostLogRow(
            uiMode = uiMode,
            event = event
        )

        is AsrPluginTrialDebugEvent.Http -> TrialHttpEventRow(
            uiMode = uiMode,
            event = event
        )
    }
}

@Composable
private fun TrialHostLogRow(
    uiMode: BibiUiMode,
    event: AsrPluginTrialDebugEvent.HostLog
) {
    val levelColor = when (event.level) {
        AsrPluginTrialLogLevel.ERROR,
        AsrPluginTrialLogLevel.WARN -> trialErrorColor(uiMode)

        AsrPluginTrialLogLevel.INFO -> trialAccentColor(uiMode)
        AsrPluginTrialLogLevel.DEBUG -> trialSecondaryColor(uiMode)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SettingsLayoutMetrics.SheetHorizontalPadding,
                vertical = 6.dp
            ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TrialSheetText(
                uiMode = uiMode,
                text = event.level.name,
                modifier = Modifier.weight(1f),
                kind = TrialTextKind.LABEL,
                color = levelColor
            )
            TrialSheetText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_editor_trial_event_elapsed, event.elapsedMs),
                kind = TrialTextKind.SMALL
            )
        }
        TrialSheetText(
            uiMode = uiMode,
            text = event.message,
            kind = TrialTextKind.MONOSPACE
        )
    }
}

@Composable
private fun TrialHttpEventRow(
    uiMode: BibiUiMode,
    event: AsrPluginTrialDebugEvent.Http
) {
    val statusText = when {
        event.canceled -> stringResource(R.string.asr_plugin_editor_trial_event_http_canceled)
        event.status > 0 -> stringResource(R.string.asr_plugin_editor_trial_event_http_status, event.status)
        else -> stringResource(R.string.asr_plugin_editor_trial_event_http_no_response)
    }
    val statusColor = when {
        event.canceled || event.failureType != null -> trialErrorColor(uiMode)
        event.status in 200..299 -> trialAccentColor(uiMode)
        event.status != 0 -> trialErrorColor(uiMode)
        else -> trialSecondaryColor(uiMode)
    }
    val meta = buildList {
        add(
            stringResource(
                R.string.asr_plugin_editor_trial_event_duration,
                event.durationMs
            )
        )
        add(
            stringResource(
                R.string.asr_plugin_editor_trial_event_elapsed,
                event.elapsedMs
            )
        )
        event.failureType?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SettingsLayoutMetrics.SheetHorizontalPadding,
                vertical = 6.dp
            ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            TrialSheetText(
                uiMode = uiMode,
                text = "${event.method} ${event.host}${event.path}",
                modifier = Modifier.weight(1f),
                kind = TrialTextKind.MONOSPACE,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            TrialSheetText(
                uiMode = uiMode,
                text = statusText,
                kind = TrialTextKind.LABEL,
                color = statusColor,
                maxLines = 1
            )
        }
        TrialSheetText(
            uiMode = uiMode,
            text = meta,
            kind = TrialTextKind.SMALL
        )
        event.responsePreview?.takeIf { it.isNotBlank() }?.let { preview ->
            TrialSheetText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_editor_trial_event_preview),
                kind = TrialTextKind.LABEL
            )
            TrialSheetText(
                uiMode = uiMode,
                text = preview,
                kind = TrialTextKind.MONOSPACE
            )
            val markers = buildList {
                if (event.responsePreviewTruncated) {
                    add(stringResource(R.string.asr_plugin_editor_trial_preview_truncated))
                }
                if (event.responsePreviewRedacted) {
                    add(stringResource(R.string.asr_plugin_editor_trial_preview_redacted))
                }
            }
            if (markers.isNotEmpty()) {
                TrialSheetText(
                    uiMode = uiMode,
                    text = markers.joinToString(" · "),
                    kind = TrialTextKind.SMALL
                )
            }
        }
    }
}

private enum class TrialTextKind {
    TITLE,
    BODY,
    SMALL,
    LABEL,
    MONOSPACE
}

@Composable
private fun TrialSheetText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    kind: TrialTextKind = TrialTextKind.BODY,
    color: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    when (uiMode) {
        BibiUiMode.Material -> {
            val resolvedColor = color ?: when (kind) {
                TrialTextKind.TITLE,
                TrialTextKind.BODY,
                TrialTextKind.MONOSPACE -> MaterialTheme.colorScheme.onSurface

                TrialTextKind.SMALL,
                TrialTextKind.LABEL -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val style = when (kind) {
                TrialTextKind.TITLE -> MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold
                )

                TrialTextKind.BODY -> MaterialTheme.typography.bodyMedium
                TrialTextKind.SMALL -> MaterialTheme.typography.bodySmall
                TrialTextKind.LABEL -> MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold
                )

                TrialTextKind.MONOSPACE -> MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            MaterialText(
                text = text,
                modifier = modifier,
                color = resolvedColor,
                style = style,
                maxLines = maxLines,
                overflow = overflow
            )
        }

        BibiUiMode.Miuix -> {
            val resolvedColor = color ?: when (kind) {
                TrialTextKind.TITLE,
                TrialTextKind.BODY,
                TrialTextKind.MONOSPACE -> MiuixTheme.colorScheme.onSurface

                TrialTextKind.SMALL,
                TrialTextKind.LABEL -> MiuixTheme.colorScheme.onSurfaceVariantSummary
            }
            val style = when (kind) {
                TrialTextKind.TITLE -> MiuixTheme.textStyles.body1.copy(
                    fontWeight = FontWeight.SemiBold
                )

                TrialTextKind.BODY -> MiuixTheme.textStyles.body2
                TrialTextKind.SMALL -> MiuixTheme.textStyles.footnote1
                TrialTextKind.LABEL -> MiuixTheme.textStyles.footnote1.copy(
                    fontWeight = FontWeight.SemiBold
                )

                TrialTextKind.MONOSPACE -> MiuixTheme.textStyles.footnote1.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            MiuixText(
                text = text,
                modifier = modifier,
                color = resolvedColor,
                style = style,
                maxLines = maxLines,
                overflow = overflow
            )
        }
    }
}

@Composable
private fun trialCardBackground(uiMode: BibiUiMode): Color = when (uiMode) {
    BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceContainerLow
    BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
}

@Composable
private fun trialSecondaryColor(uiMode: BibiUiMode): Color = when (uiMode) {
    BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
    BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
}

@Composable
private fun trialAccentColor(uiMode: BibiUiMode): Color = when (uiMode) {
    BibiUiMode.Material -> MaterialTheme.colorScheme.primary
    BibiUiMode.Miuix -> MiuixTheme.colorScheme.primary
}

@Composable
private fun trialErrorColor(uiMode: BibiUiMode): Color = when (uiMode) {
    BibiUiMode.Material -> MaterialTheme.colorScheme.error
    BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
}
