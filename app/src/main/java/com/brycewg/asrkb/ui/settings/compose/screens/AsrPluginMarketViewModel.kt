// Background loader and installation state machine for the plugin market screen.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_API_VERSION
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.plugin.OFFICIAL_MARKET_ID
import com.brycewg.asrkb.asr.plugin.PluginDownloadTooLargeException
import com.brycewg.asrkb.asr.plugin.PluginInstallCandidate
import com.brycewg.asrkb.asr.plugin.PluginInstallOrigin
import com.brycewg.asrkb.asr.plugin.PluginMarketCatalog
import com.brycewg.asrkb.asr.plugin.PluginMarketItem
import com.brycewg.asrkb.asr.plugin.PluginMarketLoadError
import com.brycewg.asrkb.asr.plugin.PluginMarketLoadResult
import com.brycewg.asrkb.asr.plugin.PluginMarketRepository
import com.brycewg.asrkb.asr.plugin.PluginMarketSource
import com.brycewg.asrkb.asr.plugin.PluginMarketSourceError
import com.brycewg.asrkb.asr.plugin.PluginMarketSourceMutationResult
import com.brycewg.asrkb.asr.plugin.PluginScriptDownload
import com.brycewg.asrkb.asr.plugin.PluginScriptEntry
import com.brycewg.asrkb.asr.plugin.PluginScriptHashMismatchException
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryException
import com.brycewg.asrkb.asr.plugin.canonicalMarketSourceUrl
import com.brycewg.asrkb.asr.plugin.effectiveMarketSourceId
import com.brycewg.asrkb.asr.plugin.formatPluginSourceLabel
import com.brycewg.asrkb.asr.plugin.isNewerPluginVersion
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.localSherpaSpec
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.plugin.local.GenericLocalModelResolver
import com.brycewg.asrkb.plugin.local.LocalSherpaConfig
import com.brycewg.asrkb.plugin.local.SherpaCapabilityProbe
import com.brycewg.asrkb.plugin.local.localSherpaModelStatus
import com.brycewg.asrkb.store.Prefs
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

internal enum class PluginMarketCardStatus {
    INSTALL,
    UPDATE,
    INSTALLED,
    SOURCE_CONFLICT,
    REQUIRES_APP_UPDATE
}

internal enum class PluginMarketInstalledState {
    NOT_INSTALLED,
    USER_PLUGIN,
    USER_OVERRIDE_BUILTIN,
    BUILTIN
}

internal enum class PluginMarketFilter {
    ALL,
    ONLINE,
    LOCAL,
    NOT_INSTALLED,
    UPDATABLE
}

internal data class PluginMarketCardItem(
    val item: PluginMarketItem,
    val status: PluginMarketCardStatus,
    val installedVersion: String? = null,
    val installedState: PluginMarketInstalledState = PluginMarketInstalledState.NOT_INSTALLED,
    val localModelSizeMb: Int? = null
)

internal enum class AsrPluginMarketBusy {
    DOWNLOADING,
    VALIDATING,
    INSTALLING,
    DELETING,
    RESTORING
}

@StringRes
internal fun AsrPluginMarketBusy.messageRes(): Int = when (this) {
    AsrPluginMarketBusy.DOWNLOADING -> R.string.asr_provider_manager_downloading
    AsrPluginMarketBusy.VALIDATING -> R.string.asr_provider_manager_validating
    AsrPluginMarketBusy.INSTALLING -> R.string.asr_provider_manager_installing
    AsrPluginMarketBusy.DELETING -> R.string.asr_plugin_market_deleting
    AsrPluginMarketBusy.RESTORING -> R.string.asr_plugin_market_restoring
}

@StringRes
internal fun AsrProviderManagerDeleteBlock.marketMessageRes(): Int = when (this) {
    AsrProviderManagerDeleteBlock.PRIMARY -> R.string.asr_plugin_market_delete_blocked_primary
    AsrProviderManagerDeleteBlock.ENABLED_BACKUP -> R.string.asr_plugin_market_delete_blocked_backup
}

internal data class AsrPluginMarketNotice(
    val id: Long,
    @param:StringRes val titleRes: Int,
    @param:StringRes val messageRes: Int,
    val formatArgs: List<String> = emptyList()
)

