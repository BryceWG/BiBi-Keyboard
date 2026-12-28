// Persistent ASR plugin script repository: APK baselines, user overrides, and cached manifests.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.plugin.core.writeBytesAtomically
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl

private const val TAG = "PluginScriptRepository"

/** Maximum UTF-8 byte size accepted for an imported or edited single-file plugin script. */
internal const val ASR_PLUGIN_SOURCE_MAX_BYTES = 2 * 1024 * 1024

private const val PLUGIN_ROOT_DIR = "asr_plugins"
private const val SCRIPTS_DIR = "scripts"
private const val STATE_FILENAME = "registry_state.json"
private const val STATE_SCHEMA_VERSION = 1
private const val STATE_SOURCE_USER = "js_user"
private const val STATE_ORIGIN_OFFICIAL_UPDATE = "official_update"
private const val STATE_ORIGIN_USER_CUSTOM = "user_custom"
private const val BUILTIN_ASSET_ROOT = "plugins"
private const val BUILTIN_LOCK_FILENAME = "manifest-lock.json"
private const val HEX_CHARS = "0123456789abcdef"

private val STRICT_JSON = Json { isLenient = false }
private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
private val USER_SCRIPT_FILENAME_REGEX = Regex("^([0-9a-f]{64})\\.js$")
private val BUILTIN_SCRIPT_PATH_REGEX = Regex("^[A-Za-z0-9._+-]+(?:/[A-Za-z0-9._+-]+)*$")
private const val PROVIDER_SCRIPT_DIR_PREFIX = "plugin_"
private const val PROVIDER_SCRIPT_DIR_SUFFIX = "_scripts"

/**
 * Session-independent source for the read-only files under APK `assets/plugins/`.
 */
internal fun interface PluginAssetSource {
    /** Reads [relativePath] under `assets/plugins/`, or returns null when the file is absent. */
    fun read(relativePath: String): ByteArray?
}

private class AndroidPluginAssetSource(context: Context) : PluginAssetSource {
    private val assets = context.assets

    override fun read(relativePath: String): ByteArray? = try {
        assets.open("$BUILTIN_ASSET_ROOT/$relativePath").use { it.readBytes() }
    } catch (_: FileNotFoundException) {
        null
    }
}

internal enum class PluginScriptRepositoryError {
    INVALID_STATE,
    INVALID_SCRIPT_REFERENCE,
    SCRIPT_MISSING,
    SCRIPT_HASH_MISMATCH,
    INVALID_BUILTIN_INDEX,
    INVALID_CANDIDATE,
    RESERVED_PROVIDER_ID,
    LEGACY_PROVIDER_WITHOUT_BASELINE,
    ALIAS_CONFLICT,
    UPDATE_SOURCE_CHANGED,
    WRITE_FAILED
}

internal class PluginScriptRepositoryException(
    val code: PluginScriptRepositoryError,
    message: String
) : Exception(message)

internal enum class PluginInstallOrigin {
    /** Installed or updated through an official distribution channel; auto-superseded once APK catches up. */
    OFFICIAL_UPDATE,

    /** Manually edited, locally imported, or installed from a third-party source; never overwritten by APK updates. */
    USER_CUSTOM
}

internal data class PluginScriptEntry(
    val providerId: ProviderId,
    val source: ProviderSource,
    val version: String,
    val manifest: AsrPluginManifest,
    val hasBuiltinBaseline: Boolean,
    val scriptSha256: String,
    val updateUrl: HttpUrl?,
    val installOrigin: PluginInstallOrigin? = null,
    val marketSourceId: String? = null,
    val marketSourceUrl: HttpUrl? = null
)

internal data class PluginScriptSnapshot(
    val providerId: ProviderId,
    val source: ProviderSource,
    val version: String,
    val scriptRef: String,
    val scriptSha256: String,
    val scriptSource: String,
    val manifest: AsrPluginManifest
)

/**
 * Pure metadata view of one repository version, loaded from cached state without reading script
 * bodies or starting QuickJS. [readSnapshot] verifies the exact version identified here later.
 */
internal data class PluginScriptRegistrationMetadata(
    val providerId: ProviderId,
    val source: ProviderSource,
    val version: String,
    val manifest: AsrPluginManifest,
    val hasBuiltinBaseline: Boolean,
    val scriptRef: String,
    val scriptSha256: String
)

internal data class PluginScriptMetadataLayers(
    val builtinBaselines: List<PluginScriptRegistrationMetadata>,
    val userVersions: List<PluginScriptRegistrationMetadata>
)

/**
 * Immutable validated install candidate. Instances are produced only by
 * [PluginScriptRepository.prepareInstallCandidate] after executing the source through the real
 * manifest reader; [PluginScriptRepository.confirmInstall] persists that exact source and cached
 * manifest pair after re-checking provider and alias ownership.
 */
internal interface PluginInstallCandidate {
    val scriptSource: String
    val manifest: AsrPluginManifest
    val scriptSha256: String

    val providerId: ProviderId
        get() = manifest.id

    val version: String
        get() = manifest.version

    /** Effective update URL before this candidate is installed; null for a brand-new plugin. */
    val previousUpdateUrl: HttpUrl?
        get() = null

    /** Validated update URL declared by this candidate's manifest, if any. */
    val declaredUpdateUrl: HttpUrl?
        get() = null
}

private data class PluginVersionRecord(
    val providerId: ProviderId,
    val source: ProviderSource,
    val version: String,
    val scriptRef: String,
    val scriptSha256: String,
    val manifest: AsrPluginManifest,
    val manifestJson: JsonObject,
    val updateUrl: HttpUrl? = null,
    val marketIcon: PluginIconSpec? = null,
    val installOrigin: PluginInstallOrigin? = null,
    val marketSourceId: String? = null,
    val marketSourceUrl: HttpUrl? = null
)

private data class RepositoryView(
    val builtins: List<PluginVersionRecord>,
    val builtinsById: Map<ProviderId, PluginVersionRecord>,
    val stateEntries: Map<ProviderId, PluginVersionRecord>,
    val supersededOfficialIds: Set<ProviderId> = emptySet()
) {
    fun effectiveRecords(): List<PluginVersionRecord> {
        val effective = builtins.map { builtin ->
            stateEntries[builtin.providerId] ?: builtin
        }.toMutableList()
        stateEntries.keys
            .filter { it !in builtinsById }
            .sortedBy { it.value }
            .forEach { id -> effective += stateEntries.getValue(id) }
        return effective
    }

    fun effectiveRecord(providerId: ProviderId): PluginVersionRecord? = stateEntries[providerId] ?: builtinsById[providerId]

    fun toEntry(record: PluginVersionRecord): PluginScriptEntry = PluginScriptEntry(
        providerId = record.providerId,
        source = record.source,
        version = record.version,
        manifest = record.manifest,
        hasBuiltinBaseline = record.providerId in builtinsById,
        scriptSha256 = record.scriptSha256,
        updateUrl = record.updateUrl,
        installOrigin = record.installOrigin,
        marketSourceId = record.marketSourceId,
        marketSourceUrl = record.marketSourceUrl
    )
}

