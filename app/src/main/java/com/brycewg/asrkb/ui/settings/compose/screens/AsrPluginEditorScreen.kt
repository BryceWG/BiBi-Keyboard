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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.AsrPluginEditorMode
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalBibiSettingsDark
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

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

    val editorController = remember(requestId) { PluginCodeEditorController() }
    val findStatus by editorController.findStatus.collectAsStateWithLifecycle()
    var syncedLoadRevision by remember(requestId) { mutableLongStateOf(0L) }
    var trialSheetRequestId by remember(requestId) { mutableLongStateOf(0L) }
    var micPermissionDenied by remember(requestId) { mutableStateOf(false) }
    var wordWrap by rememberSaveable(requestId) { mutableStateOf(false) }
    var findBarVisible by rememberSaveable(requestId) { mutableStateOf(false) }
    var findQuery by rememberSaveable(requestId) { mutableStateOf("") }
    var findCaseSensitive by rememberSaveable(requestId) { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionDenied = !granted
        if (granted && trialSheetRequestId != 0L) viewModel.startTrialRecording()
    }

    DisposableEffect(viewModel, editorController) {
        onDispose {
            viewModel.onLeaveEditor(editorController.getSource())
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
            editorController.setSource(state.source)
        }
    }
    LaunchedEffect(state.check, state.loadRevision) {
        val failed = state.check as? AsrPluginEditorCheck.Failed ?: return@LaunchedEffect
        val line = failed.line ?: return@LaunchedEffect
        editorController.scrollToLine(line)
    }
    LaunchedEffect(findBarVisible, findQuery, findCaseSensitive) {
        if (findBarVisible && findQuery.isNotEmpty()) {
            editorController.updateSearch(
                query = findQuery,
                caseSensitive = findCaseSensitive,
                jumpToNearest = true
            )
        } else {
            editorController.clearSearch()
        }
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
        actions = {
            if (loaded) {
                ProviderEditorTopActions(
                    uiMode = uiMode,
                    findBarVisible = findBarVisible,
                    wordWrap = wordWrap,
                    onToggleFind = {
                        hapticTap()
                        val next = !findBarVisible
                        findBarVisible = next
                        if (!next) {
                            findQuery = ""
                            editorController.clearSearch()
                        }
                    },
                    onToggleWrap = {
                        hapticTap()
                        wordWrap = !wordWrap
                    }
                )
            }
        },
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
                onValidate = { viewModel.validateSource(editorController.getSource()) },
                onSave = { viewModel.requestSave(editorController.getSource()) }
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
                    .padding(top = 12.dp),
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
                    Column(modifier = Modifier.fillMaxSize()) {
                        AnimatedVisibility(
                            visible = findBarVisible,
                            enter = expandVertically(),
                            exit = shrinkVertically()
                        ) {
                            PluginEditorFindBar(
                                uiMode = uiMode,
                                query = findQuery,
                                caseSensitive = findCaseSensitive,
                                findStatus = findStatus,
                                onQueryChange = { findQuery = it },
                                onToggleCaseSensitive = {
                                    hapticTap()
                                    findCaseSensitive = !findCaseSensitive
                                },
                                onPrevious = {
                                    hapticTap()
                                    editorController.findPrevious()
                                },
                                onNext = {
                                    hapticTap()
                                    editorController.findNext()
                                },
                                onClose = {
                                    hapticTap()
                                    findBarVisible = false
                                    findQuery = ""
                                    editorController.clearSearch()
                                }
                            )
                        }
                        PluginCodeEditor(
                            uiMode = uiMode,
                            controller = editorController,
                            wordWrap = wordWrap,
                            errorLine = errorLine,
                            enabled = editorEnabled,
                            onUserTextChanged = viewModel::markSourceDirty,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }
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
        ProviderNoticeDialog(
            uiMode = uiMode,
            dialogKey = notice,
            title = title,
            message = message,
            confirmText = stringResource(android.R.string.ok),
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
private fun ProviderEditorTopActions(
    uiMode: BibiUiMode,
    findBarVisible: Boolean,
    wordWrap: Boolean,
    onToggleFind: () -> Unit,
    onToggleWrap: () -> Unit
) {
    val findLabel = stringResource(R.string.asr_plugin_editor_action_find)
    val wrapLabel = stringResource(
        if (wordWrap) {
            R.string.asr_plugin_editor_action_wrap_off
        } else {
            R.string.asr_plugin_editor_action_wrap_on
        }
    )
    when (uiMode) {
        BibiUiMode.Material -> {
            val activeTint = MaterialTheme.colorScheme.primary
            val normalTint = MaterialTheme.colorScheme.onSurfaceVariant
            IconButton(onClick = onToggleFind) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = findLabel,
                    tint = if (findBarVisible) activeTint else normalTint
                )
            }
            IconButton(onClick = onToggleWrap) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.WrapText,
                    contentDescription = wrapLabel,
                    tint = if (wordWrap) activeTint else normalTint
                )
            }
        }

        BibiUiMode.Miuix -> {
            val activeTint = MiuixTheme.colorScheme.primary
            val normalTint = MiuixTheme.colorScheme.onBackground
            MiuixIconButton(onClick = onToggleFind) {
                MiuixIcon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = findLabel,
                    tint = if (findBarVisible) activeTint else normalTint
                )
            }
            MiuixIconButton(onClick = onToggleWrap) {
                MiuixIcon(
                    imageVector = Icons.AutoMirrored.Rounded.WrapText,
                    contentDescription = wrapLabel,
                    tint = if (wordWrap) activeTint else normalTint
                )
            }
        }
    }
}

