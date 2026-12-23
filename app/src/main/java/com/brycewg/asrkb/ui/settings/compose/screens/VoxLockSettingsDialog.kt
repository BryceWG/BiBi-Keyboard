// Input settings for VoxLock models and the local voice sample.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.Manifest
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AudioQualityMode
import com.brycewg.asrkb.asr.VoxLock
import com.brycewg.asrkb.asr.VoxLockModel
import com.brycewg.asrkb.asr.VoxLockVoiceRecorder
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.DownloadSourceConfig
import com.brycewg.asrkb.ui.settings.asr.ModelDownloadService
import com.brycewg.asrkb.ui.settings.compose.components.DialogBody
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsSheetScaffold
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDownloadSourceDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreferenceGroup
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.DropdownOption
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator as MiuixLinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val AudioQualityMode.labelRes: Int
    get() = when (this) {
        AudioQualityMode.SpeakerExtraction -> R.string.audio_quality_speaker
        AudioQualityMode.Off -> R.string.option_recording_feedback_off
    }

internal val AudioQualityMode.descriptionRes: Int
    get() = when (this) {
        AudioQualityMode.SpeakerExtraction -> R.string.voxlock_mode_description
        AudioQualityMode.Off -> R.string.voxlock_mode_off_description
    }

@Composable
internal fun VoxLockSettingsDialog(uiMode: BibiUiMode, prefs: Prefs, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var model by remember { mutableStateOf(prefs.voxLockModel) }
    var keepAliveMinutes by remember { mutableIntStateOf(prefs.voxLockKeepAliveMinutes) }
    var modelFilesRevision by remember { mutableIntStateOf(0) }
    var voiceSaved by remember { mutableStateOf(VoxLock.voiceFile(context).isFile) }
    var choosingSource by remember { mutableStateOf(false) }
    val downloads by ModelDownloadService.voxLockDownloads.collectAsStateWithLifecycle()
    val download = downloads[model.id]
    val downloadPercent = download?.progress
    val modelInstalled = remember(model, download, modelFilesRevision) { model.isInstalled(context) }
    var recording by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    val stopRequested = remember { AtomicBoolean() }
    var modelBusy by remember { mutableStateOf(false) }
    var modelError by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deletingVoice by remember { mutableStateOf(false) }
    var recordingFailed by remember { mutableStateOf(false) }

    fun startRecording() {
        stopRequested.set(false)
        seconds = 0
        recording = true
        recordingFailed = false
        scope.launch {
            try {
                VoxLockVoiceRecorder.record(context, stopRequested::get) { seconds = it }
                voiceSaved = true
                VoxLock.preload(context, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logError("audio", "voxlock_voice_record_failed", data = mapOf("errorType" to e.javaClass.simpleName))
                recordingFailed = true
            } finally {
                recording = false
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startRecording()
        } else {
            Toast.makeText(context, R.string.error_record_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    fun changeModelFiles(errorRes: Int, action: suspend (VoxLockModel) -> Unit) {
        val selected = model
        modelBusy = true
        modelError = 0
        scope.launch {
            try {
                action(selected)
                VoxLock.preload(context, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logError("audio", "voxlock_model_operation_failed", data = mapOf("model" to selected.name, "errorType" to e.javaClass.simpleName))
                modelError = errorRes
            } finally {
                modelFilesRevision++
                modelBusy = false
            }
        }
    }

    val importModel = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            changeModelFiles(R.string.voxlock_import_failed) { it.importArchive(context, uri) }
        }
    }

    fun deleteVoice() {
        deletingVoice = true
        recordingFailed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { VoxLock.deleteVoice(context) }
                voiceSaved = false
                VoxLock.preload(context, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logError("audio", "voxlock_voice_delete_failed", data = mapOf("errorType" to e.javaClass.simpleName))
                Toast.makeText(context, R.string.voxlock_delete_voice_failed, Toast.LENGTH_SHORT).show()
            } finally {
                deletingVoice = false
            }
        }
    }

    @Composable
    fun Content() {
        val contentInset = SettingsLayoutMetrics.ComponentSpacing
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = SettingsLayoutMetrics.SheetContentMaxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing)
        ) {
            SettingsPreferenceGroup(
                SettingsEntry.Dropdown(
                    id = "voxlock_model",
                    titleRes = R.string.voxlock_model,
                    options = VoxLockModel.entries.map {
                        DropdownOption(it.id, context.getString(if (it == VoxLockModel.Official) R.string.voxlock_official else R.string.voxlock_distilled))
                    },
                    selectedOptionId = model.id,
                    enabled = !modelBusy && downloadPercent == null,
                    onSelectedOptionChange = { id ->
                        model = VoxLockModel.fromId(id)
                        prefs.voxLockModel = model
                        modelError = 0
                        VoxLock.preload(context, prefs)
                    }
                ),
                SettingsEntry.Dropdown(
                    id = "voxlock_residency",
                    titleRes = R.string.label_sv_keep_alive,
                    options = keepAliveOptions(context),
                    selectedOptionId = keepAliveMinutes.toString(),
                    onSelectedOptionChange = {
                        keepAliveMinutes = it.toInt()
                        prefs.voxLockKeepAliveMinutes = keepAliveMinutes
                        VoxLock.preload(context, prefs)
                    }
                )
            )
            Column(
                modifier = Modifier.padding(horizontal = contentInset),
                verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing)
            ) {
                if (downloadPercent != null) {
                    VoxLockSupportingText(download.text, uiMode)
                    val progress = downloadPercent / 100f
                    val bar = Modifier.fillMaxWidth().height(4.dp)
                    when (uiMode) {
                        BibiUiMode.Material -> LinearProgressIndicator(progress = { progress }, modifier = bar)
                        BibiUiMode.Miuix -> MiuixLinearProgressIndicator(progress = progress, modifier = bar)
                    }
                } else {
                    val downloadAction = SettingsDialogAction(
                        stringResource(R.string.btn_download),
                        enabled = !modelBusy,
                        primary = true,
                        onClick = { choosingSource = true }
                    )
                    val import = SettingsDialogAction(
                        stringResource(R.string.voxlock_import_model),
                        enabled = !modelBusy,
                        onClick = { importModel.launch("application/zip") }
                    )
                    val delete = SettingsDialogAction(
                        stringResource(R.string.voxlock_delete_model),
                        enabled = !modelBusy,
                        primary = true,
                        onClick = { confirmDelete = true }
                    )
                    SettingsDialogActionRow(uiMode, if (modelInstalled) listOf(delete) else listOf(import, downloadAction))
                }
                if (modelError != 0) {
                    VoxLockSupportingText(stringResource(modelError), uiMode, error = true)
                } else if (!modelInstalled && download != null && downloadPercent == null) {
                    VoxLockSupportingText(download.text, uiMode, error = true)
                }
            }
            val voiceAction = SettingsDialogAction(
                text = stringResource(
                    when {
                        recording -> R.string.recording_test_stop
                        voiceSaved -> R.string.btn_delete
                        else -> R.string.voxlock_record
                    }
                ),
                enabled = !deletingVoice && (!recording || seconds >= VoxLockVoiceRecorder.MIN_SECONDS),
                primary = voiceSaved && !recording,
                onClick = {
                    when {
                        recording -> stopRequested.set(true)
                        voiceSaved -> deleteVoice()
                        else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
            VoxLockVoiceRow(
                uiMode = uiMode,
                summary = if (recording) {
                    stringResource(R.string.voxlock_recorded_seconds, seconds)
                } else {
                    stringResource(R.string.voxlock_voice_prompt)
                },
                action = voiceAction
            )
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = contentInset),
                verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing)
            ) {
                val sampleBackground = when (uiMode) {
                    BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceContainerHighest
                    BibiUiMode.Miuix -> MiuixTheme.colorScheme.surfaceVariant
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(sampleBackground, RoundedCornerShape(12.dp))
                        .padding(SettingsLayoutMetrics.ComponentSpacing)
                ) {
                    DialogBody(stringResource(R.string.voxlock_voice_script), uiMode, primary = true)
                }
                if (recordingFailed) {
                    VoxLockSupportingText(stringResource(R.string.voxlock_record_failed), uiMode, error = true)
                }
            }
        }
    }

    val title = stringResource(R.string.voxlock_settings)
    when (uiMode) {
        BibiUiMode.Material -> MaterialSettingsSheetScaffold(title, onDismiss) { Content() }
        BibiUiMode.Miuix -> {
            var show by remember { mutableStateOf(true) }
            OverlayDialog(
                show = show,
                insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing),
                onDismissRequest = { show = false },
                onDismissFinished = onDismiss
            ) {
                MiuixDialogTitle(
                    text = title,
                    horizontalPadding = SettingsLayoutMetrics.ComponentSpacing
                )
                Content()
            }
        }
    }

    if (choosingSource) {
        SettingsDownloadSourceDialog(
            options = remember(model) { DownloadSourceConfig.buildOptions(context, model.url) },
            uiMode = uiMode,
            onDismiss = { choosingSource = false },
            onSelect = { source ->
                modelError = 0
                ModelDownloadService.startVoxLockDownload(context, source.url, model)
            }
        )
    }

    if (confirmDelete) {
        SettingsMessageDialog(
            state = SettingsMessageDialogState(
                title = stringResource(R.string.voxlock_delete_model),
                message = stringResource(R.string.voxlock_delete_model_message),
                confirmText = stringResource(R.string.btn_delete),
                dismissText = stringResource(R.string.btn_cancel),
                onConfirm = {
                    changeModelFiles(R.string.sv_clear_failed) { VoxLock.deleteModel(context, it) }
                }
            ),
            uiMode = uiMode,
            onDismiss = { confirmDelete = false }
        )
    }
}

