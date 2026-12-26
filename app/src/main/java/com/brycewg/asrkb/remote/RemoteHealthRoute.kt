/**
 * 远程 ASR 服务的健康检查与 OpenAI 兼容模型列表路由。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import com.brycewg.asrkb.BuildConfig
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun Route.installRemoteHealthAndModelsRoutes(
    authGuard: RemoteAuthGuard,
    coordinator: RemoteSessionCoordinator
) {
    get("/health") {
        val body =
            buildJsonObject {
                put("status", "ok")
                put("busy", coordinator.isBusy)
                put("version", BuildConfig.VERSION_NAME)
                put("protocolVersion", 1)
                put(
                    "capabilities",
                    buildJsonArray {
                        RemoteProtocolSeams.advertisedCapabilities().forEach { add(it) }
                    }
                )
            }.toString()
        call.respondText(body, ContentType.Application.Json, HttpStatusCode.OK)
    }

    get("/v1/models") {
        val apiLog =
            RemoteApiLogRecorder.begin(
                call = call,
                protocol = "HTTP",
                method = "GET",
                path = "/v1/models",
                defaultVendor = "Remote",
                defaultModel = "models"
            )
        val authorization = call.request.headers[HttpHeaders.Authorization]
        if (!authGuard.isAuthorized(authorization)) {
            call.respondOpenAiError(
                status = HttpStatusCode.Unauthorized,
                message = "Invalid API key",
                type = "invalid_request_error",
                code = "invalid_api_key"
            )
            apiLog.finish(
                requestSummary = "list=models",
                requestStructure = "json",
                responseSummary = "errorCode=invalid_api_key",
                httpCode = HttpStatusCode.Unauthorized.value,
                success = false,
                errorSummary = "invalid_api_key"
            )
            return@get
        }

        val models =
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("id", "bibi-default")
                        put("object", "model")
                        put("created", 0)
                        put("owned_by", "bibi")
                    }
                )
                add(
                    buildJsonObject {
                        put("id", "whisper-1")
                        put("object", "model")
                        put("created", 0)
                        put("owned_by", "openai")
                    }
                )
            }
        val body =
            buildJsonObject {
                put("object", "list")
                put("data", models)
            }.toString()
        call.respondText(body, ContentType.Application.Json, HttpStatusCode.OK)
        apiLog.finish(
            requestSummary = "list=models",
            requestStructure = "json",
            responseSummary = "models=${models.size}",
            httpCode = HttpStatusCode.OK.value,
            success = true
        )
    }
}

internal suspend fun ApplicationCall.respondOpenAiError(
    status: HttpStatusCode,
    message: String,
    type: String,
    code: String
) {
    val body =
        buildJsonObject {
            put(
                "error",
                buildJsonObject {
                    put("message", message)
                    put("type", type)
                    put("code", code)
                }
            )
        }.toString()
    respondText(body, ContentType.Application.Json, status)
}
