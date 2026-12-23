// Guarded runtime HTTP bridge for single-file ASR plugins (host.http request seam).
package com.brycewg.asrkb.asr.plugin.bridge

import com.brycewg.asrkb.asr.ApiLogMeta
import com.brycewg.asrkb.asr.ApiLogRecorder
import com.brycewg.asrkb.asr.AsrHttpClientProvider
import com.brycewg.asrkb.asr.plugin.AsrPluginLogRedaction
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.plugin.core.AudioBufferLease
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.PluginAudioHandleAccess
import com.brycewg.asrkb.plugin.core.PluginHttpUrlPolicy
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import com.brycewg.asrkb.store.ApiLogStore
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink

private const val TAG = "PluginHttpBridge"
private val ALLOWED_HTTP_METHODS = setOf("GET", "POST", "PUT", "DELETE")
private val FORBIDDEN_TRANSPORT_HEADERS = setOf(
    "host",
    "content-length",
    "transfer-encoding",
    "connection",
    "keep-alive",
    "proxy-connection",
    "proxy-authorization",
    "proxy-authenticate",
    "te",
    "trailer",
    "upgrade",
    "http2-settings",
    "expect"
)
private val HEADER_NAME_REGEX = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
private val LOG_MULTIPART_NAME_REGEX = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,63}")
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
private const val RESPONSE_READ_CHUNK_BYTES = 8192L
private const val MAX_RETURNED_REQUEST_IDS = 512

internal class PluginHttpValidationException(message: String) : IllegalArgumentException(message)

internal class PluginHttpSessionCanceledException : CancellationException("Plugin HTTP session is canceled")

internal class PluginHttpResponseTooLargeException(val maxBytes: Int) : IOException("Plugin HTTP response body exceeds $maxBytes bytes")

internal data class PluginHttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val timeoutMs: Long? = null,
    val jsonBody: JsonElement? = null,
    val textBody: String? = null,
    val rawAudioHandle: AudioHandle? = null,
    val multipart: List<PluginHttpMultipartPart>? = null,
    val logModel: String? = null,
    val logRequestStructure: String? = null
)

internal data class PluginHttpMultipartPart(
    val name: String,
    val value: String? = null,
    val audioHandle: AudioHandle? = null,
    val fileName: String? = null,
    val contentType: String? = null
)

internal data class PluginHttpResponse(
    val requestId: String,
    val status: Int,
    val ok: Boolean,
    val headers: Map<String, String>,
    val text: String
)

/**
 * OkHttp tag carrying API Log/request correlation metadata. API log record IDs reuse
 * [requestId] directly so no secondary recordId mapping is needed.
 */
internal data class PluginHttpRequestTag(
    val requestId: String,
    val providerId: String = "",
    val logModel: String = "",
    val logRequestStructure: String = ""
)

internal data class PluginHttpLogEntry(
    val requestId: String,
    val request: Request,
    val meta: ApiLogMeta,
    val httpCode: Int,
    val durationMs: Long,
    val canceled: Boolean,
    val failureType: String? = null,
    /**
     * Raw response body text attached only for debug sinks that opt in through
     * [PluginHttpLogSink.captureResponsePreview]. It is the same already-bounded text returned to
     * the plugin, never re-read; transient, and must be redacted and truncated before a sink
     * retains or forwards it. Always null for production sinks, failures, and `redactErrorBody`.
     */
    val responseText: String? = null
)

/**
 * Injection seam for plugin HTTP API logs.
 *
 * [PRODUCTION] writes through [ApiLogRecorder]/[ApiLogStore]. Trial/debug runs must inject
 * [DISABLED] or a custom sink that does not call the production store.
 */
internal interface PluginHttpLogSink {
    /**
     * Whether the bridge should attach the bounded raw response text to the terminal
     * [PluginHttpLogEntry]. Production sinks keep this false; debug/trial sinks opting in must
     * perform redaction and length-bounding synchronously before retaining the preview.
     */
    val captureResponsePreview: Boolean
        get() = false

    fun record(entry: PluginHttpLogEntry)

    fun markBusinessError(recordId: String, errorSummary: String): Boolean

