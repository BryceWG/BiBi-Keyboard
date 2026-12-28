/**
 * 插件下载公共传输辅助：镜像候选排序与受控 HTTPS 重定向。
 * 调用方的 OkHttpClient 必须关闭自动重定向，由这里逐跳校验协议与凭据。
 *
 * 归属模块：asr/plugin
 */
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import com.brycewg.asrkb.ui.DownloadSourceConfig
import com.brycewg.asrkb.ui.MirrorCandidateUrl
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal object PluginDownloadTransport {
    const val MAX_HTTPS_REDIRECTS = 5

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    @Volatile
    private var lastWorkingMirrorPrefix: String? = null

    fun preferredMirrorPrefix(): String? = lastWorkingMirrorPrefix

    fun rememberWorkingMirror(prefix: String?) {
        if (prefix != null) {
            lastWorkingMirrorPrefix = prefix
        }
    }

    fun clearPreferredMirrorIf(prefix: String) {
        if (lastWorkingMirrorPrefix == prefix) {
            lastWorkingMirrorPrefix = null
        }
    }

    fun buildTransportCandidates(
        context: Context,
        canonicalUrl: HttpUrl
    ): List<MirrorCandidateUrl> = DownloadSourceConfig.buildMirrorCandidates(
        context = context,
        canonicalUrl = canonicalUrl.toString(),
        preferredMirrorPrefix = preferredMirrorPrefix()
    )

    fun execute(client: OkHttpClient, initialUrl: HttpUrl): Response {
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            val request = Request.Builder().url(currentUrl).get().build()
            val response = client.newCall(request).execute()
            if (response.code !in REDIRECT_CODES) {
                return response
            }
            val location = response.header("Location")
            response.close()
            if (redirects >= MAX_HTTPS_REDIRECTS || location.isNullOrBlank()) {
                throw IOException("Plugin download redirect failed")
            }
            currentUrl = resolveValidatedRedirect(currentUrl, location)
            redirects += 1
        }
    }

    /**
     * 挂起执行受控重定向下载。[consume] 在底层 OkHttp 调用仍处于活动状态时读取响应体，
     * 因此协程取消会通过 call.cancel() 中断正在进行的响应体读取并释放连接。
     */
    suspend fun <T> executeSuspend(
        client: OkHttpClient,
        initialUrl: HttpUrl,
        consume: (Response) -> T
    ): T {
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            val outcome = executeHopSuspend(client, currentUrl) { response ->
                if (response.code in REDIRECT_CODES) {
                    val location = response.header("Location")
                    if (redirects >= MAX_HTTPS_REDIRECTS || location.isNullOrBlank()) {
                        throw IOException("Plugin download redirect failed")
                    }
                    val nextUrl = resolveValidatedRedirect(currentUrl, location)
                    HopOutcome.Redirect(nextUrl)
                } else {
                    HopOutcome.Result(consume(response))
                }
            }
            when (outcome) {
                is HopOutcome.Redirect -> {
                    currentUrl = outcome.url
                    redirects += 1
                }

                is HopOutcome.Result -> return outcome.value
            }
        }
    }

    private suspend fun <T> executeHopSuspend(
        client: OkHttpClient,
        url: HttpUrl,
        consume: (Response) -> T
    ): T = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        if (!continuation.isActive) {
            call.cancel()
            return@suspendCancellableCoroutine
        }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    val value = try {
                        response.use(consume)
                    } catch (error: Exception) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(error)
                        }
                        return
                    }
                    if (continuation.isActive) {
                        continuation.resume(value)
                    }
                }
            }
        )
    }

    private fun resolveValidatedRedirect(currentUrl: HttpUrl, location: String): HttpUrl {
        val resolved = try {
            currentUrl.resolve(location)
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw IOException("Invalid plugin download redirect location")
        val next = resolved.newBuilder().fragment(null).build()
        if (!next.isHttps ||
            next.username.isNotEmpty() ||
            next.password.isNotEmpty() ||
            next.host.isBlank()
        ) {
            throw IOException("Insecure plugin download redirect target")
        }
        return next
    }

    private sealed interface HopOutcome<out T> {
        data class Redirect(val url: HttpUrl) : HopOutcome<Nothing>

        data class Result<T>(val value: T) : HopOutcome<T>
    }
}
