// Market index v1 models and pure decoder for provider plugin markets.
package com.brycewg.asrkb.asr.plugin

import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl

internal const val PLUGIN_MARKET_SCHEMA_VERSION = 1
internal const val MAX_PLUGIN_MARKET_URL_LENGTH = 2048
private const val MAX_MARKET_RELEASE_NOTES_LENGTH = 1000

private val MARKET_STRICT_JSON = Json { isLenient = false }
private val MARKET_SHA256_REGEX = Regex("^[0-9a-f]{64}$")
private val MARKET_SCHEME_PREFIX_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal data class PluginMarketSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false
)

internal data class PluginMarketCatalog(
    val marketId: String,
    val name: LocalizedText,
    val description: LocalizedText? = null,
    val homepage: String? = null,
    val updatedAt: String? = null,
    val plugins: List<PluginMarketItem>
)

internal data class PluginMarketItem(
    val id: ProviderId,
    val version: String,
    val runtime: String,
    val name: LocalizedText,
    val description: LocalizedText? = null,
    val releaseNotes: LocalizedText? = null,
    val author: String? = null,
    val tags: List<String> = emptyList(),
    val capabilities: List<String> = emptyList(),
    val icon: PluginIconSpec? = null,
    val scriptUrl: HttpUrl,
    val sha256: String,
    val minApiVersion: Int = 1,
    val requiresSherpaFamily: String? = null,
    val requiresSherpaFamilyClass: String? = null
) {
    val isLocal: Boolean
        get() = runtime == AsrPluginRuntime.LOCAL_SHERPA.wireName ||
            capabilities.any { it.equals("local", ignoreCase = true) }
}

/**
 * Decodes and validates a `market-index.json` v1 document. Root schema failures return null,
 * while individual malformed plugin entries are skipped so one bad record does not break the page.
 */
