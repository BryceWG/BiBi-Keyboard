// Session-scoped plugin secret_list rotation with shared thread-safe cooldown state.
package com.brycewg.asrkb.plugin.core

import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import java.security.MessageDigest

internal const val PLUGIN_SECRET_DEFAULT_COOLDOWN_SECONDS = 60L
private const val SECRET_NANOS_PER_SECOND = 1_000_000_000.0
private const val SECRET_LONG_MAX_AS_DOUBLE = 9_223_372_036_854_775_808.0
private const val SECRET_HEX_DIGITS = "0123456789abcdef"

/**
 * Shared rotation/cooling state for plugin `secret_list` fields.
 *
 * State is isolated by providerId, config profileId, and fieldKey. Bridges created from the same
 * coordinate share the rotation cursor and cooldowns, including hot QuickJS sessions. Only key
 * hashes are kept in shared state; no secret value is logged, returned in errors, or persisted.
 */
internal class PluginSecretsScope(
    private val nanoClock: () -> Long = System::nanoTime
) {
    private data class Namespace(
        val providerId: String,
        val profileId: String,
        val fieldKey: String
    )

    private class RotationState {
        var lastSelectedToken: String? = null
        val cooldownUntilNanos = HashMap<String, Long>()
    }

    private val lock = Any()
    private val states = HashMap<Namespace, RotationState>()

    internal fun nextKey(
        providerId: String,
        profileId: String,
        fieldKey: String,
        keyTokens: List<String>
    ): String = synchronized(lock) {
        val namespace = Namespace(providerId, profileId, fieldKey)
        if (keyTokens.isEmpty()) {
            states.remove(namespace)
            throw PluginNoAvailableSecretKeyException(fieldKey)
        }
        val nowNanos = nanoClock()
        val state = states.getOrPut(namespace) { RotationState() }
        pruneCooldownsLocked(state, keyTokens, nowNanos)
        val lastIndex = state.lastSelectedToken?.let { keyTokens.indexOf(it) } ?: -1
        val startIndex = if (lastIndex >= 0) (lastIndex + 1) % keyTokens.size else 0
        for (offset in keyTokens.indices) {
            val candidateToken = keyTokens[(startIndex + offset) % keyTokens.size]
            if (candidateToken !in state.cooldownUntilNanos) {
                state.lastSelectedToken = candidateToken
                return@synchronized candidateToken
            }
        }
        throw PluginNoAvailableSecretKeyException(fieldKey)
    }

    internal fun reportKeyFailed(
        providerId: String,
        profileId: String,
        fieldKey: String,
        keyTokens: List<String>,
        keyToken: String,
        cooldownSeconds: Number?
    ) {
        if (keyTokens.isEmpty() || keyToken !in keyTokens) return
        val cooldownNanos = resolveCooldownNanos(cooldownSeconds)
        synchronized(lock) {
            val namespace = Namespace(providerId, profileId, fieldKey)
            val nowNanos = nanoClock()
            val state = states.getOrPut(namespace) { RotationState() }
            pruneCooldownsLocked(state, keyTokens, nowNanos)
            if (cooldownNanos == 0L) {
                state.cooldownUntilNanos.remove(keyToken)
            } else {
                state.cooldownUntilNanos[keyToken] = addNanosClamped(nowNanos, cooldownNanos)
            }
        }
    }

    private fun pruneCooldownsLocked(
        state: RotationState,
        keyTokens: List<String>,
        nowNanos: Long
    ) {
        val currentTokens = keyTokens.toHashSet()
        val iterator = state.cooldownUntilNanos.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in currentTokens || entry.value <= nowNanos) {
                iterator.remove()
            }
        }
        if (state.lastSelectedToken != null && state.lastSelectedToken !in currentTokens) {
            state.lastSelectedToken = null
        }
    }

    private fun resolveCooldownNanos(cooldownSeconds: Number?): Long {
        val seconds = (cooldownSeconds ?: PLUGIN_SECRET_DEFAULT_COOLDOWN_SECONDS).toDouble()
        require(seconds.isFinite()) { "cooldownSec must be finite" }
        if (seconds <= 0.0) return 0L
        val nanos = seconds * SECRET_NANOS_PER_SECOND
        return if (nanos >= SECRET_LONG_MAX_AS_DOUBLE) Long.MAX_VALUE else Math.ceil(nanos).toLong()
    }

    private fun addNanosClamped(nowNanos: Long, durationNanos: Long): Long = try {
        Math.addExact(nowNanos, durationNanos)
    } catch (_: ArithmeticException) {
        Long.MAX_VALUE
    }
}

