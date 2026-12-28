// Compose plugin market screen: market sources, search/filter, install state, and source manager.
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.plugin.PluginMarketLoadError
import com.brycewg.asrkb.asr.plugin.PluginMarketSource
import com.brycewg.asrkb.asr.plugin.PluginMarketSourceError
import com.brycewg.asrkb.asr.plugin.formatPluginSourceLabel
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.ui.settings.compose.components.ChoiceTags
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsAlertDialog
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsDialogExitEffect
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.ProviderIconBadge
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceTag
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFilterChip
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSearchField
import com.brycewg.asrkb.ui.settings.compose.components.SettingsTextField
import com.brycewg.asrkb.ui.settings.compose.components.animateSettingsDialogExitAlpha
import com.brycewg.asrkb.ui.settings.compose.components.rememberSettingsDialogExitController
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator as MiuixInfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val MarketCardShape = RoundedCornerShape(22.dp)
private val MarketCompactButtonShape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner)
private val MarketCompactButtonMinHeight = 36.dp

private sealed interface MarketConfirmAction {
    val card: PluginMarketCardItem

    data class Delete(override val card: PluginMarketCardItem) : MarketConfirmAction
    data class Restore(override val card: PluginMarketCardItem) : MarketConfirmAction
}

private enum class MarketActionTone {
    PRIMARY,
    DANGER,
    SECONDARY,
    NEUTRAL
}

private data class MarketCardActionSpec(
    @param:StringRes val labelRes: Int,
    val tone: MarketActionTone,
    val enabled: Boolean
)

