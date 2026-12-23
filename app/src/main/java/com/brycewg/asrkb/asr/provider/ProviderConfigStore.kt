// Atomic JSON storage for per-provider configuration profiles.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import android.util.AtomicFile
import com.brycewg.asrkb.plugin.core.writeBytesAtomically
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun interface ProviderConfigChangeListener {
    fun onProviderConfigChanged(providerId: ProviderId)
}

internal class ProviderConfigStore(context: Context) {
    companion object {
        const val DEFAULT_PROFILE_ID = "default"
        private const val CONFIG_DIR_RELATIVE_PATH = "asr_plugins/configs"
        private val STORE_LOCK = Any()
        private val revisions = ConcurrentHashMap<ProviderId, AtomicLong>()
        private val changeListeners = CopyOnWriteArrayList<ProviderConfigChangeListener>()

        fun <T> withStoreLock(block: () -> T): T = synchronized(STORE_LOCK) { block() }

        fun revision(providerId: ProviderId): Long = revisions[providerId]?.get() ?: 0L

        fun addChangeListener(listener: ProviderConfigChangeListener) {
            changeListeners.addIfAbsent(listener)
        }

        fun removeChangeListener(listener: ProviderConfigChangeListener) {
            changeListeners.remove(listener)
        }

        private fun bumpRevision(providerId: ProviderId) {
            revisions.computeIfAbsent(providerId) { AtomicLong(0L) }.incrementAndGet()
        }
    }

    private val appContext = context.applicationContext ?: context
    private val json = Json { isLenient = false }
    private val configsDir = File(appContext.filesDir, CONFIG_DIR_RELATIVE_PATH)

    private fun fileFor(providerId: ProviderId): File = File(configsDir, "${providerId.value}.json")

    fun read(providerId: ProviderId): ProviderConfigProfiles? = synchronized(STORE_LOCK) {
        readUnlocked(providerId)
    }

    /** Lists provider ids that currently have a persisted config file, sorted for stable backups. */
    fun listStoredProviderIds(): List<ProviderId> = synchronized(STORE_LOCK) {
        configsDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.mapNotNull { file ->
                runCatching { ProviderId(file.name.removeSuffix(".json")) }.getOrNull()
            }
            ?.sortedBy { it.value }
            ?.toList()
            .orEmpty()
    }

    fun readActiveValues(providerId: ProviderId): Map<String, ConfigValue>? = read(providerId)?.activeProfile?.values

    fun readActiveString(providerId: ProviderId, key: String): String? = (readActiveValues(providerId)?.get(key) as? ConfigValue.StringValue)?.value

    fun readActiveBoolean(providerId: ProviderId, key: String): Boolean? = (readActiveValues(providerId)?.get(key) as? ConfigValue.BooleanValue)?.value

    fun write(providerId: ProviderId, config: ProviderConfigProfiles) {
        synchronized(STORE_LOCK) {
            validateConfig(config)
            writeUnlocked(providerId, config)
        }
        notifyChanged(providerId)
    }

    fun update(
        providerId: ProviderId,
        transform: (ProviderConfigProfiles?) -> ProviderConfigProfiles
    ): ProviderConfigProfiles {
        val updated = synchronized(STORE_LOCK) {
            val result = transform(readUnlocked(providerId))
            validateConfig(result)
            writeUnlocked(providerId, result)
            result
        }
        notifyChanged(providerId)
        return updated
    }

    fun delete(providerId: ProviderId): Boolean {
        val existed = synchronized(STORE_LOCK) {
            val file = fileFor(providerId)
            val fileExisted = file.exists()
            AtomicFile(file).delete()
            bumpRevision(providerId)
            fileExisted
        }
        notifyChanged(providerId)
        return existed
    }

    private fun notifyChanged(providerId: ProviderId) {
        for (listener in changeListeners) {
            runCatching { listener.onProviderConfigChanged(providerId) }
                .onFailure { error ->
                    DebugLogManager.logWarning(
                        appContext,
                        "storage",
                        "provider_config_change_listener_failed",
                        error,
                        mapOf("providerId" to providerId.value)
                    )
                }
        }
    }

    private fun readUnlocked(providerId: ProviderId): ProviderConfigProfiles? {
        val atomic = AtomicFile(fileFor(providerId))
        val bytes = try {
            atomic.readFully()
        } catch (_: FileNotFoundException) {
            return null
        } catch (error: IOException) {
            warnReadFailure(providerId, error)
            return null
        }
        return try {
            decodeConfig(providerId, String(bytes, Charsets.UTF_8))
        } catch (error: SerializationException) {
            warnReadFailure(providerId, error)
            null
        } catch (error: IllegalArgumentException) {
            warnReadFailure(providerId, error)
            null
        }
    }

