// Pure HTTP(S)/WebSocket URL validation and manifest/endpoint host authorization for plugin host bridges.
package com.brycewg.asrkb.plugin.core

import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val DOMAIN_CHARS_REGEX = Regex("^[a-z0-9.-]+$")
private val DOMAIN_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

internal sealed interface PluginAllowedDomainParseResult {
    data class Valid(val normalized: String) : PluginAllowedDomainParseResult
    data class Invalid(val message: String) : PluginAllowedDomainParseResult
}

/** Shared domain format parser used by manifest validation and runtime URL policy. */
internal fun parsePluginAllowedDomain(raw: String): PluginAllowedDomainParseResult {
    if (raw.isEmpty() || raw != raw.trim()) {
        return PluginAllowedDomainParseResult.Invalid("must be a domain without surrounding whitespace")
    }
    val lower = raw.lowercase(Locale.ROOT)
    val wildcard = lower.startsWith("*.")
    val host = if (wildcard) lower.substring(2) else lower
    if (host.isEmpty() || host.length > 253 || !DOMAIN_CHARS_REGEX.matches(host)) {
        return PluginAllowedDomainParseResult.Invalid("must be a valid domain or wildcard domain")
    }
    if (host.startsWith('.') || host.endsWith('.') || host.contains("..")) {
        return PluginAllowedDomainParseResult.Invalid("must be a valid domain or wildcard domain")
    }
    val labels = host.split('.')
    if (wildcard && labels.size < 2) {
        return PluginAllowedDomainParseResult.Invalid("wildcard domains must contain at least two labels")
    }
    if (labels.any { it.length > 63 || !DOMAIN_LABEL_REGEX.matches(it) }) {
        return PluginAllowedDomainParseResult.Invalid("must be a valid domain or wildcard domain")
    }
    return PluginAllowedDomainParseResult.Valid(if (wildcard) "*.$host" else host)
}

internal class DomainNotAllowedException(val host: String) : IllegalArgumentException("Host '$host' is not allowed by plugin manifest")

internal class PluginHttpUrlValidationException(message: String) : IllegalArgumentException(message)

/**
 * Pure host allowlist policy for one plugin session.
 *
 * Manifest allowed domains support exact hosts and subdomain-only wildcards (`*.example.com`).
 * Dynamic HTTP endpoint hosts are derived only from explicitly saved string values of schema fields
 * whose role is [ConfigFieldRole.ENDPOINT] with an http/https scheme, and only when
 * [allowUserConfiguredEndpointHost] is true. `host.ws` additionally accepts explicitly saved
 * ws/wss endpoint hosts, while http/https endpoint hosts remain valid for WebSocket derivation on
 * the same host. Explicit ws/wss endpoints never extend `host.http` authorization.
 * Schema defaults, effective config defaults, and per-request/script-supplied values are never
 * consulted as authorization.
 */