@Composable
internal fun AsrPluginMarketScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: AsrPluginMarketViewModel = viewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val operationState by viewModel.operationState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(PluginMarketFilter.ALL) }
    var showSourcesDialog by remember { mutableStateOf(false) }
    var previewProviderId by remember { mutableStateOf<ProviderId?>(null) }
    var confirmAction by remember { mutableStateOf<MarketConfirmAction?>(null) }
    var blockedDelete by remember { mutableStateOf<AsrProviderManagerDeleteBlock?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshInstalledState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(state.selectedSourceId) {
        previewProviderId = null
    }

    fun requestDelete(card: PluginMarketCardItem) {
        if (operationState.busy != null) return
        val blocked = viewModel.deleteBlockReason(card.item.id)
        if (blocked != null) {
            blockedDelete = blocked
        } else {
            confirmAction = MarketConfirmAction.Delete(card)
        }
    }

    fun handleCardAction(card: PluginMarketCardItem) {
        if (operationState.busy != null) return
        when (card.status) {
            PluginMarketCardStatus.INSTALL,
            PluginMarketCardStatus.UPDATE -> viewModel.installItem(card.item)

            PluginMarketCardStatus.INSTALLED -> when (card.installedState) {
                PluginMarketInstalledState.USER_PLUGIN -> requestDelete(card)
                PluginMarketInstalledState.USER_OVERRIDE_BUILTIN ->
                    confirmAction = MarketConfirmAction.Restore(card)

                PluginMarketInstalledState.BUILTIN,
                PluginMarketInstalledState.NOT_INSTALLED -> Unit
            }

            PluginMarketCardStatus.SOURCE_CONFLICT,
            PluginMarketCardStatus.REQUIRES_APP_UPDATE -> Unit
        }
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.asr_plugin_market_title,
        onBack = onBack,
        centerMiuixTitle = true,
        actions = {
            MarketToolbarAction(
                uiMode = uiMode,
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.asr_plugin_market_refresh),
                enabled = state.selectedSource != null &&
                    !state.isRefreshing &&
                    operationState.busy == null,
                onClick = viewModel::refreshCatalog
            )
            MarketToolbarAction(
                uiMode = uiMode,
                icon = Icons.Rounded.Tune,
                label = stringResource(R.string.asr_plugin_market_manage_sources),
                enabled = true,
                onClick = {
                    viewModel.clearSourceMutationError()
                    showSourcesDialog = true
                }
            )
        }
    ) { innerPadding, scrollModifier ->
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("market_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = stringResource(R.string.asr_plugin_market_search_placeholder),
                        uiMode = uiMode
                    )
                    if (!state.isLoadingSources && state.enabledSources.isNotEmpty()) {
                        MarketSourceBar(
                            uiMode = uiMode,
                            sources = state.enabledSources,
                            selectedSourceId = state.selectedSourceId,
                            onSelectSource = viewModel::selectSource
                        )
                    }
                    MarketFilterRow(
                        uiMode = uiMode,
                        activeFilter = activeFilter,
                        onSelect = { activeFilter = it }
                    )
                }
            }

            when {
                state.isLoadingSources ||
                    (state.isLoadingCatalog && state.catalog == null) -> item("market_loading") {
                    MarketLoading(uiMode = uiMode)
                }

                state.sources.isEmpty() || state.enabledSources.isEmpty() -> item("market_no_sources") {
                    MarketEmptyCard(
                        uiMode = uiMode,
                        title = stringResource(R.string.asr_plugin_market_no_enabled_sources),
                        message = stringResource(R.string.asr_plugin_market_no_enabled_sources_hint),
                        actionText = stringResource(R.string.asr_plugin_market_manage_sources),
                        onAction = {
                            viewModel.clearSourceMutationError()
                            showSourcesDialog = true
                        }
                    )
                }

                state.catalog == null && state.loadError != null -> item("market_error") {
                    MarketErrorCard(
                        uiMode = uiMode,
                        message = stringResource(state.loadError!!.messageRes()),
                        onRetry = viewModel::retryCatalog
                    )
                }

                else -> {
                    if (state.isRefreshing) {
                        item("market_refreshing") {
                            MarketRefreshing(uiMode = uiMode)
                        }
                    }
                    if (state.catalog != null && state.loadError != null) {
                        item("market_refresh_error") {
                            MarketOfflineHintCard(
                                uiMode = uiMode,
                                onRetry = viewModel::retryCatalog
                            )
                        }
                    }
                    val catalog = state.catalog
                    val visibleItems = state.items.filter { card ->
                        card.matchesFilter(activeFilter) && card.matchesQuery(context, searchQuery)
                    }
                    if (catalog == null || state.items.isEmpty()) {
                        item("market_empty") {
                            MarketEmptyCard(
                                uiMode = uiMode,
                                title = stringResource(R.string.asr_plugin_market_empty),
                                message = null
                            )
                        }
                    } else if (visibleItems.isEmpty()) {
                        item("market_no_matches") {
                            MarketEmptyCard(
                                uiMode = uiMode,
                                title = stringResource(R.string.asr_plugin_market_no_matches),
                                message = null
                            )
                        }
                    } else {
                        items(
                            count = visibleItems.size,
                            key = { index -> visibleItems[index].item.id.value }
                        ) { index ->
                            val card = visibleItems[index]
                            MarketPluginCard(
                                uiMode = uiMode,
                                card = card,
                                operationBusy = operationState.busy,
                                busyProviderId = operationState.busyProviderId,
                                onOpenDetails = { previewProviderId = card.item.id },
                                onAction = { handleCardAction(card) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSourcesDialog) {
        MarketSourcesDialog(
            uiMode = uiMode,
            sources = state.sources,
            mutationError = state.sourceMutationError,
            addTick = state.sourceAddTick,
            onAdd = viewModel::addSource,
            onDelete = viewModel::deleteSource,
            onSetEnabled = viewModel::setSourceEnabled,
            onClearError = viewModel::clearSourceMutationError,
            onDismiss = {
                viewModel.clearSourceMutationError()
                showSourcesDialog = false
            }
        )
    }

    val previewCard = previewProviderId?.let { id ->
        state.items.firstOrNull { it.item.id == id }
    }
    previewCard?.let { card ->
        MarketPluginPreviewDialog(
            uiMode = uiMode,
            card = card,
            operationBusy = operationState.busy,
            busyProviderId = operationState.busyProviderId,
            onDismiss = { previewProviderId = null },
            onAction = {
                previewProviderId = null
                handleCardAction(card)
            }
        )
    }

    confirmAction?.let { action ->
        MarketConfirmDialog(
            uiMode = uiMode,
            action = action,
            onDismiss = { confirmAction = null },
            onConfirm = { deleteWeights, deleteConfig ->
                confirmAction = null
                when (action) {
                    is MarketConfirmAction.Delete ->
                        viewModel.deleteUserPlugin(
                            action.card.item.id,
                            deleteWeights,
                            deleteConfig
                        )

                    is MarketConfirmAction.Restore ->
                        viewModel.restoreBuiltin(action.card.item.id)
                }
            }
        )
    }

    blockedDelete?.let { reason ->
        ProviderNoticeDialog(
            uiMode = uiMode,
            dialogKey = reason,
            title = stringResource(R.string.asr_plugin_market_delete_blocked_title),
            message = stringResource(reason.marketMessageRes()),
            confirmText = stringResource(android.R.string.ok),
            onDismiss = { blockedDelete = null }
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

    operationState.notice?.let { notice ->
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
            onDismiss = { viewModel.consumeNotice(notice.id) }
        )
    }

    val progressState = operationState.busy?.let { busy ->
        SettingsProgressDialogState(
            message = stringResource(busy.messageRes())
        )
    }
    SettingsProgressDialog(
        state = progressState,
        uiMode = uiMode,
        onDismiss = {}
    )
}

@Composable
private fun MarketToolbarAction(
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
private fun MarketSourceBar(
    uiMode: BibiUiMode,
    sources: List<PluginMarketSource>,
    selectedSourceId: String?,
    onSelectSource: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        sources.forEach { source ->
            SettingsFilterChip(
                uiMode = uiMode,
                label = source.name,
                selected = source.id == selectedSourceId,
                onClick = { onSelectSource(source.id) }
            )
        }
    }
}

@Composable
private fun MarketFilterRow(
    uiMode: BibiUiMode,
    activeFilter: PluginMarketFilter,
    onSelect: (PluginMarketFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PluginMarketFilter.entries.forEach { filter ->
            SettingsFilterChip(
                uiMode = uiMode,
                label = stringResource(filter.labelRes()),
                selected = filter == activeFilter,
                onClick = { onSelect(filter) }
            )
        }
    }
}

@StringRes
private fun PluginMarketFilter.labelRes(): Int = when (this) {
    PluginMarketFilter.ALL -> R.string.asr_plugin_market_filter_all
    PluginMarketFilter.ONLINE -> R.string.asr_plugin_market_filter_online
    PluginMarketFilter.LOCAL -> R.string.asr_plugin_market_filter_local
    PluginMarketFilter.NOT_INSTALLED -> R.string.asr_plugin_market_filter_not_installed
    PluginMarketFilter.UPDATABLE -> R.string.asr_plugin_market_filter_updatable
}

@StringRes
private fun PluginMarketLoadError.messageRes(): Int = when (this) {
    PluginMarketLoadError.NETWORK -> R.string.asr_plugin_market_error_network
    PluginMarketLoadError.TOO_LARGE -> R.string.asr_plugin_market_error_too_large
    PluginMarketLoadError.INVALID_INDEX -> R.string.asr_plugin_market_error_invalid_index
}

@StringRes
private fun PluginMarketSourceError.messageRes(): Int = when (this) {
    PluginMarketSourceError.INVALID_URL -> R.string.asr_plugin_market_sources_error_invalid_url
    PluginMarketSourceError.DUPLICATE_URL -> R.string.asr_plugin_market_sources_error_duplicate_url
    PluginMarketSourceError.INVALID_NAME -> R.string.asr_plugin_market_sources_error_invalid_name
    PluginMarketSourceError.BUILTIN_IMMUTABLE ->
        R.string.asr_plugin_market_sources_error_builtin_immutable
    PluginMarketSourceError.NOT_FOUND -> R.string.asr_plugin_market_sources_error_not_found
    PluginMarketSourceError.WRITE_FAILED -> R.string.asr_plugin_market_sources_error_write_failed
}

@Composable
private fun MarketLoading(uiMode: BibiUiMode) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when (uiMode) {
            BibiUiMode.Material -> CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.5.dp
            )

            BibiUiMode.Miuix -> MiuixInfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.primary,
                size = 24.dp
            )
        }
        MarketSecondaryText(
            uiMode = uiMode,
            text = stringResource(R.string.asr_plugin_market_loading)
        )
    }
}

@Composable
private fun MarketRefreshing(uiMode: BibiUiMode) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (uiMode) {
            BibiUiMode.Material -> CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp
            )

            BibiUiMode.Miuix -> MiuixInfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.primary,
                size = 16.dp
            )
        }
        MarketSecondaryText(
            uiMode = uiMode,
            text = stringResource(R.string.asr_plugin_market_refreshing)
        )
    }
}

