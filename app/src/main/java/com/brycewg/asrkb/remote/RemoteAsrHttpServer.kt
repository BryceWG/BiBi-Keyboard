/**
 * 远程 ASR 服务的嵌入式 Ktor HTTP/WebSocket 服务器入口。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.Context
import com.brycewg.asrkb.store.debug.DebugLogManager
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlin.time.Duration.Companion.seconds

internal class RemoteAsrHttpServer(
    private val context: Context,
    private val port: Int,
    private val authGuard: RemoteAuthGuard,
    private val coordinator: RemoteSessionCoordinator,
    private val audioDecoder: RemoteAudioDecoder
) {
    private val lock = Any()
    private var server: EmbeddedServer<*, *>? = null

    fun start() {
        synchronized(lock) {
            if (server != null) return
            val engine =
                embeddedServer(CIO, host = "0.0.0.0", port = port) {
                    install(WebSockets) {
                        pingPeriod = 15.seconds
                        timeout = 30.seconds
                        maxFrameSize = 1024L * 1024L
                        masking = false
                    }
                    routing {
                        installRemoteHealthAndModelsRoutes(authGuard, coordinator)
                        installOpenAiTranscriptionRoute(context, authGuard, coordinator, audioDecoder)
                        installBibiWsRoute(context, authGuard, coordinator)
                        installRemoteFeedbackRoute(context, authGuard)
                    }
                }
            engine.start(wait = false)
            server = engine
            DebugLogManager.logBase(
                context,
                "remote",
                "http_server_started",
                mapOf("port" to port)
            )
        }
    }

    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 2_000L) {
        val engine =
            synchronized(lock) {
                server.also { server = null }
            } ?: return
        try {
            engine.stop(gracePeriodMillis, timeoutMillis)
        } catch (e: Exception) {
            DebugLogManager.logWarning(
                context,
                "remote",
                "http_server_stop_failed",
                throwable = e,
                data = mapOf("port" to port)
            )
        }
        DebugLogManager.logBase(
            context,
            "remote",
            "http_server_stopped",
            mapOf("port" to port)
        )
    }
}