internal data class AsrPluginMarketOperationState(
    val busy: AsrPluginMarketBusy? = null,
    val busyProviderId: ProviderId? = null,
    val pendingInstall: AsrProviderManagerPendingInstall? = null,
    val notice: AsrPluginMarketNotice? = null
)

internal data class AsrPluginMarketUiState(
    val isLoadingSources: Boolean = true,
    val sources: List<PluginMarketSource> = emptyList(),
    val selectedSourceId: String? = null,
    val catalog: PluginMarketCatalog? = null,
    val items: List<PluginMarketCardItem> = emptyList(),
    val isLoadingCatalog: Boolean = false,
    val isRefreshing: Boolean = false,
    val catalogFromCache: Boolean = false,
    val loadError: PluginMarketLoadError? = null,
    val sourceMutationError: PluginMarketSourceError? = null,
    val sourceAddTick: Long = 0L
) {
    val enabledSources: List<PluginMarketSource>
        get() = sources.filter { it.enabled }

    val selectedSource: PluginMarketSource?
        get() = selectedSourceId?.let { id -> sources.firstOrNull { it.id == id } }
}

private class MarketEntryMismatchException : Exception()

private data class PendingMarketInstall(
    val candidate: PluginInstallCandidate,
    val item: PluginMarketItem,
    val replacing: PluginScriptEntry?,
    val allowUpdateUrlChange: Boolean,
    val sourceIsOfficial: Boolean,
    val marketSourceId: String,
    val marketSourceUrl: HttpUrl?
)

private data class PluginMarketInstalledInfo(
    val version: String,
    val state: PluginMarketInstalledState,
    val localModelSizeMb: Int? = null,
    val ownerMarketId: String? = null
)

private data class LocalModelMeta(
    val sizeMb: Int? = null
)

private data class MarketDeleteOutcome(
    val deleted: Boolean,
    val deletedWeights: Boolean
)