@Composable
private fun PluginEditorFindBar(
    uiMode: BibiUiMode,
    query: String,
    caseSensitive: Boolean,
    findStatus: PluginEditorFindStatus,
    onQueryChange: (String) -> Unit,
    onToggleCaseSensitive: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val textFieldState = rememberTextFieldState(initialText = query)
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(query) {
        if (textFieldState.text.toString() != query) {
            textFieldState.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            if (current != query) onQueryChange(current)
        }
    }
    val textColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurface
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurface
    }
    val hintColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val primaryColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.primary
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.primary
    }
    val inputBg = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
    }
    val dividerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.dividerLine
    }
    val hasMatches = findStatus.matchCount > 0
    val countText = when {
        query.isEmpty() -> ""
        hasMatches -> stringResource(
            R.string.asr_plugin_editor_find_match_count,
            (findStatus.currentIndex + 1).coerceIn(1, findStatus.matchCount),
            findStatus.matchCount
        )

        else -> stringResource(R.string.asr_plugin_editor_find_no_matches)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(inputBg)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    state = textFieldState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    textStyle = TextStyle(
                        color = textColor,
                        fontSize = 13.sp
                    ),
                    cursorBrush = SolidColor(primaryColor),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { onNext() },
                    decorator = { innerTextField ->
                        if (textFieldState.text.isEmpty()) {
                            val hint = stringResource(R.string.asr_plugin_editor_find_hint)
                            when (uiMode) {
                                BibiUiMode.Material -> MaterialText(
                                    text = hint,
                                    color = hintColor,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                BibiUiMode.Miuix -> MiuixText(
                                    text = hint,
                                    color = hintColor,
                                    style = MiuixTheme.textStyles.footnote1,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        innerTextField()
                    }
                )
            }
            if (countText.isNotEmpty()) {
                val errorColor = when (uiMode) {
                    BibiUiMode.Material -> MaterialTheme.colorScheme.error
                    BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
                }
                val countColor = if (hasMatches) hintColor else errorColor
                when (uiMode) {
                    BibiUiMode.Material -> MaterialText(
                        text = countText,
                        modifier = Modifier.padding(horizontal = 2.dp),
                        color = countColor,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = countText,
                        modifier = Modifier.padding(horizontal = 2.dp),
                        color = countColor,
                        style = MiuixTheme.textStyles.footnote1,
                        maxLines = 1
                    )
                }
            }
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (caseSensitive) primaryColor.copy(alpha = 0.16f) else inputBg)
                    .clickable(
                        role = Role.Switch,
                        onClickLabel = stringResource(R.string.asr_plugin_editor_find_case_sensitive),
                        onClick = onToggleCaseSensitive
                    )
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                val caseColor = if (caseSensitive) primaryColor else hintColor
                when (uiMode) {
                    BibiUiMode.Material -> MaterialText(
                        text = "Aa",
                        color = caseColor,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelMedium
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = "Aa",
                        color = caseColor,
                        fontWeight = FontWeight.SemiBold,
                        style = MiuixTheme.textStyles.footnote1
                    )
                }
            }
            FindBarIconAction(
                enabled = hasMatches,
                tint = if (hasMatches) textColor else hintColor.copy(alpha = 0.38f),
                contentDescription = stringResource(R.string.asr_plugin_editor_find_prev),
                onClick = onPrevious
            ) { tint, desc ->
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = desc,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
                )
            }
            FindBarIconAction(
                enabled = hasMatches,
                tint = if (hasMatches) textColor else hintColor.copy(alpha = 0.38f),
                contentDescription = stringResource(R.string.asr_plugin_editor_find_next),
                onClick = onNext
            ) { tint, desc ->
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = desc,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
                )
            }
            FindBarIconAction(
                enabled = true,
                tint = hintColor,
                contentDescription = stringResource(R.string.asr_plugin_editor_find_close),
                onClick = onClose
            ) { tint, desc ->
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = desc,
                    tint = tint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
    }
}