/**
 * One session's secret_list view over its immutable config snapshot and shared [PluginSecretsScope].
 *
 * Only fields declared as [ConfigFieldType.SECRET_LIST] in [schema] are readable. Effective keys
 * (`config[fieldKey]`, falling back to the field default) are captured at construction time; later
 * config changes affect only new bridges. Non-blank duplicate keys collapse to one entry.
 */
internal class PluginSecretsBridge(
    private val scope: PluginSecretsScope,
    val providerId: String,
    val profileId: String,
    schema: List<ConfigFieldSpec>,
    config: Map<String, ConfigValue>
) {
    private val fields: Map<String, SecretFieldSnapshot>

    init {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
        require(profileId.isNotBlank()) { "profileId must not be blank" }
        val snapshot = LinkedHashMap<String, SecretFieldSnapshot>()
        for (field in schema) {
            if (field.type != ConfigFieldType.SECRET_LIST) continue
            val effective = config[field.key] ?: field.defaultValue
            val values = (effective as? ConfigValue.StringListValue)?.value.orEmpty()
            snapshot[field.key] = SecretFieldSnapshot.from(values)
        }
        fields = snapshot
    }

    fun nextKey(fieldKey: String): String {
        val field = fields[fieldKey]
            ?: throw PluginSecretFieldNotAllowedException(fieldKey)
        if (field.keys.isEmpty()) {
            throw PluginNoAvailableSecretKeyException(fieldKey)
        }
        val selectedToken = scope.nextKey(providerId, profileId, fieldKey, field.tokens)
        val index = field.tokens.indexOf(selectedToken)
        if (index < 0) {
            throw PluginNoAvailableSecretKeyException(fieldKey)
        }
        return field.keys[index]
    }

    /** Starts cooldown for a key from this snapshot; unknown fields or keys fail without echoing the key. */
    fun reportKeyFailed(fieldKey: String, key: String, cooldownSec: Number? = null) {
        val field = fields[fieldKey]
            ?: throw PluginSecretFieldNotAllowedException(fieldKey)
        val index = field.keys.indexOf(key)
        if (index < 0) {
            throw PluginSecretKeyNotAllowedException(fieldKey)
        }
        scope.reportKeyFailed(
            providerId = providerId,
            profileId = profileId,
            fieldKey = fieldKey,
            keyTokens = field.tokens,
            keyToken = field.tokens[index],
            cooldownSeconds = cooldownSec
        )
    }

    companion object {
        const val DEFAULT_COOLDOWN_SECONDS = PLUGIN_SECRET_DEFAULT_COOLDOWN_SECONDS
    }
}

private class SecretFieldSnapshot(
    val keys: List<String>,
    val tokens: List<String>
) {
    companion object {
        fun from(rawKeys: List<String>): SecretFieldSnapshot {
            val normalized = normalizeSnapshotKeys(rawKeys)
            return SecretFieldSnapshot(
                keys = normalized,
                tokens = normalized.map(::secretKeyToken)
            )
        }
    }
}

private fun normalizeSnapshotKeys(rawKeys: List<String>): List<String> {
    val result = LinkedHashSet<String>()
    for (key in rawKeys) {
        if (key.isNotBlank()) {
            result.add(key)
        }
    }
    return result.toList()
}

private fun secretKeyToken(key: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    val chars = CharArray(digest.size * 2)
    for (index in digest.indices) {
        val value = digest[index].toInt() and 0xFF
        chars[index * 2] = SECRET_HEX_DIGITS[value ushr 4]
        chars[index * 2 + 1] = SECRET_HEX_DIGITS[value and 0x0F]
    }
    return String(chars)
}

internal class PluginSecretFieldNotAllowedException(
    val fieldKey: String
) : IllegalArgumentException("Secret field '$fieldKey' is not declared as secret_list in this session schema")

internal class PluginSecretKeyNotAllowedException(
    val fieldKey: String
) : IllegalArgumentException("Key is not present in secret field '$fieldKey' snapshot")

internal class PluginNoAvailableSecretKeyException(
    val fieldKey: String
) : IllegalStateException("No available API key for secret field '$fieldKey'")