    companion object {
        val PRODUCTION: PluginHttpLogSink = object : PluginHttpLogSink {
            override fun record(entry: PluginHttpLogEntry) {
                ApiLogRecorder.recordPluginHttp(
                    request = entry.request,
                    meta = entry.meta,
                    requestId = entry.requestId,
                    httpCode = entry.httpCode,
                    durationMs = entry.durationMs,
                    canceled = entry.canceled,
                    failureType = entry.failureType
                )
            }

            override fun markBusinessError(recordId: String, errorSummary: String): Boolean = ApiLogStore.markBusinessError(recordId, errorSummary)
        }

        val DISABLED: PluginHttpLogSink = object : PluginHttpLogSink {
            override fun record(entry: PluginHttpLogEntry) = Unit

            override fun markBusinessError(recordId: String, errorSummary: String): Boolean = false
        }
    }
}

/**
 * Guarded plugin HTTP client for one plugin session.
 *
 * Trust boundary:
 * - URL scheme is restricted to http/https, method to GET/POST/PUT/DELETE, and the actual
 *   canonical host must pass [urlPolicy] before any lease is acquired or network call is made.
 *   Redirects are disabled; 3xx responses are returned as-is.
 * - Plugins may provide ordinary request headers, but transport/routing headers such as `Host`,
 *   `Content-Length`, `Transfer-Encoding`, `Connection`, proxy headers, and upgrade headers are
 *   rejected so the plugin cannot override the actual target or HTTP framing.
 * - Body forms are mutually exclusive: JSON, text, raw [AudioHandle], or multipart. Audio bodies
 *   write the lease's original byte reference directly to Okio without copying through a string.
 * - Timeout scope: the bridge does not impose a per-call or session deadline. An explicit
 *   `options.timeoutMs` is applied as that call's OkHttp callTimeout; otherwise the supplied
 *   [baseClient] callTimeout is inherited unchanged. Host entry points own outer processing
 *   timeouts and cancellation.
 * - [connectionTracker] cancels all in-flight calls on session cancellation. Response bodies are
 *   always closed, all audio leases are closed idempotently, and response text is byte-bounded.
 * - Each tracked call writes exactly one terminal log record through [logSink] using the same
 *   [PluginHttpRequestTag.requestId] as record id. Production logging only stores controlled,
 *   host-derived summaries (config role=MODEL for model, body metadata for request structure,
 *   status/error type for failures) and never persists plugin free-text
 *   logModel/logRequestStructure/summary. Only an opt-in debug sink receives the already-bounded
 *   response text on that same terminal record; the body is never re-read. Trial runs must inject
 *   a non-production sink such as [PluginHttpLogSink.DISABLED] or an in-memory debug sink.
 *
 * The caller must construct [urlPolicy] from the plugin manifest and the user's persisted
 * role="endpoint" config values only; schema defaults and script-supplied config/URL values never
 * authorize dynamic hosts.
 */
