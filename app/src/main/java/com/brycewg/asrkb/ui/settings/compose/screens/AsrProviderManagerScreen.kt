/**
 * Compose ASR 供应商管理页：列表浏览、导入确认、导出、恢复内置与删除。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorRecommendations
import com.brycewg.asrkb.asr.plugin.PluginIconCache
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.parseProviderIdOrNull
import com.brycewg.asrkb.ui.AsrRecommendationLanguages
import com.brycewg.asrkb.ui.settings.compose.components.AsrRecommendationStar
import com.brycewg.asrkb.ui.settings.compose.components.ChoiceTags
import com.brycewg.asrkb.ui.settings.compose.components.ProviderIconBadge
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceGroup
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceItem
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheet
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFilterChip
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsNoticeDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsNoticeDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContainer
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContent
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionTitle
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.AsrPluginEditorMode
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.state.rememberAsrRecommendationLanguageState
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton
import top.yukonga.miuix.kmp.popup.OverlayDropdownPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val IMPORT_FILE_MIME_TYPES = arrayOf(
    "text/*",
    "application/javascript",
    "application/x-javascript",
    "application/octet-stream"
)

private sealed interface AsrProviderManagerConfirmAction {
    val item: AsrProviderManagerItem

    data class Restore(override val item: AsrProviderManagerItem) : AsrProviderManagerConfirmAction
    data class Delete(override val item: AsrProviderManagerItem) : AsrProviderManagerConfirmAction
}

private enum class ProviderManagerFilter {
    ALL,
    ONLINE,
    LOCAL,
    USER,
    ENABLED
}

@Composable
internal fun AsrProviderManagerScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    onOpenPluginMarket: () -> Unit,
    onOpenPluginEditor: (AsrPluginEditorMode, ProviderId?) -> Unit
) {
    val context = LocalContext.current
    val viewModel: AsrProviderManagerViewModel = viewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val operationState by viewModel.operationState.collectAsStateWithLifecycle()
    val registryRevision by AsrProviderRegistry.revision.collectAsStateWithLifecycle()
    val hapticTap = LocalSettingsHapticTap.current
    val listState = rememberLazyListState()
    val prefs = remember(context) { Prefs(context) }
    val languageState = rememberAsrRecommendationLanguageState(prefs)
    val recommendedVendors = AsrVendorRecommendations.forLanguage(
        AsrRecommendationLanguages.resolve(context, languageState.selectedTag)
    )

    var details by remember { mutableStateOf<AsrProviderManagerItem?>(null) }
    var importSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var showImportLink by rememberSaveable { mutableStateOf(false) }
    var createSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var clonePickerSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var pendingExportProviderId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmAction by remember { mutableStateOf<AsrProviderManagerConfirmAction?>(null) }
    var blockedDelete by remember { mutableStateOf<AsrProviderManagerDeleteBlock?>(null) }
    var activeFilter by rememberSaveable { mutableStateOf(ProviderManagerFilter.ALL) }
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(registryRevision, languageState.selectedTag) {
        viewModel.refresh()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSelectionState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.prepareInstallFromUri(uri)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/javascript")
    ) { uri: Uri? ->
        val providerId = pendingExportProviderId?.let(::parseProviderIdOrNull)
        pendingExportProviderId = null
        if (uri != null && providerId != null) {
            viewModel.exportPlugin(providerId, uri)
        }
    }

    fun controlsEnabled(): Boolean = !state.isLoading && operationState.busy == null

    fun cloneablePluginItems(): List<AsrProviderManagerItem> = (state.builtinOnline + state.userPlugins + state.localModels)
        .filter { it.isJsPlugin }

    fun openClonePicker(items: List<AsrProviderManagerItem>) {
        if (items.isEmpty()) return
        clonePickerSheet = SettingsChoiceSheetState(
            title = context.getString(R.string.asr_provider_manager_clone_pick_title),
            groups = listOf(
                SettingsChoiceGroup(
                    label = "",
                    items = items.mapIndexed { index, item ->
                        val name = item.displayName.resolveLocalizedText(context)
                            .ifBlank { item.providerId.value }
                        val label = if (name == item.providerId.value) {
                            name
                        } else {
                            "$name (${item.providerId.value})"
                        }
                        SettingsChoiceItem(
                            title = label,
                            originalIndex = index
                        )
                    }
                )
            ),
            selectedIndex = -1,
            onSelected = { index ->
                items.getOrNull(index)?.let { item ->
                    onOpenPluginEditor(AsrPluginEditorMode.CLONE, item.providerId)
                }
            }
        )
    }

    fun checkPluginUpdate(item: AsrProviderManagerItem) {
        viewModel.checkPluginUpdate(item.providerId)
    }

    fun openImportSheet() {
        if (!controlsEnabled()) return
        val items = listOf(
            SettingsChoiceItem(
                title = context.getString(R.string.asr_provider_manager_import_from_file),
                originalIndex = 0
            ),
            SettingsChoiceItem(
                title = context.getString(R.string.asr_provider_manager_import_from_clipboard),
                originalIndex = 1
            ),
            SettingsChoiceItem(
                title = context.getString(R.string.asr_provider_manager_import_from_link),
                originalIndex = 2
            )
        )
        importSheet = SettingsChoiceSheetState(
            title = context.getString(R.string.asr_provider_manager_import_title),
            groups = listOf(
                SettingsChoiceGroup(
                    label = "",
                    items = items
                )
            ),
            selectedIndex = -1,
            onSelected = { index ->
                when (index) {
                    0 -> importFileLauncher.launch(IMPORT_FILE_MIME_TYPES)
                    1 -> viewModel.prepareInstallFromClipboard()
                    2 -> showImportLink = true
                }
            }
        )
    }

    fun openCreateSheet() {
        if (!controlsEnabled()) return
        val cloneableItems = cloneablePluginItems()
        val items = buildList {
            add(
                SettingsChoiceItem(
                    title = context.getString(R.string.asr_provider_manager_new_batch_template),
                    originalIndex = 0
                )
            )
            add(
                SettingsChoiceItem(
                    title = context.getString(R.string.asr_provider_manager_new_streaming_template),
                    originalIndex = 1
                )
            )
            if (cloneableItems.isNotEmpty()) {
                add(
                    SettingsChoiceItem(
                        title = context.getString(R.string.asr_provider_manager_clone_existing),
                        originalIndex = 2
                    )
                )
            }
        }
        createSheet = SettingsChoiceSheetState(
            title = context.getString(R.string.asr_provider_manager_create_title),
            groups = listOf(
                SettingsChoiceGroup(
                    label = "",
                    items = items
                )
            ),
            selectedIndex = -1,
            onSelected = { index ->
                when (index) {
                    0 -> onOpenPluginEditor(AsrPluginEditorMode.NEW_BATCH, null)
                    1 -> onOpenPluginEditor(AsrPluginEditorMode.NEW_STREAMING, null)
                    2 -> openClonePicker(cloneableItems)
                }
            }
        )
    }

    fun requestExport(item: AsrProviderManagerItem) {
        if (!controlsEnabled()) return
        pendingExportProviderId = item.providerId.value
        exportLauncher.launch("${item.providerId.value}.bibi-asr.js")
    }

    fun requestDelete(item: AsrProviderManagerItem) {
        if (!controlsEnabled()) return
        val blocked = viewModel.deleteBlockReason(item.providerId)
        if (blocked != null) {
            blockedDelete = blocked
        } else {
            confirmAction = AsrProviderManagerConfirmAction.Delete(item)
        }
    }

    fun refreshIconCache(item: AsrProviderManagerItem) {
        coroutineScope.launch {
            PluginIconCache.refreshIcon(context, item.icon)
            Toast.makeText(
                context,
                R.string.asr_provider_manager_icon_cache_refreshed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.asr_provider_manager_title,
        onBack = onBack,
        centerMiuixTitle = true,
        actions = {
            val enabled = controlsEnabled()
            ProviderManagerToolbarAction(
                uiMode = uiMode,
                icon = Icons.Rounded.Download,
                label = stringResource(R.string.asr_provider_manager_import),
                enabled = enabled,
                onClick = ::openImportSheet
            )
            ProviderManagerToolbarAction(
                uiMode = uiMode,
                icon = Icons.Rounded.Add,
                label = stringResource(R.string.asr_provider_manager_new_or_clone),
                enabled = enabled,
                onClick = ::openCreateSheet
            )
            val canCheckUpdates = (state.builtinOnline + state.userPlugins + state.localModels).any {
                it.updateUrl != null
            }
            ProviderManagerToolbarAction(
                uiMode = uiMode,
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.asr_provider_manager_check_all_updates),
                enabled = enabled && canCheckUpdates,
                onClick = viewModel::checkAllUpdates
            )
        }
    ) { innerPadding, scrollModifier ->
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing),
            state = listState
        ) {
            when {
                state.isLoading -> item("loading") {
                    ProviderManagerLoading(uiMode = uiMode)
                }

                state.loadFailed -> item("load_failed") {
                    ProviderManagerLoadFailed(
                        uiMode = uiMode,
                        onRetry = viewModel::refresh
                    )
                }

                else -> {
                    val actionsEnabled = !state.isLoading && operationState.busy == null
                    val openEditor: (AsrPluginEditorMode, AsrProviderManagerItem) -> Unit = { mode, item ->
                        onOpenPluginEditor(mode, item.providerId)
                    }
                    val filter = activeFilter
                    val visibleBuiltin = when (filter) {
                        ProviderManagerFilter.ALL,
                        ProviderManagerFilter.ONLINE -> state.builtinOnline
                        ProviderManagerFilter.ENABLED -> state.builtinOnline.filter { it.providerId !in state.hiddenProviderIds }
                        ProviderManagerFilter.LOCAL,
                        ProviderManagerFilter.USER -> emptyList()
                    }
                    val visibleLocal = when (filter) {
                        ProviderManagerFilter.ALL,
                        ProviderManagerFilter.LOCAL -> state.localModels
                        ProviderManagerFilter.ENABLED -> state.localModels.filter { it.providerId !in state.hiddenProviderIds }
                        ProviderManagerFilter.ONLINE,
                        ProviderManagerFilter.USER -> emptyList()
                    }
                    val visibleUser = when (filter) {
                        ProviderManagerFilter.ALL,
                        ProviderManagerFilter.USER -> state.userPlugins
                        ProviderManagerFilter.ONLINE -> state.userPlugins.filter { !it.isLocal }
                        ProviderManagerFilter.LOCAL -> state.userPlugins.filter { it.isLocal }
                        ProviderManagerFilter.ENABLED -> state.userPlugins.filter { it.providerId !in state.hiddenProviderIds }
                    }
                    item("plugin_market_entry") {
                        ProviderManagerMarketEntry(
                            uiMode = uiMode,
                            onClick = onOpenPluginMarket
                        )
                    }
                    item("filters") {
                        ProviderManagerFilterRow(
                            uiMode = uiMode,
                            activeFilter = activeFilter,
                            onSelect = { activeFilter = it }
                        )
                    }
                    if (filter == ProviderManagerFilter.ALL ||
                        filter == ProviderManagerFilter.ONLINE ||
                        filter == ProviderManagerFilter.ENABLED
                    ) {
                        item("builtin_online") {
                            ProviderManagerGroupSection(
                                uiMode = uiMode,
                                listState = listState,
                                groupKey = "builtin_online",
                                recommendedVendors = recommendedVendors,
                                onDetails = { details = it },
                                onMove = viewModel::moveProvider,
                                titleRes = R.string.asr_provider_manager_group_builtin_online,
                                emptyRes = R.string.asr_provider_manager_empty_builtin_online,
                                items = visibleBuiltin,
                                hiddenProviderIds = state.hiddenProviderIds,
                                primaryProviderId = state.primaryProviderId,
                                backupAsrEnabled = state.backupAsrEnabled,
                                backupProviderId = state.backupProviderId,
                                actionsEnabled = actionsEnabled,
                                onEdit = { openEditor(AsrPluginEditorMode.EDIT, it) },
                                onClone = { openEditor(AsrPluginEditorMode.CLONE, it) },
                                onExport = ::requestExport,
                                onRestore = { confirmAction = AsrProviderManagerConfirmAction.Restore(it) },
                                onDelete = ::requestDelete,
                                onRefreshIcon = ::refreshIconCache,
                                onToggleHidden = { viewModel.toggleProviderHidden(it.providerId) }
                            )
                        }
                    }
                    if (filter == ProviderManagerFilter.ALL ||
                        filter == ProviderManagerFilter.LOCAL ||
                        filter == ProviderManagerFilter.ENABLED
                    ) {
                        item("local_models") {
                            ProviderManagerGroupSection(
                                uiMode = uiMode,
                                listState = listState,
                                groupKey = "local_models",
                                recommendedVendors = recommendedVendors,
                                onDetails = { details = it },
                                onMove = viewModel::moveProvider,
                                titleRes = R.string.asr_provider_manager_group_local_models,
                                emptyRes = R.string.asr_provider_manager_empty_local_models,
                                items = visibleLocal,
                                hiddenProviderIds = state.hiddenProviderIds,
                                primaryProviderId = state.primaryProviderId,
                                backupAsrEnabled = state.backupAsrEnabled,
                                backupProviderId = state.backupProviderId,
                                actionsEnabled = actionsEnabled,
                                onEdit = { openEditor(AsrPluginEditorMode.EDIT, it) },
                                onClone = { openEditor(AsrPluginEditorMode.CLONE, it) },
                                onExport = ::requestExport,
                                onRestore = { confirmAction = AsrProviderManagerConfirmAction.Restore(it) },
                                onDelete = ::requestDelete,
                                onRefreshIcon = ::refreshIconCache,
                                onToggleHidden = { viewModel.toggleProviderHidden(it.providerId) }
                            )
                        }
                    }
                    val showUserSection = when (filter) {
                        ProviderManagerFilter.ALL,
                        ProviderManagerFilter.USER,
                        ProviderManagerFilter.ENABLED -> true
                        ProviderManagerFilter.ONLINE,
                        ProviderManagerFilter.LOCAL -> visibleUser.isNotEmpty()
                    }
                    if (showUserSection) {
                        item("user_plugins") {
                            ProviderManagerGroupSection(
                                uiMode = uiMode,
                                listState = listState,
                                groupKey = "user_plugins",
                                recommendedVendors = recommendedVendors,
                                onDetails = { details = it },
                                onMove = viewModel::moveProvider,
                                titleRes = R.string.asr_provider_manager_group_user_plugins,
                                emptyRes = R.string.asr_provider_manager_empty_user_plugins,
                                items = visibleUser,
                                hiddenProviderIds = state.hiddenProviderIds,
                                primaryProviderId = state.primaryProviderId,
                                backupAsrEnabled = state.backupAsrEnabled,
                                backupProviderId = state.backupProviderId,
                                actionsEnabled = actionsEnabled,
                                onEdit = { openEditor(AsrPluginEditorMode.EDIT, it) },
                                onClone = { openEditor(AsrPluginEditorMode.CLONE, it) },
                                onExport = ::requestExport,
                                onRestore = { confirmAction = AsrProviderManagerConfirmAction.Restore(it) },
                                onDelete = ::requestDelete,
                                onRefreshIcon = ::refreshIconCache,
                                onToggleHidden = { viewModel.toggleProviderHidden(it.providerId) }
                            )
                        }
                    }
                }
            }
        }
    }

    SettingsChoiceSheet(
        state = importSheet,
        uiMode = uiMode,
        onDismiss = { importSheet = null }
    )

    if (showImportLink) {
        ProviderManagerLinkDialog(
            uiMode = uiMode,
            onDismiss = { showImportLink = false },
            onSubmit = viewModel::prepareInstallFromLink
        )
    }

    SettingsChoiceSheet(
        state = createSheet,
        uiMode = uiMode,
        onDismiss = { createSheet = null }
    )

    SettingsChoiceSheet(
        state = clonePickerSheet,
        uiMode = uiMode,
        onDismiss = { clonePickerSheet = null }
    )

    operationState.updateReport?.let { report ->
        ProviderManagerUpdateReport(
            uiMode = uiMode,
            report = report,
            onDismiss = viewModel::dismissUpdateReport,
            onSelect = { option ->
                viewModel.checkPluginUpdate(option.providerId)
            }
        )
    }

    details?.let { item ->
        ProviderManagerDetailsDialog(
            uiMode = uiMode,
            item = item,
            onDismiss = { details = null },
            onCheckUpdate = {
                details = null
                checkPluginUpdate(item)
            }
        )
    }

    operationState.pendingInstall?.let { pending ->
        ProviderManagerInstallConfirmDialog(
            uiMode = uiMode,
            pending = pending,
            onConfirm = viewModel::confirmPendingInstall,
            onCancel = viewModel::cancelPendingInstall
        )
    }

    operationState.pendingHideConfirmation?.let { pending ->
        ProviderManagerHideConfirmDialog(
            uiMode = uiMode,
            pending = pending,
            onConfirm = viewModel::confirmPendingHide,
            onCancel = viewModel::cancelPendingHide
        )
    }

    confirmAction?.let { action ->
        ProviderManagerConfirmDialog(
            uiMode = uiMode,
            action = action,
            onDismiss = { confirmAction = null },
            onConfirm = { deleteWeights, deleteConfig ->
                confirmAction = null
                when (action) {
                    is AsrProviderManagerConfirmAction.Restore ->
                        viewModel.restoreBuiltin(action.item.providerId)

                    is AsrProviderManagerConfirmAction.Delete ->
                        viewModel.deleteUserPlugin(
                            action.item.providerId,
                            deleteWeights,
                            deleteConfig
                        )
                }
            }
        )
    }

    blockedDelete?.let { reason ->
        SettingsMessageDialog(
            state = SettingsMessageDialogState(
                title = stringResource(R.string.asr_provider_manager_delete_blocked_title),
                message = stringResource(reason.messageRes()),
                confirmText = stringResource(android.R.string.ok)
            ),
            uiMode = uiMode,
            onDismiss = { blockedDelete = null }
        )
    }

    operationState.notice?.let { notice ->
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
            onDismiss = { viewModel.consumeNotice(notice.id) }
        )
    }

    val progressState = operationState.busy?.let { busy ->
        val checkingAll = busy == AsrProviderManagerBusyOperation.CHECKING_ALL_UPDATES
        SettingsProgressDialogState(
            message = stringResource(busy.messageRes()),
            cancelText = if (checkingAll) stringResource(R.string.btn_cancel) else null,
            onCancel = if (checkingAll) viewModel::cancelCheckAllUpdates else null
        )
    }
    SettingsProgressDialog(
        state = progressState,
        uiMode = uiMode,
        onDismiss = {}
    )
}

@Composable
private fun ProviderManagerUpdateReport(
    uiMode: BibiUiMode,
    report: AsrProviderUpdateReport,
    onDismiss: () -> Unit,
    onSelect: (AsrProviderUpdateOption) -> Unit
) {
    val title = stringResource(R.string.asr_provider_manager_check_all_updates)
    val failures = if (report.failedChecks > 0) {
        stringResource(R.string.asr_provider_manager_update_failed_count, report.failedChecks)
    } else {
        null
    }
    val messages = listOfNotNull(failures)
    if (report.options.isEmpty()) {
        SettingsMessageDialog(
            state = SettingsMessageDialogState(
                title = title,
                message = (listOf(stringResource(R.string.asr_provider_manager_no_available_updates)) + messages).joinToString("\n\n"),
                confirmText = stringResource(android.R.string.ok)
            ),
            uiMode = uiMode,
            onDismiss = onDismiss
        )
    } else {
        val items = report.options.mapIndexed { index, option ->
            val name = option.displayName.resolveLocalizedText().ifBlank { option.providerId.value }
            val versions = stringResource(R.string.asr_provider_manager_update_versions, option.installedVersion, option.version)
            val source = stringResource(R.string.asr_provider_manager_original_link, option.sourceHost)
            SettingsChoiceItem(title = "$name\n$versions\n$source", originalIndex = index)
        }
        SettingsChoiceSheet(
            state = SettingsChoiceSheetState(
                title = title,
                groups = listOf(SettingsChoiceGroup(messages.joinToString("\n"), items)),
                selectedIndex = -1,
                onSelected = { index -> onSelect(report.options[index]) },
                presentationKey = report
            ),
            uiMode = uiMode,
            onDismiss = onDismiss
        )
    }
}

@Composable
internal fun ProviderTopBarTextAction(
    uiMode: BibiUiMode,
    text: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> TextButton(
            onClick = onClick,
            enabled = enabled
        ) {
            Text(text = text)
        }

        BibiUiMode.Miuix -> MiuixTextButton(
            text = text,
            onClick = onClick,
            enabled = enabled
        )
    }
}

@Composable
internal fun ProviderManagerInstallConfirmDialog(
    uiMode: BibiUiMode,
    pending: AsrProviderManagerPendingInstall,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val name = pending.displayName.resolveLocalizedText().ifBlank { pending.providerId.value }
    val domains = if (pending.allowedDomains.isEmpty()) {
        stringResource(R.string.asr_provider_manager_install_domains_none)
    } else {
        pending.allowedDomains.sorted().joinToString(", ")
    }
    val savedEndpoint = stringResource(
        if (pending.allowUserConfiguredEndpointHost) {
            R.string.asr_provider_manager_install_endpoint_allowed
        } else {
            R.string.asr_provider_manager_install_endpoint_blocked
        }
    )
    val title = stringResource(
        if (pending.installedVersion == null) {
            R.string.asr_provider_manager_install_confirm_title
        } else {
            R.string.asr_provider_manager_update_confirm_title
        }
    )
    val version = if (pending.installedVersion == null) {
        stringResource(R.string.asr_provider_manager_install_confirm_version, pending.version)
    } else {
        stringResource(R.string.asr_provider_manager_update_versions, pending.installedVersion, pending.version)
    }
    val downloadSource = pending.downloadHost?.let {
        stringResource(R.string.asr_provider_manager_download_host, it)
    }
    val isOverwrite = pending.installedVersion != null
    val permissionChangeLines = buildList {
        if (isOverwrite) {
            val addedDomains = (pending.allowedDomains - pending.previousAllowedDomains).sorted()
            if (addedDomains.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_new_domains,
                        addedDomains.joinToString(", ")
                    )
                )
            }
            if (!pending.previousAllowUserConfiguredEndpointHost &&
                pending.allowUserConfiguredEndpointHost
            ) {
                add(stringResource(R.string.asr_provider_manager_permission_endpoint_newly_allowed))
            }
            val addedCredentials =
                (pending.credentialFieldKeys - pending.previousCredentialFieldKeys).sorted()
            if (addedCredentials.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_credentials_added,
                        addedCredentials.joinToString(", ")
                    )
                )
            }
            val removedCredentials =
                (pending.previousCredentialFieldKeys - pending.credentialFieldKeys).sorted()
            if (removedCredentials.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_credentials_removed,
                        removedCredentials.joinToString(", ")
                    )
                )
            }
        }
        val previousUpdateUrl = pending.previousUpdateUrl
        val declaredUpdateUrl = pending.declaredUpdateUrl
        if (declaredUpdateUrl != null) {
            if (previousUpdateUrl == null) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_update_source_declared,
                        declaredUpdateUrl.toString()
                    )
                )
            } else if (declaredUpdateUrl != previousUpdateUrl) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_update_source_changed,
                        previousUpdateUrl.toString(),
                        declaredUpdateUrl.toString()
                    )
                )
            }
        }
    }
    val paragraphs = buildList {
        add(stringResource(R.string.asr_provider_manager_install_confirm_name, name))
        add(stringResource(R.string.asr_provider_manager_install_confirm_id, pending.providerId.value))
        add(version)
        downloadSource?.let(::add)
        add(stringResource(R.string.asr_provider_manager_install_confirm_domains, domains))
        add(stringResource(R.string.asr_provider_manager_install_confirm_saved_endpoint, savedEndpoint))
        if (permissionChangeLines.isNotEmpty()) {
            add(stringResource(R.string.asr_provider_manager_permission_changes_title))
            addAll(permissionChangeLines)
        }
        add(stringResource(R.string.asr_provider_manager_install_confirm_warning))
    }
    val confirmText = stringResource(
        if (pending.installedVersion == null) {
            R.string.asr_provider_manager_install_confirm_action
        } else {
            R.string.asr_provider_manager_update_confirm_action
        }
    )
    val dismissText = stringResource(R.string.btn_cancel)
    val confirmState = rememberUpdatedState(onConfirm)
    val cancelState = rememberUpdatedState(onCancel)
    val dialogState = remember(pending, title, paragraphs, confirmText, dismissText) {
        SettingsNoticeDialogState(
            title = title,
            paragraphs = paragraphs,
            dontShowAgainText = null,
            confirmText = confirmText,
            dismissText = dismissText,
            onDontShowAgain = {},
            onConfirm = { confirmState.value() },
            onCancel = { cancelState.value() }
        )
    }
    SettingsNoticeDialog(
        state = dialogState,
        uiMode = uiMode,
        onDismiss = {}
    )
}

@Composable
private fun ProviderManagerDetailsDialog(
    uiMode: BibiUiMode,
    item: AsrProviderManagerItem,
    onDismiss: () -> Unit,
    onCheckUpdate: () -> Unit
) {
    val context = LocalContext.current
    val name = item.displayName.resolveLocalizedText().ifBlank { item.providerId.value }
    val source = stringResource(
        when (item.origin) {
            AsrProviderManagerOrigin.BUILTIN -> R.string.asr_provider_manager_source_builtin
            AsrProviderManagerOrigin.BUILTIN_USER_VERSION -> R.string.asr_provider_manager_source_user_version
            AsrProviderManagerOrigin.USER_INSTALLED -> R.string.asr_provider_manager_source_user_installed
        }
    )
    val version = stringResource(R.string.asr_provider_manager_install_confirm_version, item.version)
    val metaLines = buildList {
        add(source)
        add(version)
        item.author?.takeIf { it.isNotBlank() }?.let { author ->
            add(stringResource(R.string.asr_plugin_market_author, author))
        }
    }
    val footerLines = buildList {
        item.updateUrl?.host?.let { host ->
            add(stringResource(R.string.asr_provider_manager_original_link, host))
        }
        if (item.isJsPlugin) {
            val hosts = item.allowedDomains.sorted().joinToString(", ")
                .ifBlank { stringResource(R.string.asr_provider_manager_install_domains_none) }
            add(stringResource(R.string.asr_provider_manager_install_confirm_domains, hosts))
            val access = stringResource(
                if (item.allowUserConfiguredEndpointHost) {
                    R.string.asr_provider_manager_install_endpoint_allowed
                } else {
                    R.string.asr_provider_manager_install_endpoint_blocked
                }
            )
            add(stringResource(R.string.asr_provider_manager_install_confirm_saved_endpoint, access))
        }
    }
    val model = ProviderDetailsDialogModel(
        key = item.providerId,
        icon = item.icon,
        isLocal = item.isLocal,
        name = name,
        idText = stringResource(R.string.asr_plugin_market_details_id, item.providerId.value),
        metaLines = metaLines,
        description = item.description?.resolveLocalizedText()?.trim()?.takeIf { it.isNotEmpty() },
        tags = item.tags.toChoiceTags(context, includeRecommended = true),
        capabilities = capabilityChoiceTags(context, item.capabilities),
        showCapabilitiesSection = item.capabilities.isNotEmpty(),
        footerLines = footerLines
    )
    val actions = buildList {
        if (item.updateUrl != null) {
            add(
                SettingsDialogAction(
                    text = stringResource(android.R.string.ok),
                    onClick = {},
                    primary = false
                )
            )
            add(
                SettingsDialogAction(
                    text = stringResource(R.string.asr_provider_manager_check_update),
                    onClick = onCheckUpdate,
                    primary = true
                )
            )
        } else {
            add(
                SettingsDialogAction(
                    text = stringResource(android.R.string.ok),
                    onClick = {},
                    primary = true
                )
            )
        }
    }
    ProviderDetailsDialog(
        uiMode = uiMode,
        dialogTitle = stringResource(R.string.asr_plugin_market_details_title),
        model = model,
        actions = actions,
        onDismiss = onDismiss
    )
}

@Composable
private fun ProviderManagerHideConfirmDialog(
    uiMode: BibiUiMode,
    pending: AsrProviderManagerPendingHide,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val name = pending.displayName.resolveLocalizedText().ifBlank { pending.providerId.value }
    val title = stringResource(R.string.asr_provider_manager_hide_confirm_title)
    val message = stringResource(
        R.string.asr_provider_manager_hide_confirm_message,
        name,
        pending.providerId.value
    )
    val confirmText = stringResource(R.string.asr_provider_manager_hide_confirm_action)
    val dismissText = stringResource(R.string.btn_cancel)
    val confirmState = rememberUpdatedState(onConfirm)
    val cancelState = rememberUpdatedState(onCancel)
    val dialogState = remember(pending, title, message, confirmText, dismissText) {
        SettingsMessageDialogState(
            title = title,
            message = message,
            confirmText = confirmText,
            dismissText = dismissText,
            onDismissAction = { cancelState.value() },
            onConfirm = { confirmState.value() }
        )
    }
    SettingsMessageDialog(
        state = dialogState,
        uiMode = uiMode,
        onDismiss = onCancel
    )
}

@Composable
private fun ProviderManagerConfirmDialog(
    uiMode: BibiUiMode,
    action: AsrProviderManagerConfirmAction,
    onDismiss: () -> Unit,
    onConfirm: (deleteWeights: Boolean, deleteConfig: Boolean) -> Unit
) {
    val name = action.item.displayName.resolveLocalizedText().ifBlank { action.item.providerId.value }
    val title = stringResource(action.titleRes())
    val message = stringResource(action.messageRes(), name, action.item.providerId.value)
    val confirmText = stringResource(action.confirmActionRes())
    val dismissText = stringResource(R.string.btn_cancel)
    val deleteWeightsSizeMb = action.item.localModelSizeMb
        ?.takeIf {
            action is AsrProviderManagerConfirmAction.Delete &&
                action.item.isLocal &&
                action.item.localModelReady == true &&
                it > 0
        }
    val deleteWeightsText = deleteWeightsSizeMb?.let {
        stringResource(R.string.asr_provider_manager_delete_model_weights, it)
    }
    val deleteConfigText = if (action is AsrProviderManagerConfirmAction.Delete) {
        stringResource(R.string.asr_provider_manager_delete_clear_config)
    } else {
        null
    }
    val deleteConfigDescription = if (deleteConfigText != null) {
        stringResource(R.string.asr_provider_manager_delete_clear_config_desc)
    } else {
        null
    }
    val hasCheckboxes = deleteConfigText != null || deleteWeightsText != null
    val dismissState = rememberUpdatedState(onDismiss)
    val confirmState = rememberUpdatedState(onConfirm)
    val dialogState = remember(
        action,
        title,
        message,
        confirmText,
        dismissText,
        deleteConfigText,
        deleteConfigDescription,
        deleteWeightsText
    ) {
        SettingsMessageDialogState(
            title = title,
            message = message,
            confirmText = confirmText,
            dismissText = dismissText,
            onDismissAction = { dismissState.value() },
            onConfirm = if (!hasCheckboxes) {
                { confirmState.value(false, false) }
            } else {
                null
            },
            optionalCheckboxText = deleteConfigText,
            optionalCheckboxDescription = deleteConfigDescription,
            optionalSecondCheckboxText = deleteWeightsText,
            onConfirmWithCheckboxes = if (hasCheckboxes) {
                { deleteConfig, deleteWeights ->
                    confirmState.value(deleteWeights, deleteConfig)
                }
            } else {
                null
            }
        )
    }
    SettingsMessageDialog(
        state = dialogState,
        uiMode = uiMode,
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderManagerFilterRow(
    uiMode: BibiUiMode,
    activeFilter: ProviderManagerFilter,
    onSelect: (ProviderManagerFilter) -> Unit
) {
    val options = listOf(
        ProviderManagerFilter.ALL to R.string.asr_provider_manager_filter_all,
        ProviderManagerFilter.ONLINE to R.string.asr_provider_manager_filter_online,
        ProviderManagerFilter.LOCAL to R.string.asr_provider_manager_filter_local,
        ProviderManagerFilter.USER to R.string.asr_provider_manager_filter_user,
        ProviderManagerFilter.ENABLED to R.string.asr_provider_manager_filter_enabled
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (filter, labelRes) ->
            SettingsFilterChip(
                uiMode = uiMode,
                label = stringResource(labelRes),
                selected = activeFilter == filter,
                onClick = { onSelect(filter) }
            )
        }
    }
}

@StringRes
private fun AsrProviderManagerConfirmAction.titleRes(): Int = when (this) {
    is AsrProviderManagerConfirmAction.Restore -> R.string.asr_provider_manager_restore_confirm_title
    is AsrProviderManagerConfirmAction.Delete -> R.string.asr_provider_manager_delete_confirm_title
}

@StringRes
private fun AsrProviderManagerConfirmAction.messageRes(): Int = when (this) {
    is AsrProviderManagerConfirmAction.Restore -> R.string.asr_provider_manager_restore_confirm_message
    is AsrProviderManagerConfirmAction.Delete -> R.string.asr_provider_manager_delete_confirm_message
}

@StringRes
private fun AsrProviderManagerConfirmAction.confirmActionRes(): Int = when (this) {
    is AsrProviderManagerConfirmAction.Restore -> R.string.asr_provider_manager_restore_builtin
    is AsrProviderManagerConfirmAction.Delete -> R.string.asr_provider_manager_delete
}

@Composable
private fun ProviderManagerLoading(uiMode: BibiUiMode) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(SettingsLayoutMetrics.SectionSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (uiMode) {
            BibiUiMode.Material -> CircularProgressIndicator()
            BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
        }
        ProviderSecondaryText(
            uiMode = uiMode,
            text = stringResource(R.string.asr_provider_manager_loading)
        )
    }
}

@Composable
private fun ProviderManagerLoadFailed(
    uiMode: BibiUiMode,
    onRetry: () -> Unit
) {
    SettingsSectionContainer(uiMode = uiMode) {
        SettingsSectionContent(
            uiMode = uiMode,
            index = 0,
            count = 2,
            contentPadding = SettingsLayoutMetrics.PreferenceRowInsideMargin
        ) {
            ProviderBodyText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_provider_manager_load_failed)
            )
        }
        SettingsActionButtonRow(
            uiMode = uiMode,
            index = 1,
            count = 2
        ) {
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_provider_manager_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ProviderManagerMarketEntry(
    uiMode: BibiUiMode,
    onClick: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val title = stringResource(R.string.asr_provider_manager_plugin_market)
    val summary = stringResource(R.string.asr_provider_manager_plugin_market_summary)
    val click = {
        hapticTap()
        onClick()
    }
    val content: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (uiMode) {
                BibiUiMode.Material -> Icon(
                    imageVector = Icons.Rounded.Storefront,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MaterialTheme.colorScheme.primary
                )

                BibiUiMode.Miuix -> MiuixIcon(
                    imageVector = Icons.Rounded.Storefront,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MiuixTheme.colorScheme.primary
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                when (uiMode) {
                    BibiUiMode.Material -> Text(
                        text = title,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = title,
                        color = MiuixTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        style = MiuixTheme.textStyles.body1
                    )
                }
                when (uiMode) {
                    BibiUiMode.Material -> Text(
                        text = summary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = summary,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        style = MiuixTheme.textStyles.footnote1
                    )
                }
            }
            when (uiMode) {
                BibiUiMode.Material -> Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )

                BibiUiMode.Miuix -> MiuixIcon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
    when (uiMode) {
        BibiUiMode.Material -> Surface(
            onClick = click,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SettingsLayoutMetrics.MaterialSectionShape),
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                SettingsLayoutMetrics.MaterialSectionElevation
            ),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            content(Modifier)
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = Modifier.fillMaxWidth()) {
            content(Modifier.clickable(role = Role.Button, onClick = click))
        }
    }
}

@Composable
private fun ProviderManagerToolbarAction(
    uiMode: BibiUiMode,
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    when (uiMode) {
        BibiUiMode.Material -> IconButton(onClick = clickWithHaptic, enabled = enabled) {
            Icon(imageVector = icon, contentDescription = label)
        }
        BibiUiMode.Miuix -> MiuixIconButton(onClick = clickWithHaptic, enabled = enabled) {
            MiuixIcon(imageVector = icon, contentDescription = label)
        }
    }
}

@Composable
private fun ProviderManagerGroupSection(
    uiMode: BibiUiMode,
    listState: LazyListState,
    groupKey: String,
    recommendedVendors: Set<AsrVendor>,
    onDetails: (AsrProviderManagerItem) -> Unit,
    onMove: (ProviderId, Int) -> Boolean,
    @StringRes titleRes: Int,
    @StringRes emptyRes: Int,
    items: List<AsrProviderManagerItem>,
    hiddenProviderIds: Set<ProviderId>,
    primaryProviderId: ProviderId?,
    backupAsrEnabled: Boolean,
    backupProviderId: ProviderId?,
    actionsEnabled: Boolean,
    onEdit: (AsrProviderManagerItem) -> Unit,
    onClone: (AsrProviderManagerItem) -> Unit,
    onExport: (AsrProviderManagerItem) -> Unit,
    onRestore: (AsrProviderManagerItem) -> Unit,
    onDelete: (AsrProviderManagerItem) -> Unit,
    onRefreshIcon: (AsrProviderManagerItem) -> Unit,
    onToggleHidden: (AsrProviderManagerItem) -> Unit
) {
    val drag = remember(items) { ProviderManagerRowReorder() }
    val rowHeights = remember { mutableMapOf<ProviderId, Int>() }
    var headerHeight by remember { mutableIntStateOf(0) }
    val hapticTap = LocalSettingsHapticTap.current
    val edgeSize = with(LocalDensity.current) { 56.dp.toPx() }
    val moveUp = stringResource(R.string.floating_menu_move_up)
    val moveDown = stringResource(R.string.floating_menu_move_down)

    LaunchedEffect(drag, drag.fromIndex, edgeSize) {
        if (drag.fromIndex < 0) return@LaunchedEffect
        // Cancel any fling without replacing parent pointer modifiers during the active gesture.
        listState.scroll(MutatePriority.PreventUserInput) {
            var lastFrame = withFrameNanos { it }
            while (drag.fromIndex >= 0) {
                val frame = withFrameNanos { it }
                if (drag.fromIndex < 0) break
                val seconds = (frame - lastFrame).coerceAtMost(50_000_000L) / 1_000_000_000f
                lastFrame = frame
                val layout = listState.layoutInfo
                val group = layout.visibleItemsInfo.firstOrNull { it.key == groupKey } ?: break
                val delta = drag.edgeScrollDelta(
                    centerInList = group.offset + headerHeight + drag.center,
                    startEdge = layout.viewportStartOffset + edgeSize,
                    endEdge = layout.viewportEndOffset - edgeSize,
                    edgeSize = edgeSize,
                    seconds = seconds
                )
                if (delta != 0f) drag.dragBy(scrollBy(delta))
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.onSizeChanged { headerHeight = it.height }) {
            SettingsSectionTitle(text = stringResource(titleRes), uiMode = uiMode)
        }
        ProviderManagerGroupCard(uiMode = uiMode) {
            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = ProviderManagerRowHorizontalPadding,
                            vertical = ProviderManagerRowVerticalPadding
                        )
                ) {
                    ProviderSecondaryText(
                        uiMode = uiMode,
                        text = stringResource(emptyRes)
                    )
                }
            } else {
                items.forEachIndexed { index, item ->
                    val providerId = item.providerId
                    val dragging = drag.fromIndex == index
                    val rowColor = if (dragging) {
                        when (uiMode) {
                            BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceVariant
                            BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryContainer
                        }
                    } else {
                        Color.Transparent
                    }
                    val openDetails = { onDetails(item) }
                    val moveItem by rememberUpdatedState(onMove)
                    val currentHapticTap by rememberUpdatedState(hapticTap)
                    val reorder = if (actionsEnabled && items.size > 1) {
                        Modifier
                            .semantics {
                                customActions = buildList {
                                    if (index > 0) {
                                        add(CustomAccessibilityAction(moveUp) { moveItem(providerId, index - 1) })
                                    }
                                    if (index < items.lastIndex) {
                                        add(CustomAccessibilityAction(moveDown) { moveItem(providerId, index + 1) })
                                    }
                                }
                            }
                            .pointerInput(drag, index) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        currentHapticTap()
                                        drag.start(index, items.map { rowHeights.getValue(it.providerId) })
                                    },
                                    onDragEnd = {
                                        val targetIndex = drag.targetIndex
                                        drag.finish()
                                        if (targetIndex != index && moveItem(providerId, targetIndex)) {
                                            currentHapticTap()
                                        }
                                    },
                                    onDragCancel = { drag.finish() },
                                    onDrag = { _, amount -> drag.dragBy(amount.y) }
                                )
                            }
                    } else {
                        Modifier
                    }
                    Column(
                        modifier = Modifier
                            .onSizeChanged { rowHeights[providerId] = it.height }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer { translationY = drag.translationFor(index) }
                            .background(rowColor)
                    ) {
                        ProviderManagerRow(
                            uiMode = uiMode,
                            item = item,
                            isHidden = providerId in hiddenProviderIds,
                            isPrimary = providerId == primaryProviderId,
                            isEnabledBackup = backupAsrEnabled && providerId == backupProviderId,
                            isRecommended = isProviderRecommended(
                                providerId,
                                item.hasBuiltinBaseline || !item.isJsPlugin,
                                recommendedVendors
                            ),
                            actionsEnabled = actionsEnabled,
                            detailsModifier = reorder.clickable(
                                enabled = actionsEnabled,
                                role = Role.Button,
                                onClick = openDetails
                            ),
                            onEdit = { onEdit(item) },
                            onClone = { onClone(item) },
                            onExport = { onExport(item) },
                            onRestore = { onRestore(item) },
                            onDelete = { onDelete(item) },
                            onRefreshIcon = { onRefreshIcon(item) },
                            onToggleHidden = { onToggleHidden(item) }
                        )
                        if (index < items.lastIndex) {
                            ProviderManagerDivider(uiMode = uiMode)
                        }
                    }
                }
            }
        }
    }
}

private val ProviderManagerRowHorizontalPadding = 16.dp
private val ProviderManagerRowVerticalPadding = 12.dp

@Composable
private fun ProviderManagerGroupCard(
    uiMode: BibiUiMode,
    content: @Composable () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SettingsLayoutMetrics.MaterialSectionShape),
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                SettingsLayoutMetrics.MaterialSectionElevation
            ),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(content = { content() })
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = Modifier.fillMaxWidth()) {
            Column(content = { content() })
        }
    }
}

@Composable
private fun ProviderManagerDivider(uiMode: BibiUiMode) {
    val color = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.dividerLine
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ProviderManagerRowHorizontalPadding)
            .height(1.dp)
            .background(color)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderManagerRow(
    uiMode: BibiUiMode,
    item: AsrProviderManagerItem,
    isHidden: Boolean,
    isPrimary: Boolean,
    isEnabledBackup: Boolean,
    isRecommended: Boolean,
    actionsEnabled: Boolean,
    detailsModifier: Modifier,
    onEdit: () -> Unit,
    onClone: () -> Unit,
    onExport: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onRefreshIcon: () -> Unit,
    onToggleHidden: () -> Unit
) {
    val name = item.displayName.resolveLocalizedText().ifBlank { item.providerId.value }
    val visibilityDescription = stringResource(
        R.string.asr_provider_manager_show_in_picker,
        name
    )
    val canEdit = item.isJsPlugin
    val canClone = item.isJsPlugin
    val canExport = item.isJsPlugin
    val canRestore = item.origin == AsrProviderManagerOrigin.BUILTIN_USER_VERSION
    val canDelete = item.origin == AsrProviderManagerOrigin.USER_INSTALLED
    val canRefreshIcon = item.icon?.let { it.lightUrl != null || it.darkUrl != null } == true
    val hasActions = canEdit || canClone || canExport || canRestore || canDelete || canRefreshIcon
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = ProviderManagerRowHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .then(detailsModifier)
                .padding(
                    start = ProviderManagerRowHorizontalPadding,
                    top = ProviderManagerRowVerticalPadding,
                    bottom = ProviderManagerRowVerticalPadding
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderIconBadge(
                uiMode = uiMode,
                icon = item.icon,
                isLocal = item.isLocal
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProviderNameText(
                        uiMode = uiMode,
                        text = name
                    )
                    if (isRecommended) {
                        AsrRecommendationStar(uiMode)
                    }
                    if (isPrimary) {
                        ProviderManagerBadge(
                            uiMode = uiMode,
                            text = stringResource(R.string.asr_provider_manager_badge_primary),
                            style = ProviderManagerBadgeStyle.PRIMARY
                        )
                    }
                    if (isEnabledBackup) {
                        ProviderManagerBadge(
                            uiMode = uiMode,
                            text = stringResource(R.string.asr_provider_manager_badge_backup),
                            style = ProviderManagerBadgeStyle.BACKUP
                        )
                    }
                    if (item.origin == AsrProviderManagerOrigin.BUILTIN_USER_VERSION) {
                        ProviderManagerBadge(
                            uiMode = uiMode,
                            text = stringResource(R.string.asr_provider_manager_badge_user_version),
                            style = ProviderManagerBadgeStyle.NEUTRAL
                        )
                    }
                    if (item.isLocal && item.localSupported == false) {
                        ProviderManagerBadge(
                            uiMode = uiMode,
                            text = stringResource(R.string.asr_provider_manager_badge_update_app),
                            style = ProviderManagerBadgeStyle.NEUTRAL
                        )
                    }
                }
                if (item.tags.isNotEmpty()) {
                    ChoiceTags(item.tags.toChoiceTags(LocalContext.current))
                }
                ProviderRowSecondaryText(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_provider_manager_meta, item.version, item.providerId.value),
                    modifier = Modifier.fillMaxWidth()
                )
                if (item.isLocal) {
                    val localMeta = when {
                        item.localSupported == false ->
                            stringResource(R.string.error_local_sherpa_unsupported)
                        item.localModelReady == true && item.localModelSizeMb != null ->
                            stringResource(
                                R.string.asr_provider_manager_local_meta_downloaded,
                                item.localModelSizeMb
                            )
                        item.localModelReady == true ->
                            stringResource(R.string.local_model_status_ready)
                        else ->
                            stringResource(R.string.asr_provider_manager_local_meta_not_downloaded)
                    }
                    ProviderRowSecondaryText(
                        uiMode = uiMode,
                        text = localMeta,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        if (hasActions) {
            ProviderManagerRowActions(
                uiMode = uiMode,
                enabled = actionsEnabled,
                canEdit = canEdit,
                canClone = canClone,
                canExport = canExport,
                canRestore = canRestore,
                canDelete = canDelete,
                canRefreshIcon = canRefreshIcon,
                onEdit = onEdit,
                onClone = onClone,
                onExport = onExport,
                onRestore = onRestore,
                onDelete = onDelete,
                onRefreshIcon = onRefreshIcon
            )
        }
        ProviderVisibilitySwitch(
            uiMode = uiMode,
            checked = !isHidden,
            enabled = actionsEnabled,
            description = visibilityDescription,
            onCheckedChange = onToggleHidden
        )
    }
}

private enum class ProviderManagerBadgeStyle {
    PRIMARY,
    BACKUP,
    NEUTRAL
}

@Composable
private fun ProviderManagerBadge(
    uiMode: BibiUiMode,
    text: String,
    style: ProviderManagerBadgeStyle
) {
    val shape = RoundedCornerShape(50)
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> when (style) {
            ProviderManagerBadgeStyle.PRIMARY -> MaterialTheme.colorScheme.primaryContainer
            ProviderManagerBadgeStyle.BACKUP -> MaterialTheme.colorScheme.secondaryContainer
            ProviderManagerBadgeStyle.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
        }

        BibiUiMode.Miuix -> when (style) {
            ProviderManagerBadgeStyle.PRIMARY -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
            ProviderManagerBadgeStyle.BACKUP -> MiuixTheme.colorScheme.secondaryVariant
            ProviderManagerBadgeStyle.NEUTRAL -> MiuixTheme.colorScheme.secondaryVariant
        }
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> when (style) {
            ProviderManagerBadgeStyle.PRIMARY -> MaterialTheme.colorScheme.onPrimaryContainer
            ProviderManagerBadgeStyle.BACKUP -> MaterialTheme.colorScheme.onSecondaryContainer
            ProviderManagerBadgeStyle.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
        }

        BibiUiMode.Miuix -> when (style) {
            ProviderManagerBadgeStyle.PRIMARY -> MiuixTheme.colorScheme.primary
            ProviderManagerBadgeStyle.BACKUP -> MiuixTheme.colorScheme.onSurface
            ProviderManagerBadgeStyle.NEUTRAL -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        }
    }
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor
    ) {
        when (uiMode) {
            BibiUiMode.Material -> Text(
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
private fun ProviderVisibilitySwitch(
    uiMode: BibiUiMode,
    checked: Boolean,
    enabled: Boolean,
    description: String,
    onCheckedChange: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val handleChange: (Boolean) -> Unit = { next ->
        if (next != checked) {
            hapticTap()
            onCheckedChange()
        }
    }
    val modifier = Modifier.semantics { contentDescription = description }
    when (uiMode) {
        BibiUiMode.Material -> Switch(
            checked = checked,
            onCheckedChange = handleChange,
            enabled = enabled,
            modifier = modifier
        )

        BibiUiMode.Miuix -> MiuixSwitch(
            checked = checked,
            onCheckedChange = handleChange,
            enabled = enabled,
            modifier = modifier
        )
    }
}

@Composable
private fun ProviderManagerRowActions(
    uiMode: BibiUiMode,
    enabled: Boolean,
    canEdit: Boolean,
    canClone: Boolean,
    canExport: Boolean,
    canRestore: Boolean,
    canDelete: Boolean,
    canRefreshIcon: Boolean,
    onEdit: () -> Unit,
    onClone: () -> Unit,
    onExport: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onRefreshIcon: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val hapticTap = LocalSettingsHapticTap.current
    val moreLabel = stringResource(R.string.asr_provider_manager_more_actions)
    val editLabel = stringResource(R.string.asr_provider_manager_edit_script)
    val cloneLabel = stringResource(R.string.asr_provider_manager_clone_script)
    val exportLabel = stringResource(R.string.asr_provider_manager_export)
    val restoreLabel = stringResource(R.string.asr_provider_manager_restore_builtin)
    val deleteLabel = stringResource(R.string.asr_provider_manager_delete)
    val refreshIconLabel = stringResource(R.string.asr_provider_manager_refresh_icon_cache)
    val openMenu = {
        if (enabled) {
            hapticTap()
            expanded = true
        }
    }
    Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
        when (uiMode) {
            BibiUiMode.Material -> IconButton(
                onClick = openMenu,
                enabled = enabled
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = moreLabel
                )
            }

            BibiUiMode.Miuix -> MiuixIconButton(
                onClick = openMenu,
                enabled = enabled
            ) {
                MiuixIcon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = moreLabel
                )
            }
        }
        when (uiMode) {
            BibiUiMode.Material -> DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                if (canEdit) {
                    DropdownMenuItem(
                        text = { Text(editLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onEdit()
                        }
                    )
                }
                if (canClone) {
                    DropdownMenuItem(
                        text = { Text(cloneLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onClone()
                        }
                    )
                }
                if (canExport) {
                    DropdownMenuItem(
                        text = { Text(exportLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onExport()
                        }
                    )
                }
                if (canRefreshIcon) {
                    DropdownMenuItem(
                        text = { Text(refreshIconLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onRefreshIcon()
                        }
                    )
                }
                if (canRestore) {
                    DropdownMenuItem(
                        text = { Text(restoreLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onRestore()
                        }
                    )
                }
                if (canDelete) {
                    DropdownMenuItem(
                        text = { Text(deleteLabel) },
                        onClick = {
                            hapticTap()
                            expanded = false
                            onDelete()
                        }
                    )
                }
            }

            BibiUiMode.Miuix -> {
                val items = buildList {
                    if (canEdit) {
                        add(
                            DropdownItem(
                                text = editLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onEdit()
                                }
                            )
                        )
                    }
                    if (canClone) {
                        add(
                            DropdownItem(
                                text = cloneLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onClone()
                                }
                            )
                        )
                    }
                    if (canExport) {
                        add(
                            DropdownItem(
                                text = exportLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onExport()
                                }
                            )
                        )
                    }
                    if (canRefreshIcon) {
                        add(
                            DropdownItem(
                                text = refreshIconLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onRefreshIcon()
                                }
                            )
                        )
                    }
                    if (canRestore) {
                        add(
                            DropdownItem(
                                text = restoreLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onRestore()
                                }
                            )
                        )
                    }
                    if (canDelete) {
                        add(
                            DropdownItem(
                                text = deleteLabel,
                                selected = false,
                                onClick = {
                                    hapticTap()
                                    expanded = false
                                    onDelete()
                                }
                            )
                        )
                    }
                }
                val entry = DropdownEntry(items = items)
                OverlayDropdownPopup(
                    entry = entry,
                    show = expanded,
                    onDismiss = { expanded = false },
                    onDismissFinished = {},
                    maxHeight = null,
                    dropdownColors = DropdownDefaults.dropdownColors(),
                    renderInRootScaffold = true,
                    collapseOnSelection = true
                )
            }
        }
    }
}

@Composable
private fun ProviderNameText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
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
private fun ProviderBodyText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            style = MiuixTheme.textStyles.body2
        )
    }
}

@Composable
private fun ProviderSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.body2
        )
    }
}

@Composable
private fun ProviderRowSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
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
