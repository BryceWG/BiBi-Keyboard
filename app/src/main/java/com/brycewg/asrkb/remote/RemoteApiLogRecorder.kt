/**
 * 远程语音服务请求摘要记录器。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.store.ApiLogStore
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin

private const val REMOTE_API_LOG_CATEGORY = "REMOTE"
private const val REMOTE_API_LOG_SOURCE = "remote"
private const val MAX_SUMMARY_CHARS = 600
private const val MAX_ERROR_CHARS = 240
private const val MAX_VENDOR_CHARS = 120
private const val MAX_MODEL_CHARS = 160
private const val MAX_PATH_CHARS = 200
private const val MAX_HOST_CHARS = 120
private const val MAX_QUERY_KEYS = 20

internal data class RemoteApiLogTarget(
    val host: String,
    val queryKeys: List<String>
)

internal class RemoteApiLogSession internal constructor(
    private val target: RemoteApiLogTarget,
    private val startedMs: Long,
    private val protocol: String,
    private val method: String,
    private val path: String,
    private val defaultVendor: String,
    private val defaultModel: String
) {
    private val lock = Any()
    private var finished = false

    fun finish(
        requestSummary: String,
        requestStructure: String,
        responseSummary: String = "",
        httpCode: Int = 0,
        success: Boolean = false,
        canceled: Boolean = false,
        errorSummary: String = "",
        vendor: String = defaultVendor,
        model: String = defaultModel
    ) {
        synchronized(lock) {
            if (finished) return
            finished = true
            val durationMs = (SystemClock.elapsedRealtime() - startedMs).coerceAtLeast(0L)
            RemoteApiLogRecorder.add(
                target = target,
                vendor = vendor,
                model = model,
                protocol = protocol,
                method = method,
                path = path,
                requestSummary = requestSummary,
                requestStructure = requestStructure,
                responseSummary = responseSummary,
                httpCode = httpCode,
                success = success,
                canceled = canceled,
                durationMs = durationMs,
                errorSummary = errorSummary
            )
        }
    }
}

internal object RemoteApiLogRecorder {
    private const val TAG = "RemoteApiLogRecorder"

    fun begin(
        call: ApplicationCall,
        protocol: String,
        method: String,
        path: String,
        defaultVendor: String,
        defaultModel: String
    ): RemoteApiLogSession = RemoteApiLogSession(
        target = captureTarget(call),
        startedMs = SystemClock.elapsedRealtime(),
        protocol = protocol,
        method = method,
        path = path,
        defaultVendor = defaultVendor,
        defaultModel = defaultModel
    )

    @Synchronized
    internal fun add(
        target: RemoteApiLogTarget,
        vendor: String,
        model: String,
        protocol: String,
        method: String,
        path: String,
        requestSummary: String,
        requestStructure: String,
        responseSummary: String,
        httpCode: Int,
        success: Boolean,
        canceled: Boolean,
        durationMs: Long,
        errorSummary: String
    ) {
        try {
            val safeProtocol = sanitizeInline(protocol, 16).ifBlank { "HTTP" }
            ApiLogStore.add(
                ApiLogStore.ApiLogRecord(
                    category = REMOTE_API_LOG_CATEGORY,
                    vendor = sanitizeInline(vendor, MAX_VENDOR_CHARS).ifBlank { "Remote" },
                    model = sanitizeInline(model, MAX_MODEL_CHARS).ifBlank { safeProtocol },
                    source = REMOTE_API_LOG_SOURCE,
                    protocol = safeProtocol,
                    method = sanitizeInline(method, 16),
                    host = sanitizeHost(target.host),
                    path = sanitizeInline(path, MAX_PATH_CHARS),
                    queryKeys = target.queryKeys,
                    requestSummary = sanitizeInline(requestSummary, MAX_SUMMARY_CHARS),
                    requestStructure = sanitizeInline(requestStructure, 120),
                    responseSummary = sanitizeInline(responseSummary, MAX_SUMMARY_CHARS),
                    httpCode = httpCode.coerceAtLeast(0),
                    success = success,
                    canceled = canceled,
                    durationMs = durationMs.coerceAtLeast(0L),
                    errorSummary = sanitizeInline(errorSummary, MAX_ERROR_CHARS)
                )
            )
        } catch (t: Throwable) {
            try {
                Log.w(TAG, "Failed to record remote API log: ${t.javaClass.simpleName}")
            } catch (_: Throwable) { }
        }
    }

    private fun captureTarget(call: ApplicationCall): RemoteApiLogTarget {
        val host =
            try {
                sanitizeHost(call.request.origin.remoteHost)
            } catch (_: Throwable) {
                ""
            }
        val queryKeys =
            try {
                call.request.queryParameters.names()
                    .toList()
                    .sorted()
                    .asSequence()
                    .map { sanitizeInline(it, 64) }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(MAX_QUERY_KEYS)
                    .toList()
            } catch (_: Throwable) {
                emptyList()
            }
        return RemoteApiLogTarget(host = host, queryKeys = queryKeys)
    }
}

internal fun remoteApiLogModel(protocol: String, vendorId: String?): String {
    val safeVendor = vendorId?.trim().orEmpty()
    return if (safeVendor.isEmpty()) protocol else "$protocol/$safeVendor"
}

internal fun remoteApiLogErrorType(throwable: Throwable): String = throwable.javaClass.simpleName.ifBlank { "error" }

private fun sanitizeHost(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val withoutUserInfo = trimmed.substringAfterLast('@')
    val withoutScheme =
        if (withoutUserInfo.contains("://")) {
            withoutUserInfo.substringAfter("://")
        } else {
            withoutUserInfo
        }
    val hostOnly =
        withoutScheme
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
    return sanitizeInline(hostOnly, MAX_HOST_CHARS)
}

private fun sanitizeInline(value: String, maxLength: Int): String {
    val cleaned =
        buildString(minOf(value.length, maxLength)) {
            for (ch in value) {
                when {
                    ch == '\r' || ch == '\n' || ch == '\t' -> append(' ')
                    ch.code < 0x20 || ch.code == 0x7f -> Unit
                    else -> append(ch)
                }
            }
        }.trim()
    return cleaned.take(maxLength)
}