@Composable
private fun VoxLockVoiceRow(uiMode: BibiUiMode, summary: String, action: SettingsDialogAction) {
    val title = stringResource(R.string.voxlock_voice_section)
    val hapticTap = LocalSettingsHapticTap.current
    val onClick = {
        hapticTap()
        action.onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> ListItem(
            modifier = Modifier.padding(
                horizontal = SettingsLayoutMetrics.MaterialListItemHorizontalAdjustment
            ),
            headlineContent = { Text(title) },
            supportingContent = { Text(summary) },
            trailingContent = {
                if (action.primary) {
                    Button(onClick = onClick, enabled = action.enabled) { Text(action.text) }
                } else {
                    TextButton(onClick = onClick, enabled = action.enabled) { Text(action.text) }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )

        BibiUiMode.Miuix -> BasicComponent(
            title = title,
            summary = summary,
            insideMargin = SettingsLayoutMetrics.PreferenceRowInsideMargin,
            endActions = {
                MiuixTextButton(
                    text = action.text,
                    onClick = onClick,
                    enabled = action.enabled,
                    colors = if (action.primary) MiuixButtonDefaults.textButtonColorsPrimary() else MiuixButtonDefaults.textButtonColors()
                )
            }
        )
    }
}

@Composable
private fun VoxLockSupportingText(text: String, uiMode: BibiUiMode, error: Boolean = false) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = if (error) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}

internal fun keepAliveOptions(context: Context): List<DropdownOption> = listOf(
    DropdownOption("0", context.getString(R.string.sv_keep_alive_immediate)),
    DropdownOption("5", context.getString(R.string.sv_keep_alive_5m)),
    DropdownOption("15", context.getString(R.string.sv_keep_alive_15m)),
    DropdownOption("30", context.getString(R.string.sv_keep_alive_30m)),
    DropdownOption("-1", context.getString(R.string.sv_keep_alive_always))
)