private data class PolicyViolation(
    val code: PluginScriptRepositoryError,
    val message: String
)

/**
 * Repository for single-file ASR plugins.
 *
 * - Built-in baselines are read from APK `assets/plugins/manifest-lock.json`; each lock entry
 *   contains a validated pure JSON manifest, its script path relative to `assets/plugins/`, and
 *   its SHA-256. M4's `scripts/sync_builtin_plugins.py` is expected to produce that lock from the
 *   signed official release `index.json`, verified `.bibi-asr.js` files, and the build-time
 *   extracted SDK manifest JSON. No plugin assets currently ship, so the built-in list is empty.
 * - User scripts are immutable content-addressed version files. Their logical state reference is
 *   `<providerId>/<sha256>.js`; the physical directory under `filesDir/asr_plugins/scripts/` is
 *   `plugin_<providerId>_scripts` so every legal SDK [ProviderId] (including Windows device-like
 *   names or trailing dots) maps to a safe, injective directory name. The state reference is always
 *   revalidated by rebuilding it from the provider id and SHA-256. The state file
 *   `filesDir/asr_plugins/registry_state.json` stores the effective user version pointer and its
 *   decoded manifest cache. The atomic state replace is the commit point for a version pair.
 * - Listing, search, baseline reads, and effective reads never start QuickJS. Only
 *   [prepareInstallCandidate] extracts and validates a new script manifest through
 *   [AsrPluginManifestReader]. A registered version whose state or script is damaged throws
 *   [PluginScriptRepositoryException] instead of falling back to another version.
 * - Cleanup after a state commit only removes content-addressed script files in that provider's
 *   directory; cleanup failures are logged and never turn a committed operation into an error.
 * - Provider configs live in the separate `asr_plugins/configs/` directory managed by
 *   `ProviderConfigStore`; restore/delete operations in this repository never touch them.
 * - All repository calls perform synchronous filesystem/asset I/O on the calling thread or
 *   coroutine (and [prepareInstallCandidate] additionally evaluates QuickJS). Callers must switch
 *   to their own IO dispatcher (for example `Dispatchers.IO`) before invoking them.
 */
