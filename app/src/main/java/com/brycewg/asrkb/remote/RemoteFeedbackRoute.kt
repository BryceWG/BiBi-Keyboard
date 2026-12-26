/**
 * 远程 ASR 服务的 BiBi Remote Protocol 编辑反馈接缝（POST /v1/bibi/feedback）。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import com.brycewg.asrkb.store.debug.DebugLogManager
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_FEEDBACK_BODY_BYTES = 64 * 1024
private val VALID_FEEDBACK_EVENTS = setOf("user_edit", "accepted", "reverted")

private class FeedbackBodyTooLargeException : Exception()

internal fun Route.installRemoteFeedbackRoute(
    context: Context,
    authGuard: RemoteAuthGuard
) {
    post("/v1/bibi/feedback") {
        val apiLog =
            RemoteApiLogRecorder.begin(
                call = call,
                protocol = "HTTP",
                method = "POST",
                path = "/v1/bibi/feedback",
                defaultVendor = "Feedback",
                defaultModel = "feedback"
            )
        val unknownSummary = "event=unknown; hasSessionId=false; originalChars=0; editedChars=0"
        val authorization = call.request.headers[HttpHeaders.Authorization]
        if (!authGuard.isAuthorized(authorization)) {
            call.respondOpenAiError(
                status = HttpStatusCode.Unauthorized,
                message = "Invalid API key",
                type = "invalid_request_error",
                code = "invalid_api_key"
            )
            apiLog.finish(
                requestSummary = unknownSummary,
                requestStructure = "json_feedback",
                responseSummary = "errorCode=invalid_api_key",
                httpCode = HttpStatusCode.Unauthorized.value,
                success = false,
                errorSummary = "invalid_api_key"
            )
            return@post
        }

        val bodyBytes =
            try {
                readCappedFeedbackBody(call, MAX_FEEDBACK_BODY_BYTES)
            } catch (e: CancellationException) {
                apiLog.finish(
                    requestSummary = unknownSummary,
                    requestStructure = "json_feedback",
                    responseSummary = "canceled",
                    canceled = true,
                    errorSummary = "canceled"
                )
                throw e
            } catch (e: FeedbackBodyTooLargeException) {
                call.respondOpenAiError(
                    status = HttpStatusCode.PayloadTooLarge,
                    message = "Feedback body exceeds maximum allowed size",
                    type = "invalid_request_error",
                    code = "payload_too_large"
                )
                apiLog.finish(
                    requestSummary = unknownSummary,
                    requestStructure = "json_feedback",
                    responseSummary = "errorCode=payload_too_large",
                    httpCode = HttpStatusCode.PayloadTooLarge.value,
                    success = false,
                    errorSummary = "payload_too_large"
                )
                return@post
            } catch (e: Exception) {
                DebugLogManager.logWarning(
                    context = context,
                    category = "remote",
                    event = "feedback_read_failed",
                    throwable = e
                )
                call.respondOpenAiError(
                    status = HttpStatusCode.BadRequest,
                    message = "Invalid request body",
                    type = "invalid_request_error",
                    code = "invalid_request"
                )
                apiLog.finish(
                    requestSummary = unknownSummary,
                    requestStructure = "json_feedback",
                    responseSummary = "errorCode=invalid_request",
                    httpCode = HttpStatusCode.BadRequest.value,
                    success = false,
                    errorSummary = "invalid_request"
                )
                return@post
            }

        val feedback = parseRemoteFeedbackEvent(String(bodyBytes, Charsets.UTF_8))
        if (feedback == null) {
            call.respondOpenAiError(
                status = HttpStatusCode.BadRequest,
                message = "Invalid feedback payload",
                type = "invalid_request_error",
                code = "invalid_feedback"
            )
            apiLog.finish(
                requestSummary = unknownSummary,
                requestStructure = "json_feedback",
                responseSummary = "errorCode=invalid_feedback",
                httpCode = HttpStatusCode.BadRequest.value,
                success = false,
                errorSummary = "invalid_feedback"
            )
            return@post
        }
        val requestSummary =
            buildString {
                append("event=").append(feedback.event)
                append("; hasSessionId=").append(!feedback.sessionId.isNullOrBlank())
                append("; originalChars=").append(feedback.originalText.length)
                append("; editedChars=").append(feedback.editedText?.length ?: 0)
            }

        RemoteProtocolSeams.dispatchFeedback(feedback)
        DebugLogManager.logBase(
            context = context,
            category = "remote",
            event = "feedback_received",
            data = mapOf("event" to feedback.event)
        )
        call.respondText(
            buildJsonObject { put("accepted", true) }.toString(),
            ContentType.Application.Json,
            HttpStatusCode.Accepted
        )
        apiLog.finish(
            requestSummary = requestSummary,
            requestStructure = "json_feedback",
            responseSummary = "accepted=true",
            httpCode = HttpStatusCode.Accepted.value,
            success = true
        )
    }
}

private suspend fun readCappedFeedbackBody(
    call: io.ktor.server.application.ApplicationCall,
    maxBytes: Int
): ByteArray {
    val channel = call.receiveChannel()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read == -1) break
        if (read == 0) {
            if (channel.isClosedForRead) break
            continue
        }
        total += read
        if (total > maxBytes) throw FeedbackBodyTooLargeException()
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

private fun parseRemoteFeedbackEvent(raw: String): RemoteFeedbackEvent? {
    val element =
        try {
            Json.parseToJsonElement(raw)
        } catch (_: Exception) {
            return null
        }
    val obj = element as? JsonObject ?: return null
    val event = obj.stringField("event")?.trim().orEmpty()
    if (event !in VALID_FEEDBACK_EVENTS) return null
    val originalText = obj.stringField("originalText") ?: return null
    if (originalText.isBlank()) return null
    val editedText = obj.stringField("editedText")
    if (event == "user_edit" && editedText.isNullOrBlank()) return null
    val app =
        (obj["app"] as? JsonObject)?.let { appObj ->
            RemoteAppContext(
                id = appObj.stringField("id"),
                name = appObj.stringField("name")
            )
        }
    return RemoteFeedbackEvent(
        version = obj.intField("version") ?: 1,
        sessionId = obj.stringField("sessionId"),
        event = event,
        originalText = originalText,
        editedText = editedText,
        app = app,
        timestampMs = obj.longField("timestampMs")
    )
}

private fun JsonObject.stringField(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

private fun JsonObject.longField(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
