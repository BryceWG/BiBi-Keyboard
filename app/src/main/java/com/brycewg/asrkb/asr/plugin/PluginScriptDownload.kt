// Fetches user-selected plugin files independently of the recognition HTTP bridge.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal fun pluginScriptDownloadUrl(value: String): HttpUrl? = value.trim()
    .takeIf { it.startsWith("https://", ignoreCase = true) }
    ?.toHttpUrlOrNull()
    ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }

internal class PluginDownloadTooLargeException : IOException()

internal class PluginScriptHashMismatchException : IOException()

internal object PluginScriptDownload {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun read(url: HttpUrl): String = readCandidateBytes(url)
        .decodeToString(throwOnInvalidSequence = true)

    /**
     * Downloads a plugin script and rejects content whose SHA-256 differs from [expectedSha256]
     * before any manifest parsing or repository write can happen.
     */
    suspend fun readVerified(url: HttpUrl, expectedSha256: String): String {
        val bytes = readCandidateBytes(url)
        if (sha256Hex(bytes) != expectedSha256) {
            throw PluginScriptHashMismatchException()
        }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    suspend fun read(context: Context, url: HttpUrl): String = readWithCandidates(context, url, expectedSha256 = null)

    suspend fun readVerified(context: Context, url: HttpUrl, expectedSha256: String): String = readWithCandidates(context, url, expectedSha256 = expectedSha256)

    private suspend fun readWithCandidates(
        context: Context,
        url: HttpUrl,
        expectedSha256: String?
    ): String {
        val candidates = PluginDownloadTransport.buildTransportCandidates(context, url)
        var lastError: IOException? = null
        var sawHashMismatch = false
        for (candidate in candidates) {
            val candidateUrl = candidate.url.toHttpUrlOrNull()?.takeIf { it.isHttps }
            if (candidateUrl == null) {
                lastError = IOException("Invalid plugin download URL")
                candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
                continue
            }
            try {
                val bytes = readCandidateBytes(candidateUrl)
                if (expectedSha256 != null && sha256Hex(bytes) != expectedSha256) {
                    sawHashMismatch = true
                    candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
                    continue
                }
                PluginDownloadTransport.rememberWorkingMirror(candidate.mirrorPrefix)
                return bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (error: PluginDownloadTooLargeException) {
                throw error
            } catch (error: IOException) {
                lastError = error
                candidate.mirrorPrefix?.let(PluginDownloadTransport::clearPreferredMirrorIf)
            }
        }
        if (sawHashMismatch) {
            throw PluginScriptHashMismatchException()
        }
        throw lastError ?: IOException("Plugin download failed")
    }

    private suspend fun readCandidateBytes(url: HttpUrl): ByteArray = PluginDownloadTransport.executeSuspend(client, url) { response ->
        if (!response.isSuccessful) {
            throw IOException("Plugin download returned HTTP ${response.code}")
        }
        val source = response.body.source()
        if (source.request(ASR_PLUGIN_SOURCE_MAX_BYTES.toLong() + 1)) {
            throw PluginDownloadTooLargeException()
        }
        val bytes = source.readByteArray()
        if (bytes.size > ASR_PLUGIN_SOURCE_MAX_BYTES) {
            throw PluginDownloadTooLargeException()
        }
        bytes
    }
}
