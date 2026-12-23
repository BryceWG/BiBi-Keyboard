// Fetches user-selected plugin files independently of the recognition HTTP bridge.
package com.brycewg.asrkb.asr.plugin

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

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

    suspend fun read(url: HttpUrl): String = readBytes(Request.Builder().url(url).build())
        .decodeToString(throwOnInvalidSequence = true)

    /**
     * Downloads a plugin script and rejects content whose SHA-256 differs from [expectedSha256]
     * before any manifest parsing or repository write can happen.
     */
    suspend fun readVerified(url: HttpUrl, expectedSha256: String): String {
        val bytes = readBytes(Request.Builder().url(url).build())
        if (sha256Hex(bytes) != expectedSha256) {
            throw PluginScriptHashMismatchException()
        }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private suspend fun readBytes(request: Request): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use {
                        if (!it.isSuccessful) throw IOException("Plugin download returned HTTP ${it.code}")
                        val source = it.body.source()
                        if (source.request(ASR_PLUGIN_SOURCE_MAX_BYTES.toLong() + 1)) {
                            throw PluginDownloadTooLargeException()
                        }
                        source.readByteArray()
                    }
                } catch (error: IOException) {
                    continuation.resumeWithException(error)
                    return
                }
                continuation.resume(bytes)
            }
        })
    }
}
