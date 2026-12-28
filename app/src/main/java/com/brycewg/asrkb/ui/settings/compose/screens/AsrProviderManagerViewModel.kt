// Background metadata loader and install/export/restore/delete state for the ASR provider manager.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.AsrVendorRecommendations
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_SOURCE_MAX_BYTES
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.OFFICIAL_MARKET_ID
import com.brycewg.asrkb.asr.plugin.PluginDownloadTooLargeException
import com.brycewg.asrkb.asr.plugin.PluginInstallCandidate
import com.brycewg.asrkb.asr.plugin.PluginInstallOrigin
import com.brycewg.asrkb.asr.plugin.PluginMarketItem
import com.brycewg.asrkb.asr.plugin.PluginMarketLoadResult
import com.brycewg.asrkb.asr.plugin.PluginMarketRepository
import com.brycewg.asrkb.asr.plugin.PluginMarketSource
import com.brycewg.asrkb.asr.plugin.PluginScriptDownload
import com.brycewg.asrkb.asr.plugin.PluginScriptEntry
import com.brycewg.asrkb.asr.plugin.PluginScriptHashMismatchException
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryError
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryException
import com.brycewg.asrkb.asr.plugin.canonicalMarketSourceUrl
import com.brycewg.asrkb.asr.plugin.effectiveMarketSourceId
import com.brycewg.asrkb.asr.plugin.formatPluginSourceLabel
import com.brycewg.asrkb.asr.plugin.isNewerPluginVersion
import com.brycewg.asrkb.asr.plugin.isOfficialPluginScriptUrl
import com.brycewg.asrkb.asr.plugin.pluginScriptDownloadUrl
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.plugin.sensitiveCredentialFieldKeys
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.asr.provider.localSherpaSpec
import com.brycewg.asrkb.plugin.local.GenericLocalModelResolver
import com.brycewg.asrkb.plugin.local.LocalSherpaConfig
import com.brycewg.asrkb.plugin.local.SherpaCapabilityProbe
import com.brycewg.asrkb.plugin.local.localSherpaModelStatus
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.ProviderHideResult
import com.brycewg.asrkb.ui.AsrRecommendationLanguages
import com.brycewg.asrkb.ui.AsrVendorTag
import com.brycewg.asrkb.ui.AsrVendorUi
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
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

internal enum class AsrProviderManagerOrigin {
    BUILTIN,
    BUILTIN_OFFICIAL_UPDATE,
    BUILTIN_USER_VERSION,
    USER_INSTALLED
}

internal enum class AsrProviderManagerBusyOperation {
    VALIDATING,
    DOWNLOADING,
    CHECKING_UPDATE,
    CHECKING_ALL_UPDATES,
    INSTALLING,
    EXPORTING,
    RESTORING,
    DELETING
}

internal enum class AsrProviderManagerDeleteBlock {
    PRIMARY,
    ENABLED_BACKUP
}

@StringRes
internal fun AsrProviderManagerBusyOperation.messageRes(): Int = when (this) {
    AsrProviderManagerBusyOperation.VALIDATING -> R.string.asr_provider_manager_validating
    AsrProviderManagerBusyOperation.DOWNLOADING -> R.string.asr_provider_manager_downloading
    AsrProviderManagerBusyOperation.CHECKING_UPDATE -> R.string.asr_provider_manager_checking_update
    AsrProviderManagerBusyOperation.CHECKING_ALL_UPDATES -> R.string.asr_provider_manager_checking_all_updates
    AsrProviderManagerBusyOperation.INSTALLING -> R.string.asr_provider_manager_installing
    AsrProviderManagerBusyOperation.EXPORTING -> R.string.asr_provider_manager_exporting
    AsrProviderManagerBusyOperation.RESTORING -> R.string.asr_provider_manager_restoring
    AsrProviderManagerBusyOperation.DELETING -> R.string.asr_provider_manager_deleting
}

@StringRes
internal fun AsrProviderManagerDeleteBlock.messageRes(): Int = when (this) {
    AsrProviderManagerDeleteBlock.PRIMARY -> R.string.asr_provider_manager_delete_blocked_primary
    AsrProviderManagerDeleteBlock.ENABLED_BACKUP -> R.string.asr_provider_manager_delete_blocked_backup
}

internal fun providerDeleteBlockReason(
    prefs: Prefs,
    providerId: ProviderId
): AsrProviderManagerDeleteBlock? = when {
    prefs.primaryProviderId == providerId -> AsrProviderManagerDeleteBlock.PRIMARY
    prefs.backupAsrEnabled && prefs.backupProviderId == providerId ->
        AsrProviderManagerDeleteBlock.ENABLED_BACKUP

    else -> null
}

/**
 * Immutable row metadata for the provider manager.
 *
 * The snapshot keeps source/baseline/domain fields from both the registry and
 * [PluginScriptRepository] so management actions can use the same list model without
 * re-querying metadata.
 */
internal data class AsrProviderManagerItem(
    val providerId: ProviderId,
    val displayName: LocalizedText,
    val description: LocalizedText?,
    val releaseNotes: LocalizedText? = null,
    val icon: PluginIconSpec? = null,
    val version: String,
    val source: ProviderSource,
    val origin: AsrProviderManagerOrigin,
    val isLocal: Boolean,
    val isJsPlugin: Boolean,
    val hasBuiltinBaseline: Boolean,
    val tags: List<AsrVendorTag>,
    val capabilities: Set<ProviderCapability> = emptySet(),
    val author: String? = null,
    val allowedDomains: Set<String>,
    val allowUserConfiguredEndpointHost: Boolean,
    val minApiVersion: Int,
    val updateUrl: HttpUrl? = null,
    val marketSourceId: String? = null,
    val marketSourceLabel: String? = null,
    val localSupported: Boolean? = null,
    val localModelReady: Boolean? = null,
    val localModelSizeMb: Int? = null
)