@Composable
private fun FindBarIconAction(
    enabled: Boolean,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
    icon: @Composable (Color, String) -> Unit
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        icon(tint, contentDescription)
    }
}

@Composable
private fun rememberPluginEditorColors(uiMode: BibiUiMode): PluginCodeEditorColors {
    val dark = LocalBibiSettingsDark.current
    val textColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurface
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurface
    }
    val cardBg = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceColorAtElevation(
            SettingsLayoutMetrics.MaterialSectionElevation
        )

        BibiUiMode.Miuix -> MiuixTheme.colorScheme.surfaceContainer
    }
    val gutterColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.78f)
    }
    val gutterDivider = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.dividerLine.copy(alpha = 0.75f)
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
    val errorLineBg = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.error.copy(alpha = 0.14f)
    }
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
    return PluginCodeEditorColors(
        text = textColor.toArgb(),
        gutterBackground = cardBg.toArgb(),
        gutterText = gutterColor.toArgb(),
        gutterDivider = gutterDivider.toArgb(),
        activeLineBg = textColor.copy(alpha = if (dark) 0.05f else 0.035f).toArgb(),
        errorLineBg = errorLineBg.toArgb(),
        errorGutterText = errorColor.toArgb(),
        searchMatchBg = cursorColor.copy(alpha = if (dark) 0.24f else 0.16f).toArgb(),
        searchCurrentMatchBg = cursorColor.copy(alpha = if (dark) 0.46f else 0.34f).toArgb(),
        cursor = cursorColor.toArgb(),
        selectionHighlight = cursorColor.copy(alpha = 0.28f).toArgb(),
        keyword = cursorColor.toArgb(),
        literal = literalColor.toArgb(),
        string = stringColor.toArgb(),
        comment = commentColor.toArgb(),
        property = propertyColor.toArgb(),
        function = functionColor.toArgb(),
        host = functionColor.toArgb()
    )
}

@Composable
private fun PluginCodeEditor(
    uiMode: BibiUiMode,
    controller: PluginCodeEditorController,
    wordWrap: Boolean,
    errorLine: Int?,
    enabled: Boolean,
    onUserTextChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val editorColors = rememberPluginEditorColors(uiMode)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PluginCodeEditText(context).apply {
                setOnUserTextChangedListener(onUserTextChanged)
                applyColors(editorColors)
                setWordWrap(wordWrap)
                setErrorLine(errorLine)
                isEnabled = enabled
                controller.bind(this)
            }
        },
        update = { view ->
            view.setOnUserTextChangedListener(onUserTextChanged)
            view.applyColors(editorColors)
            view.setWordWrap(wordWrap)
            view.setErrorLine(errorLine)
            view.isEnabled = enabled
            controller.bind(view)
        },
        onRelease = { view ->
            view.setOnUserTextChangedListener(null)
            controller.unbind(view)
        }
    )
}

@StringRes
private fun AsrPluginEditorMode.contextLabelRes(): Int = when (this) {
    AsrPluginEditorMode.NEW_BATCH -> R.string.asr_plugin_editor_context_mode_batch
    AsrPluginEditorMode.NEW_STREAMING -> R.string.asr_plugin_editor_context_mode_streaming
    AsrPluginEditorMode.EDIT -> R.string.asr_plugin_editor_context_mode_edit
    AsrPluginEditorMode.CLONE -> R.string.asr_plugin_editor_context_mode_clone
}
