// Background loader and installation state machine for the plugin market screen.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_API_VERSION
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.PluginDownloadTooLargeException
import com.brycewg.asrkb.asr.plugin.PluginInstallCandidate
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
import com.brycewg.asrkb.asr.plugin.isNewerPluginVersion
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.plugin.local.SherpaCapabilityProbe
import java.io.IOException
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
    REQUIRES_APP_UPDATE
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
    val installedVersion: String? = null
)

internal enum class AsrPluginMarketBusy {
    DOWNLOADING,
    VALIDATING,
    INSTALLING
}

@StringRes
internal fun AsrPluginMarketBusy.messageRes(): Int = when (this) {
    AsrPluginMarketBusy.DOWNLOADING -> R.string.asr_provider_manager_downloading
    AsrPluginMarketBusy.VALIDATING -> R.string.asr_provider_manager_validating
    AsrPluginMarketBusy.INSTALLING -> R.string.asr_provider_manager_installing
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

private class MarketProviderMismatchException : Exception()

private data class PendingMarketInstall(
    val candidate: PluginInstallCandidate,
    val updateUrl: HttpUrl?,
    val replacing: PluginScriptEntry?,
    val allowUpdateUrlChange: Boolean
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
            val installed = try {
                withContext(Dispatchers.IO) { loadInstalledVersions() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to refresh installed plugin versions", error)
                return@launch
            }
            _uiState.update { state ->
                state.copy(
                    items = state.items.map { card ->
                        val version = installed[card.item.id]
                        card.copy(
                            status = computeCardStatus(card.item, version),
                            installedVersion = version
                        )
                    }
                )
            }
        }
    }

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
        val card = _uiState.value.items.firstOrNull { it.item.id == item.id } ?: return
        if (card.status != PluginMarketCardStatus.INSTALL &&
            card.status != PluginMarketCardStatus.UPDATE
        ) {
            return
        }
        if (!startOperation(AsrPluginMarketBusy.DOWNLOADING, item.id)) return
        viewModelScope.launch {
            val scriptSource = try {
                PluginScriptDownload.readVerified(item.scriptUrl, item.sha256)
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
                    if (candidate.providerId != item.id) {
                        throw MarketProviderMismatchException()
                    }
                    val installed = pluginRepository.findPlugin(candidate.providerId)
                    candidate to installed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MarketProviderMismatchException) {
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
            val pending = candidate.toProviderManagerPendingInstall(item.scriptUrl.host, installed)
            pendingCandidate = PendingMarketInstall(
                candidate = candidate,
                updateUrl = item.scriptUrl,
                replacing = installed,
                allowUpdateUrlChange = pending.hasUpdateUrlChange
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
        val pending = pendingCandidate ?: return
        if (!startOperation(AsrPluginMarketBusy.INSTALLING, pending.candidate.providerId)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val installedEntry = try {
                withContext(Dispatchers.IO) {
                    pluginRepository.confirmInstall(
                        candidate = pending.candidate,
                        updateUrl = pending.updateUrl,
                        replacing = pending.replacing,
                        allowUpdateUrlChange = pending.allowUpdateUrlChange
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
            try {
                JsPluginProviderRegistrar.refreshFromRepository(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to refresh plugin registry after market install", error)
            }
            val installed = try {
                withContext(Dispatchers.IO) { loadInstalledVersions() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to refresh installed versions after market install", error)
                emptyMap()
            }
            _uiState.update { state ->
                state.copy(
                    items = state.items.map { card ->
                        val version = installed[card.item.id]
                        card.copy(
                            status = computeCardStatus(card.item, version),
                            installedVersion = version
                        )
                    }
                )
            }
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_install_success_title,
                messageRes = R.string.asr_provider_manager_install_success_message,
                formatArgs = listOf(installedEntry.providerId.value, installedEntry.version)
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
            _uiState.update { it.copy(isRefreshing = true, loadError = null) }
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
            val result = try {
                repository.loadCatalog(source, forceRefresh)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load market catalog", error)
                PluginMarketLoadResult.Failure(PluginMarketLoadError.NETWORK)
            }
            when (result) {
                is PluginMarketLoadResult.Failure -> {
                    _uiState.update { current ->
                        if (current.selectedSourceId != source.id) {
                            current
                        } else {
                            current.copy(
                                isLoadingCatalog = false,
                                isRefreshing = false,
                                loadError = result.error
                            )
                        }
                    }
                }

                is PluginMarketLoadResult.Success -> {
                    val installed = try {
                        withContext(Dispatchers.IO) { loadInstalledVersions() }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w(TAG, "Failed to read installed plugin versions", error)
                        emptyMap()
                    }
                    val cards = result.catalog.plugins.map { item ->
                        val installedVersion = installed[item.id]
                        PluginMarketCardItem(
                            item = item,
                            status = computeCardStatus(item, installedVersion),
                            installedVersion = installedVersion
                        )
                    }
                    _uiState.update { current ->
                        if (current.selectedSourceId != source.id) {
                            current
                        } else {
                            current.copy(
                                catalog = result.catalog,
                                items = cards,
                                isLoadingCatalog = false,
                                isRefreshing = false,
                                catalogFromCache = result.fromCache,
                                loadError = null
                            )
                        }
                    }
                }
            }
        }
        loadCatalogJob = job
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

    private fun loadInstalledVersions(): Map<ProviderId, String> {
        val result = LinkedHashMap<ProviderId, String>()
        try {
            pluginRepository.listPlugins().forEach { entry ->
                result[entry.providerId] = entry.version
            }
        } catch (error: Exception) {
            Log.w(TAG, "Failed to list installed plugin metadata", error)
        }
        AsrProviderRegistry.descriptors.forEach { descriptor ->
            if (!result.containsKey(descriptor.id)) {
                result[descriptor.id] = descriptor.version
            }
        }
        return result
    }

    private fun computeCardStatus(
        item: PluginMarketItem,
        installedVersion: String?
    ): PluginMarketCardStatus {
        if (item.minApiVersion > ASR_PLUGIN_API_VERSION) {
            return PluginMarketCardStatus.REQUIRES_APP_UPDATE
        }
        val requiredClass = item.requiresSherpaFamilyClass?.takeIf { it.isNotBlank() }
        if (requiredClass != null && !SherpaCapabilityProbe.isSherpaClassAvailable(requiredClass)) {
            return PluginMarketCardStatus.REQUIRES_APP_UPDATE
        }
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