internal data class AsrProviderManagerPendingInstall(
    val providerId: ProviderId,
    val displayName: LocalizedText,
    val version: String,
    val releaseNotes: LocalizedText? = null,
    val icon: PluginIconSpec? = null,
    val isLocal: Boolean = false,
    val allowedDomains: Set<String>,
    val allowUserConfiguredEndpointHost: Boolean,
    val downloadHost: String? = null,
    val installedVersion: String? = null,
    val previousAllowedDomains: Set<String> = emptySet(),
    val previousAllowUserConfiguredEndpointHost: Boolean = false,
    val credentialFieldKeys: Set<String> = emptySet(),
    val previousCredentialFieldKeys: Set<String> = emptySet(),
    val previousUpdateUrl: HttpUrl? = null,
    val declaredUpdateUrl: HttpUrl? = null
) {
    val hasUpdateUrlChange: Boolean
        get() = declaredUpdateUrl != null && declaredUpdateUrl != previousUpdateUrl
}

internal data class AsrProviderManagerNotice(
    val id: Long,
    @param:StringRes val titleRes: Int,
    @param:StringRes val messageRes: Int,
    val formatArgs: List<String> = emptyList()
)

internal data class AsrProviderManagerOperationState(
    val busy: AsrProviderManagerBusyOperation? = null,
    val pendingInstall: AsrProviderManagerPendingInstall? = null,
    val pendingHideConfirmation: AsrProviderManagerPendingHide? = null,
    val notice: AsrProviderManagerNotice? = null,
    val updateReport: AsrProviderUpdateReport? = null
)

internal data class AsrProviderManagerPendingHide(
    val providerId: ProviderId,
    val displayName: LocalizedText
)

internal data class AsrProviderManagerUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val builtinOnline: List<AsrProviderManagerItem> = emptyList(),
    val userPlugins: List<AsrProviderManagerItem> = emptyList(),
    val localModels: List<AsrProviderManagerItem> = emptyList(),
    val hiddenProviderIds: Set<ProviderId> = emptySet(),
    val primaryProviderId: ProviderId? = null,
    val backupAsrEnabled: Boolean = false,
    val backupProviderId: ProviderId? = null
)

private data class PendingPluginInstall(
    val candidate: PluginInstallCandidate,
    val updateUrl: HttpUrl?,
    val replacing: PluginScriptEntry?,
    val allowUpdateUrlChange: Boolean,
    val installOrigin: PluginInstallOrigin,
    val marketItem: PluginMarketItem? = null,
    val marketSourceId: String? = null,
    val marketSourceUrl: HttpUrl? = null
)

private sealed interface ImportSourceResult {
    data class Success(val source: String) : ImportSourceResult

    data object TooLarge : ImportSourceResult

    data object Failed : ImportSourceResult
}

