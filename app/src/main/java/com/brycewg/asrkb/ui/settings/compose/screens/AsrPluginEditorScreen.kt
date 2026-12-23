/**
 * Compose ASR plugin editor: template/clone source loading, themed code card editing,
 * manifest validation with line locations, confirmed install/save, and isolated trial entry.
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.AsrPluginEditorMode
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalBibiSettingsDark
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val EDITOR_GUTTER_DIGITS_MIN = 3
private const val EDITOR_GUTTER_DIGITS_MAX = 5

@Composable
internal fun AsrPluginEditorScreen(
    uiMode: BibiUiMode,
    mode: AsrPluginEditorMode,
    sourceProviderId: String?,
    requestId: Long,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: AsrPluginEditorViewModel = viewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val hapticTap = LocalSettingsHapticTap.current

    var editorValue by remember(requestId) { mutableStateOf(TextFieldValue("")) }
    var syncedLoadRevision by remember(requestId) { mutableStateOf(0L) }
    var trialSheetRequestId by remember(requestId) { mutableStateOf(0L) }
    var micPermissionDenied by remember(requestId) { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionDenied = !granted
        if (granted && trialSheetRequestId != 0L) viewModel.startTrialRecording()
    }

    DisposableEffect(viewModel) {
        onDispose {
            viewModel.onLeaveEditor()
        }
    }
    LaunchedEffect(requestId) {
        viewModel.load(
            mode = mode,
            sourceProviderId = sourceProviderId,
            requestKey = requestId
        )
    }
    LaunchedEffect(state.loadRevision) {
        if (state.loadRevision > 0L && state.loadRevision != syncedLoadRevision) {
            syncedLoadRevision = state.loadRevision
            editorValue = TextFieldValue(state.source)
        }
    }
    LaunchedEffect(state.check, state.loadRevision) {
        val failed = state.check as? AsrPluginEditorCheck.Failed ?: return@LaunchedEffect
        val line = failed.line ?: return@LaunchedEffect
        if (editorValue.text != state.source) return@LaunchedEffect
        val offset = sourceLineStartOffset(state.source, line) ?: return@LaunchedEffect
        editorValue = editorValue.copy(selection = TextRange(offset))
    }

    val loadFailureRes = state.loadFailureRes
    val loaded = !state.loading && loadFailureRes == null
    val trialActive = state.trial.running || state.trial.recording
    val actionsEnabled = loaded && state.busy == null && state.pendingInstall == null && !trialActive
    val editorEnabled = actionsEnabled
    val errorLine = (state.check as? AsrPluginEditorCheck.Failed)?.line
    val trialButtonVisible = loaded &&
        state.check is AsrPluginEditorCheck.Passed &&
        state.candidateInfo?.trialSupported == true
    val validateLabel = stringResource(R.string.asr_plugin_editor_action_validate)
    val saveLabel = stringResource(R.string.asr_plugin_editor_action_save)
    val trialLabel = stringResource(R.string.asr_plugin_editor_action_trial)

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.asr_plugin_editor_title,
        onBack = onBack,
        bottomBar = {
            ProviderEditorBottomBar(
                uiMode = uiMode,
                actionsEnabled = actionsEnabled,
                trialVisible = trialButtonVisible,
                validateLabel = validateLabel,
                saveLabel = saveLabel,
                trialLabel = trialLabel,
                onTrial = {
                    micPermissionDenied = false
                    trialSheetRequestId += 1
                },
                onValidate = viewModel::validateSource,
                onSave = viewModel::requestSave
            )
        }
    ) { innerPadding, _ ->
        when {
            state.loading -> ProviderEditorLoading(
                uiMode = uiMode,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )

            loadFailureRes != null -> ProviderEditorLoadFailed(
                uiMode = uiMode,
                message = stringResource(loadFailureRes),
                onRetry = {
                    hapticTap()
                    viewModel.load(
                        mode = mode,
                        sourceProviderId = sourceProviderId,
                        requestKey = requestId,
                        force = true
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )

            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .padding(horizontal = SettingsLayoutMetrics.PageHorizontalPadding)
                    .padding(top = 12.dp, bottom = SettingsLayoutMetrics.PageVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.ComponentSpacing)
            ) {
                ProviderEditorContextCard(
                    uiMode = uiMode,
                    mode = mode,
                    loadedProviderId = state.loadedProviderId,
                    candidate = state.candidateInfo,
                    check = state.check,
                    modifier = Modifier.fillMaxWidth()
                )
                ProviderEditorCard(
                    uiMode = uiMode,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    PluginCodeEditor(
                        uiMode = uiMode,
                        value = editorValue,
                        onValueChange = { next ->
                            if (next.text != editorValue.text) {
                                editorValue = next
                                viewModel.onSourceChange(next.text)
                            } else {
                                editorValue = next
                            }
                        },
                        errorLine = errorLine,
                        enabled = editorEnabled,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    state.pendingInstall?.let { pending ->
        ProviderManagerInstallConfirmDialog(
            uiMode = uiMode,
            pending = pending,
            onConfirm = viewModel::confirmPendingInstall,
            onCancel = viewModel::cancelPendingInstall
        )
    }

    state.savedNotice?.let { notice ->
        val title = stringResource(notice.titleRes)
        val message = if (notice.formatArgs.isEmpty()) {
            stringResource(notice.messageRes)
        } else {
            stringResource(notice.messageRes, *notice.formatArgs.toTypedArray())
        }
        val confirmText = stringResource(android.R.string.ok)
        val dialogState = remember(notice, title, message, confirmText) {
            SettingsMessageDialogState(
                title = title,
                message = message,
                confirmText = confirmText
            )
        }
        SettingsMessageDialog(
            state = dialogState,
            uiMode = uiMode,
            onDismiss = {
                viewModel.consumeSavedNotice()
                onBack()
            }
        )
    }

    val progressState = state.busy?.let { busy ->
        SettingsProgressDialogState(
            message = stringResource(busy.messageRes)
        )
    }
    SettingsProgressDialog(
        state = progressState,
        uiMode = uiMode,
        onDismiss = {}
    )

    if (trialSheetRequestId != 0L) {
        ProviderEditorTrialSheet(
            requestKey = trialSheetRequestId,
            uiMode = uiMode,
            candidate = state.candidateInfo,
            trial = state.trial,
            micPermissionDenied = micPermissionDenied,
            onDismiss = {
                viewModel.cancelTrialRecording()
                viewModel.stopTrial()
                trialSheetRequestId = 0L
            },
            onStartSample = {
                micPermissionDenied = false
                viewModel.startSampleTrial()
            },
            onToggleRecording = {
                micPermissionDenied = false
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (state.trial.recording) {
                    viewModel.finishTrialRecordingAndRun()
                } else if (granted) {
                    viewModel.startTrialRecording()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStop = viewModel::stopTrial,
            onClear = viewModel::clearTrial
        )
    }
}

@Composable
private fun ProviderEditorBottomBar(
    uiMode: BibiUiMode,
    actionsEnabled: Boolean,
    trialVisible: Boolean,
    validateLabel: String,
    saveLabel: String,
    trialLabel: String,
    onTrial: () -> Unit,
    onValidate: () -> Unit,
    onSave: () -> Unit
) {
    val background = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.background
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.background
    }
    SettingsActionButtonRow(
        uiMode = uiMode,
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .windowInsetsPadding(
                WindowInsets.safeDrawing
                    .union(WindowInsets.ime)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            )
            .padding(top = SettingsLayoutMetrics.ComponentSpacing),
        bottomPadding = SettingsLayoutMetrics.ComponentSpacing
    ) {
        if (trialVisible) {
            ProviderEditorSecondaryAction(
                uiMode = uiMode,
                text = trialLabel,
                enabled = actionsEnabled,
                modifier = Modifier.weight(1f),
                onClick = onTrial
            )
        }
        ProviderEditorSecondaryAction(
            uiMode = uiMode,
            text = validateLabel,
            enabled = actionsEnabled,
            modifier = Modifier.weight(1f),
            onClick = onValidate
        )
        SettingsActionButton(
            uiMode = uiMode,
            text = saveLabel,
            enabled = actionsEnabled,
            modifier = Modifier.weight(1f),
            onClick = onSave
        )
    }
}

@Composable
private fun ProviderEditorSecondaryAction(
    uiMode: BibiUiMode,
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner)
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceContainerLow
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurface
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurface
    }
    val actionModifier = modifier
        .heightIn(min = SettingsLayoutMetrics.ActionButtonMinHeight)
        .clip(shape)
        .clickable(
            enabled = enabled,
            role = Role.Button,
            onClick = clickWithHaptic
        )
        .alpha(if (enabled) 1f else 0.38f)
    when (uiMode) {
        BibiUiMode.Material -> Surface(
            modifier = actionModifier,
            shape = shape,
            color = containerColor,
            contentColor = contentColor
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = SettingsLayoutMetrics.ActionButtonInsideHorizontalPadding,
                        vertical = SettingsLayoutMetrics.ActionButtonInsideVerticalPadding
                    ),
                contentAlignment = Alignment.Center
            ) {
                MaterialText(
                    text = text,
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }

        BibiUiMode.Miuix -> Box(
            modifier = actionModifier.background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            MiuixText(
                text = text,
                modifier = Modifier.padding(
                    horizontal = SettingsLayoutMetrics.ActionButtonInsideHorizontalPadding,
                    vertical = SettingsLayoutMetrics.ActionButtonInsideVerticalPadding
                ),
                color = contentColor,
                style = MiuixTheme.textStyles.button,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

private enum class ProviderEditorStatusStyle {
    PASSED,
    FAILED,
    UNVALIDATED
}

@Composable
private fun ProviderEditorContextCard(
    uiMode: BibiUiMode,
    mode: AsrPluginEditorMode,
    loadedProviderId: String?,
    candidate: AsrPluginEditorCandidateInfo?,
    check: AsrPluginEditorCheck?,
    modifier: Modifier = Modifier
) {
    val title: String
    val meta: String?
    if (candidate != null) {
        title = candidate.displayName.resolveLocalizedText().ifBlank { candidate.providerId.value }
        meta = stringResource(
            R.string.asr_plugin_editor_context_candidate,
            candidate.providerId.value,
            candidate.version
        )
    } else {
        title = loadedProviderId ?: stringResource(R.string.asr_plugin_editor_title)
        meta = loadedProviderId?.let { providerId ->
            stringResource(
                R.string.asr_plugin_editor_context_file,
                stringResource(mode.contextLabelRes()),
                providerId
            )
        }
    }
    val statusText: String
    val statusStyle: ProviderEditorStatusStyle
    when (check) {
        is AsrPluginEditorCheck.Passed -> {
            statusText = stringResource(R.string.asr_plugin_editor_status_validated)
            statusStyle = ProviderEditorStatusStyle.PASSED
        }

        is AsrPluginEditorCheck.Failed -> {
            statusText = stringResource(R.string.asr_plugin_editor_status_failed)
            statusStyle = ProviderEditorStatusStyle.FAILED
        }

        null -> {
            statusText = stringResource(R.string.asr_plugin_editor_status_unvalidated)
            statusStyle = ProviderEditorStatusStyle.UNVALIDATED
        }
    }
    ProviderEditorCard(uiMode = uiMode, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    ProviderEditorContextTitle(
                        uiMode = uiMode,
                        text = title,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (meta != null) {
                        ProviderEditorSecondaryText(
                            uiMode = uiMode,
                            text = meta,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                ProviderEditorStatusBadge(
                    uiMode = uiMode,
                    text = statusText,
                    style = statusStyle
                )
            }
            val failed = check as? AsrPluginEditorCheck.Failed
            if (failed != null) {
                ProviderEditorErrorText(
                    uiMode = uiMode,
                    text = failed.message,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (check is AsrPluginEditorCheck.Passed && candidate?.trialSupported == false) {
                ProviderEditorSecondaryText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_editor_trial_unavailable),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun ProviderEditorStatusBadge(
    uiMode: BibiUiMode,
    text: String,
    style: ProviderEditorStatusStyle
) {
    val shape = RoundedCornerShape(50)
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> when (style) {
            ProviderEditorStatusStyle.PASSED -> MaterialTheme.colorScheme.primaryContainer
            ProviderEditorStatusStyle.FAILED -> MaterialTheme.colorScheme.errorContainer
            ProviderEditorStatusStyle.UNVALIDATED -> MaterialTheme.colorScheme.surfaceVariant
        }

        BibiUiMode.Miuix -> when (style) {
            ProviderEditorStatusStyle.PASSED -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
            ProviderEditorStatusStyle.FAILED -> MiuixTheme.colorScheme.error.copy(alpha = 0.14f)
            ProviderEditorStatusStyle.UNVALIDATED -> MiuixTheme.colorScheme.secondaryVariant
        }
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> when (style) {
            ProviderEditorStatusStyle.PASSED -> MaterialTheme.colorScheme.onPrimaryContainer
            ProviderEditorStatusStyle.FAILED -> MaterialTheme.colorScheme.onErrorContainer
            ProviderEditorStatusStyle.UNVALIDATED -> MaterialTheme.colorScheme.onSurfaceVariant
        }

        BibiUiMode.Miuix -> when (style) {
            ProviderEditorStatusStyle.PASSED -> MiuixTheme.colorScheme.primary
            ProviderEditorStatusStyle.FAILED -> MiuixTheme.colorScheme.error
            ProviderEditorStatusStyle.UNVALIDATED -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        }
    }
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor
    ) {
        when (uiMode) {
            BibiUiMode.Material -> MaterialText(
                text = text,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )

            BibiUiMode.Miuix -> MiuixText(
                text = text,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                color = contentColor,
                style = MiuixTheme.textStyles.footnote1,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ProviderEditorCard(
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SettingsLayoutMetrics.MaterialSectionShape),
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                SettingsLayoutMetrics.MaterialSectionElevation
            ),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            content()
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun ProviderEditorContextTitle(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialText(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MiuixTheme.textStyles.body1,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProviderEditorSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialText(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProviderEditorErrorText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialText(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.error,
            style = MiuixTheme.textStyles.footnote1
        )
    }
}

@Composable
private fun ProviderEditorLoading(
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(SettingsLayoutMetrics.PageContentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        when (uiMode) {
            BibiUiMode.Material -> CircularProgressIndicator()
            BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
        }
        val message = stringResource(R.string.asr_plugin_editor_loading)
        when (uiMode) {
            BibiUiMode.Material -> MaterialText(
                text = message,
                modifier = Modifier.padding(top = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )

            BibiUiMode.Miuix -> MiuixText(
                text = message,
                modifier = Modifier.padding(top = 12.dp),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2
            )
        }
    }
}

@Composable
private fun ProviderEditorLoadFailed(
    uiMode: BibiUiMode,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(SettingsLayoutMetrics.PageContentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        when (uiMode) {
            BibiUiMode.Material -> MaterialText(
                text = message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )

            BibiUiMode.Miuix -> MiuixText(
                text = message,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2
            )
        }
        SettingsActionButton(
            uiMode = uiMode,
            text = stringResource(R.string.asr_provider_manager_retry),
            onClick = onRetry,
            modifier = Modifier.padding(top = SettingsLayoutMetrics.ComponentSpacing)
        )
    }
}

@Composable
private fun pluginSyntaxPalette(keywordColor: Color, commentColor: Color): PluginSyntaxStyles {
    val dark = LocalBibiSettingsDark.current
    val stringColor = colorResource(
        if (dark) R.color.asr_plugin_syntax_string_dark else R.color.asr_plugin_syntax_string_light
    )
    val literalColor = colorResource(
        if (dark) R.color.asr_plugin_syntax_literal_dark else R.color.asr_plugin_syntax_literal_light
    )
    val propertyColor = colorResource(
        if (dark) R.color.asr_plugin_syntax_property_dark else R.color.asr_plugin_syntax_property_light
    )
    val functionColor = colorResource(
        if (dark) R.color.asr_plugin_syntax_function_dark else R.color.asr_plugin_syntax_function_light
    )
    return PluginSyntaxStyles(
        keyword = SpanStyle(color = keywordColor, fontWeight = FontWeight.Medium),
        literal = SpanStyle(color = literalColor),
        string = SpanStyle(color = stringColor),
        comment = SpanStyle(color = commentColor),
        property = SpanStyle(color = propertyColor),
        function = SpanStyle(color = functionColor),
        host = SpanStyle(color = functionColor, fontWeight = FontWeight.SemiBold)
    )
}

@Composable
private fun PluginCodeEditor(
    uiMode: BibiUiMode,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    errorLine: Int?,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val textColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurface
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurface
    }
    val gutterColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.78f)
    }
    val errorColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.error
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
    }
    val cursorColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.primary
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.primary
    }
    val commentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val highlightColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.error.copy(alpha = 0.14f)
    }

    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val gutterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.RIGHT
        }
    }

    val horizontalPadding = 14.dp
    val verticalPadding = 12.dp
    val gutterTrailingPadding = 6.dp
    val logicalLineCount = remember(value.text) {
        value.text.count { it == '\n' } + 1
    }
    val gutterDigits = logicalLineCount.toString().length
        .coerceIn(EDITOR_GUTTER_DIGITS_MIN, EDITOR_GUTTER_DIGITS_MAX)
    val gutterWidth = (10 + gutterDigits * 7).dp
    val errorRange = remember(value.text, errorLine) {
        errorLine?.let { line -> sourceLineRange(value.text, line) }
    }
    val source = value.text
    val syntaxPalette = pluginSyntaxPalette(cursorColor, commentColor)
    val syntax by produceState<Pair<String, List<AnnotatedString.Range<SpanStyle>>>?>(
        initialValue = null,
        source,
        syntaxPalette
    ) {
        this.value = source to withContext(Dispatchers.Default) {
            highlightPluginCode(source, syntaxPalette)
        }
    }
    val syntaxStyles = syntax?.takeIf { it.first == value.text }?.second.orEmpty()
    val visualTransformation = remember(value.text, syntaxStyles, errorRange, highlightColor) {
        if (syntaxStyles.isEmpty() && errorRange == null) {
            VisualTransformation.None
        } else {
            VisualTransformation { annotatedText ->
                val transformed = buildAnnotatedString {
                    append(annotatedText)
                    if (annotatedText.text == value.text) {
                        syntaxStyles.forEach { span -> addStyle(span.item, span.start, span.end) }
                        errorRange?.let { addStyle(SpanStyle(background = highlightColor), it.first, it.last + 1) }
                    }
                }
                TransformedText(transformed, OffsetMapping.Identity)
            }
        }
    }
    LaunchedEffect(errorLine, textLayout, value.text) {
        val layout = textLayout ?: return@LaunchedEffect
        val targetLine = errorLine ?: return@LaunchedEffect
        var logicalLine = 0
        for (lineIndex in 0 until layout.lineCount) {
            val lineStart = layout.getLineStart(lineIndex)
            val startsLogicalLine = lineIndex == 0 ||
                (lineStart > 0 && value.text.getOrNull(lineStart - 1) == '\n')
            if (startsLogicalLine) logicalLine += 1
            if (startsLogicalLine && logicalLine == targetLine) {
                val target = (layout.getLineTop(lineIndex).toInt() - viewportHeightPx / 3)
                    .coerceAtLeast(0)
                scrollState.animateScrollTo(target)
                break
            }
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { viewportHeightPx = it.height }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = gutterWidth + horizontalPadding,
                            end = horizontalPadding,
                            top = verticalPadding,
                            bottom = verticalPadding
                        ),
                    textStyle = TextStyle(
                        color = textColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                    visualTransformation = visualTransformation,
                    onTextLayout = { textLayout = it },
                    cursorBrush = SolidColor(cursorColor)
                )
                Canvas(modifier = Modifier.matchParentSize()) {
                    val layout = textLayout ?: return@Canvas
                    val topOffsetPx = with(density) { verticalPadding.toPx() }
                    val gutterWidthPx = with(density) { gutterWidth.toPx() }
                    val gutterTrailingPx = with(density) { gutterTrailingPadding.toPx() }
                    gutterPaint.textSize = with(density) { 11.sp.toPx() }
                    val visibleTop = scrollState.value.toFloat() - 32f
                    val visibleBottom = scrollState.value + viewportHeightPx + 32f
                    var logicalLine = 0
                    for (lineIndex in 0 until layout.lineCount) {
                        val lineStart = layout.getLineStart(lineIndex)
                        val startsLogicalLine = lineIndex == 0 ||
                            (lineStart > 0 && value.text.getOrNull(lineStart - 1) == '\n')
                        if (startsLogicalLine) logicalLine += 1
                        if (!startsLogicalLine) continue
                        val baseline = topOffsetPx + layout.getLineBaseline(lineIndex)
                        if (baseline < visibleTop || baseline > visibleBottom) continue
                        gutterPaint.color = if (logicalLine == errorLine) {
                            errorColor.toArgb()
                        } else {
                            gutterColor.toArgb()
                        }
                        drawContext.canvas.nativeCanvas.drawText(
                            logicalLine.toString(),
                            gutterWidthPx - gutterTrailingPx,
                            baseline,
                            gutterPaint
                        )
                    }
                }
            }
        }
    }
}

@StringRes
private fun AsrPluginEditorMode.contextLabelRes(): Int = when (this) {
    AsrPluginEditorMode.NEW_BATCH -> R.string.asr_plugin_editor_context_mode_batch
    AsrPluginEditorMode.NEW_STREAMING -> R.string.asr_plugin_editor_context_mode_streaming
    AsrPluginEditorMode.EDIT -> R.string.asr_plugin_editor_context_mode_edit
    AsrPluginEditorMode.CLONE -> R.string.asr_plugin_editor_context_mode_clone
}
