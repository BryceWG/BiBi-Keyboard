// Persistent market sources, cached market indexes, and verified script download helpers.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.plugin.core.writeBytesAtomically
import com.brycewg.asrkb.ui.MirrorCandidateUrl
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response

private const val MARKET_TAG = "PluginMarketRepository"
private const val MARKET_SOURCES_SCHEMA_VERSION = 1
private const val MARKET_ROOT_DIR = "asr_plugins"
private const val MARKET_STATE_SUBDIR = "markets"
private const val MARKET_SOURCES_FILENAME = "sources.json"
private const val MARKET_CACHE_DIR_NAME = "plugin_markets"
private const val MARKET_CACHE_FILE_EXTENSION = ".json"
private const val MAX_MARKET_INDEX_BYTES = 1024 * 1024
private const val MARKET_HTTP_TIMEOUT_SECONDS = 15L
private const val MARKET_RACE_TIMEOUT_SECONDS = 6L
private const val MAX_MARKET_SOURCE_NAME_LENGTH = 80

internal const val OFFICIAL_MARKET_ID = "bibi-official"
internal const val OFFICIAL_MARKET_URL =
    "https://github.com/BryceWG/BiBi-Keyboard-Plugins/releases/download/plugins-latest/market-index.json"
private const val OFFICIAL_MARKET_NAME = "BiBi Official Plugins"

internal fun isOfficialPluginScriptUrl(url: HttpUrl?): Boolean {
    if (url == null || !url.isHttps) return false
    val official = canonicalMarketSourceUrl(OFFICIAL_MARKET_URL) ?: return false
    if (!url.host.equals(official.host, ignoreCase = true) || url.port != official.port) {
        return false
    }
    val officialBasePath = official.encodedPath.substringBeforeLast('/', missingDelimiterValue = "") + "/"
    return url.encodedPath.startsWith(officialBasePath)
}

internal fun formatPluginSourceLabel(url: HttpUrl): String {
    if (url.host.equals("github.com", ignoreCase = true)) {
        val segments = url.pathSegments
        if (segments.size >= 2 && segments[0].isNotEmpty() && segments[1].isNotEmpty()) {
            return "github.com/${segments[0]}/${segments[1]}"
        }
    }
    return url.host
}

internal fun PluginScriptEntry.effectiveMarketSourceId(): String? {
    marketSourceId?.takeIf { it.isNotBlank() }?.let { return it }
    if (source == ProviderSource.JS_BUILTIN ||
        installOrigin == PluginInstallOrigin.OFFICIAL_UPDATE ||
        isOfficialPluginScriptUrl(updateUrl)
    ) {
        return OFFICIAL_MARKET_ID
    }
    return null
}

private val MARKET_SOURCES_JSON = Json { isLenient = false }

internal enum class PluginMarketSourceError {
    INVALID_URL,
    DUPLICATE_URL,
    INVALID_NAME,
    BUILTIN_IMMUTABLE,
    NOT_FOUND,
    WRITE_FAILED
}

internal sealed interface PluginMarketSourceMutationResult {
    data class Success(
        val sources: List<PluginMarketSource>,
        val addedSourceId: String? = null
    ) : PluginMarketSourceMutationResult

    data class Failure(val error: PluginMarketSourceError) : PluginMarketSourceMutationResult
}

internal enum class PluginMarketLoadError {
    NETWORK,
    TOO_LARGE,
    INVALID_INDEX
}

internal sealed interface PluginMarketLoadResult {
    data class Success(
        val catalog: PluginMarketCatalog,
        val fromCache: Boolean
    ) : PluginMarketLoadResult

    data class Failure(val error: PluginMarketLoadError) : PluginMarketLoadResult
}

