// Session-scoped OkHttp call/WebSocket tracker with idempotent cancellation for plugin bridges.
package com.brycewg.asrkb.plugin.core

import okhttp3.Call
import okhttp3.WebSocket

/**
 * Tracks in-flight network calls and WebSockets for one plugin session.
 *
 * [cancelAll] permanently marks the session canceled and cancels every currently tracked call and
 * WebSocket. Calls/sockets tracked after cancellation are canceled immediately and rejected by
 * their `track` methods; repeated cancellation and untracking are idempotent.
 */
internal class PluginSessionConnectionTracker : AutoCloseable {
    private val lock = Any()
    private val activeCalls = LinkedHashSet<Call>()
    private val activeSockets = LinkedHashSet<WebSocket>()
    private var canceled = false

    val isCanceled: Boolean
        get() = synchronized(lock) { canceled }

    fun track(call: Call): Boolean {
        val accepted = synchronized(lock) {
            if (canceled) {
                false
            } else {
                activeCalls += call
                true
            }
        }
        if (!accepted) {
            call.cancel()
        }
        return accepted
    }

    fun untrack(call: Call) {
        synchronized(lock) {
            activeCalls.remove(call)
        }
    }

    fun track(socket: WebSocket): Boolean {
        val accepted = synchronized(lock) {
            if (canceled) {
                false
            } else {
                activeSockets += socket
                true
            }
        }
        if (!accepted) {
            socket.cancel()
        }
        return accepted
    }

    fun untrack(socket: WebSocket) {
        synchronized(lock) {
            activeSockets.remove(socket)
        }
    }

    fun cancelAll() {
        val (callsToCancel, socketsToCancel) = synchronized(lock) {
            canceled = true
            val calls = activeCalls.toList()
            val sockets = activeSockets.toList()
            activeCalls.clear()
            activeSockets.clear()
            calls to sockets
        }
        callsToCancel.forEach { it.cancel() }
        socketsToCancel.forEach { it.cancel() }
    }

    override fun close() = cancelAll()
}