@Composable
private fun MarketErrorCard(
    uiMode: BibiUiMode,
    message: String,
    onRetry: () -> Unit
) {
    MarketCardContainer(uiMode = uiMode) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MarketBodyText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_load_failed),
                fontWeight = FontWeight.SemiBold
            )
            MarketSecondaryText(uiMode = uiMode, text = message)
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MarketOfflineHintCard(
    uiMode: BibiUiMode,
    onRetry: () -> Unit
) {
    MarketCardContainer(uiMode = uiMode) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MarketSecondaryText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_refresh_failed_offline)
            )
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MarketEmptyCard(
    uiMode: BibiUiMode,
    title: String,
    message: String?,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    MarketCardContainer(uiMode = uiMode) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MarketBodyText(
                uiMode = uiMode,
                text = title,
                fontWeight = FontWeight.SemiBold
            )
            if (message != null) {
                MarketSecondaryText(uiMode = uiMode, text = message)
            }
            if (actionText != null && onAction != null) {
                SettingsActionButton(
                    uiMode = uiMode,
                    text = actionText,
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun MarketPluginCard(
    uiMode: BibiUiMode,
    card: PluginMarketCardItem,
    operationBusy: AsrPluginMarketBusy?,
    busyProviderId: ProviderId?,
    onOpenDetails: () -> Unit,
    onAction: () -> Unit
) {
    val context = LocalContext.current
    val hapticTap = LocalSettingsHapticTap.current
    val item = card.item
    val name = item.name.resolveLocalizedText(context).ifBlank { item.id.value }
    val description = item.description?.resolveLocalizedText(context)?.trim()?.takeIf { it.isNotEmpty() }
    val tags = rawVendorTagsToChoiceTags(context, item.tags)
    val versionText = if (card.status == PluginMarketCardStatus.UPDATE &&
        !card.installedVersion.isNullOrBlank()
    ) {
        stringResource(
            R.string.asr_plugin_market_version_update,
            card.installedVersion,
            item.version
        )
    } else {
        stringResource(R.string.asr_plugin_market_version_short, item.version)
    }
    val actionSpec = resolveMarketCardAction(card)
    val busyForItem = operationBusy != null && busyProviderId == item.id
    val actionEnabled = operationBusy == null && actionSpec.enabled
    MarketCardContainer(
        uiMode = uiMode,
        onClick = {
            hapticTap()
            onOpenDetails()
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderIconBadge(
                uiMode = uiMode,
                icon = item.icon,
                isLocal = item.isLocal,
                size = 40.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarketTitleText(
                        uiMode = uiMode,
                        text = name,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    MarketVersionText(uiMode = uiMode, text = versionText)
                }
                if (description != null) {
                    MarketSecondaryText(
                        uiMode = uiMode,
                        text = description,
                        maxLines = 2
                    )
                }
                if (tags.isNotEmpty()) {
                    ChoiceTags(
                        tags = tags,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (busyForItem) {
                MarketCardBusyPill(uiMode = uiMode)
            } else {
                MarketCompactActionButton(
                    uiMode = uiMode,
                    text = stringResource(actionSpec.labelRes),
                    enabled = actionEnabled,
                    tone = actionSpec.tone,
                    onClick = onAction
                )
            }
        }
    }
}

@Composable
private fun MarketCompactActionButton(
    uiMode: BibiUiMode,
    text: String,
    enabled: Boolean,
    tone: MarketActionTone,
    onClick: () -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val clickWithHaptic = {
        hapticTap()
        onClick()
    }
    val padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
    when (uiMode) {
        BibiUiMode.Material -> when {
            enabled && tone == MarketActionTone.PRIMARY -> Button(
                onClick = clickWithHaptic,
                enabled = true,
                modifier = Modifier.heightIn(min = MarketCompactButtonMinHeight),
                shape = MarketCompactButtonShape,
                contentPadding = padding
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            enabled && tone == MarketActionTone.DANGER -> FilledTonalButton(
                onClick = clickWithHaptic,
                enabled = true,
                modifier = Modifier.heightIn(min = MarketCompactButtonMinHeight),
                shape = MarketCompactButtonShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                contentPadding = padding
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            else -> FilledTonalButton(
                onClick = clickWithHaptic,
                enabled = enabled,
                modifier = Modifier.heightIn(min = MarketCompactButtonMinHeight),
                shape = MarketCompactButtonShape,
                contentPadding = padding
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        BibiUiMode.Miuix -> MiuixButton(
            onClick = clickWithHaptic,
            enabled = enabled,
            cornerRadius = SettingsLayoutMetrics.ActionButtonCorner,
            minHeight = MarketCompactButtonMinHeight,
            insideMargin = padding,
            colors = if (enabled && tone == MarketActionTone.PRIMARY) {
                MiuixButtonDefaults.buttonColorsPrimary()
            } else {
                MiuixButtonDefaults.buttonColors()
            }
        ) {
            MiuixText(
                text = text,
                color = if (enabled && tone == MarketActionTone.DANGER) {
                    MiuixTheme.colorScheme.error
                } else {
                    Color.Unspecified
                },
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MarketCardBusyPill(uiMode: BibiUiMode) {
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.primary
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.primary
    }
    Surface(
        shape = MarketCompactButtonShape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = MarketCompactButtonMinHeight)
                .widthIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            when (uiMode) {
                BibiUiMode.Material -> CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp
                )

                BibiUiMode.Miuix -> MiuixInfiniteProgressIndicator(
                    color = MiuixTheme.colorScheme.primary,
                    size = 16.dp
                )
            }
        }
    }
}

private fun resolveMarketCardAction(card: PluginMarketCardItem): MarketCardActionSpec = when (card.status) {
    PluginMarketCardStatus.INSTALL -> MarketCardActionSpec(
        labelRes = R.string.asr_plugin_market_action_install,
        tone = MarketActionTone.PRIMARY,
        enabled = true
    )

    PluginMarketCardStatus.UPDATE -> MarketCardActionSpec(
        labelRes = R.string.asr_plugin_market_action_update,
        tone = MarketActionTone.PRIMARY,
        enabled = true
    )

    PluginMarketCardStatus.SOURCE_CONFLICT -> MarketCardActionSpec(
        labelRes = R.string.asr_plugin_market_status_source_conflict,
        tone = MarketActionTone.NEUTRAL,
        enabled = false
    )

    PluginMarketCardStatus.REQUIRES_APP_UPDATE -> MarketCardActionSpec(
        labelRes = R.string.asr_plugin_market_action_requires_app_update,
        tone = MarketActionTone.NEUTRAL,
        enabled = false
    )

    PluginMarketCardStatus.INSTALLED -> when (card.installedState) {
        PluginMarketInstalledState.USER_PLUGIN -> MarketCardActionSpec(
            labelRes = R.string.asr_plugin_market_action_delete,
            tone = MarketActionTone.DANGER,
            enabled = true
        )

        PluginMarketInstalledState.USER_OVERRIDE_BUILTIN -> MarketCardActionSpec(
            labelRes = R.string.asr_plugin_market_action_restore,
            tone = MarketActionTone.SECONDARY,
            enabled = true
        )

        PluginMarketInstalledState.BUILTIN,
        PluginMarketInstalledState.NOT_INSTALLED -> MarketCardActionSpec(
            labelRes = R.string.asr_plugin_market_action_builtin,
            tone = MarketActionTone.NEUTRAL,
            enabled = false
        )
    }
}

@Composable
private fun MarketPluginPreviewDialog(
    uiMode: BibiUiMode,
    card: PluginMarketCardItem,
    operationBusy: AsrPluginMarketBusy?,
    busyProviderId: ProviderId?,
    onDismiss: () -> Unit,
    onAction: () -> Unit
) {
    val context = LocalContext.current
    val item = card.item
    val isSourceConflict = card.status == PluginMarketCardStatus.SOURCE_CONFLICT
    val actionSpec = resolveMarketCardAction(card)
    val actionText = stringResource(actionSpec.labelRes)
    val busyForItem = operationBusy != null && busyProviderId == item.id
    val actionEnabled = operationBusy == null && actionSpec.enabled && !busyForItem
    val metaLines = buildList {
        add(stringResource(R.string.asr_plugin_market_details_version_market, item.version))
        if (!card.installedVersion.isNullOrBlank()) {
            add(
                stringResource(
                    R.string.asr_plugin_market_details_version_installed,
                    card.installedVersion
                )
            )
        } else {
            add(stringResource(R.string.asr_plugin_market_details_version_not_installed))
        }
        item.author?.takeIf { it.isNotBlank() }?.let { author ->
            add(stringResource(R.string.asr_plugin_market_author, author))
        }
    }
    val footerLines = buildList {
        add(
            stringResource(
                R.string.asr_plugin_market_details_source,
                formatPluginSourceLabel(item.scriptUrl)
            )
        )
        add(stringResource(R.string.asr_plugin_market_details_sha256, item.sha256.take(12)))
        if (isSourceConflict) {
            val hintRes = if (card.installedState == PluginMarketInstalledState.BUILTIN ||
                card.installedState == PluginMarketInstalledState.USER_OVERRIDE_BUILTIN
            ) {
                R.string.asr_plugin_market_source_conflict_builtin_hint
            } else {
                R.string.asr_plugin_market_source_conflict_hint
            }
            add(stringResource(hintRes))
        }
    }
    val model = ProviderDetailsDialogModel(
        key = item.id,
        icon = item.icon,
        isLocal = item.isLocal,
        name = item.name.resolveLocalizedText(context).ifBlank { item.id.value },
        idText = stringResource(R.string.asr_plugin_market_details_id, item.id.value),
        metaLines = metaLines,
        description = item.description?.resolveLocalizedText(context)?.trim()?.takeIf { it.isNotEmpty() },
        releaseNotes = item.releaseNotes?.resolveLocalizedText(context)?.trim()?.takeIf { it.isNotEmpty() },
        tags = rawVendorTagsToChoiceTags(context, item.tags),
        capabilities = capabilityChoiceTagsFromStrings(context, item.capabilities),
        showCapabilitiesSection = true,
        footerLines = footerLines
    )
    val actions = if (isSourceConflict) {
        listOf(
            SettingsDialogAction(
                text = stringResource(android.R.string.ok),
                onClick = {},
                primary = true
            )
        )
    } else {
        listOf(
            SettingsDialogAction(
                text = actionText,
                onClick = onAction,
                enabled = actionEnabled,
                primary = actionSpec.tone == MarketActionTone.PRIMARY,
                destructive = actionSpec.tone == MarketActionTone.DANGER
            )
        )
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
private fun MarketConfirmDialog(
    uiMode: BibiUiMode,
    action: MarketConfirmAction,
    onDismiss: () -> Unit,
    onConfirm: (deleteWeights: Boolean, deleteConfig: Boolean) -> Unit
) {
    val context = LocalContext.current
    val card = action.card
    val name = card.item.name.resolveLocalizedText(context).ifBlank { card.item.id.value }
    val title = stringResource(action.titleRes())
    val message = stringResource(action.messageRes(), name, card.item.id.value)
    val confirmText = stringResource(action.confirmActionRes())
    val dismissText = stringResource(R.string.btn_cancel)
    val deleteWeightsText = if (action is MarketConfirmAction.Delete && card.item.isLocal) {
        val sizeMb = card.localModelSizeMb?.takeIf { it > 0 }
        if (sizeMb != null) {
            stringResource(R.string.asr_plugin_market_delete_weights, sizeMb)
        } else {
            stringResource(R.string.asr_plugin_market_delete_weights_no_size)
        }
    } else {
        null
    }
    val deleteConfigText = if (action is MarketConfirmAction.Delete) {
        stringResource(R.string.asr_plugin_market_delete_clear_config)
    } else {
        null
    }
    val deleteConfigDescription = if (deleteConfigText != null) {
        stringResource(R.string.asr_plugin_market_delete_clear_config_desc)
    } else {
        null
    }
    val checkboxes = buildList {
        if (deleteWeightsText != null) {
            add(ProviderConfirmCheckbox(text = deleteWeightsText))
        }
        if (deleteConfigText != null) {
            add(
                ProviderConfirmCheckbox(
                    text = deleteConfigText,
                    description = deleteConfigDescription
                )
            )
        }
    }
    val weightsIndex = if (deleteWeightsText != null) 0 else -1
    val configIndex = when {
        deleteConfigText == null -> -1
        deleteWeightsText != null -> 1
        else -> 0
    }
    val dismissState = rememberUpdatedState(onDismiss)
    val confirmState = rememberUpdatedState(onConfirm)
    ProviderActionConfirmDialog(
        uiMode = uiMode,
        dialogKey = action,
        title = title,
        message = message,
        confirmText = confirmText,
        dismissText = dismissText,
        checkboxes = checkboxes,
        destructive = action is MarketConfirmAction.Delete,
        onConfirm = { selected ->
            confirmState.value(
                weightsIndex >= 0 && selected.getOrElse(weightsIndex) { false },
                configIndex >= 0 && selected.getOrElse(configIndex) { false }
            )
        },
        onDismiss = { dismissState.value() }
    )
}

@StringRes
private fun MarketConfirmAction.titleRes(): Int = when (this) {
    is MarketConfirmAction.Delete -> R.string.asr_plugin_market_delete_confirm_title
    is MarketConfirmAction.Restore -> R.string.asr_plugin_market_restore_confirm_title
}

@StringRes
private fun MarketConfirmAction.messageRes(): Int = when (this) {
    is MarketConfirmAction.Delete -> R.string.asr_plugin_market_delete_confirm_message
    is MarketConfirmAction.Restore -> R.string.asr_plugin_market_restore_confirm_message
}

@StringRes
private fun MarketConfirmAction.confirmActionRes(): Int = when (this) {
    is MarketConfirmAction.Delete -> R.string.asr_plugin_market_action_delete
    is MarketConfirmAction.Restore -> R.string.asr_plugin_market_action_restore
}

@Composable
private fun MarketCardContainer(
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> if (onClick != null) {
            Surface(
                onClick = onClick,
                modifier = modifier.fillMaxWidth(),
                shape = MarketCardShape,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                    SettingsLayoutMetrics.MaterialSectionElevation
                ),
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                content()
            }
        } else {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = MarketCardShape,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                    SettingsLayoutMetrics.MaterialSectionElevation
                ),
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                content()
            }
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = modifier.fillMaxWidth()) {
            if (onClick != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onClick)
                ) {
                    content()
                }
            } else {
                content()
            }
        }
    }
}

@Composable
private fun MarketBodyText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = if (maxLines == Int.MAX_VALUE) {
        TextOverflow.Clip
    } else {
        TextOverflow.Ellipsis
    }
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = fontWeight,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = maxLines,
            overflow = overflow
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = fontWeight,
            style = MiuixTheme.textStyles.body1,
            maxLines = maxLines,
            overflow = overflow
        )
    }
}

@Composable
private fun MarketTitleText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MiuixTheme.textStyles.body1,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MarketVersionText(
    uiMode: BibiUiMode,
    text: String
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MarketSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) {
                TextOverflow.Clip
            } else {
                TextOverflow.Ellipsis
            }
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) {
                TextOverflow.Clip
            } else {
                TextOverflow.Ellipsis
            }
        )
    }
}