internal class PluginHttpUrlPolicy(
    allowedDomains: Set<String>,
    allowUserConfiguredEndpointHost: Boolean = false,
    schema: List<ConfigFieldSpec> = emptyList(),
    savedConfigValues: Map<String, ConfigValue> = emptyMap()
) {
    private val exactDomains: Set<String>
    private val wildcardDomains: Set<String>
    private val dynamicHttpEndpointHosts: Set<String>
    private val dynamicWsEndpointHosts: Set<String>

    init {
        val exact = LinkedHashSet<String>()
        val wildcard = LinkedHashSet<String>()
        allowedDomains.forEach { raw ->
            val normalized = when (val parsed = parsePluginAllowedDomain(raw)) {
                is PluginAllowedDomainParseResult.Valid -> parsed.normalized
                is PluginAllowedDomainParseResult.Invalid -> return@forEach
            }
            if (normalized.startsWith("*.")) {
                wildcard += normalized.substring(2)
            } else {
                exact += normalized
            }
        }
        exactDomains = exact
        wildcardDomains = wildcard
        if (allowUserConfiguredEndpointHost) {
            val savedHosts = extractSavedEndpointHosts(schema, savedConfigValues)
            dynamicHttpEndpointHosts = savedHosts.http
            dynamicWsEndpointHosts = savedHosts.http + savedHosts.ws
        } else {
            dynamicHttpEndpointHosts = emptySet()
            dynamicWsEndpointHosts = emptySet()
        }
    }

    /** Parses an http/https URL, checks its canonical host, and returns the canonical URL. */
    fun resolveAllowedUrl(rawUrl: String): HttpUrl {
        if (rawUrl.isBlank()) failUrlValidation("HTTP URL must not be blank")
        val url = rawUrl.toHttpUrlOrNull() ?: failUrlValidation("Invalid HTTP(S) URL")
        if (url.scheme != "http" && url.scheme != "https") {
            failUrlValidation("Only http and https URLs are supported")
        }
        val host = canonicalizeHost(url.host)
        if (!isHostAllowed(host)) {
            throw DomainNotAllowedException(host)
        }
        return url
    }

    /**
     * Parses a ws/wss URL, converts it to the canonical http/https URL used by OkHttp WebSocket
     * requests, and checks its host against the WebSocket allowlist.
     */
    fun resolveAllowedWsUrl(rawUrl: String): HttpUrl {
        if (rawUrl.isBlank()) failUrlValidation("WebSocket URL must not be blank")
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd <= 0) failUrlValidation("Invalid WebSocket URL")
        val scheme = rawUrl.substring(0, schemeEnd).lowercase(Locale.ROOT)
        val httpScheme = when (scheme) {
            "ws" -> "http"
            "wss" -> "https"
            else -> failUrlValidation("Only ws and wss URLs are supported")
        }
        val url = (httpScheme + rawUrl.substring(schemeEnd)).toHttpUrlOrNull()
            ?: failUrlValidation("Invalid WebSocket URL")
        val host = canonicalizeHost(url.host)
        if (!isWsHostAllowed(host)) {
            throw DomainNotAllowedException(host)
        }
        return url
    }

    /** Checks a canonical/lowercased request host against the HTTP allowlist entries. */
    fun isHostAllowed(rawHost: String): Boolean {
        val host = canonicalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (isManifestHostAllowed(host) || host in dynamicHttpEndpointHosts) return true
        return false
    }

    /** Checks a canonical/lowercased request host against the WebSocket allowlist entries. */
    fun isWsHostAllowed(rawHost: String): Boolean {
        val host = canonicalizeHost(rawHost)
        if (host.isEmpty()) return false
        return isManifestHostAllowed(host) || host in dynamicWsEndpointHosts
    }

    private fun isManifestHostAllowed(host: String): Boolean {
        if (host in exactDomains) return true
        return wildcardDomains.any { base -> host.length > base.length + 1 && host.endsWith(".$base") }
    }

    companion object {
        internal fun canonicalizeHost(rawHost: String): String {
            val lower = rawHost.lowercase(Locale.ROOT)
            return if (lower.length > 1 && lower.endsWith('.')) lower.dropLast(1) else lower
        }

        private fun extractSavedEndpointHosts(
            schema: List<ConfigFieldSpec>,
            savedConfigValues: Map<String, ConfigValue>
        ): SavedEndpointHosts {
            val httpHosts = LinkedHashSet<String>()
            val wsHosts = LinkedHashSet<String>()
            schema.forEach { field ->
                if (field.role != ConfigFieldRole.ENDPOINT) return@forEach
                val raw = (savedConfigValues[field.key] as? ConfigValue.StringValue)?.value?.trim() ?: return@forEach
                if (raw.isEmpty()) return@forEach
                val httpUrl = raw.toHttpUrlOrNull()
                if (httpUrl != null && (httpUrl.scheme == "http" || httpUrl.scheme == "https")) {
                    val host = canonicalizeHost(httpUrl.host)
                    httpHosts += host
                    wsHosts += host
                    return@forEach
                }
                val wsUrl = normalizeWsUrl(raw) ?: return@forEach
                wsHosts += canonicalizeHost(wsUrl.host)
            }
            return SavedEndpointHosts(http = httpHosts, ws = wsHosts)
        }

        private fun normalizeWsUrl(rawUrl: String): HttpUrl? {
            val schemeEnd = rawUrl.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = rawUrl.substring(0, schemeEnd).lowercase(Locale.ROOT)
            val httpScheme = when (scheme) {
                "ws" -> "http"
                "wss" -> "https"
                else -> return null
            }
            return (httpScheme + rawUrl.substring(schemeEnd)).toHttpUrlOrNull()
        }

        private data class SavedEndpointHosts(
            val http: Set<String>,
            val ws: Set<String>
        )
    }
}

private fun failUrlValidation(message: String): Nothing = throw PluginHttpUrlValidationException(message)