    private fun warnReadFailure(providerId: ProviderId, error: Exception) {
        DebugLogManager.logWarning(
            appContext,
            "storage",
            "provider_config_read_failed",
            error,
            mapOf("providerId" to providerId.value)
        )
    }

    private fun writeUnlocked(providerId: ProviderId, config: ProviderConfigProfiles) {
        val file = fileFor(providerId)
        val bytes = encodeConfig(config).toByteArray(Charsets.UTF_8)
        writeBytesAtomically(file, bytes)
        bumpRevision(providerId)
    }

    fun encodeConfig(config: ProviderConfigProfiles): String = buildJsonObject {
        put("activeProfileId", config.activeProfileId)
        put(
            "profiles",
            JsonArray(
                config.profiles.map { profile ->
                    buildJsonObject {
                        put("id", profile.id)
                        put("name", profile.name)
                        put(
                            "values",
                            buildJsonObject {
                                profile.values.forEach { (key, value) ->
                                    put(key, encodeConfigValue(value))
                                }
                            }
                        )
                    }
                }
            )
        )
    }.toString()

    private fun encodeConfigValue(value: ConfigValue): JsonElement = when (value) {
        is ConfigValue.StringValue -> JsonPrimitive(value.value)
        is ConfigValue.IntValue -> JsonPrimitive(value.value)
        is ConfigValue.DecimalValue -> {
            require(value.value.isFinite()) { "Decimal config value must be finite" }
            JsonPrimitive(value.value)
        }
        is ConfigValue.BooleanValue -> JsonPrimitive(value.value)
        is ConfigValue.StringListValue -> JsonArray(value.value.map { JsonPrimitive(it) })
    }

    fun decodeConfig(providerId: ProviderId, raw: String): ProviderConfigProfiles {
        val root = json.parseToJsonElement(raw)
        require(root is JsonObject) { "Provider config must be a JSON object" }
        val activeProfileId = root.requireString("activeProfileId")
        val profilesElement = root["profiles"] as? JsonArray
            ?: throw IllegalArgumentException("Provider config profiles must be a JSON array")
        val profiles = profilesElement.mapIndexed { index, element ->
            decodeProfile(providerId, index, element)
        }
        return ProviderConfigProfiles(
            activeProfileId = activeProfileId,
            profiles = profiles
        ).also(::validateConfig)
    }

    private fun decodeProfile(
        providerId: ProviderId,
        index: Int,
        element: JsonElement
    ): ProviderConfigProfile {
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("Provider profile #$index must be a JSON object")
        val id = obj.requireString("id")
        val name = obj.requireString("name")
        val valuesElement = obj["values"] as? JsonObject
            ?: throw IllegalArgumentException("Provider profile '$id' values must be a JSON object")
        val values = valuesElement.mapValues { (key, value) ->
            decodeConfigValue(value, "${providerId.value}/$id/$key")
        }
        return ProviderConfigProfile(id = id, name = name, values = values)
    }

    private fun decodeConfigValue(element: JsonElement, fieldContext: String): ConfigValue = when (element) {
        is JsonArray -> ConfigValue.StringListValue(
            element.map { item ->
                val primitive = item as? JsonPrimitive
                require(primitive != null && primitive.isString) {
                    "Config list item must be a string: $fieldContext"
                }
                primitive.content
            }
        )
        is JsonPrimitive -> if (element.isString) {
            ConfigValue.StringValue(element.content)
        } else {
            val content = element.content
            when (content) {
                "true" -> ConfigValue.BooleanValue(true)
                "false" -> ConfigValue.BooleanValue(false)
                else -> content.toIntOrNull()?.let { ConfigValue.IntValue(it) }
                    ?: content.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { ConfigValue.DecimalValue(it) }
                    ?: throw IllegalArgumentException("Unsupported config value: $fieldContext")
            }
        }
        else -> throw IllegalArgumentException("Unsupported config value: $fieldContext")
    }

    private fun JsonObject.requireString(key: String): String {
        val primitive = this[key] as? JsonPrimitive
        require(primitive != null && primitive.isString) { "Provider config field '$key' must be a string" }
        return primitive.content
    }

    private fun validateConfig(config: ProviderConfigProfiles) {
        require(config.profiles.isNotEmpty()) { "Provider config must contain at least one profile" }
        require(config.profiles.all { it.id.isNotBlank() }) { "Provider profile id must not be blank" }
        val ids = config.profiles.map { it.id }
        require(ids.size == ids.toSet().size) { "Provider profile ids must be unique" }
        require(config.activeProfileId in ids) { "Active profile id must reference an existing profile" }
    }
}