internal class PluginScriptRepository(
    private val filesRoot: File,
    private val assetSource: PluginAssetSource,
    private val manifestReader: AsrPluginManifestReader = AsrPluginManifestReader()
) {
    constructor(context: Context) : this(
        filesRoot = (context.applicationContext ?: context).filesDir,
        assetSource = AndroidPluginAssetSource(context.applicationContext ?: context)
    )

    private class ValidatedInstallCandidate(
        override val scriptSource: String,
        val document: AsrPluginManifestDocument,
        override val scriptSha256: String,
        override val previousUpdateUrl: HttpUrl?,
        override val declaredUpdateUrl: HttpUrl?
    ) : PluginInstallCandidate {
        override val manifest: AsrPluginManifest
            get() = document.manifest
    }

    private val pluginRootDir = File(filesRoot, PLUGIN_ROOT_DIR)
    private val scriptsDir = File(pluginRootDir, SCRIPTS_DIR)
    private val stateFile = File(pluginRootDir, STATE_FILENAME)

    /** Reads cached metadata only; never reads script bodies or executes JavaScript. */
    fun listPlugins(): List<PluginScriptEntry> = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        view.effectiveRecords().map(view::toEntry)
    }

    /** Case-insensitive metadata search over cached entries; never executes JavaScript. */
    fun searchPlugins(query: String): List<PluginScriptEntry> {
        val needle = query.trim()
        val entries = listPlugins()
        if (needle.isEmpty()) return entries
        return entries.filter { it.matchesQuery(needle) }
    }

    /** Finds the effective metadata (user override first, then APK baseline) without JS. */
    fun findPlugin(providerId: ProviderId): PluginScriptEntry? = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        view.effectiveRecord(providerId)?.let(view::toEntry)
    }

    /**
     * Lists cached metadata for baselines and user versions separately so callers can register
     * built-ins first and then apply user overrides. Reads JSON state/manifests only; script
     * bodies, hashes, and JS are never touched here.
     */
    fun listRegistrationMetadata(): PluginScriptMetadataLayers = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        PluginScriptMetadataLayers(
            builtinBaselines = view.builtins.map { it.toRegistrationMetadata(hasBuiltinBaseline = true) },
            userVersions = view.stateEntries.values
                .sortedBy { it.providerId.value }
                .map { it.toRegistrationMetadata(hasBuiltinBaseline = it.providerId in view.builtinsById) }
        )
    }

    /**
     * Reads and hash-verifies the exact script version described by [metadata]. This is deferred
     * from metadata listing until a recognition session actually needs the snapshot; a damaged or
     * removed script throws instead of falling back to another version.
     */
    fun readSnapshot(metadata: PluginScriptRegistrationMetadata): PluginScriptSnapshot = synchronized(REPOSITORY_LOCK) {
        val bytes = when (metadata.source) {
            ProviderSource.JS_USER -> readVerifiedUserScript(
                metadata.providerId,
                metadata.scriptRef,
                metadata.scriptSha256
            )
            ProviderSource.JS_BUILTIN -> readVerifiedBuiltinScript(metadata.scriptRef, metadata.scriptSha256)
            else -> failRepository(
                PluginScriptRepositoryError.INVALID_STATE,
                "Unsupported plugin version source"
            )
        }
        PluginScriptSnapshot(
            providerId = metadata.providerId,
            source = metadata.source,
            version = metadata.version,
            scriptRef = metadata.scriptRef,
            scriptSha256 = metadata.scriptSha256,
            scriptSource = String(bytes, Charsets.UTF_8),
            manifest = metadata.manifest
        )
    }

    /**
     * Reads the effective script and metadata as one verified snapshot. User overrides take
     * priority over APK baselines; a damaged registered version throws instead of falling back.
     */
    fun readEffectiveSnapshot(providerId: ProviderId): PluginScriptSnapshot? = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        view.effectiveRecord(providerId)?.let(::readVerifiedSnapshot)
    }

    /** Reads the APK baseline snapshot directly from assets; never executes JavaScript. */
    fun readBuiltinSnapshot(providerId: ProviderId): PluginScriptSnapshot? = synchronized(REPOSITORY_LOCK) {
        val builtin = loadBuiltinRecordsLocked().firstOrNull { it.providerId == providerId } ?: return@synchronized null
        readVerifiedSnapshot(builtin)
    }

    /**
     * Extracts and validates a user script without touching repository state. The returned
     * candidate is immutable and can be shown for domain confirmation before [confirmInstall].
     * This is the only path that can create a candidate, and the manifest JSON pair stays private
     * inside the repository.
     */
    suspend fun prepareInstallCandidate(scriptSource: String): PluginInstallCandidate {
        val document = manifestReader.readDocument(scriptSource)
        val scriptSha256 = sha256Hex(scriptSource.toByteArray(Charsets.UTF_8))
        val previousUpdateUrl = synchronized(REPOSITORY_LOCK) {
            val view = loadRepositoryViewLocked()
            findInstallPolicyViolation(
                manifest = document.manifest,
                existingBuiltins = view.builtinsById,
                existingAliasOwners = buildAliasOwnersLocked(view.builtins + view.stateEntries.values),
                isBuiltin = false
            )?.let { violation -> failRepository(violation.code, violation.message) }
            view.effectiveRecord(document.manifest.id)?.updateUrl
        }
        return ValidatedInstallCandidate(
            scriptSource = scriptSource,
            document = document,
            scriptSha256 = scriptSha256,
            previousUpdateUrl = previousUpdateUrl,
            declaredUpdateUrl = document.manifest.updateUrl?.let(::pluginScriptDownloadUrl)
        )
    }

    /**
     * Persists the exact source and manifest from [candidate] as the JS_USER version for its id.
     * A new install may adopt the manifest-declared update URL. Updates keep the previously
     * confirmed update URL unless [allowUpdateUrlChange] is explicitly set after the caller has
     * shown the old/new source difference to the user.
     * [marketItem] supplies display metadata from a validated catalog entry. Its icon is cached
     * separately from the script manifest and kept when updating directly from the plugin link.
     * The immutable script file is written first and `registry_state.json` is atomically replaced
     * as the single visibility commit point. Cleanup failures after that commit are logged and do
     * not report the successful install as failed.
     */
    fun confirmInstall(
        candidate: PluginInstallCandidate,
        updateUrl: HttpUrl? = null,
        replacing: PluginScriptEntry? = null,
        allowUpdateUrlChange: Boolean = false,
        marketItem: PluginMarketItem? = null,
        marketSourceId: String? = null,
        marketSourceUrl: HttpUrl? = null,
        installOrigin: PluginInstallOrigin = PluginInstallOrigin.USER_CUSTOM
    ): PluginScriptEntry = synchronized(REPOSITORY_LOCK) {
        val validated = candidate as? ValidatedInstallCandidate
            ?: failRepository(
                PluginScriptRepositoryError.INVALID_CANDIDATE,
                "Install candidate must be produced by source validation"
            )
        val scriptBytes = validated.scriptSource.toByteArray(Charsets.UTF_8)
        val computedSha = sha256Hex(scriptBytes)
        if (computedSha != validated.scriptSha256) {
            failRepository(PluginScriptRepositoryError.INVALID_CANDIDATE, "Install candidate source changed after validation")
        }
        val document = validated.document
        val decoded = try {
            decodeCachedAsrPluginManifest(document.manifestJson)
        } catch (_: AsrPluginManifestException) {
            failRepository(PluginScriptRepositoryError.INVALID_CANDIDATE, "Install candidate manifest cache is invalid")
        }
        if (decoded != document.manifest || decoded != validated.manifest) {
            failRepository(PluginScriptRepositoryError.INVALID_CANDIDATE, "Install candidate manifest does not match its source")
        }

        val view = loadRepositoryViewLocked()
        findInstallPolicyViolation(
            manifest = decoded,
            existingBuiltins = view.builtinsById,
            existingAliasOwners = buildAliasOwnersLocked(view.builtins + view.stateEntries.values),
            isBuiltin = false
        )?.let { violation -> failRepository(violation.code, violation.message) }

        val oldEntry = view.stateEntries[decoded.id]
        val current = view.effectiveRecord(decoded.id)
        if (replacing != null || marketItem != null) {
            val matchesCurrent = if (replacing == null) {
                current == null
            } else {
                decoded.id == replacing.providerId &&
                    current?.scriptSha256 == replacing.scriptSha256 &&
                    current.source == replacing.source &&
                    current.updateUrl == replacing.updateUrl
            }
            if (!matchesCurrent) {
                failRepository(PluginScriptRepositoryError.UPDATE_SOURCE_CHANGED, "Plugin changed during update confirmation")
            }
        }

        val builtin = view.builtinsById[decoded.id]
        if (builtin != null &&
            installOrigin == PluginInstallOrigin.OFFICIAL_UPDATE &&
            !isNewerPluginVersion(decoded.version, builtin.version)
        ) {
            // Official update is already included in (or older than) the APK baseline:
            // drop any previous user override and return the built-in baseline directly.
            val updatedEntries = LinkedHashMap(view.stateEntries).apply {
                remove(decoded.id)
            }
            if (oldEntry != null || view.supersededOfficialIds.isNotEmpty()) {
                writeStateLocked(updatedEntries)
            }
            cleanupProviderScriptsLocked(decoded.id, keepScriptSha256 = null)
            view.supersededOfficialIds.forEach { supersededId ->
                if (supersededId != decoded.id) {
                    cleanupProviderScriptsLocked(supersededId, keepScriptSha256 = null)
                }
            }
            return@synchronized view.toEntry(builtin)
        }

        val scriptRef = scriptRefFor(decoded.id, computedSha)
        val scriptFile = resolveProviderScriptFile(decoded.id, scriptRef, computedSha)
        val existedBefore = scriptFile.isFile
        if (existedBefore) {
            readVerifiedScriptFile(scriptFile, computedSha)
        } else {
            try {
                writeBytesAtomically(scriptFile, scriptBytes)
            } catch (_: IOException) {
                failRepository(PluginScriptRepositoryError.WRITE_FAILED, "Failed to store plugin script version")
            }
        }

        val previousUpdateUrl = current?.updateUrl
        val declaredUpdateUrl = validated.declaredUpdateUrl ?: decoded.updateUrl?.let(::pluginScriptDownloadUrl)
        val resolvedUpdateUrl = when {
            previousUpdateUrl == null -> declaredUpdateUrl ?: marketItem?.scriptUrl ?: updateUrl
            allowUpdateUrlChange -> declaredUpdateUrl ?: marketItem?.scriptUrl ?: previousUpdateUrl
            marketItem != null && declaredUpdateUrl == null -> marketItem.scriptUrl
            else -> previousUpdateUrl
        }
        val isMarketInstall = marketItem != null || marketSourceId != null
        val resolvedMarketSourceId: String?
        val resolvedMarketSourceUrl: HttpUrl?
        when {
            isMarketInstall -> {
                resolvedMarketSourceId = marketSourceId
                resolvedMarketSourceUrl = marketSourceUrl
            }

            replacing != null && !allowUpdateUrlChange -> {
                resolvedMarketSourceId = oldEntry?.marketSourceId
                resolvedMarketSourceUrl = oldEntry?.marketSourceUrl
            }

            else -> {
                resolvedMarketSourceId = null
                resolvedMarketSourceUrl = null
            }
        }
        val newRecord = userVersionRecord(
            manifest = decoded,
            manifestJson = document.manifestJson,
            scriptSha256 = computedSha,
            scriptRef = scriptRef,
            updateUrl = resolvedUpdateUrl,
            marketIcon = if (marketItem != null) marketItem.icon else oldEntry?.marketIcon,
            installOrigin = installOrigin,
            marketSourceId = resolvedMarketSourceId,
            marketSourceUrl = resolvedMarketSourceUrl
        ).withDisplayIcon(view.builtinsById)
        val updatedEntries = LinkedHashMap(view.stateEntries).apply {
            put(decoded.id, newRecord)
        }
        try {
            writeStateLocked(updatedEntries)
        } catch (error: Exception) {
            if (!existedBefore && oldEntry?.scriptRef != scriptRef) {
                deleteFileQuietly(scriptFile)
            }
            if (error is PluginScriptRepositoryException) throw error
            failRepository(PluginScriptRepositoryError.WRITE_FAILED, "Failed to commit plugin registry state")
        }
        cleanupProviderScriptsLocked(decoded.id, keepScriptSha256 = computedSha)
        view.supersededOfficialIds.forEach { supersededId ->
            if (supersededId != decoded.id) {
                cleanupProviderScriptsLocked(supersededId, keepScriptSha256 = null)
            }
        }
        view.toEntry(newRecord)
    }

    /**
     * Prunes official-channel override records whose APK built-in baseline is already at the same
     * or newer version, cleaning up their stale script files. Provider configs and model files are
     * untouched. Returns the number of pruned entries.
     */
    fun pruneSupersededOfficialUpdates(): Int = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        if (view.supersededOfficialIds.isEmpty()) return@synchronized 0
        writeStateLocked(view.stateEntries)
        view.supersededOfficialIds.forEach { providerId ->
            cleanupProviderScriptsLocked(providerId, keepScriptSha256 = null)
        }
        view.supersededOfficialIds.size
    }

    /**
     * Removes the user override for [providerId], reverting to its APK baseline when one exists.
     * Returns false when there is no built-in baseline to restore. Provider configs are untouched.
     */
    fun restoreBuiltinBaseline(providerId: ProviderId): Boolean = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        if (providerId !in view.builtinsById) return@synchronized false
        if (providerId !in view.stateEntries && providerId !in view.supersededOfficialIds) return@synchronized true
        writeStateLocked(view.stateEntries - providerId)
        cleanupProviderScriptsLocked(providerId, keepScriptSha256 = null)
        view.supersededOfficialIds.forEach { supersededId ->
            if (supersededId != providerId) {
                cleanupProviderScriptsLocked(supersededId, keepScriptSha256 = null)
            }
        }
        true
    }

    /**
     * Deletes a user override or pure third-party user plugin. Returns false when no user script
     * is registered for [providerId]. Built-in assets and provider configs are untouched.
     */
    fun deleteUserPlugin(providerId: ProviderId): Boolean = synchronized(REPOSITORY_LOCK) {
        val view = loadRepositoryViewLocked()
        if (providerId !in view.stateEntries) return@synchronized false
        writeStateLocked(view.stateEntries - providerId)
        cleanupProviderScriptsLocked(providerId, keepScriptSha256 = null)
        view.supersededOfficialIds.forEach { supersededId ->
            cleanupProviderScriptsLocked(supersededId, keepScriptSha256 = null)
        }
        true
    }

    private fun loadRepositoryViewLocked(): RepositoryView {
        val builtins = loadBuiltinRecordsLocked()
        val builtinsById = LinkedHashMap<ProviderId, PluginVersionRecord>()
        val aliasOwners = LinkedHashMap<String, ProviderId>()
        builtins.forEach { record ->
            builtinsById[record.providerId] = record
            addAliasesToMap(record.manifest, aliasOwners)
        }
        val stateEntries = LinkedHashMap<ProviderId, PluginVersionRecord>()
        val supersededOfficialIds = LinkedHashSet<ProviderId>()
        loadStateRecordsLocked().values.forEach { record ->
            if (isSupersededByBuiltin(record, builtinsById[record.providerId])) {
                supersededOfficialIds += record.providerId
                return@forEach
            }
            val violation = findInstallPolicyViolation(
                manifest = record.manifest,
                existingBuiltins = builtinsById,
                existingAliasOwners = aliasOwners,
                isBuiltin = false
            )
            if (violation != null) {
                logStateEntrySkipped(
                    rawId = record.providerId.value,
                    error = PluginScriptRepositoryException(violation.code, violation.message),
                    errorCode = violation.code.name
                )
                return@forEach
            }
            stateEntries[record.providerId] = record.withDisplayIcon(builtinsById)
            addAliasesToMap(record.manifest, aliasOwners)
        }
        return RepositoryView(
            builtins = builtins,
            builtinsById = builtinsById,
            stateEntries = stateEntries,
            supersededOfficialIds = supersededOfficialIds
        )
    }

    private fun isSupersededByBuiltin(
        record: PluginVersionRecord,
        builtin: PluginVersionRecord?
    ): Boolean {
        if (builtin == null) return false
        if (record.installOrigin != PluginInstallOrigin.OFFICIAL_UPDATE) return false
        return !isNewerPluginVersion(record.version, builtin.version)
    }

    private fun loadBuiltinRecordsLocked(): List<PluginVersionRecord> {
        val raw = try {
            assetSource.read(BUILTIN_LOCK_FILENAME)
        } catch (_: IOException) {
            failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Unable to read built-in plugin manifest lock")
        } ?: return emptyList()

        val root = parseJsonObject(
            raw = raw,
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin manifest lock must be a JSON object"
        )
        requireSchemaVersionLocked(
            root = root,
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Unsupported built-in plugin manifest lock schema"
        )
        val pluginsElement = root["plugins"]
            ?: failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin manifest lock requires plugins")
        val pluginsArray = pluginsElement as? JsonArray
            ?: failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin plugins must be an array")

        val records = ArrayList<PluginVersionRecord>(pluginsArray.size)
        val builtinsById = LinkedHashMap<ProviderId, PluginVersionRecord>()
        val aliasOwners = LinkedHashMap<String, ProviderId>()
        pluginsArray.forEachIndexed { index, element ->
            val record = decodeBuiltinRecord(element, index)
            if (record.providerId in builtinsById) {
                failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin ids must be unique")
            }
            findInstallPolicyViolation(
                manifest = record.manifest,
                existingBuiltins = builtinsById,
                existingAliasOwners = aliasOwners,
                isBuiltin = true
            )?.let { violation ->
                failRepository(
                    PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
                    "Built-in plugin index violates provider ownership rules: ${violation.message}"
                )
            }
            addAliasesToMap(record.manifest, aliasOwners)
            builtinsById[record.providerId] = record
            records += record
        }
        return records
    }

    private fun decodeBuiltinRecord(element: JsonElement, index: Int): PluginVersionRecord {
        val obj = element as? JsonObject
            ?: failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index must be an object")
        val manifestElement = obj["manifest"] as? JsonObject
            ?: failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index requires a manifest")
        val manifest = try {
            decodeCachedAsrPluginManifest(manifestElement)
        } catch (_: AsrPluginManifestException) {
            failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index has an invalid manifest")
        }
        obj.optionalStringField(
            key = "id",
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin entry #$index has a non-string id"
        )?.let { declaredId ->
            if (declaredId != manifest.id.value) {
                failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index id does not match its manifest")
            }
        }
        obj.optionalStringField(
            key = "version",
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin entry #$index has a non-string version"
        )?.let { declaredVersion ->
            if (declaredVersion != manifest.version) {
                failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index version does not match its manifest")
            }
        }
        val script = obj.requireStringField(
            key = "script",
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin entry #$index requires a script path"
        )
        validateBuiltinScriptPath(script)
        val shaElement = obj.requireStringField(
            key = "sha256",
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin entry #$index requires a sha256"
        )
        val sha = normalizeSha256(shaElement)
            ?: failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin entry #$index sha256 is invalid")
        val bundledIcon = obj["bundledIcon"]?.let { element ->
            decodeBundledIcon(element, index)
        }
        val effectiveManifest = mergeBundledIcon(manifest, bundledIcon)
        return PluginVersionRecord(
            providerId = effectiveManifest.id,
            source = ProviderSource.JS_BUILTIN,
            version = effectiveManifest.version,
            scriptRef = script,
            scriptSha256 = sha,
            manifest = effectiveManifest,
            manifestJson = manifestElement,
            updateUrl = effectiveManifest.updateUrl?.let(::pluginScriptDownloadUrl)
        )
    }

    private fun decodeBundledIcon(element: JsonElement, index: Int): PluginIconSpec {
        val obj = element as? JsonObject
            ?: failRepository(
                PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
                "Built-in plugin entry #$index bundledIcon must be an object"
            )
        val light = obj.requireStringField(
            key = "light",
            code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
            message = "Built-in plugin entry #$index bundledIcon requires a light asset"
        )
        validateBundledIconAssetPath(light, index, "light")
        val dark = if (obj.containsKey("dark")) {
            val value = obj.requireStringField(
                key = "dark",
                code = PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
                message = "Built-in plugin entry #$index bundledIcon dark asset must be a string"
            )
            validateBundledIconAssetPath(value, index, "dark")
            value
        } else {
            null
        }
        return PluginIconSpec(
            bundledLightAsset = light,
            bundledDarkAsset = dark
        )
    }

    private fun validateBundledIconAssetPath(pathValue: String, index: Int, field: String) {
        val segments = pathValue.split('/')
        if (pathValue.isBlank() ||
            segments.size < 2 ||
            segments.first() != "icons" ||
            segments.any { !isSafeRelativeAssetSegment(it) }
        ) {
            failRepository(
                PluginScriptRepositoryError.INVALID_BUILTIN_INDEX,
                "Built-in plugin entry #$index bundledIcon.$field must be a safe relative path under icons/"
            )
        }
    }

    private fun mergeBundledIcon(
        manifest: AsrPluginManifest,
        bundled: PluginIconSpec?
    ): AsrPluginManifest {
        if (bundled == null) return manifest
        val remote = manifest.icon
        return manifest.copy(
            icon = PluginIconSpec(
                lightUrl = remote?.lightUrl,
                darkUrl = remote?.darkUrl,
                bundledLightAsset = bundled.bundledLightAsset,
                bundledDarkAsset = bundled.bundledDarkAsset
            )
        )
    }

    private fun loadStateRecordsLocked(): Map<ProviderId, PluginVersionRecord> {
        if (!stateFile.exists()) return emptyMap()
        val root = try {
            val raw = stateFile.readBytes()
            val parsed = parseJsonObject(
                raw = raw,
                code = PluginScriptRepositoryError.INVALID_STATE,
                message = "Plugin registry state must be a JSON object"
            )
            requireSchemaVersionLocked(
                root = parsed,
                code = PluginScriptRepositoryError.INVALID_STATE,
                message = "Unsupported plugin registry state schema"
            )
            parsed
        } catch (error: IOException) {
            logStateEntrySkipped(
                rawId = null,
                error = error,
                errorCode = PluginScriptRepositoryError.INVALID_STATE.name
            )
            return emptyMap()
        } catch (error: PluginScriptRepositoryException) {
            logStateEntrySkipped(rawId = null, error = error, errorCode = error.code.name)
            return emptyMap()
        }
        val pluginsElement = root["plugins"]
        val pluginsObject = pluginsElement as? JsonObject
        if (pluginsObject == null) {
            val error = PluginScriptRepositoryException(
                PluginScriptRepositoryError.INVALID_STATE,
                if (pluginsElement == null) {
                    "Plugin registry state requires plugins"
                } else {
                    "Plugin registry plugins must be a JSON object"
                }
            )
            logStateEntrySkipped(
                rawId = null,
                error = error,
                errorCode = PluginScriptRepositoryError.INVALID_STATE.name
            )
            return emptyMap()
        }

        val records = LinkedHashMap<ProviderId, PluginVersionRecord>()
        pluginsObject.forEach { (rawId, element) ->
            try {
                val record = decodeStateRecordLocked(rawId, element)
                records[record.providerId] = record
            } catch (error: PluginScriptRepositoryException) {
                logStateEntrySkipped(rawId = rawId, error = error, errorCode = error.code.name)
            } catch (error: Exception) {
                logStateEntrySkipped(
                    rawId = rawId,
                    error = error,
                    errorCode = error.javaClass.simpleName
                )
            }
        }
        return records
    }

    private fun decodeStateRecordLocked(rawId: String, element: JsonElement): PluginVersionRecord {
        val providerId = try {
            ProviderId(rawId)
        } catch (_: IllegalArgumentException) {
            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry contains an invalid provider id")
        }
        val obj = element as? JsonObject
            ?: failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry must be an object")
        val source = obj.requireStringField(
            key = "source",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry source must be a string"
        )
        if (source != STATE_SOURCE_USER) {
            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry source must be js_user")
        }
        val version = obj.requireStringField(
            key = "version",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry version must be a string"
        )
        val scriptRef = obj.requireStringField(
            key = "script",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry script must be a string"
        )
        val shaRaw = obj.requireStringField(
            key = "sha256",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry sha256 must be a string"
        )
        val sha = normalizeSha256(shaRaw)
            ?: failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry sha256 is invalid")
        if (scriptRef != scriptRefFor(providerId, sha)) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin registry entry script path is invalid")
        }
        val manifestElement = obj["manifest"] as? JsonObject
            ?: failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry requires a manifest")
        val manifest = try {
            decodeCachedAsrPluginManifest(manifestElement)
        } catch (_: AsrPluginManifestException) {
            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry manifest is invalid")
        }
        if (manifest.id != providerId) {
            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry id does not match its manifest")
        }
        if (version != manifest.version) {
            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Plugin registry entry version does not match its manifest")
        }
        val storedUpdateUrl = (obj["updateUrl"] as? JsonPrimitive)?.content?.let(::pluginScriptDownloadUrl)
        val storedMarketSourceId = obj.optionalStringField(
            key = "marketSourceId",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry marketSourceId must be a string"
        )?.takeIf { it.isNotBlank() }
        val storedMarketSourceUrl = obj.optionalStringField(
            key = "marketSourceUrl",
            code = PluginScriptRepositoryError.INVALID_STATE,
            message = "Plugin registry entry marketSourceUrl must be a string"
        )?.let(::canonicalMarketSourceUrl)
        val installOrigin = when (
            val rawOrigin = obj.optionalStringField(
                key = "installOrigin",
                code = PluginScriptRepositoryError.INVALID_STATE,
                message = "Plugin registry entry installOrigin must be a string"
            )
        ) {
            null, STATE_ORIGIN_USER_CUSTOM -> PluginInstallOrigin.USER_CUSTOM
            STATE_ORIGIN_OFFICIAL_UPDATE -> PluginInstallOrigin.OFFICIAL_UPDATE
            else -> failRepository(
                PluginScriptRepositoryError.INVALID_STATE,
                "Plugin registry entry installOrigin is invalid"
            )
        }
        return userVersionRecord(
            manifest = manifest,
            manifestJson = manifestElement,
            scriptSha256 = sha,
            scriptRef = scriptRef,
            updateUrl = storedUpdateUrl ?: manifest.updateUrl?.let(::pluginScriptDownloadUrl),
            marketIcon = obj["marketIcon"]?.let { decodeMarketIcon(it) },
            installOrigin = installOrigin,
            marketSourceId = storedMarketSourceId,
            marketSourceUrl = storedMarketSourceUrl
        )
    }

    private fun logStateEntrySkipped(rawId: String?, error: Throwable, errorCode: String) {
        try {
            Log.w(TAG, "Skipping invalid plugin registry state entry: $errorCode", error)
        } catch (_: Throwable) {
            // android.util.Log is a throwing stub in plain JVM probes.
        }
        try {
            DebugLogManager.logWarning(
                category = "asr",
                event = "plugin_registry_state_entry_skipped",
                throwable = error,
                data = buildMap {
                    put("errorCode", errorCode)
                    rawId?.let { put("providerId", it.take(64)) }
                }
            )
        } catch (_: Throwable) {
            // Diagnostics must never prevent valid built-in plugins from loading.
        }
    }

    private fun writeStateLocked(entries: Map<ProviderId, PluginVersionRecord>) {
        val stateJson = buildJsonObject {
            put("schemaVersion", STATE_SCHEMA_VERSION)
            put(
                "plugins",
                buildJsonObject {
                    entries.values.sortedBy { it.providerId.value }.forEach { entry ->
                        if (entry.source != ProviderSource.JS_USER) {
                            failRepository(PluginScriptRepositoryError.INVALID_STATE, "Only user scripts can be stored in registry state")
                        }
                        put(
                            entry.providerId.value,
                            buildJsonObject {
                                put("source", STATE_SOURCE_USER)
                                put(
                                    "installOrigin",
                                    when (entry.installOrigin) {
                                        PluginInstallOrigin.OFFICIAL_UPDATE -> STATE_ORIGIN_OFFICIAL_UPDATE
                                        PluginInstallOrigin.USER_CUSTOM, null -> STATE_ORIGIN_USER_CUSTOM
                                    }
                                )
                                put("version", entry.version)
                                put("script", entry.scriptRef)
                                put("sha256", entry.scriptSha256)
                                put("manifest", entry.manifestJson)
                                entry.updateUrl?.let { put("updateUrl", it.toString()) }
                                entry.marketSourceId?.let { put("marketSourceId", it) }
                                entry.marketSourceUrl?.let { put("marketSourceUrl", it.toString()) }
                                entry.marketIcon?.let { icon ->
                                    val iconJson = buildJsonObject {
                                        put("light", icon.lightUrl)
                                        icon.darkUrl?.let { put("dark", it) }
                                    }
                                    put("marketIcon", iconJson)
                                }
                            }
                        )
                    }
                }
            )
        }
        val bytes = stateJson.toString().toByteArray(Charsets.UTF_8)
        try {
            writeBytesAtomically(stateFile, bytes)
        } catch (error: IOException) {
            throw PluginScriptRepositoryException(
                code = PluginScriptRepositoryError.WRITE_FAILED,
                message = "Failed to commit plugin registry state"
            )
        }
    }

    private fun PluginVersionRecord.withDisplayIcon(builtinsById: Map<ProviderId, PluginVersionRecord>): PluginVersionRecord {
        if (manifest.icon != null) return this
        val icon = builtinsById[providerId]?.manifest?.icon ?: marketIcon ?: return this
        return copy(manifest = manifest.copy(icon = icon))
    }

    private fun userVersionRecord(
        manifest: AsrPluginManifest,
        manifestJson: JsonObject,
        scriptSha256: String,
        scriptRef: String,
        updateUrl: HttpUrl?,
        marketIcon: PluginIconSpec?,
        installOrigin: PluginInstallOrigin,
        marketSourceId: String? = null,
        marketSourceUrl: HttpUrl? = null
    ): PluginVersionRecord = PluginVersionRecord(
        providerId = manifest.id,
        source = ProviderSource.JS_USER,
        version = manifest.version,
        scriptRef = scriptRef,
        scriptSha256 = scriptSha256,
        manifest = manifest,
        manifestJson = manifestJson,
        updateUrl = updateUrl,
        marketIcon = marketIcon,
        installOrigin = installOrigin,
        marketSourceId = marketSourceId,
        marketSourceUrl = marketSourceUrl
    )

    private fun readVerifiedSnapshot(record: PluginVersionRecord): PluginScriptSnapshot {
        val bytes = when (record.source) {
            ProviderSource.JS_USER -> readVerifiedUserScript(record)
            ProviderSource.JS_BUILTIN -> readVerifiedBuiltinScript(record)
            else -> failRepository(
                PluginScriptRepositoryError.INVALID_STATE,
                "Unsupported plugin version source"
            )
        }
        return PluginScriptSnapshot(
            providerId = record.providerId,
            source = record.source,
            version = record.version,
            scriptRef = record.scriptRef,
            scriptSha256 = record.scriptSha256,
            scriptSource = String(bytes, Charsets.UTF_8),
            manifest = record.manifest
        )
    }

    private fun readVerifiedBuiltinScript(record: PluginVersionRecord): ByteArray = readVerifiedBuiltinScript(record.scriptRef, record.scriptSha256)

    private fun readVerifiedBuiltinScript(scriptRef: String, sha256: String): ByteArray {
        val bytes = try {
            assetSource.read(scriptRef)
        } catch (_: IOException) {
            failRepository(PluginScriptRepositoryError.SCRIPT_MISSING, "Unable to read built-in plugin script")
        } ?: failRepository(PluginScriptRepositoryError.SCRIPT_MISSING, "Built-in plugin script is missing")
        verifyScriptHash(bytes, sha256, PluginScriptRepositoryError.SCRIPT_HASH_MISMATCH)
        return bytes
    }

    private fun readVerifiedUserScript(record: PluginVersionRecord): ByteArray = readVerifiedUserScript(record.providerId, record.scriptRef, record.scriptSha256)

    private fun readVerifiedUserScript(
        providerId: ProviderId,
        scriptRef: String,
        sha256: String
    ): ByteArray {
        val file = resolveProviderScriptFile(providerId, scriptRef, sha256)
        return readVerifiedScriptFile(file, sha256)
    }

    private fun PluginVersionRecord.toRegistrationMetadata(
        hasBuiltinBaseline: Boolean
    ): PluginScriptRegistrationMetadata = PluginScriptRegistrationMetadata(
        providerId = providerId,
        source = source,
        version = version,
        manifest = manifest,
        hasBuiltinBaseline = hasBuiltinBaseline,
        scriptRef = scriptRef,
        scriptSha256 = scriptSha256
    )

    private fun readVerifiedScriptFile(file: File, expectedSha256: String): ByteArray {
        if (!file.isFile) {
            failRepository(PluginScriptRepositoryError.SCRIPT_MISSING, "Registered plugin script is missing")
        }
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            failRepository(PluginScriptRepositoryError.SCRIPT_MISSING, "Unable to read registered plugin script")
        }
        verifyScriptHash(bytes, expectedSha256, PluginScriptRepositoryError.SCRIPT_HASH_MISMATCH)
        return bytes
    }

    private fun verifyScriptHash(
        bytes: ByteArray,
        expectedSha256: String,
        errorCode: PluginScriptRepositoryError
    ) {
        if (sha256Hex(bytes) != expectedSha256) {
            failRepository(errorCode, "Plugin script content does not match its registered SHA-256")
        }
    }

    private fun cleanupProviderScriptsLocked(providerId: ProviderId, keepScriptSha256: String?) {
        try {
            val directory = resolveProviderScriptDirectory(providerId)
            if (!directory.isDirectory) return
            val keepFileName = keepScriptSha256?.let { "$it.js" }
            val children = directory.listFiles() ?: return
            children.forEach { child ->
                val match = USER_SCRIPT_FILENAME_REGEX.matchEntire(child.name) ?: return@forEach
                if (child.name == keepFileName) return@forEach
                if (!Files.isRegularFile(child.toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
                val sha = match.groupValues[1]
                val staleFile = resolveProviderScriptFile(
                    providerId = providerId,
                    scriptRef = scriptRefFor(providerId, sha),
                    sha256 = sha
                )
                deleteFileQuietly(staleFile)
            }
            if (keepFileName == null) {
                val remaining = directory.listFiles()
                if (remaining != null && remaining.isEmpty()) {
                    try {
                        Files.deleteIfExists(directory.toPath())
                    } catch (error: IOException) {
                        warnCleanupFailure("Failed to remove empty plugin script directory", error)
                    }
                }
            }
        } catch (error: Exception) {
            warnCleanupFailure("Failed to clean stale plugin scripts", error)
        }
    }

    private fun deleteFileQuietly(file: File) {
        try {
            Files.deleteIfExists(file.toPath())
        } catch (error: Exception) {
            warnCleanupFailure("Failed to remove stale plugin script file", error)
        }
    }

    private fun warnCleanupFailure(message: String, error: Exception) {
        try {
            Log.w(TAG, message, error)
        } catch (_: RuntimeException) {
            // android.util.Log is a throwing stub in plain JVM probes; cleanup must stay best-effort.
            System.err.println("$TAG: $message (${error.javaClass.simpleName})")
        }
    }

    private fun findInstallPolicyViolation(
        manifest: AsrPluginManifest,
        existingBuiltins: Map<ProviderId, PluginVersionRecord>,
        existingAliasOwners: Map<String, ProviderId>,
        isBuiltin: Boolean
    ): PolicyViolation? {
        val providerId = manifest.id
        if (isNativeReservedProviderId(providerId)) {
            return PolicyViolation(
                PluginScriptRepositoryError.RESERVED_PROVIDER_ID,
                "Provider id '${providerId.value}' is reserved by a native provider"
            )
        }
        val baseline = existingBuiltins[providerId]
        val registryIdOwner = AsrProviderRegistry.providerIdForLegacyId(providerId.value)
        if (registryIdOwner != null && registryIdOwner != providerId) {
            return PolicyViolation(
                PluginScriptRepositoryError.ALIAS_CONFLICT,
                "Provider id '${providerId.value}' is owned by another provider alias"
            )
        }
        if (!isBuiltin) {
            val registryProvider = AsrProviderRegistry.findById(providerId)
            if (registryProvider?.descriptor?.source == ProviderSource.LEGACY_ONLINE && baseline == null) {
                return PolicyViolation(
                    PluginScriptRepositoryError.LEGACY_PROVIDER_WITHOUT_BASELINE,
                    "Legacy provider '${providerId.value}' has no built-in JS baseline to override"
                )
            }
        }
        val canonicalAlias = LegacyVendorIdMapper.normalize(providerId.value)
            ?: return PolicyViolation(
                PluginScriptRepositoryError.ALIAS_CONFLICT,
                "Provider id '${providerId.value}' is invalid"
            )
        val baselineLegacyAliases = LinkedHashSet<String>()
        if (!isBuiltin && baseline != null) {
            baseline.manifest.legacyIds.forEach { legacyId ->
                val normalized = LegacyVendorIdMapper.normalize(legacyId.value)
                    ?: return PolicyViolation(
                        PluginScriptRepositoryError.ALIAS_CONFLICT,
                        "Baseline plugin legacy id is invalid"
                    )
                baselineLegacyAliases += normalized
            }
        }
        if (!isBuiltin && manifest.legacyIds.isNotEmpty() && baseline == null) {
            return PolicyViolation(
                PluginScriptRepositoryError.ALIAS_CONFLICT,
                "User plugins cannot declare legacy ids"
            )
        }
        val aliases = LinkedHashSet<String>()
        aliases += canonicalAlias
        manifest.legacyIds.forEach { legacyId ->
            val normalized = LegacyVendorIdMapper.normalize(legacyId.value)
                ?: return PolicyViolation(
                    PluginScriptRepositoryError.ALIAS_CONFLICT,
                    "Provider legacy id is invalid"
                )
            if (normalized == canonicalAlias) {
                return PolicyViolation(
                    PluginScriptRepositoryError.ALIAS_CONFLICT,
                    "Provider '${providerId.value}' lists its canonical id as a legacy id"
                )
            }
            if (!isBuiltin && normalized !in baselineLegacyAliases) {
                return PolicyViolation(
                    PluginScriptRepositoryError.ALIAS_CONFLICT,
                    "User plugin override cannot add a new legacy id"
                )
            }
            aliases += normalized
        }
        aliases.forEach { alias ->
            val registryOwner = AsrProviderRegistry.providerIdForLegacyId(alias)
            if (registryOwner != null && registryOwner != providerId) {
                return PolicyViolation(
                    PluginScriptRepositoryError.ALIAS_CONFLICT,
                    "Provider alias '$alias' is owned by another registry provider"
                )
            }
            val repositoryOwner = existingAliasOwners[alias]
            if (repositoryOwner != null && repositoryOwner != providerId) {
                return PolicyViolation(
                    PluginScriptRepositoryError.ALIAS_CONFLICT,
                    "Provider alias '$alias' is already owned by another plugin"
                )
            }
        }
        return null
    }

    private fun isNativeReservedProviderId(providerId: ProviderId): Boolean = AsrProviderRegistry.findById(providerId)?.descriptor?.source == ProviderSource.NATIVE_BUILTIN

    private fun buildAliasOwnersLocked(records: List<PluginVersionRecord>): Map<String, ProviderId> {
        val owners = LinkedHashMap<String, ProviderId>()
        records.forEach { record -> addAliasesToMap(record.manifest, owners) }
        return owners
    }

    private fun addAliasesToMap(manifest: AsrPluginManifest, owners: MutableMap<String, ProviderId>) {
        val providerId = manifest.id
        LegacyVendorIdMapper.normalize(providerId.value)?.let { owners[it] = providerId }
        manifest.legacyIds.forEach { legacyId ->
            LegacyVendorIdMapper.normalize(legacyId.value)?.let { owners[it] = providerId }
        }
    }

    private fun validateBuiltinScriptPath(scriptPath: String) {
        if (!BUILTIN_SCRIPT_PATH_REGEX.matches(scriptPath)) {
            failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin script path is invalid")
        }
        val segments = scriptPath.split('/')
        if (segments.any { !isSafeRelativeAssetSegment(it) }) {
            failRepository(PluginScriptRepositoryError.INVALID_BUILTIN_INDEX, "Built-in plugin script path is invalid")
        }
    }

    private fun scriptRefFor(providerId: ProviderId, sha256: String): String = "${providerId.value}/$sha256.js"

    private fun providerScriptDirectoryName(providerId: ProviderId): String = "$PROVIDER_SCRIPT_DIR_PREFIX${providerId.value}$PROVIDER_SCRIPT_DIR_SUFFIX"

    private fun resolveProviderScriptDirectory(providerId: ProviderId): File {
        val directory = File(scriptsDir, providerScriptDirectoryName(providerId))
        verifyScriptPathWithinRoot(directory)
        return directory
    }

    private fun resolveProviderScriptFile(
        providerId: ProviderId,
        scriptRef: String,
        sha256: String
    ): File {
        if (!SHA256_REGEX.matches(sha256) || scriptRef != scriptRefFor(providerId, sha256)) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script reference is invalid")
        }
        val directory = resolveProviderScriptDirectory(providerId)
        val targetFile = File(directory, "$sha256.js")
        verifyScriptPathWithinRoot(targetFile)
        return targetFile
    }

    private fun verifyScriptPathWithinRoot(target: File) {
        val rootPath = scriptsDir.toPath().toAbsolutePath().normalize()
        val normalizedTarget = target.toPath().toAbsolutePath().normalize()
        if (normalizedTarget == rootPath || !normalizedTarget.startsWith(rootPath)) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script path escapes script storage")
        }
        val canonicalRoot = try {
            scriptsDir.canonicalFile.toPath()
        } catch (_: IOException) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script storage path is invalid")
        }
        val canonicalTarget = try {
            target.canonicalFile.toPath()
        } catch (_: IOException) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script path is invalid")
        }
        if (canonicalTarget == canonicalRoot || !canonicalTarget.startsWith(canonicalRoot)) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script path escapes script storage")
        }
        if (Files.isSymbolicLink(target.toPath())) {
            failRepository(PluginScriptRepositoryError.INVALID_SCRIPT_REFERENCE, "Plugin script path is invalid")
        }
    }

    private fun PluginScriptEntry.matchesQuery(query: String): Boolean {
        if (providerId.value.contains(query, ignoreCase = true)) return true
        if (version.contains(query, ignoreCase = true)) return true
        if (manifest.name.matchesQuery(query)) return true
        if (manifest.description?.matchesQuery(query) == true) return true
        if (manifest.author?.contains(query, ignoreCase = true) == true) return true
        if (manifest.tags.any { it.name.contains(query, ignoreCase = true) }) return true
        if (manifest.capabilities.any { it.name.contains(query, ignoreCase = true) }) return true
        return false
    }

    private fun LocalizedText.matchesQuery(query: String): Boolean {
        if (default.contains(query, ignoreCase = true)) return true
        return translations.any { (language, text) ->
            language.contains(query, ignoreCase = true) || text.contains(query, ignoreCase = true)
        }
    }

    private companion object {
        val REPOSITORY_LOCK = Any()
    }
}

