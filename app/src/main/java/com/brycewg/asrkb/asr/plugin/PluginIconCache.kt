// Bounded memory/disk cache and safe decoder for provider icons.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.plugin.core.writeBytesAtomically
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

private const val MEMORY_CACHE_MAX_ENTRIES = 48
private const val ICON_CACHE_DIR_NAME = "plugin_icons"
private const val MAX_ICON_RESPONSE_BYTES = 256 * 1024
private const val MAX_ICON_DIMENSION_PX = 256
private const val MAX_ICON_URL_LENGTH = 2048
private const val ICON_IO_TIMEOUT_SECONDS = 10L
private const val BUNDLED_ASSET_ROOT = "plugins"
private const val ASSET_CACHE_KEY_PREFIX = "asset:"
private const val DISK_CACHE_FILE_EXTENSION = ".bin"

private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
private val RIFF_MAGIC = byteArrayOf(0x52, 0x49, 0x46, 0x46)
private val WEBP_MAGIC = byteArrayOf(0x57, 0x45, 0x42, 0x50)

/**
 * Loads provider icons from bundled APK assets or HTTPS URLs with a 48-entry memory LRU and a
 * per-URL disk cache. Remote failures are cached in memory for the current session and never
 * throw to callers. Decoding is bounded to 256px per side with a 256 KiB response limit.
 */
internal object PluginIconCache {
    private data class RemoteIconPayload(
        val bytes: ByteArray,
        val bitmap: ImageBitmap
    )

