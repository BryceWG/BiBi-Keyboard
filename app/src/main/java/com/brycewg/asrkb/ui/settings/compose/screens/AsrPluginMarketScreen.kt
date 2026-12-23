// Compose plugin market screen: market sources, search/filter, install state, and source manager.
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import com.brycewg.asrkb.ui.AsrVendorTag
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsAlertDialog
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsDialogExitEffect
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.ProviderIconBadge
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFilterChip
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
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
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val MarketCardShape = RoundedCornerShape(22.dp)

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
            if (!state.isLoadingSources) {
                item("market_sources") {
                    MarketSourceBar(
                        uiMode = uiMode,
                        sources = state.enabledSources,
                        selectedSourceId = state.selectedSourceId,
                        catalogFromCache = state.catalogFromCache,
                        onSelectSource = viewModel::selectSource
                    )
                }
            }
            item("market_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = stringResource(R.string.asr_plugin_market_search_placeholder),
                        uiMode = uiMode
                    )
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
                    state.loadError?.let { error ->
                        item("market_refresh_error") {
                            MarketErrorCard(
                                uiMode = uiMode,
                                message = stringResource(error.messageRes()),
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
                                onInstall = { viewModel.installItem(card.item) }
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

    operationState.busy?.let { busy ->
        SettingsProgressDialog(
            state = SettingsProgressDialogState(
                message = stringResource(busy.messageRes())
            ),
            uiMode = uiMode,
            onDismiss = {}
        )
    }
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
    catalogFromCache: Boolean,
    onSelectSource: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
        if (catalogFromCache) {
            MarketSecondaryText(
                uiMode = uiMode,
                text = stringResource(R.string.asr_plugin_market_from_cache)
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

            BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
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
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (uiMode) {
            BibiUiMode.Material -> CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp
            )

            BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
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
    busyProviderId: com.brycewg.asrkb.asr.provider.ProviderId?,
    onInstall: () -> Unit
) {
    val context = LocalContext.current
    val item = card.item
    val name = item.name.resolveLocalizedText(context).ifBlank { item.id.value }
    val description = item.description?.resolveLocalizedText(context)?.trim()?.takeIf { it.isNotEmpty() }
    val actionLabelRes: Int
    val actionable: Boolean
    when (card.status) {
        PluginMarketCardStatus.INSTALL -> {
            actionLabelRes = R.string.asr_plugin_market_action_install
            actionable = true
        }

        PluginMarketCardStatus.UPDATE -> {
            actionLabelRes = R.string.asr_plugin_market_action_update
            actionable = true
        }

        PluginMarketCardStatus.INSTALLED -> {
            actionLabelRes = R.string.asr_plugin_market_action_installed
            actionable = false
        }

        PluginMarketCardStatus.REQUIRES_APP_UPDATE -> {
            actionLabelRes = R.string.asr_plugin_market_action_requires_app_update
            actionable = false
        }
    }
    val busyForItem = operationBusy != null && busyProviderId == item.id
    val actionEnabled = actionable && operationBusy == null
    MarketCardContainer(uiMode = uiMode) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                ProviderIconBadge(
                    uiMode = uiMode,
                    icon = item.icon,
                    isLocal = item.isLocal,
                    size = 44.dp
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MarketBodyText(
                        uiMode = uiMode,
                        text = name,
                        fontWeight = FontWeight.SemiBold
                    )
                    MarketSecondaryText(
                        uiMode = uiMode,
                        text = stringResource(
                            R.string.asr_plugin_market_meta,
                            item.version,
                            item.id.value
                        )
                    )
                    item.author?.takeIf { it.isNotBlank() }?.let { author ->
                        MarketSecondaryText(
                            uiMode = uiMode,
                            text = stringResource(R.string.asr_plugin_market_author, author)
                        )
                    }
                    if (description != null) {
                        MarketSecondaryText(
                            uiMode = uiMode,
                            text = description,
                            maxLines = 4
                        )
                    }
                    if (item.tags.isNotEmpty()) {
                        MarketTagRow(uiMode = uiMode, tags = item.tags)
                    }
                }
            }
            if (busyForItem) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = SettingsLayoutMetrics.ActionButtonMinHeight),
                    contentAlignment = Alignment.Center
                ) {
                    when (uiMode) {
                        BibiUiMode.Material -> CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp
                        )

                        BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
                    }
                }
            } else {
                SettingsActionButton(
                    uiMode = uiMode,
                    text = stringResource(actionLabelRes),
                    onClick = onInstall,
                    enabled = actionEnabled,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarketTagRow(uiMode: BibiUiMode, tags: List<String>) {
    val context = LocalContext.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        tags.forEach { tag ->
            MarketTagChip(uiMode = uiMode, text = marketTagLabel(context, tag))
        }
    }
}

private fun marketTagLabel(context: Context, tag: String): String {
    val vendorTag = when (tag.lowercase(Locale.ROOT)) {
        "online" -> AsrVendorTag.Online
        "local" -> AsrVendorTag.Local
        "recommended" -> AsrVendorTag.Recommended
        "streaming" -> AsrVendorTag.Streaming
        "non_streaming" -> AsrVendorTag.NonStreaming
        "pseudo_streaming" -> AsrVendorTag.PseudoStreaming
        "custom" -> AsrVendorTag.Custom
        "chinese_dialect" -> AsrVendorTag.ChineseDialect
        "russian" -> AsrVendorTag.Russian
        "accurate" -> AsrVendorTag.Accurate
        else -> null
    }
    return vendorTag?.let { context.getString(it.labelResId) } ?: tag
}

@Composable
private fun MarketTagChip(uiMode: BibiUiMode, text: String) {
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Box(
        modifier = Modifier
            .background(containerColor, RoundedCornerShape(percent = 50))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        when (uiMode) {
            BibiUiMode.Material -> Text(
                text = text,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            BibiUiMode.Miuix -> MiuixText(
                text = text,
                color = contentColor,
                style = MiuixTheme.textStyles.footnote1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MarketCardContainer(
    uiMode: BibiUiMode,
    content: @Composable () -> Unit
) {
    when (uiMode) {
        BibiUiMode.Material -> Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MarketCardShape,
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(
                SettingsLayoutMetrics.MaterialSectionElevation
            ),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            content()
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun MarketBodyText(
    uiMode: BibiUiMode,
    text: String,
    fontWeight: FontWeight = FontWeight.Normal
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = fontWeight,
            style = MaterialTheme.typography.bodyLarge
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = fontWeight,
            style = MiuixTheme.textStyles.body1
        )
    }
}

@Composable
private fun MarketSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    maxLines: Int = Int.MAX_VALUE
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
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
    LaunchedEffect(addTick) {
        if (addRequested) {
            sourceName = ""
            sourceUrl = ""
            addRequested = false
        }
    }
    val title = stringResource(R.string.asr_plugin_market_sources_title)
    val exit = rememberSettingsDialogExitController()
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
                                fontWeight = FontWeight.SemiBold
                            )
                            if (source.isBuiltIn) {
                                MarketTagChip(
                                    uiMode = uiMode,
                                    text = stringResource(R.string.asr_plugin_market_sources_builtin)
                                )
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
                                    onDelete(source.id)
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
                                    onDelete(source.id)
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
                placeholder = stringResource(R.string.asr_plugin_market_sources_url_placeholder),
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
                hasButtons = false,
                buttons = {}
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
        }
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
        status == PluginMarketCardStatus.INSTALL ||
            status == PluginMarketCardStatus.REQUIRES_APP_UPDATE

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
        item.tags.any { it.contains(needle, ignoreCase = true) }
}