@Composable
private fun MarketSourcesDialog(
    uiMode: BibiUiMode,
    sources: List<PluginMarketSource>,
    mutationError: PluginMarketSourceError?,
    addTick: Long,
    onAdd: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val hapticTap = LocalSettingsHapticTap.current
    var sourceName by rememberSaveable { mutableStateOf("") }
    var sourceUrl by rememberSaveable { mutableStateOf("") }
    var addRequested by remember { mutableStateOf(false) }
    var pendingDeleteSource by remember { mutableStateOf<PluginMarketSource?>(null) }
    LaunchedEffect(addTick) {
        if (addRequested) {
            sourceName = ""
            sourceUrl = ""
            addRequested = false
        }
    }
    val title = stringResource(R.string.asr_plugin_market_sources_title)
    val exit = rememberSettingsDialogExitController()
    val builtinTag = remember(context) {
        SettingsChoiceTag(
            label = context.getString(R.string.asr_plugin_market_sources_builtin),
            bgColorResId = R.color.asr_tag_bg_accurate,
            textColorResId = R.color.asr_tag_fg_accurate
        )
    }
    val body: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = SettingsLayoutMetrics.DialogContentMaxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            sources.forEachIndexed { index, source ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MarketBodyText(
                                uiMode = uiMode,
                                text = source.name,
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2
                            )
                            if (source.isBuiltIn) {
                                ChoiceTags(tags = listOf(builtinTag))
                            }
                        }
                        MarketSecondaryText(
                            uiMode = uiMode,
                            text = source.url,
                            maxLines = 1
                        )
                    }
                    if (!source.isBuiltIn) {
                        val deleteLabel = stringResource(R.string.asr_plugin_market_sources_delete)
                        when (uiMode) {
                            BibiUiMode.Material -> IconButton(
                                onClick = {
                                    hapticTap()
                                    pendingDeleteSource = source
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = deleteLabel,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }

                            BibiUiMode.Miuix -> MiuixIconButton(
                                onClick = {
                                    hapticTap()
                                    pendingDeleteSource = source
                                }
                            ) {
                                MiuixIcon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = deleteLabel,
                                    tint = MiuixTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    MarketSwitch(
                        uiMode = uiMode,
                        checked = source.enabled,
                        onCheckedChange = { enabled ->
                            hapticTap()
                            onSetEnabled(source.id, enabled)
                        }
                    )
                }
                if (index < sources.lastIndex) {
                    MarketSourceDivider(uiMode = uiMode)
                }
            }
            MarketSourceDivider(uiMode = uiMode)
            MarketBodyText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_sources_add_title),
                fontWeight = FontWeight.SemiBold
            )
            SettingsTextField(
                uiMode = uiMode,
                value = sourceUrl,
                onValueChange = {
                    sourceUrl = it
                    if (mutationError != null) onClearError()
                },
                label = stringResource(R.string.asr_plugin_market_sources_url_label),
                modifier = Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Uri,
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(0.dp)
            )
            SettingsTextField(
                uiMode = uiMode,
                value = sourceName,
                onValueChange = {
                    sourceName = it
                    if (mutationError != null) onClearError()
                },
                label = stringResource(R.string.asr_plugin_market_sources_name_label),
                modifier = Modifier.fillMaxWidth(),
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(0.dp)
            )
            if (mutationError != null) {
                val errorColor = when (uiMode) {
                    BibiUiMode.Material -> MaterialTheme.colorScheme.error
                    BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
                }
                val errorText = context.getString(mutationError.messageRes())
                when (uiMode) {
                    BibiUiMode.Material -> Text(
                        text = errorText,
                        color = errorColor,
                        style = MaterialTheme.typography.bodySmall
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = errorText,
                        color = errorColor,
                        style = MiuixTheme.textStyles.footnote1
                    )
                }
            }
            SettingsActionButton(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_sources_add),
                enabled = sourceUrl.isNotBlank(),
                onClick = {
                    hapticTap()
                    onClearError()
                    addRequested = true
                    onAdd(sourceName, sourceUrl)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    val closeAction = SettingsDialogAction(
        text = stringResource(R.string.btn_close),
        onClick = { exit.dismiss(onDismiss) },
        primary = true
    )

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(exit.show, label = "MarketSourcesDialogAlpha")
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss(onDismiss) },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                maxWidth = 420.dp,
                text = { body(Modifier) },
                hasButtons = true,
                buttons = {
                    SettingsDialogActionRow(
                        uiMode = BibiUiMode.Material,
                        actions = listOf(closeAction)
                    )
                }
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
            body(
                Modifier.padding(horizontal = spacing)
            )
            Spacer(modifier = Modifier.height(SettingsLayoutMetrics.DialogContentBottomPadding))
            SettingsDialogActionRow(
                uiMode = BibiUiMode.Miuix,
                actions = listOf(closeAction),
                contentPadding = PaddingValues(horizontal = spacing)
            )
        }
    }

    pendingDeleteSource?.let { source ->
        ProviderActionConfirmDialog(
            uiMode = uiMode,
            dialogKey = source.id,
            title = stringResource(R.string.asr_plugin_market_sources_delete_confirm_title),
            message = stringResource(
                R.string.asr_plugin_market_sources_delete_confirm_message,
                source.name,
                source.url
            ),
            confirmText = stringResource(R.string.asr_plugin_market_sources_delete),
            dismissText = stringResource(R.string.btn_cancel),
            destructive = true,
            onConfirm = {
                pendingDeleteSource = null
                onDelete(source.id)
            },
            onDismiss = { pendingDeleteSource = null }
        )
    }
}

