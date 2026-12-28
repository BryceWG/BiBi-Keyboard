// Collects available updates for the provider manager without installing scripts.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.OFFICIAL_MARKET_ID
import com.brycewg.asrkb.asr.plugin.PluginMarketItem
import com.brycewg.asrkb.asr.plugin.PluginMarketLoadResult
import com.brycewg.asrkb.asr.plugin.PluginMarketRepository
import com.brycewg.asrkb.asr.plugin.PluginMarketSource
import com.brycewg.asrkb.asr.plugin.PluginScriptDownload
import com.brycewg.asrkb.asr.plugin.PluginScriptEntry
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryException
import com.brycewg.asrkb.asr.plugin.canonicalMarketSourceUrl
import com.brycewg.asrkb.asr.plugin.effectiveMarketSourceId
import com.brycewg.asrkb.asr.plugin.formatPluginSourceLabel
import com.brycewg.asrkb.asr.plugin.isNewerPluginVersion
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.ProviderId
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl

private const val TAG = "AsrProviderUpdateCheck"

internal data class AsrProviderUpdateOption(
    val providerId: ProviderId,
    val displayName: LocalizedText,
    val installedVersion: String,
    val version: String,
    val sourceHost: String,
    val marketItem: PluginMarketItem? = null,
    val isOfficialMarket: Boolean = false,
    val marketSourceId: String? = null,
    val marketSourceUrl: HttpUrl? = null
)

internal data class AsrProviderUpdateReport(
    val options: List<AsrProviderUpdateOption>,
    val failedChecks: Int
)

internal data class MarketCatalogSnapshot(
    val source: PluginMarketSource,
    val itemsById: Map<ProviderId, PluginMarketItem>
)

internal data class EnabledMarketCatalogs(
    val catalogsBySourceId: Map<String, MarketCatalogSnapshot>,
    val failedChecks: Int
)

internal suspend fun loadEnabledMarketCatalogs(context: Context): EnabledMarketCatalogs = coroutineScope {
    val appContext = context.applicationContext ?: context
    val marketRepository = PluginMarketRepository(appContext)
    val sources = marketRepository.loadSources()
        .filter { it.enabled }
        .sortedBy { source -> if (source.id == OFFICIAL_MARKET_ID) 0 else 1 }
    val results = sources.map { source ->
        async { source to marketRepository.loadCatalog(source, forceRefresh = true) }
    }.awaitAll()
    val catalogsBySourceId = LinkedHashMap<String, MarketCatalogSnapshot>()
    results.forEach { (source, result) ->
        if (result !is PluginMarketLoadResult.Success) return@forEach
        catalogsBySourceId[source.id] = MarketCatalogSnapshot(
            source = source,
            itemsById = result.catalog.plugins.associateBy { it.id }
        )
    }
    EnabledMarketCatalogs(
        catalogsBySourceId = catalogsBySourceId,
        failedChecks = results.count { (_, result) -> result is PluginMarketLoadResult.Failure }
    )
}

internal suspend fun checkAsrProviderUpdates(
    context: Context,
    repository: PluginScriptRepository
): AsrProviderUpdateReport = coroutineScope {
    val appContext = context.applicationContext ?: context
    val marketCatalogs = loadEnabledMarketCatalogs(appContext)
    val installed = repository.listPlugins()
    val marketOptions = installed.mapNotNull { plugin ->
        val ownerMarketId = plugin.effectiveMarketSourceId() ?: return@mapNotNull null
        val snapshot = marketCatalogs.catalogsBySourceId[ownerMarketId] ?: return@mapNotNull null
        val item = snapshot.itemsById[plugin.providerId] ?: return@mapNotNull null
        if (!isNewerPluginVersion(item.version, plugin.version)) {
            return@mapNotNull null
        }
        plugin.updateOption(
            version = item.version,
            sourceHost = formatPluginSourceLabel(item.scriptUrl),
            marketItem = item,
            isOfficialMarket = ownerMarketId == OFFICIAL_MARKET_ID,
            marketSourceId = ownerMarketId,
            marketSourceUrl = canonicalMarketSourceUrl(snapshot.source.url)
        )
    }
    val linkedPlugins = installed.filter { plugin ->
        plugin.effectiveMarketSourceId() == null && plugin.updateUrl != null
    }
    val permits = Semaphore(4)
    val linkReports = linkedPlugins.map { plugin ->
        async {
            permits.withPermit { checkLinkedPlugin(appContext, repository, plugin) }
        }
    }.awaitAll()
    AsrProviderUpdateReport(
        options = (marketOptions + linkReports.mapNotNull { it.getOrNull() })
            .sortedBy { it.providerId.value },
        failedChecks = marketCatalogs.failedChecks + linkReports.count { it.isFailure }
    )
}

private suspend fun checkLinkedPlugin(
    context: Context,
    repository: PluginScriptRepository,
    plugin: PluginScriptEntry
): Result<AsrProviderUpdateOption?> {
    val url = checkNotNull(plugin.updateUrl)
    return try {
        val candidate = repository.prepareInstallCandidate(PluginScriptDownload.read(context, url))
        if (candidate.providerId != plugin.providerId) {
            throw IOException("Update link returned another plugin")
        }
        val option = if (isNewerPluginVersion(candidate.version, plugin.version)) {
            plugin.updateOption(candidate.version, formatPluginSourceLabel(url))
        } else {
            null
        }
        Result.success(option)
    } catch (error: IOException) {
        failedLinkCheck(plugin, error)
    } catch (error: AsrPluginManifestException) {
        failedLinkCheck(plugin, error)
    } catch (error: PluginScriptRepositoryException) {
        failedLinkCheck(plugin, error)
    }
}

private fun failedLinkCheck(plugin: PluginScriptEntry, error: Exception): Result<AsrProviderUpdateOption?> {
    Log.w(TAG, "Update check failed for ${plugin.providerId.value} (${error.javaClass.simpleName})")
    return Result.failure(error)
}

private fun PluginScriptEntry.updateOption(
    version: String,
    sourceHost: String,
    marketItem: PluginMarketItem? = null,
    isOfficialMarket: Boolean = false,
    marketSourceId: String? = null,
    marketSourceUrl: HttpUrl? = null
): AsrProviderUpdateOption = AsrProviderUpdateOption(
    providerId = providerId,
    displayName = manifest.name,
    installedVersion = this.version,
    version = version,
    sourceHost = sourceHost,
    marketItem = marketItem,
    isOfficialMarket = isOfficialMarket,
    marketSourceId = marketSourceId,
    marketSourceUrl = marketSourceUrl
)
