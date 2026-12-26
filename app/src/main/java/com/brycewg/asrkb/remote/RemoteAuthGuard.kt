/**
 * 远程 ASR 服务端鉴权守卫。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import com.brycewg.asrkb.store.Prefs
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

internal class RemoteAuthGuard(private val prefs: Prefs) {
    fun isAuthorized(authorizationHeader: String?, queryToken: String? = null): Boolean {
        if (prefs.remoteAsrAllowNoAuth) return true
        val expected = prefs.remoteAsrToken
        if (expected.isEmpty()) return false
        val expectedBytes = expected.toByteArray(StandardCharsets.UTF_8)

        val bearerToken = authorizationHeader
            ?.trim()
            ?.takeIf { it.startsWith(BEARER_PREFIX, ignoreCase = true) }
            ?.substring(BEARER_PREFIX.length)
            ?.trim()

        val bearerMatch = bearerToken != null &&
            secureEquals(expectedBytes, bearerToken.toByteArray(StandardCharsets.UTF_8))
        val queryMatch = queryToken != null &&
            secureEquals(expectedBytes, queryToken.toByteArray(StandardCharsets.UTF_8))
        return bearerMatch || queryMatch
    }

    private fun secureEquals(expected: ByteArray, actual: ByteArray): Boolean = MessageDigest.isEqual(expected, actual)

    private companion object {
        const val BEARER_PREFIX = "Bearer "
    }
}