internal class AsrPluginMarketViewModel(
    application: Application
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AsrPluginMarketUiState())
    val uiState: StateFlow<AsrPluginMarketUiState> = _uiState.asStateFlow()

    private val _operationState = MutableStateFlow(AsrPluginMarketOperationState())
    val operationState: StateFlow<AsrPluginMarketOperationState> = _operationState.asStateFlow()

    private val repository = PluginMarketRepository(application)
    private val pluginRepository by lazy { PluginScriptRepository(application) }

    private var loadCatalogJob: Job? = null
    private var pendingCandidate: PendingMarketInstall? = null
    private var noticeSequence = 0L

    init {
        loadInitialSources()
    }

    fun refreshCatalog() {
        if (_uiState.value.isRefreshing || _operationState.value.busy != null) return
        val source = _uiState.value.selectedSource ?: return
        if (!source.enabled) return
        startCatalogLoad(source, forceRefresh = true)
    }

    fun retryCatalog() {
        if (_operationState.value.busy != null) return
        val source = _uiState.value.selectedSource ?: return
        if (!source.enabled) return
        startCatalogLoad(source, forceRefresh = true)
    }

    fun selectSource(sourceId: String) {
        val state = _uiState.value
        if (state.selectedSourceId == sourceId) return
        val source = state.sources.firstOrNull { it.id == sourceId && it.enabled } ?: return
        startCatalogLoad(source, forceRefresh = false)
    }

    fun refreshInstalledState() {
        if (_uiState.value.items.isEmpty()) return
        viewModelScope.launch {
            reloadCardsForCurrentCatalog()
        }
    }

    fun deleteBlockReason(providerId: ProviderId): AsrProviderManagerDeleteBlock? = providerDeleteBlockReason(Prefs(getApplication()), providerId)

    fun addSource(name: String, url: String) {
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { repository.addSource(name, url) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to add market source", error)
                PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
            }
            when (result) {
                is PluginMarketSourceMutationResult.Failure -> {
                    _uiState.update { it.copy(sourceMutationError = result.error) }
                }

                is PluginMarketSourceMutationResult.Success -> {
                    val added = result.addedSourceId?.let { id ->
                        result.sources.firstOrNull { it.id == id && it.enabled }
                    }
                    _uiState.update {
                        it.copy(
                            sources = result.sources,
                            sourceMutationError = null,
                            sourceAddTick = it.sourceAddTick + 1
                        )
                    }
                    val current = _uiState.value.selectedSource
                    val target = added ?: current ?: result.sources.firstOrNull { it.enabled }
                    if (target != null) {
                        val currentId = _uiState.value.selectedSourceId
                        if (currentId != target.id || _uiState.value.catalog == null) {
                            startCatalogLoad(target, forceRefresh = false)
                        }
                    } else {
                        clearCatalogState()
                    }
                }
            }
        }
    }

    fun deleteSource(sourceId: String) {
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { repository.deleteSource(sourceId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to delete market source", error)
                PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
            }
            when (result) {
                is PluginMarketSourceMutationResult.Failure -> {
                    _uiState.update { it.copy(sourceMutationError = result.error) }
                }

                is PluginMarketSourceMutationResult.Success -> {
                    val wasSelected = _uiState.value.selectedSourceId == sourceId
                    _uiState.update {
                        it.copy(sources = result.sources, sourceMutationError = null)
                    }
                    if (!wasSelected) return@launch
                    val next = result.sources.firstOrNull { it.enabled }
                    if (next != null) {
                        startCatalogLoad(next, forceRefresh = false)
                    } else {
                        clearCatalogState()
                    }
                }
            }
        }
    }

    fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { repository.setSourceEnabled(sourceId, enabled) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to update market source", error)
                PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
            }
            when (result) {
                is PluginMarketSourceMutationResult.Failure -> {
                    _uiState.update { it.copy(sourceMutationError = result.error) }
                }

                is PluginMarketSourceMutationResult.Success -> {
                    _uiState.update {
                        it.copy(sources = result.sources, sourceMutationError = null)
                    }
                    val current = _uiState.value.selectedSource?.takeIf { it.enabled }
                    if (current != null) return@launch
                    val next = result.sources.firstOrNull { it.enabled }
                    if (next != null) {
                        startCatalogLoad(next, forceRefresh = false)
                    } else {
                        clearCatalogState()
                    }
                }
            }
        }
    }

    fun clearSourceMutationError() {
        _uiState.update { state ->
            if (state.sourceMutationError == null) state else state.copy(sourceMutationError = null)
        }
    }

    fun installItem(item: PluginMarketItem) {
        val state = _uiState.value
        val card = state.items.firstOrNull { it.item.id == item.id } ?: return
        if (card.status != PluginMarketCardStatus.INSTALL &&
            card.status != PluginMarketCardStatus.UPDATE
        ) {
            return
        }
        val selectedSource = state.selectedSource ?: return
        val sourceIsOfficial = selectedSource.isBuiltIn && selectedSource.id == OFFICIAL_MARKET_ID
        val marketSourceUrl = canonicalMarketSourceUrl(selectedSource.url)
        viewModelScope.launch {
            val installedBeforeDownload = try {
                withContext(Dispatchers.IO) { pluginRepository.findPlugin(item.id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to inspect installed plugin before market download", error)
                return@launch
            }
            if (installedBeforeDownload != null &&
                installedBeforeDownload.effectiveMarketSourceId() != selectedSource.id
            ) {
                return@launch
            }
            if (!startOperation(AsrPluginMarketBusy.DOWNLOADING, item.id)) return@launch
            val scriptSource = try {
                PluginScriptDownload.readVerified(getApplication(), item.scriptUrl, item.sha256)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: PluginDownloadTooLargeException) {
                finishOperationFailure(R.string.asr_provider_manager_source_too_large)
                return@launch
            } catch (_: PluginScriptHashMismatchException) {
                finishOperationFailure(R.string.asr_plugin_market_error_hash_mismatch)
                return@launch
            } catch (error: IOException) {
                Log.w(TAG, "Market plugin download failed (${error.javaClass.simpleName})")
                finishOperationFailure(R.string.asr_plugin_market_error_download_failed)
                return@launch
            } catch (error: Exception) {
                Log.w(TAG, "Market plugin download failed", error)
                finishOperationFailure(R.string.asr_plugin_market_error_download_failed)
                return@launch
            }
            _operationState.update { state ->
                if (state.busy == AsrPluginMarketBusy.DOWNLOADING) {
                    state.copy(busy = AsrPluginMarketBusy.VALIDATING)
                } else {
                    state
                }
            }
            val prepared = try {
                withContext(Dispatchers.IO) {
                    val candidate = pluginRepository.prepareInstallCandidate(scriptSource)
                    if (candidate.providerId != item.id || candidate.version != item.version) {
                        throw MarketEntryMismatchException()
                    }
                    val installed = pluginRepository.findPlugin(candidate.providerId)
                    candidate to installed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MarketEntryMismatchException) {
                finishOperationFailure(R.string.asr_plugin_market_error_provider_mismatch)
                return@launch
            } catch (error: AsrPluginManifestException) {
                Log.w(TAG, "Market plugin manifest validation failed (${error.code})")
                finishOperationFailure(R.string.asr_provider_manager_install_validation_failed)
                return@launch
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Market plugin policy validation failed (${error.code})")
                finishOperationFailure(PluginInstallErrorUiMapper.validationMessageRes(error.code))
                return@launch
            } catch (error: Exception) {
                Log.w(TAG, "Market plugin validation failed", error)
                finishOperationFailure(R.string.asr_provider_manager_install_validation_failed)
                return@launch
            }
            val (candidate, installed) = prepared
            if (installed != null && !isNewerPluginVersion(candidate.version, installed.version)) {
                reloadCardsForCurrentCatalog()
                finishOperationSuccess(
                    titleRes = R.string.asr_provider_manager_check_update,
                    messageRes = R.string.asr_provider_manager_no_update
                )
                return@launch
            }
            val pending = candidate.toProviderManagerPendingInstall(
                downloadHost = formatPluginSourceLabel(item.scriptUrl),
                installed = installed,
                fallbackIcon = item.icon
            )
            pendingCandidate = PendingMarketInstall(
                candidate = candidate,
                item = item,
                replacing = installed,
                allowUpdateUrlChange = pending.hasUpdateUrlChange,
                sourceIsOfficial = sourceIsOfficial,
                marketSourceId = selectedSource.id,
                marketSourceUrl = marketSourceUrl
            )
            _operationState.update {
                it.copy(
                    busy = null,
                    busyProviderId = null,
                    pendingInstall = pending
                )
            }
        }
    }

    fun cancelPendingInstall() {
        if (_operationState.value.busy != null) return
        pendingCandidate = null
        _operationState.update { it.copy(pendingInstall = null) }
    }

    fun confirmPendingInstall() {
        val pending = pendingCandidate ?: run {
            _operationState.update { it.copy(pendingInstall = null) }
            return
        }
        if (!startOperation(AsrPluginMarketBusy.INSTALLING, pending.candidate.providerId)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val installedEntry = try {
                withContext(Dispatchers.IO) {
                    pluginRepository.confirmInstall(
                        candidate = pending.candidate,
                        replacing = pending.replacing,
                        allowUpdateUrlChange = pending.allowUpdateUrlChange,
                        marketItem = pending.item,
                        marketSourceId = pending.marketSourceId,
                        marketSourceUrl = pending.marketSourceUrl,
                        installOrigin = if (pending.sourceIsOfficial) {
                            PluginInstallOrigin.OFFICIAL_UPDATE
                        } else {
                            PluginInstallOrigin.USER_CUSTOM
                        }
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Failed to install market plugin (${error.code})")
                finishOperationFailure(PluginInstallErrorUiMapper.confirmMessageRes(error.code))
                return@launch
            } catch (error: Exception) {
                Log.w(TAG, "Failed to install market plugin", error)
                finishOperationFailure(R.string.asr_provider_manager_install_save_failed)
                return@launch
            }
            refreshRepositoryRegistry(app, "market install")
            reloadCardsForCurrentCatalog()
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_install_success_title,
                messageRes = R.string.asr_provider_manager_install_success_message,
                formatArgs = listOf(installedEntry.providerId.value, installedEntry.version)
            )
        }
    }

    fun restoreBuiltin(providerId: ProviderId) {
        if (_operationState.value.busy != null) return
        if (!startOperation(AsrPluginMarketBusy.RESTORING, providerId)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val restored = try {
                withContext(Dispatchers.IO) {
                    pluginRepository.restoreBuiltinBaseline(providerId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to restore built-in plugin baseline", error)
                finishOperationFailure(R.string.asr_plugin_market_restore_failed)
                return@launch
            }
            if (!restored) {
                finishOperationFailure(R.string.asr_plugin_market_restore_unavailable)
                return@launch
            }
            refreshRepositoryRegistry(app, "market restore")
            reloadCardsForCurrentCatalog()
            finishOperationSuccess(
                titleRes = R.string.asr_plugin_market_restore_success_title,
                messageRes = R.string.asr_plugin_market_restore_success_message,
                formatArgs = listOf(providerId.value)
            )
        }
    }

    fun deleteUserPlugin(
        providerId: ProviderId,
        deleteModelWeights: Boolean = false,
        deleteConfig: Boolean = false
    ) {
        if (_operationState.value.busy != null) return
        deleteBlockReason(providerId)?.let { block ->
            showStandaloneNotice(
                titleRes = R.string.asr_plugin_market_delete_blocked_title,
                messageRes = block.marketMessageRes()
            )
            return
        }
        if (!startOperation(AsrPluginMarketBusy.DELETING, providerId)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val outcome = try {
                withContext(Dispatchers.IO) {
                    val entry = pluginRepository.findPlugin(providerId)
                    if (entry == null ||
                        entry.source != ProviderSource.JS_USER ||
                        entry.hasBuiltinBaseline
                    ) {
                        MarketDeleteOutcome(deleted = false, deletedWeights = false)
                    } else {
                        val localSpec = entry.manifest.localSherpa
                            ?: AsrProviderRegistry.descriptorFor(providerId)?.localSherpaSpec
                        val specToClear = if (deleteModelWeights) localSpec else null
                        val removed = pluginRepository.deleteUserPlugin(providerId)
                        if (removed && specToClear != null) {
                            runCatching {
                                AsrLocalVendorLifecycles.unload(providerId)
                                GenericLocalModelResolver.clearAllInstalled(app, specToClear)
                            }.onFailure { error ->
                                Log.w(TAG, "Failed to delete local plugin model weights", error)
                            }
                        }
                        if (removed && deleteConfig) {
                            runCatching {
                                ProviderConfigStore(app).delete(providerId)
                            }.onFailure { error ->
                                Log.w(TAG, "Failed to delete provider config after market plugin removal", error)
                            }
                        }
                        MarketDeleteOutcome(
                            deleted = removed,
                            deletedWeights = removed && specToClear != null
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to delete market plugin", error)
                finishOperationFailure(R.string.asr_plugin_market_delete_failed)
                return@launch
            }
            if (!outcome.deleted) {
                finishOperationFailure(R.string.asr_plugin_market_delete_unavailable)
                return@launch
            }
            refreshRepositoryRegistry(app, "market delete")
            reloadCardsForCurrentCatalog()
            finishOperationSuccess(
                titleRes = R.string.asr_plugin_market_delete_success_title,
                messageRes = when {
                    outcome.deletedWeights && deleteConfig ->
                        R.string.asr_plugin_market_delete_success_with_weights_config_cleared_message

                    outcome.deletedWeights ->
                        R.string.asr_plugin_market_delete_success_with_weights_message

                    deleteConfig ->
                        R.string.asr_plugin_market_delete_success_config_cleared_message

                    else -> R.string.asr_plugin_market_delete_success_message
                },
                formatArgs = listOf(providerId.value)
            )
        }
    }

    fun consumeNotice(id: Long) {
        _operationState.update { state ->
            if (state.notice?.id == id) state.copy(notice = null) else state
        }
    }

    private fun loadInitialSources() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSources = true) }
            val sources = try {
                withContext(Dispatchers.IO) { repository.loadSources() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load market sources", error)
                emptyList()
            }
            val previousSelectedId = _uiState.value.selectedSourceId
            val selected = sources.firstOrNull { it.id == previousSelectedId && it.enabled }
                ?: sources.firstOrNull { it.enabled }
            _uiState.update { state ->
                state.copy(
                    isLoadingSources = false,
                    sources = sources,
                    selectedSourceId = selected?.id
                )
            }
            if (selected != null) {
                startCatalogLoad(selected, forceRefresh = false)
            } else {
                clearCatalogState()
            }
        }
    }

    private fun startCatalogLoad(source: PluginMarketSource, forceRefresh: Boolean) {
        loadCatalogJob?.cancel()
        val state = _uiState.value
        val switching = state.selectedSourceId != source.id
        if (switching) {
            _uiState.update {
                it.copy(
                    selectedSourceId = source.id,
                    catalog = null,
                    items = emptyList(),
                    isLoadingCatalog = true,
                    isRefreshing = false,
                    catalogFromCache = false,
                    loadError = null
                )
            }
        } else if (forceRefresh) {
            val hasCatalog = state.catalog != null
            _uiState.update {
                it.copy(
                    selectedSourceId = source.id,
                    isLoadingCatalog = !hasCatalog,
                    isRefreshing = hasCatalog,
                    loadError = null
                )
            }
        } else {
            val showLoading = state.catalog == null
            _uiState.update {
                it.copy(
                    selectedSourceId = source.id,
                    isLoadingCatalog = showLoading,
                    isRefreshing = false,
                    loadError = null
                )
            }
        }
        val job = viewModelScope.launch {
            if (!forceRefresh) {
                val initial = loadCatalogSafely(source, forceRefresh = false)
                if (initial is PluginMarketLoadResult.Success && initial.fromCache) {
                    applyCatalog(
                        source = source,
                        catalog = initial.catalog,
                        fromCache = true,
                        refreshing = true
                    )
                    val refreshed = loadCatalogSafely(source, forceRefresh = true)
                    when (refreshed) {
                        is PluginMarketLoadResult.Success -> applyCatalog(
                            source = source,
                            catalog = refreshed.catalog,
                            fromCache = false,
                            refreshing = false
                        )

                        is PluginMarketLoadResult.Failure ->
                            handleCatalogLoadFailure(source, refreshed.error)
                    }
                    return@launch
                }
                when (initial) {
                    is PluginMarketLoadResult.Success -> applyCatalog(
                        source = source,
                        catalog = initial.catalog,
                        fromCache = false,
                        refreshing = false
                    )

                    is PluginMarketLoadResult.Failure ->
                        handleCatalogLoadFailure(source, initial.error)
                }
                return@launch
            }
            val result = loadCatalogSafely(source, forceRefresh = true)
            when (result) {
                is PluginMarketLoadResult.Success -> applyCatalog(
                    source = source,
                    catalog = result.catalog,
                    fromCache = false,
                    refreshing = false
                )

                is PluginMarketLoadResult.Failure ->
                    handleCatalogLoadFailure(source, result.error)
            }
        }
        loadCatalogJob = job
    }

    private suspend fun loadCatalogSafely(
        source: PluginMarketSource,
        forceRefresh: Boolean
    ): PluginMarketLoadResult = try {
        repository.loadCatalog(source, forceRefresh)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(TAG, "Failed to load market catalog", error)
        PluginMarketLoadResult.Failure(PluginMarketLoadError.NETWORK)
    }

    private suspend fun applyCatalog(
        source: PluginMarketSource,
        catalog: PluginMarketCatalog,
        fromCache: Boolean,
        refreshing: Boolean
    ) {
        val cards = buildCards(catalog, source.id)
        _uiState.update { current ->
            if (current.selectedSourceId != source.id) {
                current
            } else {
                current.copy(
                    catalog = catalog,
                    items = cards,
                    isLoadingCatalog = false,
                    isRefreshing = refreshing,
                    catalogFromCache = fromCache,
                    loadError = null
                )
            }
        }
    }

    private fun handleCatalogLoadFailure(
        source: PluginMarketSource,
        error: PluginMarketLoadError
    ) {
        _uiState.update { current ->
            if (current.selectedSourceId != source.id) {
                current
            } else {
                current.copy(
                    isLoadingCatalog = false,
                    isRefreshing = false,
                    loadError = error
                )
            }
        }
    }

    private suspend fun reloadCardsForCurrentCatalog() {
        val state = _uiState.value
        val catalog = state.catalog ?: return
        val selectedSourceId = state.selectedSourceId
        val cards = try {
            buildCards(catalog, selectedSourceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Failed to refresh market cards", error)
            return
        }
        _uiState.update { current ->
            if (current.catalog != catalog || current.selectedSourceId != selectedSourceId) {
                current
            } else {
                current.copy(items = cards)
            }
        }
    }

    private suspend fun buildCards(
        catalog: PluginMarketCatalog,
        selectedSourceId: String?
    ): List<PluginMarketCardItem> = withContext(Dispatchers.IO) {
        val installed = try {
            loadInstalledInfo()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Failed to read installed plugin metadata", error)
            emptyMap()
        }
        sortCards(
            catalog.plugins.map { item ->
                val info = installed[item.id]
                PluginMarketCardItem(
                    item = item,
                    status = computeCardStatus(item, info, selectedSourceId),
                    installedVersion = info?.version,
                    installedState = info?.state ?: PluginMarketInstalledState.NOT_INSTALLED,
                    localModelSizeMb = info?.localModelSizeMb
                )
            }
        )
    }

    private fun sortCards(cards: List<PluginMarketCardItem>): List<PluginMarketCardItem> {
        val context = getApplication<Application>()
        return cards.sortedWith(
            compareBy<PluginMarketCardItem> { statusPriority(it.status) }
                .thenBy { card ->
                    card.item.name.resolveText(context).trim()
                        .ifEmpty { card.item.id.value }
                        .lowercase(Locale.ROOT)
                }
                .thenBy { it.item.id.value }
        )
    }

    private fun statusPriority(status: PluginMarketCardStatus): Int = when (status) {
        PluginMarketCardStatus.UPDATE -> 0
        PluginMarketCardStatus.INSTALL -> 1
        PluginMarketCardStatus.INSTALLED -> 2
        PluginMarketCardStatus.SOURCE_CONFLICT -> 3
        PluginMarketCardStatus.REQUIRES_APP_UPDATE -> 4
    }

    private fun loadInstalledInfo(): Map<ProviderId, PluginMarketInstalledInfo> {
        val context = getApplication<Application>()
        val result = LinkedHashMap<ProviderId, PluginMarketInstalledInfo>()
        val entries = try {
            pluginRepository.listPlugins()
        } catch (error: Exception) {
            Log.w(TAG, "Failed to list installed plugin metadata", error)
            emptyList()
        }
        entries.forEach { entry ->
            val state = when {
                entry.source != ProviderSource.JS_USER -> PluginMarketInstalledState.BUILTIN
                entry.hasBuiltinBaseline -> PluginMarketInstalledState.USER_OVERRIDE_BUILTIN
                else -> PluginMarketInstalledState.USER_PLUGIN
            }
            val ownerMarketId = if (entry.source != ProviderSource.JS_USER) {
                OFFICIAL_MARKET_ID
            } else {
                entry.effectiveMarketSourceId()
            }
            val localSpec = entry.manifest.localSherpa
                ?: AsrProviderRegistry.descriptorFor(entry.providerId)?.localSherpaSpec
            result[entry.providerId] = PluginMarketInstalledInfo(
                version = entry.version,
                state = state,
                localModelSizeMb = localSpec?.let {
                    resolveLocalModelMeta(context, entry.providerId, it)
                }?.sizeMb,
                ownerMarketId = ownerMarketId
            )
        }
        AsrProviderRegistry.descriptors.forEach { descriptor ->
            if (!result.containsKey(descriptor.id) &&
                descriptor.source != ProviderSource.JS_USER
            ) {
                val localSpec = descriptor.localSherpaSpec
                result[descriptor.id] = PluginMarketInstalledInfo(
                    version = descriptor.version,
                    state = PluginMarketInstalledState.BUILTIN,
                    localModelSizeMb = localSpec?.let {
                        resolveLocalModelMeta(context, descriptor.id, it)
                    }?.sizeMb,
                    ownerMarketId = OFFICIAL_MARKET_ID
                )
            }
        }
        return result
    }

    private fun resolveLocalModelMeta(
        context: Context,
        providerId: ProviderId,
        spec: LocalSherpaSpec
    ): LocalModelMeta {
        val check = runCatching {
            val values = LocalSherpaConfig.loadActiveValues(context, providerId)
            localSherpaModelStatus(context, spec, values)
        }.onFailure { error ->
            Log.w(TAG, "Failed to read local model status for market plugin", error)
        }.getOrNull()
        val sizeMb = (check as? LocalModelCheck.Ready)
            ?.value
            ?.variant
            ?.estimatedSizeMb
            ?.toInt()
        return LocalModelMeta(sizeMb = sizeMb)
    }

    private suspend fun refreshRepositoryRegistry(context: Context, reason: String) {
        try {
            JsPluginProviderRegistrar.refreshFromRepository(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Failed to refresh plugin registry after $reason", error)
        }
    }

    private fun clearCatalogState() {
        loadCatalogJob?.cancel()
        _uiState.update {
            it.copy(
                selectedSourceId = null,
                catalog = null,
                items = emptyList(),
                isLoadingCatalog = false,
                isRefreshing = false,
                catalogFromCache = false,
                loadError = null
            )
        }
    }

    private fun computeCardStatus(
        item: PluginMarketItem,
        installedInfo: PluginMarketInstalledInfo?,
        selectedSourceId: String?
    ): PluginMarketCardStatus {
        if (installedInfo != null && installedInfo.ownerMarketId != selectedSourceId) {
            return PluginMarketCardStatus.SOURCE_CONFLICT
        }
        if (item.minApiVersion > ASR_PLUGIN_API_VERSION) {
            return PluginMarketCardStatus.REQUIRES_APP_UPDATE
        }
        val requiredClass = item.requiresSherpaFamilyClass?.takeIf { it.isNotBlank() }
        if (requiredClass != null && !SherpaCapabilityProbe.isSherpaClassAvailable(requiredClass)) {
            return PluginMarketCardStatus.REQUIRES_APP_UPDATE
        }
        val installedVersion = installedInfo?.version
        return when {
            installedVersion == null -> PluginMarketCardStatus.INSTALL
            isNewerPluginVersion(item.version, installedVersion) -> PluginMarketCardStatus.UPDATE
            else -> PluginMarketCardStatus.INSTALLED
        }
    }

    private fun startOperation(operation: AsrPluginMarketBusy, providerId: ProviderId): Boolean {
        if (_operationState.value.busy != null) return false
        pendingCandidate = null
        _operationState.update {
            it.copy(
                busy = operation,
                busyProviderId = providerId,
                pendingInstall = null,
                notice = null
            )
        }
        return true
    }

    private fun finishOperationFailure(@StringRes messageRes: Int) {
        pendingCandidate = null
        val notice = nextNotice(
            titleRes = R.string.asr_provider_manager_operation_failed_title,
            messageRes = messageRes
        )
        _operationState.update {
            it.copy(
                busy = null,
                busyProviderId = null,
                pendingInstall = null,
                notice = notice
            )
        }
    }

    private fun finishOperationSuccess(
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        formatArgs: List<String> = emptyList()
    ) {
        pendingCandidate = null
        val notice = nextNotice(titleRes = titleRes, messageRes = messageRes, formatArgs = formatArgs)
        _operationState.update {
            it.copy(
                busy = null,
                busyProviderId = null,
                pendingInstall = null,
                notice = notice
            )
        }
    }

    private fun showStandaloneNotice(
        @StringRes titleRes: Int,
        @StringRes messageRes: Int
    ) {
        _operationState.update {
            it.copy(notice = nextNotice(titleRes = titleRes, messageRes = messageRes))
        }
    }

    private fun nextNotice(
        @StringRes titleRes: Int,
        @StringRes messageRes: Int,
        formatArgs: List<String> = emptyList()
    ): AsrPluginMarketNotice {
        noticeSequence += 1
        return AsrPluginMarketNotice(
            id = noticeSequence,
            titleRes = titleRes,
            messageRes = messageRes,
            formatArgs = formatArgs
        )
    }

    private companion object {
        private const val TAG = "AsrPluginMarketVM"
    }
}