internal class PluginMarketRepository(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val sourcesFile = File(
        File(appContext.filesDir, MARKET_ROOT_DIR),
        "$MARKET_STATE_SUBDIR/$MARKET_SOURCES_FILENAME"
    )
    private val cacheDir = File(appContext.cacheDir, MARKET_CACHE_DIR_NAME)
    private val lock = Any()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(MARKET_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(MARKET_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(MARKET_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val raceClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(MARKET_RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(MARKET_RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(MARKET_RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    fun loadSources(): List<PluginMarketSource> = synchronized(lock) {
        val stored = readStoredSources()
        val seenUrls = HashSet<String>()
        val officialEnabled = stored.firstOrNull { it.id == OFFICIAL_MARKET_ID }?.enabled ?: true
        val officialUrl = canonicalMarketSourceUrl(OFFICIAL_MARKET_URL)
        val sources = ArrayList<PluginMarketSource>()
        sources += PluginMarketSource(
            id = OFFICIAL_MARKET_ID,
            name = OFFICIAL_MARKET_NAME,
            url = officialUrl?.toString() ?: OFFICIAL_MARKET_URL,
            enabled = officialEnabled,
            isBuiltIn = true
        )
        officialUrl?.toString()?.let(seenUrls::add)
        stored.forEach { source ->
            if (source.id == OFFICIAL_MARKET_ID) return@forEach
            val normalized = canonicalMarketSourceUrl(source.url) ?: return@forEach
            val urlString = normalized.toString()
            if (!seenUrls.add(urlString)) return@forEach
            val id = customSourceId(normalized)
            sources += PluginMarketSource(
                id = id,
                name = source.name.trim().take(MAX_MARKET_SOURCE_NAME_LENGTH)
                    .ifBlank { normalized.host },
                url = urlString,
                enabled = source.enabled,
                isBuiltIn = false
            )
        }
        sources
    }

    fun addSource(name: String, rawUrl: String): PluginMarketSourceMutationResult = synchronized(lock) {
        val normalized = canonicalMarketSourceUrl(rawUrl)
            ?: return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.INVALID_URL)
        val urlString = normalized.toString()
        val current = loadSourcesLocked()
        if (current.any { canonicalMarketSourceUrl(it.url)?.toString() == urlString }) {
            return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.DUPLICATE_URL)
        }
        val displayName = name.trim().take(MAX_MARKET_SOURCE_NAME_LENGTH)
            .ifBlank { normalized.host }
        if (displayName.isBlank()) {
            return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.INVALID_NAME)
        }
        var sourceId = customSourceId(normalized)
        if (current.any { it.id == sourceId }) {
            sourceId = "custom-" + sha256Hex(urlString.toByteArray(Charsets.UTF_8)).take(20)
        }
        val added = PluginMarketSource(
            id = sourceId,
            name = displayName,
            url = urlString,
            enabled = true,
            isBuiltIn = false
        )
        val updated = current + added
        if (!writeSourcesLocked(updated)) {
            return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
        }
        PluginMarketSourceMutationResult.Success(updated, addedSourceId = added.id)
    }

    fun deleteSource(sourceId: String): PluginMarketSourceMutationResult = synchronized(lock) {
        val current = loadSourcesLocked()
        val target = current.firstOrNull { it.id == sourceId }
            ?: return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.NOT_FOUND)
        if (target.isBuiltIn) {
            return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.BUILTIN_IMMUTABLE)
        }
        val updated = current.filterNot { it.id == sourceId }
        if (!writeSourcesLocked(updated)) {
            return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
        }
        PluginMarketSourceMutationResult.Success(updated)
    }

    fun setSourceEnabled(sourceId: String, enabled: Boolean): PluginMarketSourceMutationResult {
        return synchronized(lock) {
            val current = loadSourcesLocked()
            if (current.none { it.id == sourceId }) {
                return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.NOT_FOUND)
            }
            val updated = current.map { source ->
                if (source.id == sourceId) source.copy(enabled = enabled) else source
            }
            if (!writeSourcesLocked(updated)) {
                return PluginMarketSourceMutationResult.Failure(PluginMarketSourceError.WRITE_FAILED)
            }
            PluginMarketSourceMutationResult.Success(updated)
        }
    }

    fun readCachedIndex(source: PluginMarketSource): String? {
        val file = cacheFileFor(source)
        return try {
            if (!file.isFile) return null
            val length = file.length()
            if (length <= 0L || length > MAX_MARKET_INDEX_BYTES.toLong()) return null
            val bytes = file.readBytes()
            if (bytes.isEmpty() || bytes.size > MAX_MARKET_INDEX_BYTES) return null
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (error: Exception) {
            Log.w(MARKET_TAG, "Unable to read cached market index", error)
            null
        }
    }

    suspend fun loadCatalog(
        source: PluginMarketSource,
        forceRefresh: Boolean
    ): PluginMarketLoadResult = withContext(Dispatchers.IO) {
        val canonicalIndexUrl = canonicalMarketSourceUrl(source.url)
            ?: return@withContext PluginMarketLoadResult.Failure(PluginMarketLoadError.INVALID_INDEX)
        if (!forceRefresh) {
            val cached = readCachedIndex(source)
            if (cached != null) {
                val parsed = decodePluginMarketCatalog(cached, canonicalIndexUrl)
                if (parsed != null) {
                    return@withContext PluginMarketLoadResult.Success(parsed, fromCache = true)
                }
            }
        }
        val candidates = PluginDownloadTransport.buildTransportCandidates(appContext, canonicalIndexUrl)
        val fetched = if (candidates.size <= 1) {
            val targetUrl = candidates.singleOrNull()?.url?.toHttpUrlOrNull() ?: canonicalIndexUrl
            fetchSingleIndexBytes(targetUrl)
        } else {
            fetchRacingIndexBytes(candidates, canonicalIndexUrl)
        }
        when (fetched) {
            is IndexFetchResult.Failure -> PluginMarketLoadResult.Failure(fetched.error)
            is IndexFetchResult.Success -> {
                val catalog = fetched.catalog
                    ?: decodeIndexBytes(fetched.bytes, canonicalIndexUrl)
                    ?: return@withContext PluginMarketLoadResult.Failure(PluginMarketLoadError.INVALID_INDEX)
                writeCache(source, fetched.bytes)
                PluginMarketLoadResult.Success(catalog, fromCache = false)
            }
        }
    }

    private sealed interface IndexFetchResult {
        data class Success(
            val bytes: ByteArray,
            val catalog: PluginMarketCatalog? = null
        ) : IndexFetchResult

        data class Failure(val error: PluginMarketLoadError) : IndexFetchResult
    }

    private sealed interface IndexRaceResult {
        data class Valid(
            val bytes: ByteArray,
            val catalog: PluginMarketCatalog,
            val mirrorPrefix: String?
        ) : IndexRaceResult

        data class Failed(val error: PluginMarketLoadError) : IndexRaceResult
    }

    private suspend fun fetchSingleIndexBytes(url: HttpUrl): IndexFetchResult = try {
        PluginDownloadTransport.executeSuspend(client, url) { response ->
            readIndexResponse(response)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: IOException) {
        Log.w(MARKET_TAG, "Failed to fetch market index")
        IndexFetchResult.Failure(PluginMarketLoadError.NETWORK)
    } catch (error: Exception) {
        Log.w(MARKET_TAG, "Failed to decode market index response", error)
        IndexFetchResult.Failure(PluginMarketLoadError.NETWORK)
    }

    private suspend fun fetchRacingIndexBytes(
        candidates: List<MirrorCandidateUrl>,
        canonicalIndexUrl: HttpUrl
    ): IndexFetchResult = coroutineScope {
        val results = Channel<IndexRaceResult>(Channel.UNLIMITED)
        val jobs = candidates.map { candidate ->
            launch {
                results.trySend(fetchRacingCandidate(candidate, canonicalIndexUrl))
            }
        }
        var winner: IndexRaceResult.Valid? = null
        val failures = ArrayList<PluginMarketLoadError>()
        try {
            for (received in candidates.indices) {
                when (val result = results.receive()) {
                    is IndexRaceResult.Valid -> {
                        winner = result
                        jobs.forEach { it.cancel() }
                        break
                    }

                    is IndexRaceResult.Failed -> failures += result.error
                }
            }
        } finally {
            jobs.forEach { it.cancel() }
            results.close()
        }
        val valid = winner
        if (valid != null) {
            PluginDownloadTransport.rememberWorkingMirror(valid.mirrorPrefix)
            IndexFetchResult.Success(valid.bytes, valid.catalog)
        } else {
            val error = when {
                failures.any { it == PluginMarketLoadError.TOO_LARGE } ->
                    PluginMarketLoadError.TOO_LARGE

                failures.any { it == PluginMarketLoadError.INVALID_INDEX } ->
                    PluginMarketLoadError.INVALID_INDEX

                else -> PluginMarketLoadError.NETWORK
            }
            IndexFetchResult.Failure(error)
        }
    }

    private suspend fun fetchRacingCandidate(
        candidate: MirrorCandidateUrl,
        canonicalIndexUrl: HttpUrl
    ): IndexRaceResult {
        val url = candidate.url.toHttpUrlOrNull()
        if (url == null || !url.isHttps) {
            return failedRaceCandidate(candidate, PluginMarketLoadError.NETWORK)
        }
        val minuteStamp = (System.currentTimeMillis() / 60_000L).toString()
        val stampedUrl = url.newBuilder()
            .setQueryParameter("t", minuteStamp)
            .build()
        return try {
            PluginDownloadTransport.executeSuspend(raceClient, stampedUrl) { response ->
                when (val read = readIndexResponse(response)) {
                    is IndexFetchResult.Failure -> failedRaceCandidate(candidate, read.error)
                    is IndexFetchResult.Success -> {
                        val catalog = decodeIndexBytes(read.bytes, canonicalIndexUrl)
                        if (catalog == null) {
                            failedRaceCandidate(candidate, PluginMarketLoadError.INVALID_INDEX)
                        } else {
                            IndexRaceResult.Valid(read.bytes, catalog, candidate.mirrorPrefix)
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            Log.w(MARKET_TAG, "Failed to fetch market index candidate")
            failedRaceCandidate(candidate, PluginMarketLoadError.NETWORK)
        } catch (error: Exception) {
            Log.w(MARKET_TAG, "Failed to decode market index response", error)
            failedRaceCandidate(candidate, PluginMarketLoadError.NETWORK)
        }
    }

    private fun failedRaceCandidate(
        candidate: MirrorCandidateUrl,
        error: PluginMarketLoadError
    ): IndexRaceResult.Failed {
        candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
        return IndexRaceResult.Failed(error)
    }

    private fun readIndexResponse(response: Response): IndexFetchResult {
        if (!response.isSuccessful) {
            return IndexFetchResult.Failure(PluginMarketLoadError.NETWORK)
        }
        if (response.body.contentLength() > MAX_MARKET_INDEX_BYTES.toLong()) {
            return IndexFetchResult.Failure(PluginMarketLoadError.TOO_LARGE)
        }
        val source = response.body.source()
        if (source.request(MAX_MARKET_INDEX_BYTES.toLong() + 1L)) {
            return IndexFetchResult.Failure(PluginMarketLoadError.TOO_LARGE)
        }
        val bytes = source.readByteArray()
        return when {
            bytes.isEmpty() -> IndexFetchResult.Failure(PluginMarketLoadError.INVALID_INDEX)
            bytes.size > MAX_MARKET_INDEX_BYTES ->
                IndexFetchResult.Failure(PluginMarketLoadError.TOO_LARGE)

            else -> IndexFetchResult.Success(bytes)
        }
    }

    private fun decodeIndexBytes(bytes: ByteArray, canonicalIndexUrl: HttpUrl): PluginMarketCatalog? {
        val raw = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: Exception) {
            return null
        }
        return decodePluginMarketCatalog(raw, canonicalIndexUrl)
    }

    private fun writeCache(source: PluginMarketSource, bytes: ByteArray) {
        try {
            writeBytesAtomically(cacheFileFor(source), bytes)
        } catch (error: Exception) {
            Log.w(MARKET_TAG, "Failed to write market index cache", error)
        }
    }

    private fun cacheFileFor(source: PluginMarketSource): File {
        val name = sha256Hex(source.url.toByteArray(Charsets.UTF_8)) + MARKET_CACHE_FILE_EXTENSION
        return File(cacheDir, name)
    }

    private fun readStoredSources(): List<PluginMarketSource> = try {
        if (!sourcesFile.isFile) return emptyList()
        val raw = sourcesFile.readBytes()
        if (raw.isEmpty()) return emptyList()
        val root = MARKET_SOURCES_JSON.parseToJsonElement(String(raw, Charsets.UTF_8)) as? JsonObject
            ?: return emptyList()
        val version = (root["schemaVersion"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.content
            ?.toIntOrNull()
        if (version != MARKET_SOURCES_SCHEMA_VERSION) return emptyList()
        val array = root["sources"] as? JsonArray ?: return emptyList()
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.stringValue("id") ?: return@mapNotNull null
            val url = obj.stringValue("url") ?: return@mapNotNull null
            val name = obj.stringValue("name").orEmpty()
            val enabled = (obj["enabled"] as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.content
                ?.toBooleanStrictOrNull()
                ?: true
            PluginMarketSource(
                id = id,
                name = name,
                url = url,
                enabled = enabled,
                isBuiltIn = id == OFFICIAL_MARKET_ID
            )
        }
    } catch (error: Exception) {
        Log.w(MARKET_TAG, "Failed to read stored market sources; using defaults", error)
        emptyList()
    }

    private fun loadSourcesLocked(): List<PluginMarketSource> = loadSources()

    private fun writeSourcesLocked(sources: List<PluginMarketSource>): Boolean = try {
        val json = buildJsonObject {
            put("schemaVersion", MARKET_SOURCES_SCHEMA_VERSION)
            put(
                "sources",
                buildJsonArray {
                    sources.forEach { source ->
                        add(
                            buildJsonObject {
                                put("id", source.id)
                                put("name", source.name)
                                put("url", source.url)
                                put("enabled", source.enabled)
                            }
                        )
                    }
                }
            )
        }
        writeBytesAtomically(sourcesFile, json.toString().toByteArray(Charsets.UTF_8))
        true
    } catch (error: Exception) {
        Log.w(MARKET_TAG, "Failed to persist market sources", error)
        false
    }
}

internal fun canonicalMarketSourceUrl(raw: String): HttpUrl? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_PLUGIN_MARKET_URL_LENGTH) return null
    return pluginScriptDownloadUrl(trimmed)
        ?.takeIf { it.toString().length <= MAX_PLUGIN_MARKET_URL_LENGTH }
}

private fun customSourceId(url: HttpUrl): String {
    val digest = sha256Hex(url.toString().toByteArray(Charsets.UTF_8))
    return "custom-" + digest.take(12)
}

private fun JsonObject.stringValue(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}