internal fun decodePluginMarketCatalog(raw: String, indexUrl: HttpUrl): PluginMarketCatalog? {
    val root = try {
        MARKET_STRICT_JSON.parseToJsonElement(raw)
    } catch (_: Exception) {
        return null
    } as? JsonObject ?: return null
    val schemaVersion = (root["schemaVersion"] as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.content
        ?.toIntOrNull()
    if (schemaVersion != PLUGIN_MARKET_SCHEMA_VERSION) return null

    val marketObj = root["market"] as? JsonObject
    val marketId = (marketObj?.get("id") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        .orEmpty()
    val marketName = marketObj?.get("name")?.let { element ->
        decodeMarketLocalizedText(element, requireVisible = false)
    } ?: LocalizedText(default = marketId.ifBlank { indexUrl.host })
    val marketDescription = marketObj?.get("description")?.let { element ->
        decodeMarketLocalizedText(element, requireVisible = false)
    }
    val homepage = marketObj?.optionalString("homepage")
    val updatedAt = (root["updatedAt"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val pluginsElement = root["plugins"]
    val pluginsArray = when {
        pluginsElement == null || pluginsElement is JsonNull -> emptyList()
        pluginsElement is JsonArray -> pluginsElement
        else -> return null
    }
    val seenIds = HashSet<ProviderId>()
    val plugins = ArrayList<PluginMarketItem>(pluginsArray.size)
    for (element in pluginsArray) {
        val item = decodeMarketItem(element, indexUrl) ?: continue
        if (!seenIds.add(item.id)) continue
        plugins += item
    }
    return PluginMarketCatalog(
        marketId = marketId,
        name = marketName,
        description = marketDescription,
        homepage = homepage,
        updatedAt = updatedAt,
        plugins = plugins
    )
}

private fun decodeMarketItem(element: JsonElement, indexUrl: HttpUrl): PluginMarketItem? {
    val obj = element as? JsonObject ?: return null
    val idRaw = obj.requiredString("id") ?: return null
    if (!ProviderId.ID_REGEX.matches(idRaw)) return null
    val id = ProviderId(idRaw)
    val version = obj.requiredString("version") ?: return null
    if (!isValidPluginVersion(version)) return null
    val runtime = obj.requiredString("runtime") ?: return null
    if (runtime != AsrPluginRuntime.JS.wireName &&
        runtime != AsrPluginRuntime.LOCAL_SHERPA.wireName
    ) {
        return null
    }
    val name = obj["name"]?.let {
        decodeMarketLocalizedText(it, requireVisible = true)
    } ?: return null
    val description = obj["description"]?.let {
        decodeMarketLocalizedText(it, requireVisible = false)
    }
    val releaseNotes = obj["releaseNotes"]?.let(::decodeMarketReleaseNotes)
    val author = obj.optionalString("author")
    val tags = obj.decodeStringList("tags")
    val capabilities = obj.decodeStringList("capabilities")
    val icon = when (val iconElement = obj["icon"]) {
        null, JsonNull -> null
        else -> decodeMarketIcon(iconElement, indexUrl) ?: return null
    }
    val scriptUrlRaw = obj.requiredString("scriptUrl") ?: return null
    val scriptUrl = resolveMarketUrl(scriptUrlRaw, indexUrl) ?: return null
    val sha256 = obj.requiredString("sha256") ?: return null
    if (!MARKET_SHA256_REGEX.matches(sha256)) return null
    val minApiVersion = if (obj.containsKey("minApiVersion")) {
        val value = (obj["minApiVersion"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.content
            ?.toIntOrNull()
            ?: return null
        if (value < 1) return null
        value
    } else {
        1
    }
    return PluginMarketItem(
        id = id,
        version = version,
        runtime = runtime,
        name = name,
        description = description,
        releaseNotes = releaseNotes,
        author = author,
        tags = tags,
        capabilities = capabilities,
        icon = icon,
        scriptUrl = scriptUrl,
        sha256 = sha256,
        minApiVersion = minApiVersion,
        requiresSherpaFamily = obj.optionalString("requiresSherpaFamily"),
        requiresSherpaFamilyClass = obj.optionalString("requiresSherpaFamilyClass")
    )
}

internal fun decodeMarketIcon(element: JsonElement, indexUrl: HttpUrl? = null): PluginIconSpec? {
    if (element is JsonPrimitive) {
        if (!element.isString) return null
        val light = resolveMarketUrl(element.content, indexUrl) ?: return null
        return PluginIconSpec(lightUrl = light.toString())
    }
    val obj = element as? JsonObject ?: return null
    val lightRaw = obj.requiredString("light") ?: return null
    val light = resolveMarketUrl(lightRaw, indexUrl) ?: return null
    val dark = if (obj.containsKey("dark")) {
        val darkRaw = obj.requiredString("dark") ?: return null
        resolveMarketUrl(darkRaw, indexUrl) ?: return null
    } else {
        null
    }
    return PluginIconSpec(
        lightUrl = light.toString(),
        darkUrl = dark?.toString()
    )
}

private fun decodeMarketLocalizedText(
    element: JsonElement,
    requireVisible: Boolean
): LocalizedText? {
    if (element is JsonNull) return null
    if (element is JsonPrimitive) {
        if (!element.isString) return null
        val value = element.content
        if (requireVisible && value.isBlank()) return null
        return LocalizedText(default = value)
    }
    val obj = element as? JsonObject ?: return null
    val defaultElement = obj["default"] as? JsonPrimitive ?: return null
    if (!defaultElement.isString) return null
    val default = defaultElement.content
    if (requireVisible && default.isBlank()) return null
    val translations = LinkedHashMap<String, String>()
    for ((lang, value) in obj) {
        if (lang == "default") continue
        if (lang.isBlank()) return null
        if (value !is JsonPrimitive || !value.isString) return null
        translations[lang] = value.content
    }
    return LocalizedText(default = default, translations = translations)
}

private fun decodeMarketReleaseNotes(element: JsonElement): LocalizedText? {
    val localized = decodeMarketLocalizedText(element, requireVisible = true) ?: return null
    if (!isValidMarketReleaseNotesText(localized.default)) return null
    if (localized.translations.values.any { !isValidMarketReleaseNotesText(it) }) return null
    return localized
}

private fun isValidMarketReleaseNotesText(value: String): Boolean {
    val trimmed = value.trim()
    return trimmed.isNotEmpty() && trimmed.length <= MAX_MARKET_RELEASE_NOTES_LENGTH
}

private fun resolveMarketUrl(rawValue: String, indexUrl: HttpUrl?): HttpUrl? {
    if (rawValue.isBlank() || rawValue != rawValue.trim()) return null
    if (rawValue.length > MAX_PLUGIN_MARKET_URL_LENGTH) return null
    if (rawValue.contains('\\')) return null
    if (rawValue.startsWith("https://", ignoreCase = true)) {
        val parsed = pluginScriptDownloadUrl(rawValue) ?: return null
        return parsed.takeIf { it.toString().length <= MAX_PLUGIN_MARKET_URL_LENGTH }
    }
    if (rawValue.startsWith("//")) return null
    if (MARKET_SCHEME_PREFIX_REGEX.containsMatchIn(rawValue)) return null
    if (rawValue.contains("..")) return null
    if (rawValue.any { it.isWhitespace() || it.code < 0x20 }) return null
    val resolved = indexUrl?.resolve(rawValue) ?: return null
    if (!resolved.isHttps) return null
    if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
    if (resolved.fragment != null) return null
    return resolved.takeIf { it.toString().length <= MAX_PLUGIN_MARKET_URL_LENGTH }
}

private fun JsonObject.requiredString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    val value = primitive.content
    return value.takeIf { it.isNotBlank() }
}

private fun JsonObject.optionalString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content.trim().takeIf { it.isNotEmpty() }
}

private fun JsonObject.decodeStringList(key: String): List<String> {
    val array = this[key] as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        val primitive = element as? JsonPrimitive ?: return@mapNotNull null
        if (!primitive.isString) return@mapNotNull null
        primitive.content.trim().takeIf { it.isNotEmpty() }
    }
}