internal class PluginHttpBridge(
    private val urlPolicy: PluginHttpUrlPolicy,
    private val audioHandles: PluginAudioHandleAccess,
    private val connectionTracker: PluginSessionConnectionTracker = PluginSessionConnectionTracker(),
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val baseClient: OkHttpClient = defaultPluginHttpClient(),
    private val providerId: String = "",
    private val logRedaction: AsrPluginLogRedaction = AsrPluginLogRedaction(),
    private val defaultModel: String = "",
    private val logSource: String = "",
    private val logSink: PluginHttpLogSink = PluginHttpLogSink.PRODUCTION,
    private val credentialValues: List<String> = emptyList()
) : AutoCloseable {
    /**
     * Convenience constructor deriving the allowlist from [manifest.configSchema] and
     * [manifest.allowedDomains]. [savedConfigValues] must be the user's persisted raw profile
     * values; never pass a map merged with schema defaults or script-provided values. Trial runs
     * must inject a non-production sink such as [PluginHttpLogSink.DISABLED] or an in-memory
     * debug sink.
     */
    constructor(
        manifest: AsrPluginManifest,
        savedConfigValues: Map<String, ConfigValue>,
        audioHandles: PluginAudioHandleAccess,
        connectionTracker: PluginSessionConnectionTracker = PluginSessionConnectionTracker(),
        maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
        baseClient: OkHttpClient = defaultPluginHttpClient(),
        logSource: String = "",
        logSink: PluginHttpLogSink = PluginHttpLogSink.PRODUCTION
    ) : this(
        urlPolicy = PluginHttpUrlPolicy(
            allowedDomains = manifest.allowedDomains,
            allowUserConfiguredEndpointHost = manifest.allowUserConfiguredEndpointHost,
            schema = manifest.configSchema,
            savedConfigValues = savedConfigValues
        ),
        audioHandles = audioHandles,
        connectionTracker = connectionTracker,
        maxResponseBytes = maxResponseBytes,
        baseClient = baseClient,
        providerId = manifest.id.value,
        logRedaction = manifest.logRedaction,
        defaultModel = resolveDefaultPluginModel(manifest.configSchema, savedConfigValues),
        logSource = logSource,
        logSink = logSink,
        credentialValues = manifest.configSchema.filter { field ->
            field.role == ConfigFieldRole.CREDENTIAL ||
                field.type == ConfigFieldType.SECRET ||
                field.type == ConfigFieldType.SECRET_LIST
        }.flatMap { field ->
            when (val value = savedConfigValues[field.key] ?: field.defaultValue) {
                is ConfigValue.StringValue -> listOf(value.value)
                is ConfigValue.StringListValue -> value.value
                else -> emptyList()
            }
        }.map(String::trim).filter(String::isNotEmpty)
    )

    private val returnedRequestLock = Any()
    private val returnedRequestIds = LinkedHashSet<String>()

    init {
        require(maxResponseBytes > 0) { "maxResponseBytes must be > 0" }
    }

    /**
     * Validates and executes one plugin HTTP request. Cancellation of the calling coroutine or
     * [cancelAll] cancels the underlying OkHttp call and releases all response/audio resources.
     *
     * The calling coroutine is the sole terminal API Log committer: OkHttp callbacks only close
     * transport/lease resources, return a result/error, and remember the received status code;
     * cancellation hooks only cancel the call and release resources. The final success/canceled/
     * failure record is written back in [request] after deciding with coroutine and tracker state,
     * before a success result or cancellation propagates to the caller.
     */
    suspend fun request(options: PluginHttpRequest): PluginHttpResponse {
        currentCoroutineContext().ensureActive()
        if (connectionTracker.isCanceled) throw PluginHttpSessionCanceledException()

        val url = urlPolicy.resolveAllowedUrl(options.url)
        val method = validateMethod(options.method)
        val bodySpec = resolveBodySpec(options)
        if (method == "GET" && bodySpec != null) {
            failHttpValidation("GET requests must not have a body")
        }
        val contentTypeOverride = validateHeaders(options.headers, bodySpec)
        val timeoutMs = validateRequestTimeoutMs(options.timeoutMs)

        val requestId = UUID.randomUUID().toString()
        val requestTag = PluginHttpRequestTag(
            requestId = requestId,
            providerId = providerId,
            logModel = options.logModel.orEmpty(),
            logRequestStructure = options.logRequestStructure.orEmpty()
        )
        val apiLogMeta = buildApiLogMeta(bodySpec)
        val resources = RequestResources()
        val prepared = try {
            currentCoroutineContext().ensureActive()
            if (connectionTracker.isCanceled) throw PluginHttpSessionCanceledException()
            val body = buildRequestBody(bodySpec, contentTypeOverride, resources)
            val request = buildHttpRequest(url, method, options.headers, body, requestTag, apiLogMeta)
            val startedNs = System.nanoTime()
            val call = callClient(timeoutMs).newCall(request)
            if (!connectionTracker.track(call)) {
                call.cancel()
                throw PluginHttpSessionCanceledException()
            }
            PreparedHttpCall(request = request, call = call, startedNs = startedNs)
        } catch (t: Throwable) {
            resources.close()
            throw t
        }
        val logState = PluginHttpCallLogState(
            requestId = requestId,
            request = prepared.request,
            meta = apiLogMeta,
            startedNs = prepared.startedNs,
            logSink = logSink
        )
        try {
            currentCoroutineContext().ensureActive()
            if (connectionTracker.isCanceled) throw PluginHttpSessionCanceledException()
            val response = awaitResponse(prepared.call, logState, resources)
            currentCoroutineContext().ensureActive()
            if (connectionTracker.isCanceled) throw PluginHttpSessionCanceledException()
            val debugResponseText = if (logSink.captureResponsePreview && !logRedaction.redactErrorBody) {
                response.text
            } else {
                null
            }
            logState.record(
                httpCode = response.status,
                canceled = false,
                responseText = debugResponseText
            )
            rememberReturnedRequest(requestId)
            return response
        } catch (t: CancellationException) {
            logState.record(httpCode = logState.currentHttpCode, canceled = true)
            throw t
        } catch (t: Throwable) {
            val canceled = connectionTracker.isCanceled || !currentCoroutineContext().isActive
            logState.record(
                httpCode = logState.currentHttpCode,
                canceled = canceled,
                failureType = if (canceled) null else failureTypeName(t)
            )
            if (connectionTracker.isCanceled) throw PluginHttpSessionCanceledException()
            throw t
        } finally {
            connectionTracker.untrack(prepared.call)
            resources.close()
        }
    }

    /**
     * Marks the API Log record of a response returned by this bridge as a business failure.
     *
     * Only request IDs returned by [request] from this bridge instance are eligible. [summary] is
     * accepted for SDK parity but intentionally not persisted; only a normalized [code] is
     * recorded. Returns true only when an existing log record was updated.
     */
    fun markBusinessError(requestId: String, code: Any?, summary: String = ""): Boolean {
        if (requestId.isBlank()) return false
        val returned = synchronized(returnedRequestLock) { requestId in returnedRequestIds }
        if (!returned) return false
        val errorSummary = ApiLogRecorder.pluginBusinessErrorSummary(
            code = code,
            redactErrorBody = logRedaction.redactErrorBody
        )
        return logSink.markBusinessError(requestId, errorSummary)
    }

    /** Cancels all in-flight requests and rejects future requests for this session. */
    fun cancelAll() = connectionTracker.cancelAll()

    override fun close() = cancelAll()

    private fun rememberReturnedRequest(requestId: String) {
        synchronized(returnedRequestLock) {
            if (returnedRequestIds.size >= MAX_RETURNED_REQUEST_IDS) {
                returnedRequestIds.remove(returnedRequestIds.first())
            }
            returnedRequestIds += requestId
        }
    }

    private fun buildApiLogMeta(bodySpec: PluginHttpBodySpec?): ApiLogMeta = ApiLogMeta(
        category = "ASR",
        vendor = providerId,
        model = ApiLogRecorder.sanitizePluginLogModel(defaultModel),
        source = logSource,
        requestStructure = buildMultipartLogStructure(bodySpec),
        redactPath = logRedaction.redactPath,
        redactErrorBody = logRedaction.redactErrorBody,
        sensitiveHeaders = logRedaction.sensitiveHeaders
    )

    private fun buildMultipartLogStructure(bodySpec: PluginHttpBodySpec?): String {
        if (bodySpec !is PluginHttpBodySpec.Multipart) return ""
        val names = bodySpec.parts.asSequence().map { part ->
            val name = part.name
            if (LOG_MULTIPART_NAME_REGEX.matches(name) && credentialValues.none { it in name }) name else "[redacted]"
        }.distinct().joinToString(separator = ", ", limit = 12)
        return "multipart fields=$names"
    }

    private fun callClient(timeoutMs: Long?): OkHttpClient {
        val builder = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
        if (timeoutMs != null) {
            builder.callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        }
        return builder.build()
    }

    private fun validateRequestTimeoutMs(requestTimeoutMs: Long?): Long? {
        if (requestTimeoutMs != null && requestTimeoutMs <= 0L) {
            failHttpValidation("timeoutMs must be > 0")
        }
        return requestTimeoutMs
    }

    private fun validateMethod(method: String): String {
        if (method !in ALLOWED_HTTP_METHODS) {
            failHttpValidation("Unsupported HTTP method: $method")
        }
        return method
    }

    private fun resolveBodySpec(options: PluginHttpRequest): PluginHttpBodySpec? {
        val bodies = ArrayList<PluginHttpBodySpec>(4)
        options.jsonBody?.let { bodies += PluginHttpBodySpec.Json(it) }
        options.textBody?.let { bodies += PluginHttpBodySpec.Text(it) }
        options.rawAudioHandle?.let { bodies += PluginHttpBodySpec.RawAudio(it) }
        options.multipart?.let { parts ->
            if (parts.isEmpty()) {
                failHttpValidation("multipart body must contain at least one part")
            }
            parts.forEachIndexed { index, part ->
                validateMultipartPart(part, index)
            }
            bodies += PluginHttpBodySpec.Multipart(parts)
        }
        if (bodies.size > 1) {
            failHttpValidation("HTTP request must specify at most one body form")
        }
        return bodies.singleOrNull()
    }

    private fun validateMultipartPart(part: PluginHttpMultipartPart, index: Int) {
        if (part.name.isBlank() || hasHeaderControl(part.name)) {
            failHttpValidation("multipart[$index].name is invalid")
        }
        if ((part.value == null) == (part.audioHandle == null)) {
            failHttpValidation("multipart[$index] must set exactly one of value or audioHandle")
        }
        val fileName = part.fileName
        if (fileName != null && hasHeaderControl(fileName)) {
            failHttpValidation("multipart[$index].fileName is invalid")
        }
        val contentType = part.contentType
        if (contentType != null) {
            parseMediaType(contentType, "multipart[$index].contentType")
        }
    }

    private fun validateHeaders(headers: Map<String, String>, bodySpec: PluginHttpBodySpec?): MediaType? {
        var contentType: MediaType? = null
        headers.forEach { (name, value) ->
            if (!HEADER_NAME_REGEX.matches(name) || hasHeaderControl(value)) {
                failHttpValidation("Invalid HTTP header")
            }
            val normalizedName = name.lowercase(Locale.ROOT)
            if (normalizedName in FORBIDDEN_TRANSPORT_HEADERS) {
                failHttpValidation("Header '$name' cannot be set by plugins")
            }
            try {
                Headers.Builder().add(name, value)
            } catch (_: IllegalArgumentException) {
                failHttpValidation("Invalid HTTP header")
            }
            if (normalizedName == "content-type") {
                if (bodySpec is PluginHttpBodySpec.Multipart) {
                    failHttpValidation("Content-Type header cannot be set for multipart requests")
                }
                contentType = parseMediaType(value, "Content-Type")
            }
        }
        return contentType
    }

    private fun hasHeaderControl(value: String): Boolean = value.any { ch ->
        ch == '\r' || ch == '\n' || ch == '\u0000' || ch == '\u007F' || (ch.code < 0x20 && ch != '\t')
    }

    private fun parseMediaType(raw: String, fieldName: String): MediaType = raw.toMediaTypeOrNull() ?: failHttpValidation("$fieldName is not a valid media type")

    private fun buildHttpRequest(
        url: HttpUrl,
        method: String,
        headers: Map<String, String>,
        body: RequestBody?,
        requestTag: PluginHttpRequestTag,
        apiLogMeta: ApiLogMeta
    ): Request {
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) ->
            if (body != null && name.equals("Content-Type", ignoreCase = true)) return@forEach
            builder.header(name, value)
        }
        val effectiveBody = when {
            body != null -> body
            method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        builder.method(method, effectiveBody)
        builder.tag(PluginHttpRequestTag::class.java, requestTag)
        builder.tag(ApiLogMeta::class.java, apiLogMeta)
        return builder.build()
    }

    private fun buildRequestBody(
        spec: PluginHttpBodySpec?,
        contentTypeOverride: MediaType?,
        resources: RequestResources
    ): RequestBody? = when (spec) {
        null -> null
        is PluginHttpBodySpec.Json -> {
            val encoded = try {
                spec.element.toString()
            } catch (_: Exception) {
                failHttpValidation("JSON body could not be serialized")
            }
            encoded.toByteArray(Charsets.UTF_8).toRequestBody(contentTypeOverride ?: JSON_MEDIA_TYPE)
        }
        is PluginHttpBodySpec.Text -> spec.value.toByteArray(Charsets.UTF_8).toRequestBody(contentTypeOverride ?: TEXT_MEDIA_TYPE)
        is PluginHttpBodySpec.RawAudio -> {
            val bytes = acquireAudioBytes(spec.handle, resources)
            val mediaType = contentTypeOverride ?: spec.handle.mimeType.toMediaTypeOrNull() ?: OCTET_STREAM_MEDIA_TYPE
            AudioBytesRequestBody(bytes, mediaType)
        }
        is PluginHttpBodySpec.Multipart -> {
            val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
            spec.parts.forEach { part ->
                val partMediaType = part.contentType?.let { parseMediaType(it, "multipart contentType") }
                val audioHandle = part.audioHandle
                if (audioHandle != null) {
                    val bytes = acquireAudioBytes(audioHandle, resources)
                    val mediaType = partMediaType ?: audioHandle.mimeType.toMediaTypeOrNull() ?: OCTET_STREAM_MEDIA_TYPE
                    val fileName = part.fileName ?: audioHandle.fileName
                    builder.addFormDataPart(part.name, fileName, AudioBytesRequestBody(bytes, mediaType))
                } else {
                    val value = part.value ?: failHttpValidation("multipart parts require value or audioHandle")
                    val body = value.toByteArray(Charsets.UTF_8).toRequestBody(partMediaType)
                    builder.addFormDataPart(part.name, part.fileName, body)
                }
            }
            builder.build()
        }
    }

    private fun acquireAudioBytes(handle: AudioHandle, resources: RequestResources): ByteArray {
        val lease = audioHandles.acquireReadable(handle)
        resources.adopt(lease)
        return lease.bytes
    }

    private suspend fun awaitResponse(
        call: Call,
        logState: PluginHttpCallLogState,
        resources: RequestResources
    ): PluginHttpResponse = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            call.cancel()
            resources.close()
        }
        if (!continuation.isActive) {
            call.cancel()
            resources.close()
            return@suspendCancellableCoroutine
        }
        try {
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    resources.close()
                    if (!continuation.isActive) return
                    val failure: Throwable = if (connectionTracker.isCanceled) {
                        PluginHttpSessionCanceledException()
                    } else {
                        e
                    }
                    continuation.resumeWithException(failure)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result: PluginHttpResponse
                    try {
                        result = response.use { httpResponse ->
                            logState.updateHttpCode(httpResponse.code)
                            val text = readBoundedResponseText(
                                body = httpResponse.body,
                                maxBytes = maxResponseBytes,
                                shouldContinue = { continuation.isActive && !connectionTracker.isCanceled }
                            )
                            PluginHttpResponse(
                                requestId = logState.requestId,
                                status = httpResponse.code,
                                ok = httpResponse.isSuccessful,
                                headers = responseHeaders(httpResponse.headers),
                                text = text
                            )
                        }
                    } catch (t: Throwable) {
                        resources.close()
                        if (!continuation.isActive) return
                        val failure: Throwable = if (connectionTracker.isCanceled) {
                            PluginHttpSessionCanceledException()
                        } else {
                            t
                        }
                        continuation.resumeWithException(failure)
                        return
                    }
                    resources.close()
                    if (!continuation.isActive) return
                    if (connectionTracker.isCanceled) {
                        continuation.resumeWithException(PluginHttpSessionCanceledException())
                    } else {
                        continuation.resume(result)
                    }
                }
            })
        } catch (t: Throwable) {
            resources.close()
            if (continuation.isActive) {
                val failure: Throwable = if (connectionTracker.isCanceled) PluginHttpSessionCanceledException() else t
                continuation.resumeWithException(failure)
            }
        }
    }

    private fun readBoundedResponseText(
        body: ResponseBody,
        maxBytes: Int,
        shouldContinue: () -> Boolean
    ): String {
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes.toLong()) {
            throw PluginHttpResponseTooLargeException(maxBytes)
        }
        val source = body.source()
        val buffer = Buffer()
        var total = 0L
        while (true) {
            if (!shouldContinue()) throw IOException("Plugin HTTP request canceled")
            val remainingLimit = maxBytes.toLong() + 1L - total
            val read = source.read(buffer, minOf(RESPONSE_READ_CHUNK_BYTES, remainingLimit))
            if (read == -1L) break
            total += read
            if (total > maxBytes.toLong()) {
                throw PluginHttpResponseTooLargeException(maxBytes)
            }
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return buffer.readString(charset)
    }

    private fun responseHeaders(headers: Headers): Map<String, String> {
        val result = LinkedHashMap<String, String>(headers.size)
        for (index in 0 until headers.size) {
            val name = headers.name(index).lowercase(Locale.ROOT)
            val value = headers.value(index)
            val existing = result[name]
            result[name] = if (existing == null) value else "$existing, $value"
        }
        return result
    }

    private class PreparedHttpCall(
        val request: Request,
        val call: Call,
        val startedNs: Long
    )

    private class PluginHttpCallLogState(
        val requestId: String,
        private val request: Request,
        private val meta: ApiLogMeta,
        private val startedNs: Long,
        private val logSink: PluginHttpLogSink
    ) {
        private val recorded = AtomicBoolean(false)
        private val httpCode = AtomicInteger(0)

        val currentHttpCode: Int
            get() = httpCode.get()

        fun updateHttpCode(code: Int) {
            httpCode.set(code)
        }

        fun record(
            httpCode: Int,
            canceled: Boolean,
            failureType: String? = null,
            responseText: String? = null
        ) {
            if (!recorded.compareAndSet(false, true)) return
            try {
                logSink.record(
                    PluginHttpLogEntry(
                        requestId = requestId,
                        request = request,
                        meta = meta,
                        httpCode = httpCode,
                        durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs),
                        canceled = canceled,
                        failureType = failureType,
                        responseText = responseText
                    )
                )
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "Plugin HTTP API log sink failed: ${t.javaClass.simpleName}")
            }
        }
    }

    private class RequestResources : AutoCloseable {
        private val lock = Any()
        private val leases = ArrayList<AudioBufferLease>()
        private var closed = false

        fun adopt(lease: AudioBufferLease) {
            val closeImmediately = synchronized(lock) {
                if (closed) {
                    true
                } else {
                    leases += lease
                    false
                }
            }
            if (closeImmediately) lease.close()
        }

        override fun close() {
            val toClose = synchronized(lock) {
                if (closed) {
                    emptyList()
                } else {
                    closed = true
                    val snapshot = leases.toList()
                    leases.clear()
                    snapshot
                }
            }
            toClose.forEach { it.close() }
        }
    }

    private class AudioBytesRequestBody(
        private val bytes: ByteArray,
        private val mediaType: MediaType?
    ) : RequestBody() {
        override fun contentType(): MediaType? = mediaType

        override fun contentLength(): Long = bytes.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
        }
    }

    private sealed interface PluginHttpBodySpec {
        data class Json(val element: JsonElement) : PluginHttpBodySpec
        data class Text(val value: String) : PluginHttpBodySpec
        data class RawAudio(val handle: AudioHandle) : PluginHttpBodySpec
        data class Multipart(val parts: List<PluginHttpMultipartPart>) : PluginHttpBodySpec
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    }
}

private fun resolveDefaultPluginModel(
    schema: List<ConfigFieldSpec>,
    savedConfigValues: Map<String, ConfigValue>
): String {
    val field = schema.firstOrNull { it.role == ConfigFieldRole.MODEL } ?: return ""
    val saved = (savedConfigValues[field.key] as? ConfigValue.StringValue)?.value
        ?.let { ApiLogRecorder.sanitizePluginLogModel(it) }
        .orEmpty()
    if (saved.isNotEmpty()) return saved
    return (field.defaultValue as? ConfigValue.StringValue)?.value
        ?.let { ApiLogRecorder.sanitizePluginLogModel(it) }
        .orEmpty()
}

private fun failureTypeName(t: Throwable): String = t.javaClass.simpleName.ifBlank { "RequestFailed" }

internal fun defaultPluginHttpClient(): OkHttpClient = AsrHttpClientProvider.newBuilder()
    .eventListener(EventListener.NONE)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

private fun failHttpValidation(message: String): Nothing = throw PluginHttpValidationException(message)