    private val memoryCache = LruCache<String, ImageBitmap>(MEMORY_CACHE_MAX_ENTRIES)
    private val failedUrls = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()
    private val generation = AtomicLong(0L)
    private val _revision = MutableStateFlow(0L)

    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(ICON_IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(ICON_IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(ICON_IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Reads `assets/plugins/<relativeAssetPath>` and caches the decoded bitmap. Missing or invalid
     * assets return null so callers can render the semantic placeholder without failing.
     */
    fun loadBundledAsset(context: Context, relativeAssetPath: String): ImageBitmap? {
        if (!isSafeBundledAssetPath(relativeAssetPath)) return null
        val cacheKey = ASSET_CACHE_KEY_PREFIX + relativeAssetPath
        memoryCache.get(cacheKey)?.let { return it }
        val appContext = context.applicationContext ?: context
        val bytes = try {
            appContext.assets.open("$BUNDLED_ASSET_ROOT/$relativeAssetPath").use { stream ->
                stream.readBytes()
            }
        } catch (_: IOException) {
            return null
        } catch (_: Exception) {
            return null
        } catch (_: OutOfMemoryError) {
            return null
        }
        val decoded = decodeIconBytes(bytes) ?: return null
        memoryCache.put(cacheKey, decoded)
        return decoded
    }

    /**
     * Loads a remote HTTPS icon from memory, disk, or network in that order. Concurrent requests
     * for the same URL share one download. Failed URLs are skipped for the remainder of the
     * current cache generation until [refreshIcon] clears them.
     */
    suspend fun loadRemoteIcon(context: Context, url: String): ImageBitmap? {
        if (!isValidRemoteIconUrl(url)) {
            failedUrls.add(url)
            return null
        }
        memoryCache.get(url)?.let { return it }
        if (url in failedUrls) return null
        val existing = inFlight[url]
        if (existing != null) return existing.await()

        val appContext = context.applicationContext ?: context
        val expectedGeneration = generation.get()
        lateinit var newJob: Deferred<ImageBitmap?>
        newJob = scope.async(start = CoroutineStart.LAZY) {
            try {
                loadRemoteIconInternal(appContext, url, expectedGeneration)
            } finally {
                inFlight.remove(url, newJob)
            }
        }
        val prior = inFlight.putIfAbsent(url, newJob)
        if (prior != null) {
            newJob.cancel()
            return prior.await()
        }
        newJob.start()
        return newJob.await()
    }

    /**
     * Clears memory, disk, and failure cache entries for the remote URLs in [icon], then bumps
     * [revision] so visible icons reload from the network.
     */
    suspend fun refreshIcon(context: Context, icon: PluginIconSpec?) {
        val urls = listOfNotNull(
            icon?.lightUrl?.takeIf { it.isNotBlank() },
            icon?.darkUrl?.takeIf { it.isNotBlank() }
        ).distinct()
        if (urls.isEmpty()) return
        generation.incrementAndGet()
        urls.forEach { url ->
            memoryCache.remove(url)
            failedUrls.remove(url)
            inFlight.remove(url)
        }
        val appContext = context.applicationContext ?: context
        withContext(Dispatchers.IO) {
            urls.forEach { url ->
                try {
                    diskCacheFile(appContext, url).delete()
                } catch (_: Exception) {
                    // Cache cleanup is best-effort; a stale entry is still validated on next read.
                }
            }
        }
        _revision.update { it + 1 }
    }

    private fun loadRemoteIconInternal(
        context: Context,
        url: String,
        expectedGeneration: Long
    ): ImageBitmap? {
        val cacheFile = diskCacheFile(context, url)
        val cachedBytes = readBytesWithinLimit(cacheFile, MAX_ICON_RESPONSE_BYTES)
        if (cachedBytes != null) {
            val decoded = decodeIconBytes(cachedBytes)
            if (decoded != null) {
                if (generation.get() == expectedGeneration) {
                    memoryCache.put(url, decoded)
                }
                return decoded
            }
            try {
                cacheFile.delete()
            } catch (_: Exception) {
                // Ignore deletion failures for a corrupt cache entry.
            }
        }
        if (generation.get() != expectedGeneration) return null
        val downloaded = fetchRemoteBytes(context, url) ?: run {
            if (generation.get() == expectedGeneration) failedUrls.add(url)
            return null
        }
        if (generation.get() == expectedGeneration) {
            try {
                writeBytesAtomically(cacheFile, downloaded.bytes)
            } catch (_: Exception) {
                // Disk caching is best-effort; the decoded memory entry still serves this session.
            }
            memoryCache.put(url, downloaded.bitmap)
        }
        return downloaded.bitmap
    }

    private fun fetchRemoteBytes(context: Context, url: String): RemoteIconPayload? {
        val canonicalUrl = pluginScriptDownloadUrl(url) ?: return null
        val candidates = PluginDownloadTransport.buildTransportCandidates(context, canonicalUrl)
        for (candidate in candidates) {
            val candidateUrl = pluginScriptDownloadUrl(candidate.url)
            if (candidateUrl == null) {
                candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
                continue
            }
            val bytes = fetchCandidateBytes(candidateUrl)
            if (bytes == null || bytes.isEmpty() || bytes.size > MAX_ICON_RESPONSE_BYTES) {
                candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
                continue
            }
            val decoded = decodeIconBytes(bytes)
            if (decoded == null) {
                candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
                continue
            }
            PluginDownloadTransport.rememberWorkingMirror(candidate.mirrorPrefix)
            return RemoteIconPayload(bytes = bytes, bitmap = decoded)
        }
        return null
    }

    private fun fetchCandidateBytes(url: HttpUrl): ByteArray? = try {
        PluginDownloadTransport.execute(client, url).use { response ->
            if (!response.isSuccessful) {
                null
            } else {
                val body = response.body
                if (body.contentLength() > MAX_ICON_RESPONSE_BYTES.toLong()) {
                    null
                } else {
                    val source = body.source()
                    if (source.request(MAX_ICON_RESPONSE_BYTES.toLong() + 1L)) {
                        null
                    } else {
                        val bytes = source.readByteArray()
                        if (bytes.isEmpty() || bytes.size > MAX_ICON_RESPONSE_BYTES) null else bytes
                    }
                }
            }
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun decodeIconBytes(bytes: ByteArray): ImageBitmap? {
        if (!hasSupportedIconMagic(bytes)) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return null
            var sample = 1L
            while (scaledDimension(width, sample) > MAX_ICON_DIMENSION_PX ||
                scaledDimension(height, sample) > MAX_ICON_DIMENSION_PX
            ) {
                sample = sample shl 1
                if (sample > Int.MAX_VALUE.toLong()) return null
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample.toInt()
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: return null
            if (bitmap.width <= 0 ||
                bitmap.height <= 0 ||
                bitmap.width > MAX_ICON_DIMENSION_PX ||
                bitmap.height > MAX_ICON_DIMENSION_PX
            ) {
                bitmap.recycle()
                return null
            }
            bitmap.asImageBitmap()
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun scaledDimension(dimension: Int, sample: Long): Long = (dimension.toLong() + sample - 1L) / sample

    private fun hasSupportedIconMagic(bytes: ByteArray): Boolean {
        if (bytes.size >= PNG_MAGIC.size && PNG_MAGIC.indices.all { bytes[it] == PNG_MAGIC[it] }) {
            return true
        }
        return bytes.size >= 12 &&
            RIFF_MAGIC.indices.all { bytes[it] == RIFF_MAGIC[it] } &&
            WEBP_MAGIC.indices.all { bytes[8 + it] == WEBP_MAGIC[it] }
    }

    private fun readBytesWithinLimit(file: File, maxBytes: Int): ByteArray? = try {
        if (!file.isFile) {
            null
        } else {
            val length = file.length()
            if (length <= 0L || length > maxBytes.toLong()) {
                null
            } else {
                val bytes = file.readBytes()
                if (bytes.isEmpty() || bytes.size > maxBytes) null else bytes
            }
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun diskCacheFile(context: Context, url: String): File {
        val directory = File((context.applicationContext ?: context).cacheDir, ICON_CACHE_DIR_NAME)
        val name = sha256Hex(url.toByteArray(Charsets.UTF_8)) + DISK_CACHE_FILE_EXTENSION
        return File(directory, name)
    }

    private fun isValidRemoteIconUrl(url: String): Boolean {
        if (url.length > MAX_ICON_URL_LENGTH) return false
        if (url != url.trim()) return false
        return pluginScriptDownloadUrl(url) != null
    }

    private fun isSafeBundledAssetPath(path: String): Boolean {
        if (path.isBlank()) return false
        return path.split('/').all { segment ->
            segment.isNotEmpty() &&
                segment != "." &&
                segment != ".." &&
                segment.none { ch -> ch == '\\' || ch == ':' || ch.code < 0x20 }
        }
    }
}