internal class AsrProviderManagerViewModel(
    application: Application
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AsrProviderManagerUiState())
    val uiState: StateFlow<AsrProviderManagerUiState> = _uiState.asStateFlow()

    private val _operationState = MutableStateFlow(AsrProviderManagerOperationState())
    val operationState: StateFlow<AsrProviderManagerOperationState> = _operationState.asStateFlow()

    private val repository: PluginScriptRepository by lazy {
        PluginScriptRepository(getApplication())
    }

    private var loadJob: Job? = null
    private var checkAllUpdatesJob: Job? = null
    private var pendingCandidate: PendingPluginInstall? = null
    private var noticeSequence = 0L

    fun refresh() {
        if (_operationState.value.busy != null) return
        loadJob?.cancel()
        val app = getApplication<Application>()
        val job = viewModelScope.launch {
            _uiState.value = AsrProviderManagerUiState(isLoading = true)
            val loaded = try {
                withContext(Dispatchers.IO) {
                    loadProviderList(app)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load provider metadata", error)
                AsrProviderManagerUiState(isLoading = false, loadFailed = true)
            }
            _uiState.value = loaded
        }
        loadJob = job
        job.invokeOnCompletion {
            if (loadJob === job) loadJob = null
        }
    }

    fun moveProvider(providerId: ProviderId, targetIndex: Int): Boolean {
        val state = _uiState.value
        if (state.isLoading || _operationState.value.busy != null) return false
        val groups = listOf(state.builtinOnline, state.localModels, state.userPlugins)
        val groupIndex = groups.indexOfFirst { group -> group.any { it.providerId == providerId } }
        if (groupIndex < 0) return false
        val group = groups[groupIndex]
        val fromIndex = group.indexOfFirst { it.providerId == providerId }
        if (targetIndex !in group.indices || fromIndex == targetIndex) return false
        val reordered = group.toMutableList()
        reordered.add(targetIndex, reordered.removeAt(fromIndex))
        val orderedGroups = groups.toMutableList()
        orderedGroups[groupIndex] = reordered
        Prefs(getApplication<Application>()).setProviderPickerOrder(
            orderedGroups.flatten().map { it.providerId }
        )
        _uiState.value = state.copy(
            builtinOnline = orderedGroups[0],
            localModels = orderedGroups[1],
            userPlugins = orderedGroups[2]
        )
        return true
    }

    fun prepareInstallFromUri(uri: Uri) {
        if (!startOperation(AsrProviderManagerBusyOperation.VALIDATING)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    readScriptSourceFromUri(app, uri)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to read selected plugin script", error)
                ImportSourceResult.Failed
            }
            when (result) {
                ImportSourceResult.TooLarge -> finishOperationFailure(
                    R.string.asr_provider_manager_source_too_large
                )

                ImportSourceResult.Failed -> finishOperationFailure(
                    R.string.asr_provider_manager_file_read_failed
                )

                is ImportSourceResult.Success -> validateInstallSource(result.source)
            }
        }
    }

    fun prepareInstallFromClipboard() {
        if (_operationState.value.busy != null || _uiState.value.isLoading) return
        val app = getApplication<Application>()
        val source = try {
            val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = manager?.primaryClip
            if (clip == null || clip.itemCount == 0) {
                null
            } else {
                (0 until clip.itemCount)
                    .asSequence()
                    .mapNotNull { index -> clip.getItemAt(index).text?.toString() }
                    .firstOrNull()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Failed to read clipboard for plugin import", error)
            null
        }
        if (source.isNullOrBlank()) {
            showStandaloneNotice(
                titleRes = R.string.asr_provider_manager_operation_failed_title,
                messageRes = R.string.asr_provider_manager_clipboard_empty
            )
            return
        }
        if (!startOperation(AsrProviderManagerBusyOperation.VALIDATING)) return
        viewModelScope.launch {
            val tooLarge = withContext(Dispatchers.Default) {
                utf8ByteLengthExceeds(source, ASR_PLUGIN_SOURCE_MAX_BYTES)
            }
            if (tooLarge) {
                finishOperationFailure(R.string.asr_provider_manager_source_too_large)
                return@launch
            }
            validateInstallSource(source)
        }
    }

    fun prepareInstallFromLink(link: String) {
        val url = pluginScriptDownloadUrl(link)
        if (url == null) {
            showStandaloneNotice(
                titleRes = R.string.asr_provider_manager_operation_failed_title,
                messageRes = R.string.asr_provider_manager_invalid_link
            )
            return
        }
        if (!startOperation(AsrProviderManagerBusyOperation.DOWNLOADING)) return
        viewModelScope.launch {
            downloadAndValidate(url)
        }
    }

    fun checkAllUpdates() {
        if (!startOperation(AsrProviderManagerBusyOperation.CHECKING_ALL_UPDATES)) return
        checkAllUpdatesJob = viewModelScope.launch {
            val report = try {
                withContext(Dispatchers.IO) { checkAsrProviderUpdates(getApplication(), repository) }
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Failed to read installed plugin metadata (${error.code})")
                finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
                return@launch
            }
            _operationState.update { it.copy(busy = null, updateReport = report) }
        }
    }

    fun cancelCheckAllUpdates() {
        checkAllUpdatesJob?.cancel()
        checkAllUpdatesJob = null
        _operationState.update { state ->
            if (state.busy == AsrProviderManagerBusyOperation.CHECKING_ALL_UPDATES) {
                state.copy(busy = null)
            } else {
                state
            }
        }
    }

    fun dismissUpdateReport() {
        _operationState.update { it.copy(updateReport = null) }
    }

    fun checkPluginUpdate(option: AsrProviderUpdateOption) {
        if (!startOperation(AsrProviderManagerBusyOperation.CHECKING_UPDATE)) return
        viewModelScope.launch {
            checkPluginUpdateInternal(option.providerId, option)
        }
    }

    fun checkPluginUpdate(providerId: ProviderId) {
        if (!startOperation(AsrProviderManagerBusyOperation.CHECKING_UPDATE)) return
        viewModelScope.launch {
            checkPluginUpdateInternal(providerId)
        }
    }

    private suspend fun checkPluginUpdateInternal(
        providerId: ProviderId,
        expectedOption: AsrProviderUpdateOption? = null
    ) {
        val installed = loadInstalledPlugin(providerId) ?: return
        val ownerMarketId = installed.effectiveMarketSourceId()
        if (ownerMarketId != null) {
            val expectedMarketSourceId = expectedOption?.marketSourceId
            if (expectedMarketSourceId != null && expectedMarketSourceId != ownerMarketId) {
                finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
                return
            }
            val ownerUpdate = findOwnerMarketUpdate(providerId, ownerMarketId)
            if (ownerUpdate == null) {
                finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
                return
            }
            if (!isNewerPluginVersion(ownerUpdate.item.version, installed.version)) {
                finishOperationSuccess(
                    titleRes = R.string.asr_provider_manager_check_update,
                    messageRes = R.string.asr_provider_manager_no_update
                )
                return
            }
            downloadMarketAndValidate(
                item = ownerUpdate.item,
                isOfficialMarket = ownerMarketId == OFFICIAL_MARKET_ID,
                replacing = installed,
                marketSourceId = ownerMarketId,
                marketSourceUrl = ownerUpdate.marketSourceUrl
            )
            return
        }
        val updateUrl = installed.updateUrl
        if (updateUrl == null) {
            finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
            return
        }
        downloadAndValidate(updateUrl, installed)
    }

    private data class OwnerMarketUpdate(
        val item: PluginMarketItem,
        val marketSourceUrl: HttpUrl?
    )

    private suspend fun findOwnerMarketUpdate(
        providerId: ProviderId,
        ownerMarketId: String
    ): OwnerMarketUpdate? = try {
        withContext(Dispatchers.IO) {
            val marketRepository = PluginMarketRepository(getApplication())
            val source = marketRepository.loadSources()
                .firstOrNull { it.id == ownerMarketId && it.enabled }
                ?: return@withContext null
            val result = marketRepository.loadCatalog(source, forceRefresh = true)
            val catalog = (result as? PluginMarketLoadResult.Success)?.catalog
                ?: return@withContext null
            val item = catalog.plugins.firstOrNull { it.id == providerId }
                ?: return@withContext null
            OwnerMarketUpdate(
                item = item,
                marketSourceUrl = canonicalMarketSourceUrl(source.url)
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(TAG, "Failed to load owner market updates for ${providerId.value}", error)
        null
    }

    private suspend fun loadInstalledPlugin(providerId: ProviderId): PluginScriptEntry? {
        val installed = try {
            withContext(Dispatchers.IO) { repository.findPlugin(providerId) }
        } catch (error: PluginScriptRepositoryException) {
            Log.w(TAG, "Failed to read plugin update source (${error.code})")
            finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
            return null
        }
        if (installed == null) {
            finishOperationFailure(R.string.asr_provider_manager_update_source_changed)
        }
        return installed
    }

    private suspend fun downloadMarketAndValidate(
        item: PluginMarketItem,
        isOfficialMarket: Boolean,
        replacing: PluginScriptEntry,
        marketSourceId: String?,
        marketSourceUrl: HttpUrl?
    ) {
        val source = try {
            withContext(Dispatchers.IO) {
                PluginScriptDownload.readVerified(getApplication(), item.scriptUrl, item.sha256)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: PluginDownloadTooLargeException) {
            finishOperationFailure(R.string.asr_provider_manager_source_too_large)
            return
        } catch (_: PluginScriptHashMismatchException) {
            finishOperationFailure(R.string.asr_plugin_market_error_hash_mismatch)
            return
        } catch (error: IOException) {
            Log.w(TAG, "Market plugin download failed (${error.javaClass.simpleName})")
            finishOperationFailure(R.string.asr_provider_manager_download_failed)
            return
        } catch (error: Exception) {
            Log.w(TAG, "Market plugin download failed", error)
            finishOperationFailure(R.string.asr_provider_manager_download_failed)
            return
        }
        validateInstallSource(
            source = source,
            updateUrl = item.scriptUrl,
            replacing = replacing,
            marketItem = item,
            isOfficialMarket = isOfficialMarket,
            marketSourceId = marketSourceId,
            marketSourceUrl = marketSourceUrl
        )
    }

    private suspend fun downloadAndValidate(url: HttpUrl, replacing: PluginScriptEntry? = null) {
        val source = try {
            withContext(Dispatchers.IO) { PluginScriptDownload.read(getApplication(), url) }
        } catch (_: PluginDownloadTooLargeException) {
            finishOperationFailure(R.string.asr_provider_manager_source_too_large)
            return
        } catch (error: IOException) {
            Log.w(TAG, "Plugin download failed (${error.javaClass.simpleName})")
            finishOperationFailure(R.string.asr_provider_manager_download_failed)
            return
        }
        validateInstallSource(source, url, replacing)
    }

    private suspend fun validateInstallSource(
        source: String,
        updateUrl: HttpUrl? = null,
        replacing: PluginScriptEntry? = null,
        marketItem: PluginMarketItem? = null,
        isOfficialMarket: Boolean = false,
        marketSourceId: String? = null,
        marketSourceUrl: HttpUrl? = null
    ) {
        val pending = try {
            val (candidate, existingPlugin) = withContext(Dispatchers.IO) {
                val prepared = repository.prepareInstallCandidate(source)
                prepared to repository.findPlugin(prepared.providerId)
            }
            if (marketItem != null) {
                if (candidate.providerId != marketItem.id) {
                    finishOperationFailure(R.string.asr_provider_manager_update_wrong_provider)
                    return
                }
                if (candidate.version != marketItem.version) {
                    finishOperationFailure(R.string.asr_plugin_market_error_provider_mismatch)
                    return
                }
            }
            if (replacing != null) {
                if (candidate.providerId != replacing.providerId) {
                    finishOperationFailure(R.string.asr_provider_manager_update_wrong_provider)
                    return
                }
                if (!isNewerPluginVersion(candidate.version, replacing.version)) {
                    finishOperationSuccess(
                        titleRes = R.string.asr_provider_manager_check_update,
                        messageRes = R.string.asr_provider_manager_no_update
                    )
                    return
                }
            }
            val installed = replacing ?: existingPlugin
            val pendingInstall = candidate.toProviderManagerPendingInstall(
                downloadHost = updateUrl?.let(::formatPluginSourceLabel),
                installed = installed,
                fallbackIcon = marketItem?.icon
            )
            val isOfficialUpdate = replacing != null &&
                isOfficialPluginUpdate(
                    replacing = replacing,
                    pendingInstall = pendingInstall,
                    updateUrl = updateUrl,
                    marketItem = marketItem,
                    isOfficialMarket = isOfficialMarket
                )
            pendingCandidate = PendingPluginInstall(
                candidate = candidate,
                updateUrl = updateUrl,
                replacing = replacing,
                allowUpdateUrlChange = pendingInstall.hasUpdateUrlChange,
                installOrigin = if (isOfficialUpdate) {
                    PluginInstallOrigin.OFFICIAL_UPDATE
                } else {
                    PluginInstallOrigin.USER_CUSTOM
                },
                marketItem = marketItem,
                marketSourceId = marketSourceId,
                marketSourceUrl = marketSourceUrl
            )
            pendingInstall
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AsrPluginManifestException) {
            Log.w(TAG, "Install candidate manifest validation failed (${error.code})")
            finishOperationFailure(R.string.asr_provider_manager_install_validation_failed)
            return
        } catch (error: PluginScriptRepositoryException) {
            Log.w(TAG, "Install candidate policy validation failed (${error.code})")
            finishOperationFailure(PluginInstallErrorUiMapper.validationMessageRes(error.code))
            return
        } catch (error: Exception) {
            Log.w(TAG, "Install candidate validation failed", error)
            finishOperationFailure(R.string.asr_provider_manager_install_validation_failed)
            return
        }
        _operationState.update {
            it.copy(busy = null, pendingInstall = pending)
        }
    }

    private fun isOfficialPluginUpdate(
        replacing: PluginScriptEntry,
        pendingInstall: AsrProviderManagerPendingInstall,
        updateUrl: HttpUrl?,
        marketItem: PluginMarketItem?,
        isOfficialMarket: Boolean
    ): Boolean {
        if (isOfficialMarket) return true
        if (isOfficialPluginScriptUrl(updateUrl)) return true
        if (isOfficialPluginScriptUrl(marketItem?.scriptUrl)) return true
        if (isOfficialPluginScriptUrl(pendingInstall.declaredUpdateUrl)) return true
        if (pendingInstall.hasUpdateUrlChange) return false
        return replacing.source == ProviderSource.JS_BUILTIN ||
            replacing.installOrigin == PluginInstallOrigin.OFFICIAL_UPDATE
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
        if (!startOperation(AsrProviderManagerBusyOperation.INSTALLING)) return
        viewModelScope.launch {
            val installed = try {
                withContext(Dispatchers.IO) {
                    repository.confirmInstall(
                        candidate = pending.candidate,
                        updateUrl = pending.updateUrl,
                        replacing = pending.replacing,
                        allowUpdateUrlChange = pending.allowUpdateUrlChange,
                        marketItem = pending.marketItem,
                        marketSourceId = pending.marketSourceId,
                        marketSourceUrl = pending.marketSourceUrl,
                        installOrigin = pending.installOrigin
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Failed to install plugin (${error.code})")
                finishOperationFailure(PluginInstallErrorUiMapper.confirmMessageRes(error.code))
                return@launch
            } catch (error: Exception) {
                Log.w(TAG, "Failed to install plugin", error)
                finishOperationFailure(R.string.asr_provider_manager_install_save_failed)
                return@launch
            }
            reloadProvidersAfterMutation()
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_install_success_title,
                messageRes = R.string.asr_provider_manager_install_success_message,
                formatArgs = listOf(installed.providerId.value, installed.version)
            )
        }
    }

    fun exportPlugin(providerId: ProviderId, uri: Uri) {
        if (!startOperation(AsrProviderManagerBusyOperation.EXPORTING)) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val snapshot = repository.readEffectiveSnapshot(providerId)
                        ?: error("Plugin script is unavailable")
                    val output = app.contentResolver.openOutputStream(uri, "wt")
                        ?: error("Output stream is unavailable")
                    output.use { stream ->
                        stream.write(snapshot.scriptSource.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to export plugin script", error)
                finishOperationFailure(R.string.asr_provider_manager_export_failed)
                return@launch
            }
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_export_success_title,
                messageRes = R.string.asr_provider_manager_export_success_message
            )
        }
    }

    fun restoreBuiltin(providerId: ProviderId) {
        if (!startOperation(AsrProviderManagerBusyOperation.RESTORING)) return
        viewModelScope.launch {
            val restored = try {
                withContext(Dispatchers.IO) {
                    repository.restoreBuiltinBaseline(providerId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to restore built-in plugin baseline", error)
                finishOperationFailure(R.string.asr_provider_manager_restore_failed)
                return@launch
            }
            if (!restored) {
                finishOperationFailure(R.string.asr_provider_manager_restore_unavailable)
                return@launch
            }
            reloadProvidersAfterMutation()
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_restore_success_title,
                messageRes = R.string.asr_provider_manager_restore_success_message,
                formatArgs = listOf(providerId.value)
            )
        }
    }

    fun deleteUserPlugin(
        providerId: ProviderId,
        deleteModelWeights: Boolean = false,
        deleteConfig: Boolean = false
    ) {
        if (_operationState.value.busy != null || _uiState.value.isLoading) return
        deleteBlockReason(providerId)?.let { block ->
            showStandaloneNotice(
                titleRes = R.string.asr_provider_manager_delete_blocked_title,
                messageRes = block.messageRes()
            )
            return
        }
        if (!startOperation(AsrProviderManagerBusyOperation.DELETING)) return
        val app = getApplication<Application>()
        val localSpec = AsrProviderRegistry.descriptorFor(providerId)?.localSherpaSpec
        val specToClear = if (deleteModelWeights) localSpec else null
        val deleteWeights = specToClear != null
        viewModelScope.launch {
            val deleted = try {
                withContext(Dispatchers.IO) {
                    val removed = repository.deleteUserPlugin(providerId)
                    if (removed && specToClear != null) {
                        runCatching {
                            AsrLocalVendorLifecycles.unload(providerId)
                            GenericLocalModelResolver.clearAllInstalled(app, specToClear)
                        }.onFailure { t ->
                            Log.w(TAG, "Failed to delete local plugin model weights", t)
                        }
                    }
                    if (removed && deleteConfig) {
                        runCatching {
                            ProviderConfigStore(app).delete(providerId)
                        }.onFailure { t ->
                            Log.w(TAG, "Failed to delete provider config after plugin removal", t)
                        }
                    }
                    removed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to delete user plugin", error)
                finishOperationFailure(R.string.asr_provider_manager_delete_failed)
                return@launch
            }
            if (!deleted) {
                finishOperationFailure(R.string.asr_provider_manager_delete_unavailable)
                return@launch
            }
            reloadProvidersAfterMutation()
            finishOperationSuccess(
                titleRes = R.string.asr_provider_manager_delete_success_title,
                messageRes = when {
                    deleteWeights && deleteConfig ->
                        R.string.asr_provider_manager_delete_success_message_with_weights_config_cleared

                    deleteWeights -> R.string.asr_provider_manager_delete_success_message_with_weights
                    deleteConfig -> R.string.asr_provider_manager_delete_success_message_config_cleared
                    else -> R.string.asr_provider_manager_delete_success_message
                },
                formatArgs = listOf(providerId.value)
            )
        }
    }

    fun toggleProviderHidden(providerId: ProviderId) {
        if (_operationState.value.busy != null || _uiState.value.isLoading) return
        val prefs = Prefs(getApplication())
        if (prefs.isProviderHidden(providerId)) {
            prefs.showProvider(providerId)
            refreshLocalProviderState(prefs)
            return
        }
        when (prefs.hideProvider(providerId)) {
            ProviderHideResult.HIDDEN -> refreshLocalProviderState(prefs)
            ProviderHideResult.BLOCKED_PRIMARY -> showStandaloneNotice(
                titleRes = R.string.asr_provider_manager_hide_blocked_title,
                messageRes = R.string.asr_provider_manager_hide_blocked_primary
            )

            ProviderHideResult.CONFIRM_DISABLE_BACKUP -> {
                val displayName = findProviderItem(providerId)?.displayName
                    ?: LocalizedText(default = providerId.value)
                _operationState.update {
                    it.copy(
                        pendingHideConfirmation = AsrProviderManagerPendingHide(
                            providerId = providerId,
                            displayName = displayName
                        )
                    )
                }
            }
        }
    }

    fun confirmPendingHide() {
        val pending = _operationState.value.pendingHideConfirmation ?: return
        if (_operationState.value.busy != null) return
        val prefs = Prefs(getApplication())
        val hidden = prefs.hideProviderAfterBackupConfirmation(pending.providerId)
        _operationState.update { it.copy(pendingHideConfirmation = null) }
        if (!hidden) {
            showStandaloneNotice(
                titleRes = R.string.asr_provider_manager_hide_blocked_title,
                messageRes = R.string.asr_provider_manager_hide_blocked_primary
            )
            return
        }
        refreshLocalProviderState(prefs)
    }

    fun cancelPendingHide() {
        _operationState.update { it.copy(pendingHideConfirmation = null) }
    }

    /** Refreshes picker visibility plus primary/backup markers after returning from selection screens. */
    fun refreshSelectionState() {
        refreshLocalProviderState(Prefs(getApplication()))
    }

    fun deleteBlockReason(providerId: ProviderId): AsrProviderManagerDeleteBlock? = providerDeleteBlockReason(Prefs(getApplication()), providerId)

    fun consumeNotice(id: Long) {
        _operationState.update { state ->
            if (state.notice?.id == id) state.copy(notice = null) else state
        }
    }

    private fun findProviderItem(providerId: ProviderId): AsrProviderManagerItem? {
        val state = _uiState.value
        return (state.builtinOnline + state.userPlugins + state.localModels)
            .firstOrNull { it.providerId == providerId }
    }

    private fun refreshLocalProviderState(prefs: Prefs) {
        _uiState.update {
            it.copy(
                hiddenProviderIds = prefs.hiddenProviderIds(),
                primaryProviderId = prefs.primaryProviderId,
                backupAsrEnabled = prefs.backupAsrEnabled,
                backupProviderId = prefs.backupProviderId
            )
        }
    }

    private fun startOperation(operation: AsrProviderManagerBusyOperation): Boolean {
        if (_operationState.value.busy != null || _uiState.value.isLoading) return false
        pendingCandidate = null
        _operationState.update {
            it.copy(
                busy = operation,
                pendingInstall = null,
                pendingHideConfirmation = null,
                notice = null,
                updateReport = null
            )
        }
        return true
    }

    private suspend fun reloadProvidersAfterMutation() {
        val app = getApplication<Application>()
        JsPluginProviderRegistrar.refreshFromRepository(app)
        val loaded = try {
            withContext(Dispatchers.IO) {
                loadProviderList(app)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Failed to refresh provider metadata after operation", error)
            _uiState.value = AsrProviderManagerUiState(isLoading = false, loadFailed = true)
            return
        }
        _uiState.value = loaded
    }

    private fun finishOperationFailure(@StringRes messageRes: Int) {
        val notice = nextNotice(
            titleRes = R.string.asr_provider_manager_operation_failed_title,
            messageRes = messageRes
        )
        _operationState.update {
            it.copy(
                busy = null,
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
        val notice = nextNotice(
            titleRes = titleRes,
            messageRes = messageRes,
            formatArgs = formatArgs
        )
        _operationState.update {
            it.copy(
                busy = null,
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
    ): AsrProviderManagerNotice {
        noticeSequence += 1
        return AsrProviderManagerNotice(
            id = noticeSequence,
            titleRes = titleRes,
            messageRes = messageRes,
            formatArgs = formatArgs
        )
    }

    private fun readScriptSourceFromUri(context: Context, uri: Uri): ImportSourceResult {
        val input = context.contentResolver.openInputStream(uri) ?: return ImportSourceResult.Failed
        return input.use { stream ->
            val bytes = readUpToLimit(stream, ASR_PLUGIN_SOURCE_MAX_BYTES)
                ?: return@use ImportSourceResult.TooLarge
            ImportSourceResult.Success(bytes.toString(Charsets.UTF_8))
        }
    }

    private fun readUpToLimit(input: InputStream, maxBytes: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = maxBytes + 1
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return if (output.size() > maxBytes) null else output.toByteArray()
    }

    private fun utf8ByteLengthExceeds(text: String, maxBytes: Int): Boolean {
        if (text.length > maxBytes) return true
        return text.toByteArray(Charsets.UTF_8).size > maxBytes
    }

    companion object {
        private const val TAG = "AsrProviderManagerVM"

        internal fun loadProviderList(context: Context): AsrProviderManagerUiState {
            val registryDescriptors = AsrProviderRegistry.all.map { it.descriptor }
            val pluginEntries = PluginScriptRepository(context).listPlugins()
            val marketSourcesById = try {
                PluginMarketRepository(context).loadSources().associateBy { it.id }
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load market sources for provider list", error)
                emptyMap()
            }
            val descriptorsById = registryDescriptors.associateBy { it.id }
            val merged = LinkedHashMap<ProviderId, AsrProviderManagerItem>()
            registryDescriptors.forEach { descriptor ->
                merged[descriptor.id] = descriptor.toManagerItem(context)
            }
            pluginEntries.forEach { entry ->
                merged[entry.providerId] = entry.toManagerItem(
                    context,
                    descriptorsById[entry.providerId],
                    marketSourcesById
                )
            }

            val builtinOnline = ArrayList<AsrProviderManagerItem>()
            val userPlugins = ArrayList<AsrProviderManagerItem>()
            val localModels = ArrayList<AsrProviderManagerItem>()
            merged.values.forEach { item ->
                when (item.group()) {
                    AsrProviderManagerGroup.BUILTIN_ONLINE -> builtinOnline += item
                    AsrProviderManagerGroup.USER_PLUGINS -> userPlugins += item
                    AsrProviderManagerGroup.LOCAL_MODELS -> localModels += item
                }
            }
            val prefs = Prefs(context)
            val pickerOrder = prefs.providerPickerOrder()
            val language = AsrRecommendationLanguages.resolve(context, prefs.asrRecommendationLanguageTag)
            val recommended = AsrVendorRecommendations.forLanguage(language)
            fun order(items: List<AsrProviderManagerItem>): List<AsrProviderManagerItem> = items
                .sortedByDescending { isProviderRecommended(it.providerId, it.hasBuiltinBaseline || !it.isJsPlugin, recommended) }
                .withProviderPickerOrder(pickerOrder) { it.providerId }

            return AsrProviderManagerUiState(
                isLoading = false,
                builtinOnline = order(builtinOnline),
                userPlugins = order(userPlugins),
                localModels = order(localModels),
                hiddenProviderIds = prefs.hiddenProviderIds(),
                primaryProviderId = prefs.primaryProviderId,
                backupAsrEnabled = prefs.backupAsrEnabled,
                backupProviderId = prefs.backupProviderId
            )
        }

        private data class LocalPluginMeta(
            val supported: Boolean? = null,
            val modelReady: Boolean? = null,
            val sizeMb: Int? = null
        )

        private fun resolveLocalPluginMeta(
            context: Context,
            providerId: ProviderId,
            spec: com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
        ): LocalPluginMeta {
            val supported = SherpaCapabilityProbe.isFamilySupported(spec)
            val values = LocalSherpaConfig.loadActiveValues(context, providerId)
            val check = runCatching {
                localSherpaModelStatus(context, spec, values)
            }.onFailure { error ->
                Log.w(TAG, "Failed to read local model status", error)
            }.getOrNull()
            return LocalPluginMeta(
                supported = supported,
                modelReady = check is LocalModelCheck.Ready,
                sizeMb = (check as? LocalModelCheck.Ready)?.value?.variant?.estimatedSizeMb?.toInt()
            )
        }

        private fun ProviderDescriptor.toManagerItem(context: Context): AsrProviderManagerItem {
            val localSpec = localSherpaSpec
            val localMeta = if (localSpec != null) {
                resolveLocalPluginMeta(context, id, localSpec)
            } else {
                LocalPluginMeta()
            }
            return AsrProviderManagerItem(
                providerId = id,
                displayName = displayName,
                description = description,
                releaseNotes = releaseNotes,
                icon = icon,
                version = version,
                source = source,
                origin = originFor(source, hasBuiltinBaseline, installOrigin = null),
                isLocal = ProviderCapability.LOCAL in capabilities || isLocalSherpaProvider,
                isJsPlugin = source == ProviderSource.JS_BUILTIN || source == ProviderSource.JS_USER,
                hasBuiltinBaseline = hasBuiltinBaseline,
                tags = AsrVendorUi.tags(this),
                capabilities = capabilities,
                allowedDomains = allowedDomains,
                allowUserConfiguredEndpointHost = allowUserConfiguredEndpointHost,
                minApiVersion = minApiVersion,
                localSupported = localMeta.supported,
                localModelReady = localMeta.modelReady,
                localModelSizeMb = localMeta.sizeMb
            )
        }

        private fun PluginScriptEntry.toManagerItem(
            context: Context,
            descriptor: ProviderDescriptor?,
            marketSourcesById: Map<String, PluginMarketSource>
        ): AsrProviderManagerItem {
            val manifest = manifest
            val hasBaseline = hasBuiltinBaseline || descriptor?.hasBuiltinBaseline == true
            val manifestLocalSpec = manifest.localSherpa
            val isLocal = manifestLocalSpec != null ||
                ProviderCapability.LOCAL in manifest.capabilities ||
                descriptor?.let { ProviderCapability.LOCAL in it.capabilities } == true
            val localMeta = when {
                descriptor != null && descriptor.localSherpaSpec != null ->
                    resolveLocalPluginMeta(context, providerId, descriptor.localSherpaSpec!!)

                manifestLocalSpec != null -> resolveLocalPluginMeta(
                    context,
                    providerId,
                    manifestLocalSpec
                )

                else -> LocalPluginMeta()
            }
            val ownerMarketId = effectiveMarketSourceId()
            val marketSourceLabel = when {
                ownerMarketId == null || ownerMarketId == OFFICIAL_MARKET_ID -> null
                else -> marketSourcesById[ownerMarketId]?.name?.takeIf { it.isNotBlank() }
                    ?: marketSourceUrl?.let(::formatPluginSourceLabel)
            }
            return AsrProviderManagerItem(
                providerId = providerId,
                displayName = manifest.name,
                description = manifest.description,
                releaseNotes = manifest.releaseNotes ?: descriptor?.releaseNotes,
                icon = manifest.icon ?: descriptor?.icon,
                version = version,
                source = source,
                origin = originFor(source, hasBaseline, installOrigin),
                isLocal = isLocal,
                isJsPlugin = true,
                hasBuiltinBaseline = hasBaseline,
                tags = AsrVendorUi.tags(manifest.tags),
                capabilities = manifest.capabilities.ifEmpty { descriptor?.capabilities.orEmpty() },
                author = manifest.author,
                allowedDomains = manifest.allowedDomains,
                allowUserConfiguredEndpointHost = manifest.allowUserConfiguredEndpointHost,
                minApiVersion = manifest.minApiVersion,
                updateUrl = updateUrl,
                marketSourceId = ownerMarketId,
                marketSourceLabel = marketSourceLabel,
                localSupported = localMeta.supported,
                localModelReady = localMeta.modelReady,
                localModelSizeMb = localMeta.sizeMb
            )
        }

        private fun originFor(
            source: ProviderSource,
            hasBuiltinBaseline: Boolean,
            installOrigin: PluginInstallOrigin?
        ): AsrProviderManagerOrigin = when (source) {
            ProviderSource.JS_USER -> when {
                !hasBuiltinBaseline -> AsrProviderManagerOrigin.USER_INSTALLED
                installOrigin == PluginInstallOrigin.OFFICIAL_UPDATE ->
                    AsrProviderManagerOrigin.BUILTIN_OFFICIAL_UPDATE
                else -> AsrProviderManagerOrigin.BUILTIN_USER_VERSION
            }

            ProviderSource.NATIVE_BUILTIN,
            ProviderSource.LEGACY_ONLINE,
            ProviderSource.JS_BUILTIN -> AsrProviderManagerOrigin.BUILTIN
        }

        private fun AsrProviderManagerItem.group(): AsrProviderManagerGroup = when {
            origin == AsrProviderManagerOrigin.USER_INSTALLED -> AsrProviderManagerGroup.USER_PLUGINS
            isLocal -> AsrProviderManagerGroup.LOCAL_MODELS
            else -> AsrProviderManagerGroup.BUILTIN_ONLINE
        }
    }
}

internal fun PluginInstallCandidate.toProviderManagerPendingInstall(
    downloadHost: String?,
    installed: PluginScriptEntry?,
    fallbackIcon: PluginIconSpec? = null
): AsrProviderManagerPendingInstall = AsrProviderManagerPendingInstall(
    providerId = providerId,
    displayName = manifest.name,
    version = version,
    releaseNotes = manifest.releaseNotes,
    icon = manifest.icon
        ?: fallbackIcon
        ?: installed?.manifest?.icon
        ?: AsrProviderRegistry.descriptorFor(providerId)?.icon
        ?: AsrProviderRegistry.builtinBaselineFor(providerId)?.descriptor?.icon,
    isLocal = manifest.isLocal,
    allowedDomains = manifest.allowedDomains,
    allowUserConfiguredEndpointHost = manifest.allowUserConfiguredEndpointHost,
    downloadHost = downloadHost,
    installedVersion = installed?.version,
    previousAllowedDomains = installed?.manifest?.allowedDomains.orEmpty(),
    previousAllowUserConfiguredEndpointHost = installed?.manifest?.allowUserConfiguredEndpointHost == true,
    credentialFieldKeys = manifest.sensitiveCredentialFieldKeys(),
    previousCredentialFieldKeys = installed?.manifest?.sensitiveCredentialFieldKeys().orEmpty(),
    previousUpdateUrl = previousUpdateUrl ?: installed?.updateUrl,
    declaredUpdateUrl = declaredUpdateUrl
)

internal object PluginInstallErrorUiMapper {
    fun isProviderConflict(code: PluginScriptRepositoryError): Boolean = when (code) {
        PluginScriptRepositoryError.RESERVED_PROVIDER_ID,
        PluginScriptRepositoryError.LEGACY_PROVIDER_WITHOUT_BASELINE,
        PluginScriptRepositoryError.ALIAS_CONFLICT -> true

        else -> false
    }

    @StringRes
    fun validationMessageRes(code: PluginScriptRepositoryError): Int = when {
        isProviderConflict(code) -> R.string.asr_provider_manager_install_conflict
        else -> R.string.asr_provider_manager_install_validation_failed
    }

    @StringRes
    fun confirmMessageRes(code: PluginScriptRepositoryError): Int = when (code) {
        PluginScriptRepositoryError.UPDATE_SOURCE_CHANGED -> R.string.asr_provider_manager_update_source_changed
        PluginScriptRepositoryError.RESERVED_PROVIDER_ID,
        PluginScriptRepositoryError.LEGACY_PROVIDER_WITHOUT_BASELINE,
        PluginScriptRepositoryError.ALIAS_CONFLICT -> R.string.asr_provider_manager_install_conflict

        else -> R.string.asr_provider_manager_install_save_failed
    }
}

private enum class AsrProviderManagerGroup {
    BUILTIN_ONLINE,
    LOCAL_MODELS,
    USER_PLUGINS
}