@Composable
private fun MarketSwitch(
    uiMode: BibiUiMode,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )

        BibiUiMode.Miuix -> MiuixSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun MarketSourceDivider(uiMode: BibiUiMode) {
    val color = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.dividerLine
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(color)
            .heightIn(min = 1.dp)
    )
}

private fun PluginMarketCardItem.matchesFilter(filter: PluginMarketFilter): Boolean = when (filter) {
    PluginMarketFilter.ALL -> true
    PluginMarketFilter.ONLINE -> !item.isLocal
    PluginMarketFilter.LOCAL -> item.isLocal
    PluginMarketFilter.NOT_INSTALLED ->
        installedState == PluginMarketInstalledState.NOT_INSTALLED

    PluginMarketFilter.UPDATABLE -> status == PluginMarketCardStatus.UPDATE
}

private fun PluginMarketCardItem.matchesQuery(context: Context, rawQuery: String): Boolean {
    val needle = rawQuery.trim()
    if (needle.isEmpty()) return true
    val name = item.name.resolveLocalizedText(context)
    return name.contains(needle, ignoreCase = true) ||
        item.name.default.contains(needle, ignoreCase = true) ||
        item.name.translations.values.any { it.contains(needle, ignoreCase = true) } ||
        item.description?.resolveLocalizedText(context)?.contains(needle, ignoreCase = true) == true ||
        item.author?.contains(needle, ignoreCase = true) == true ||
        item.id.value.contains(needle, ignoreCase = true) ||
        item.version.contains(needle, ignoreCase = true) ||
        item.tags.any { it.contains(needle, ignoreCase = true) } ||
        item.capabilities.any { it.contains(needle, ignoreCase = true) }
}