private fun failRepository(code: PluginScriptRepositoryError, message: String): Nothing = throw PluginScriptRepositoryException(code = code, message = message)

private fun parseJsonObject(
    raw: ByteArray,
    code: PluginScriptRepositoryError,
    message: String
): JsonObject {
    val element = try {
        STRICT_JSON.parseToJsonElement(String(raw, Charsets.UTF_8))
    } catch (_: Exception) {
        failRepository(code, message)
    }
    return element as? JsonObject ?: failRepository(code, message)
}

private fun requireSchemaVersionLocked(
    root: JsonObject,
    code: PluginScriptRepositoryError,
    message: String
) {
    val element = root["schemaVersion"] ?: failRepository(code, message)
    val primitive = element as? JsonPrimitive ?: failRepository(code, message)
    if (primitive.isString) failRepository(code, message)
    if (primitive.content.toIntOrNull() != STATE_SCHEMA_VERSION) {
        failRepository(code, message)
    }
}

private fun JsonObject.requireStringField(
    key: String,
    code: PluginScriptRepositoryError,
    message: String
): String {
    val element = this[key] ?: failRepository(code, message)
    val primitive = element as? JsonPrimitive ?: failRepository(code, message)
    if (!primitive.isString) failRepository(code, message)
    return primitive.content
}

private fun JsonObject.optionalStringField(
    key: String,
    code: PluginScriptRepositoryError,
    message: String
): String? {
    if (!containsKey(key)) return null
    return requireStringField(key, code, message)
}

private fun normalizeSha256(raw: String): String? {
    val normalized = raw.lowercase()
    return normalized.takeIf { SHA256_REGEX.matches(it) }
}

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return buildString(digest.size * 2) {
        digest.forEach { byte ->
            val value = byte.toInt() and 0xFF
            append(HEX_CHARS[value ushr 4])
            append(HEX_CHARS[value and 0x0F])
        }
    }
}

private fun isSafeRelativeAssetSegment(value: String): Boolean {
    if (value.isEmpty() || value == "." || value == "..") return false
    if (value.any { it == '/' || it == '\\' || it == ':' || it.code < 0x20 }) return false
    return true
}
