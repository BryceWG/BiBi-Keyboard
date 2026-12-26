/**
 * 远程 ASR 服务的 OpenAI 兼容非流式转写路由（POST /v1/audio/transcriptions）。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import android.os.SystemClock
import com.brycewg.asrkb.store.debug.DebugLogManager
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROTOCOL_OPENAI_HTTP = "openai_http"
private const val MAX_UPLOAD_BYTES = 25L * 1024L * 1024L
private const val PCM_CHUNK_BYTES = 3200
private const val TRANSCRIPTION_TIMEOUT_MS = 120_000L
private const val ENGINE_READY_TIMEOUT_MS = 30_000L
private const val ENGINE_NOT_READY_EVENT_DRAIN_MS = 300L

private class UploadTooLargeException : Exception()

private data class ParsedUpload(
    val audioBytes: ByteArray,
    val fileName: String?,
    val contentType: String?,
    val responseFormat: String
)

private sealed interface TranscriptionOutcome {
    data class Success(val text: String) : TranscriptionOutcome

    data class Failure(val code: String, val message: String) : TranscriptionOutcome

    data object Timeout : TranscriptionOutcome
}

internal fun Route.installOpenAiTranscriptionRoute(
    context: Context,
    authGuard: RemoteAuthGuard,
    coordinator: RemoteSessionCoordinator,
    audioDecoder: RemoteAudioDecoder
) {
    post("/v1/audio/transcriptions") {
        val apiLog =
            RemoteApiLogRecorder.begin(
                call = call,
                protocol = "HTTP",
                method = "POST",
                path = "/v1/audio/transcriptions",
                defaultVendor = "OpenAI",
                defaultModel = PROTOCOL_OPENAI_HTTP
            )
        var requestSummary = openAiRequestSummary(format = "unknown", audioBytes = 0, audioMs = 0L)
        var logModel = PROTOCOL_OPENAI_HTTP
        fun finishLog(
            statusCode: Int,
            success: Boolean,
            responseSummary: String,
            errorSummary: String = "",
            canceled: Boolean = false
        ) {
            apiLog.finish(
                requestSummary = requestSummary,
                requestStructure = "multipart/form-data",
                responseSummary = responseSummary,
                httpCode = statusCode,
                success = success,
                canceled = canceled,
                errorSummary = errorSummary,
                vendor = "OpenAI",
                model = logModel
            )
        }
        fun finishFailure(status: HttpStatusCode, code: String) {
            finishLog(
                statusCode = status.value,
                success = false,
                responseSummary = "errorCode=$code",
                errorSummary = code
            )
        }
        fun finishCanceled() {
            finishLog(
                statusCode = 0,
                success = false,
                responseSummary = "canceled",
                errorSummary = "canceled",
                canceled = true
            )
        }
        val authorization = call.request.headers[HttpHeaders.Authorization]
        if (!authGuard.isAuthorized(authorization)) {
            call.respondOpenAiError(
                status = HttpStatusCode.Unauthorized,
                message = "Invalid API key",
                type = "invalid_request_error",
                code = "invalid_api_key"
            )
            finishFailure(HttpStatusCode.Unauthorized, "invalid_api_key")
            return@post
        }

        val upload =
            try {
                parseUpload(call, context)
            } catch (e: UploadTooLargeException) {
                DebugLogManager.logBase(
                    context,
                    "remote",
                    "openai_upload_too_large",
                    mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.PayloadTooLarge,
                    message = "File exceeds maximum allowed size of 25 MB",
                    type = "invalid_request_error",
                    code = "file_too_large"
                )
                finishFailure(HttpStatusCode.PayloadTooLarge, "file_too_large")
                return@post
            } catch (e: CancellationException) {
                finishCanceled()
                throw e
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_upload_parse_failed",
                    throwable = e,
                    data = mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.BadRequest,
                    message = "Invalid multipart form data",
                    type = "invalid_request_error",
                    code = "invalid_request"
                )
                finishFailure(HttpStatusCode.BadRequest, "invalid_request")
                return@post
            }
        if (upload == null) {
            call.respondOpenAiError(
                status = HttpStatusCode.BadRequest,
                message = "Missing required form field: file",
                type = "invalid_request_error",
                code = "missing_file"
            )
            finishFailure(HttpStatusCode.BadRequest, "missing_file")
            return@post
        }
        requestSummary =
            openAiRequestSummary(
                format = upload.responseFormat,
                audioBytes = upload.audioBytes.size,
                audioMs = 0L
            )

        val decoded =
            try {
                audioDecoder.decodeToPcm16kMono(
                    upload.audioBytes,
                    upload.fileName,
                    upload.contentType
                )
            } catch (e: CancellationException) {
                finishCanceled()
                throw e
            } catch (e: RemoteAudioDecodeException) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_audio_decode_failed",
                    throwable = e,
                    data = mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.BadRequest,
                    message = "Unable to decode audio file",
                    type = "invalid_request_error",
                    code = "invalid_audio"
                )
                finishFailure(HttpStatusCode.BadRequest, "invalid_audio")
                return@post
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_audio_decode_failed",
                    throwable = e,
                    data = mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.BadRequest,
                    message = "Unable to decode audio file",
                    type = "invalid_request_error",
                    code = "invalid_audio"
                )
                finishFailure(HttpStatusCode.BadRequest, "invalid_audio")
                return@post
            }
        if (decoded.pcm16kMono.isEmpty()) {
            call.respondOpenAiError(
                status = HttpStatusCode.BadRequest,
                message = "Audio contains no decodable samples",
                type = "invalid_request_error",
                code = "invalid_audio"
            )
            finishFailure(HttpStatusCode.BadRequest, "invalid_audio")
            return@post
        }
        requestSummary =
            openAiRequestSummary(
                format = upload.responseFormat,
                audioBytes = upload.audioBytes.size,
                audioMs = decoded.durationMs
            )

        val acquireResult =
            try {
                coordinator.acquireAndStart(PROTOCOL_OPENAI_HTTP)
            } catch (e: CancellationException) {
                finishCanceled()
                throw e
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_session_acquire_failed",
                    throwable = e,
                    data = mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.InternalServerError,
                    message = "Failed to start recognition session",
                    type = "server_error",
                    code = "internal_error"
                )
                finishFailure(HttpStatusCode.InternalServerError, "internal_error")
                return@post
            }
        val lease =
            when (acquireResult) {
                is RemoteSessionAcquireResult.Acquired -> acquireResult.lease
                RemoteSessionAcquireResult.Busy -> {
                    DebugLogManager.logBase(
                        context,
                        "remote",
                        "openai_session_busy",
                        mapOf("protocol" to PROTOCOL_OPENAI_HTTP)
                    )
                    call.respondOpenAiError(
                        status = HttpStatusCode.Conflict,
                        message = "Another recognition session is currently running",
                        type = "invalid_request_error",
                        code = "session_busy"
                    )
                    finishFailure(HttpStatusCode.Conflict, "session_busy")
                    return@post
                }
                is RemoteSessionAcquireResult.Unavailable -> {
                    val code = acquireResult.code.toString()
                    val message = acquireResult.message
                    val status =
                        if (code == "500") {
                            HttpStatusCode.InternalServerError
                        } else {
                            HttpStatusCode.ServiceUnavailable
                        }
                    DebugLogManager.logWarning(
                        context,
                        "remote",
                        "openai_session_unavailable",
                        data =
                        mapOf(
                            "protocol" to PROTOCOL_OPENAI_HTTP,
                            "code" to code
                        )
                    )
                    call.respondOpenAiError(
                        status = status,
                        message = message,
                        type = "server_error",
                        code = code
                    )
                    finishLog(
                        statusCode = status.value,
                        success = false,
                        responseSummary = "errorCode=$code",
                        errorSummary = "session_unavailable"
                    )
                    return@post
                }
            }
        logModel = remoteApiLogModel(PROTOCOL_OPENAI_HTTP, lease.vendorId)

        val outcome =
            try {
                transcribeWithLease(context, lease, decoded.pcm16kMono)
            } catch (e: CancellationException) {
                finishCanceled()
                throw e
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_transcription_exception",
                    throwable = e,
                    data = mapOf("sessionId" to lease.sessionId)
                )
                TranscriptionOutcome.Failure(
                    code = "internal_error",
                    message = "Internal server error"
                )
            } finally {
                withContext(NonCancellable) {
                    closeLeaseSafely(context, lease)
                }
            }

        when (outcome) {
            is TranscriptionOutcome.Timeout -> {
                DebugLogManager.logBase(
                    context,
                    "remote",
                    "openai_transcription_timeout",
                    mapOf(
                        "protocol" to PROTOCOL_OPENAI_HTTP,
                        "sessionId" to lease.sessionId
                    )
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.GatewayTimeout,
                    message = "Recognition timed out",
                    type = "server_error",
                    code = "upstream_timeout"
                )
                finishFailure(HttpStatusCode.GatewayTimeout, "upstream_timeout")
            }
            is TranscriptionOutcome.Failure -> {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "openai_transcription_failed",
                    data =
                    mapOf(
                        "protocol" to PROTOCOL_OPENAI_HTTP,
                        "sessionId" to lease.sessionId,
                        "code" to outcome.code
                    )
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.InternalServerError,
                    message = outcome.message,
                    type = "server_error",
                    code = outcome.code
                )
                finishFailure(HttpStatusCode.InternalServerError, outcome.code)
            }
            is TranscriptionOutcome.Success -> {
                when (upload.responseFormat) {
                    "text" -> {
                        call.respondText(
                            outcome.text,
                            ContentType.parse("text/plain; charset=utf-8"),
                            HttpStatusCode.OK
                        )
                    }
                    "verbose_json" -> {
                        val body =
                            buildJsonObject {
                                put("task", "transcribe")
                                put("text", outcome.text)
                                put("duration", decoded.durationMs / 1000.0)
                            }.toString()
                        call.respondText(body, ContentType.Application.Json, HttpStatusCode.OK)
                    }
                    else -> {
                        val body =
                            buildJsonObject {
                                put("text", outcome.text)
                            }.toString()
                        call.respondText(body, ContentType.Application.Json, HttpStatusCode.OK)
                    }
                }
                finishLog(
                    statusCode = HttpStatusCode.OK.value,
                    success = true,
                    responseSummary = "format=${upload.responseFormat}; textChars=${outcome.text.length}"
                )
            }
        }
    }
}

private fun openAiRequestSummary(
    format: String,
    audioBytes: Int,
    audioMs: Long
): String {
    val safeFormat = format.trim().ifBlank { "unknown" }
    return "format=$safeFormat; audioBytes=${audioBytes.coerceAtLeast(0)}; audioMs=${audioMs.coerceAtLeast(0L)}"
}

private suspend fun parseUpload(
    call: io.ktor.server.application.ApplicationCall,
    context: Context
): ParsedUpload? {
    val multipart = call.receiveMultipart(formFieldLimit = MAX_UPLOAD_BYTES)
    var audioBytes: ByteArray? = null
    var fileName: String? = null
    var contentType: String? = null
    var responseFormat = "json"

    multipart.forEachPart { part ->
        try {
            when (part) {
                is PartData.FileItem -> {
                    if (part.name == "file" && audioBytes == null) {
                        val channel = part.provider()
                        val bytes = readCappedBytes(channel, MAX_UPLOAD_BYTES)
                        audioBytes = bytes
                        fileName = part.originalFileName
                        contentType = part.contentType?.toString()
                    }
                }
                is PartData.FormItem -> {
                    if (part.name == "response_format") {
                        responseFormat =
                            when (part.value.trim().lowercase(Locale.ROOT)) {
                                "text" -> "text"
                                "verbose_json" -> "verbose_json"
                                else -> "json"
                            }
                    }
                }
                else -> Unit
            }
        } finally {
            try {
                part.release()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context,
                    "remote",
                    "multipart_release_failed",
                    throwable = e
                )
            }
        }
    }

    val bytes = audioBytes ?: return null
    return ParsedUpload(
        audioBytes = bytes,
        fileName = fileName,
        contentType = contentType,
        responseFormat = responseFormat
    )
}

private suspend fun readCappedBytes(
    channel: ByteReadChannel,
    maxBytes: Long
): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read == -1) break
        if (read == 0) {
            if (channel.isClosedForRead) break
            continue
        }
        total += read
        if (total > maxBytes) throw UploadTooLargeException()
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

private suspend fun transcribeWithLease(
    context: Context,
    lease: RemoteSessionLease,
    pcm: ByteArray
): TranscriptionOutcome {
    val readyStartMs = SystemClock.elapsedRealtime()
    val ready =
        try {
            lease.awaitReady(ENGINE_READY_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLogManager.logWarning(
                context,
                "remote",
                "openai_engine_ready_failed",
                throwable = e,
                data = mapOf("sessionId" to lease.sessionId)
            )
            return TranscriptionOutcome.Failure(
                code = "session_error",
                message = "Failed to stream audio to recognition session"
            )
        }
    val awaitReadyMs = SystemClock.elapsedRealtime() - readyStartMs
    DebugLogManager.logBase(
        context,
        "remote",
        "openai_engine_ready",
        mapOf(
            "protocol" to PROTOCOL_OPENAI_HTTP,
            "sessionId" to lease.sessionId,
            "ready" to ready,
            "awaitReadyMs" to awaitReadyMs
        )
    )
    if (!ready) {
        consumeTerminalEventOrNull(lease, ENGINE_NOT_READY_EVENT_DRAIN_MS)?.let { return it }
        return TranscriptionOutcome.Failure(
            code = "engine_not_ready",
            message = "Recognition engine did not become ready in time"
        )
    }
    try {
        var offset = 0
        while (offset < pcm.size) {
            currentCoroutineContext().ensureActive()
            val end = minOf(offset + PCM_CHUNK_BYTES, pcm.size)
            val chunk =
                if (offset == 0 && end == pcm.size) {
                    pcm
                } else {
                    pcm.copyOfRange(offset, end)
                }
            lease.pushPcmSuspending(chunk, 16000, 1)
            offset = end
        }
        lease.stop()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return TranscriptionOutcome.Failure(
            code = "session_error",
            message = "Failed to stream audio to recognition session"
        )
    }

    val outcome =
        withTimeoutOrNull(TRANSCRIPTION_TIMEOUT_MS) {
            awaitTerminalOutcome(lease)
        } ?: return TranscriptionOutcome.Timeout
    return outcome
}

private suspend fun consumeTerminalEventOrNull(
    lease: RemoteSessionLease,
    timeoutMs: Long
): TranscriptionOutcome? = withTimeoutOrNull(timeoutMs) {
    for (event in lease.events) {
        when (event) {
            is RemoteSessionEvent.Final ->
                return@withTimeoutOrNull TranscriptionOutcome.Success(event.text)
            is RemoteSessionEvent.Error ->
                return@withTimeoutOrNull TranscriptionOutcome.Failure(
                    code = event.code.toString(),
                    message = event.message
                )
            is RemoteSessionEvent.Done ->
                return@withTimeoutOrNull TranscriptionOutcome.Failure(
                    code = "session_closed",
                    message = "Recognition session ended without a final result"
                )
            else -> Unit
        }
    }
    null
}

private suspend fun awaitTerminalOutcome(lease: RemoteSessionLease): TranscriptionOutcome {
    for (event in lease.events) {
        when (event) {
            is RemoteSessionEvent.Final -> return TranscriptionOutcome.Success(event.text)
            is RemoteSessionEvent.Error ->
                return TranscriptionOutcome.Failure(
                    code = event.code.toString(),
                    message = event.message
                )
            is RemoteSessionEvent.Done ->
                return TranscriptionOutcome.Failure(
                    code = "session_closed",
                    message = "Recognition session ended without a final result"
                )
            else -> Unit
        }
    }
    return TranscriptionOutcome.Failure(
        code = "session_closed",
        message = "Recognition session ended without a final result"
    )
}

private suspend fun closeLeaseSafely(
    context: Context,
    lease: RemoteSessionLease
) {
    try {
        lease.close()
    } catch (e: Exception) {
        DebugLogManager.logWarning(
            context,
            "remote",
            "lease_close_failed",
            throwable = e,
            data = mapOf("sessionId" to lease.sessionId)
        )
    }
}
