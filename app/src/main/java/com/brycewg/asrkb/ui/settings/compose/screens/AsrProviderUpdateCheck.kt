// Collects available updates for the provider manager without installing scripts.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.util.Log
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.PluginScriptDownload
import com.brycewg.asrkb.asr.plugin.PluginScriptEntry
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryException
import com.brycewg.asrkb.asr.plugin.isNewerPluginVersion
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.ProviderId
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val TAG = "AsrProviderUpdateCheck"

internal data class AsrProviderUpdateOption(
    val providerId: ProviderId,
    val displayName: LocalizedText,
    val installedVersion: String,
    val version: String,
    val sourceHost: String
)

internal data class AsrProviderUpdateReport(
    val options: List<AsrProviderUpdateOption>,
    val failedChecks: Int
)

internal suspend fun checkAsrProviderUpdates(repository: PluginScriptRepository): AsrProviderUpdateReport = coroutineScope {
    val online = repository.listPlugins().filter { it.updateUrl != null }
    val permits = Semaphore(4)
    val reports = online.map { plugin ->
        async {
            permits.withPermit { checkLinkedPlugin(repository, plugin) }
        }
    }.awaitAll()
    AsrProviderUpdateReport(
        options = reports.mapNotNull { it.getOrNull() }.sortedBy { it.providerId.value },
        failedChecks = reports.count { it.isFailure }
    )
}

private suspend fun checkLinkedPlugin(
    repository: PluginScriptRepository,
    plugin: PluginScriptEntry
): Result<AsrProviderUpdateOption?> {
    val url = checkNotNull(plugin.updateUrl)
    return try {
        val candidate = repository.prepareInstallCandidate(PluginScriptDownload.read(url))
        if (candidate.providerId != plugin.providerId) {
            throw IOException("Update link returned another plugin")
        }
        val option = if (isNewerPluginVersion(candidate.version, plugin.version)) {
            plugin.updateOption(candidate.version, url.host)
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

private fun PluginScriptEntry.updateOption(version: String, sourceHost: String): AsrProviderUpdateOption = AsrProviderUpdateOption(
    providerId = providerId,
    displayName = manifest.name,
    installedVersion = this.version,
    version = version,
    sourceHost = sourceHost
)
