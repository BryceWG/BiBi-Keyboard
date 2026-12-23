// Process-local plugin cache with provider namespaces, monotonic TTL, and bounded memory.
package com.brycewg.asrkb.plugin.core

import java.util.LinkedHashMap

private const val CACHE_NANOS_PER_SECOND = 1_000_000_000.0
private const val CACHE_LONG_MAX_AS_DOUBLE = 9_223_372_036_854_775_808.0

/**
 * Process-local cache scope shared by recognition sessions.
 *
 * Each provider ID owns an isolated key namespace. All operations are synchronized, TTL deadlines
 * use [nanoClock] (monotonic [System.nanoTime] by default), and entries are bounded per provider
 * and across the whole scope. Entries without TTL stay until removed or evicted during this
 * process; expired entries are pruned during cache operations. The host should keep one scope
 * instance for the process lifetime and inject it into every session's [PluginCacheBridge].
 */
internal class PluginCacheScope(
    private val nanoClock: () -> Long = System::nanoTime,
    val maxEntriesPerProvider: Int = DEFAULT_MAX_ENTRIES_PER_PROVIDER,
    val maxBytesPerProvider: Long = DEFAULT_MAX_BYTES_PER_PROVIDER,
    val maxTotalEntries: Int = DEFAULT_MAX_TOTAL_ENTRIES,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES
) {
    init {
        require(maxEntriesPerProvider > 0) { "maxEntriesPerProvider must be > 0" }
        require(maxBytesPerProvider > 0L) { "maxBytesPerProvider must be > 0" }
        require(maxTotalEntries > 0) { "maxTotalEntries must be > 0" }
        require(maxTotalBytes > 0L) { "maxTotalBytes must be > 0" }
    }

    private data class CacheKey(
        val providerId: String,
        val key: String
    )

    private class CacheEntry(
        val value: String,
        val expiresAtNanos: Long?,
        val bytes: Long
    )

    private class ProviderUsage(
        var entries: Int = 0,
        var bytes: Long = 0L
    )

    private val lock = Any()
    private val entries = LinkedHashMap<CacheKey, CacheEntry>(16, 0.75f, true)
    private val providerUsage = HashMap<String, ProviderUsage>()
    private var totalEntries = 0
    private var totalBytes = 0L

    fun bridge(providerId: String): PluginCacheBridge = PluginCacheBridge(this, providerId)

    fun clearProvider(providerId: String) {
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val current = iterator.next()
                if (current.key.providerId == providerId) {
                    iterator.remove()
                    subtractUsageLocked(providerId, current.value.bytes)
                }
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            entries.clear()
            providerUsage.clear()
            totalEntries = 0
            totalBytes = 0L
        }
    }

    fun purgeExpired() {
        synchronized(lock) {
            removeExpiredLocked(nanoClock())
        }
    }

    internal fun get(providerId: String, key: String): String? = synchronized(lock) {
        val nowNanos = nanoClock()
        removeExpiredLocked(nowNanos)
        entries[CacheKey(providerId, key)]?.value
    }

    internal fun set(providerId: String, key: String, value: String, ttlSeconds: Number?) {
        val ttlNanos = resolveTtlNanos(ttlSeconds)
        val entryBytes = entryBytes(key, value)
        synchronized(lock) {
            val nowNanos = nanoClock()
            removeExpiredLocked(nowNanos)
            val cacheKey = CacheKey(providerId, key)
            removeEntryLocked(cacheKey)
            if (ttlNanos == 0L) return
            if (entryBytes > maxBytesPerProvider || entryBytes > maxTotalBytes) return
            val expiresAtNanos = ttlNanos?.let { addNanosClamped(nowNanos, it) }
            while (providerOverLimitLocked(providerId, entryBytes)) {
                if (!removeOldestForProviderLocked(providerId)) break
            }
            while (totalOverLimitLocked(entryBytes)) {
                if (!removeOldestLocked()) break
            }
            if (providerOverLimitLocked(providerId, entryBytes) || totalOverLimitLocked(entryBytes)) {
                return
            }
            entries[cacheKey] = CacheEntry(
                value = value,
                expiresAtNanos = expiresAtNanos,
                bytes = entryBytes
            )
            addUsageLocked(providerId, entryBytes)
        }
    }

    internal fun remove(providerId: String, key: String) {
        synchronized(lock) {
            removeEntryLocked(CacheKey(providerId, key))
        }
    }

    private fun removeExpiredLocked(nowNanos: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val current = iterator.next()
            val expiresAtNanos = current.value.expiresAtNanos ?: continue
            if (expiresAtNanos <= nowNanos) {
                iterator.remove()
                subtractUsageLocked(current.key.providerId, current.value.bytes)
            }
        }
    }

    private fun removeEntryLocked(cacheKey: CacheKey) {
        val entry = entries.remove(cacheKey) ?: return
        subtractUsageLocked(cacheKey.providerId, entry.bytes)
    }

    private fun removeOldestForProviderLocked(providerId: String): Boolean {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val current = iterator.next()
            if (current.key.providerId == providerId) {
                iterator.remove()
                subtractUsageLocked(providerId, current.value.bytes)
                return true
            }
        }
        return false
    }

    private fun removeOldestLocked(): Boolean {
        val iterator = entries.entries.iterator()
        if (!iterator.hasNext()) return false
        val current = iterator.next()
        iterator.remove()
        subtractUsageLocked(current.key.providerId, current.value.bytes)
        return true
    }

    private fun providerOverLimitLocked(providerId: String, addedBytes: Long): Boolean {
        val usage = providerUsage[providerId]
        val currentEntries = usage?.entries ?: 0
        val currentBytes = usage?.bytes ?: 0L
        return currentEntries >= maxEntriesPerProvider ||
            currentBytes > maxBytesPerProvider - addedBytes
    }

    private fun totalOverLimitLocked(addedBytes: Long): Boolean = totalEntries >= maxTotalEntries || totalBytes > maxTotalBytes - addedBytes

    private fun addUsageLocked(providerId: String, bytes: Long) {
        totalEntries += 1
        totalBytes += bytes
        val usage = providerUsage.getOrPut(providerId) { ProviderUsage() }
        usage.entries += 1
        usage.bytes += bytes
    }

    private fun subtractUsageLocked(providerId: String, bytes: Long) {
        totalEntries -= 1
        totalBytes -= bytes
        val usage = providerUsage[providerId] ?: return
        usage.entries -= 1
        usage.bytes -= bytes
        if (usage.entries == 0) {
            providerUsage.remove(providerId)
        }
    }

    private fun resolveTtlNanos(ttlSeconds: Number?): Long? {
        if (ttlSeconds == null) return null
        val seconds = ttlSeconds.toDouble()
        require(seconds.isFinite()) { "ttlSeconds must be finite" }
        if (seconds <= 0.0) return 0L
        val nanos = seconds * CACHE_NANOS_PER_SECOND
        return if (nanos >= CACHE_LONG_MAX_AS_DOUBLE) Long.MAX_VALUE else Math.ceil(nanos).toLong()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES_PER_PROVIDER = 256
        const val DEFAULT_MAX_BYTES_PER_PROVIDER = 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_ENTRIES = 1024
        const val DEFAULT_MAX_TOTAL_BYTES = 4L * 1024L * 1024L

        private fun entryBytes(key: String, value: String): Long = key.toByteArray(Charsets.UTF_8).size.toLong() + value.toByteArray(Charsets.UTF_8).size.toLong()

        private fun addNanosClamped(nowNanos: Long, durationNanos: Long): Long = try {
            Math.addExact(nowNanos, durationNanos)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }
}

/** Per-session view of one provider's namespace in a shared [PluginCacheScope]. */
internal class PluginCacheBridge internal constructor(
    private val scope: PluginCacheScope,
    val providerId: String
) {
    init {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
    }

    fun get(key: String): String? = scope.get(providerId, key)

    fun set(key: String, value: String, ttlSeconds: Number? = null) {
        scope.set(providerId, key, value, ttlSeconds)
    }

    fun remove(key: String) {
        scope.remove(providerId, key)
    }
}
