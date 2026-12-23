// Async state owner for schema provider configuration profiles and edits.
package com.brycewg.asrkb.ui.settings.compose.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigProfile
import com.brycewg.asrkb.asr.provider.ProviderConfigProfiles
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal enum class ProviderConfigErrorKind {
    LOAD,
    SAVE,
    SWITCH,
    CREATE,
    RENAME,
    DELETE,
    LAST_PROFILE
}

@Stable
internal class ProviderConfigEditorState(
    private val store: ProviderConfigStore,
    private val providerId: ProviderId,
    private val multiProfile: Boolean,
    private val scope: CoroutineScope,
    private val onValuesPersisted: ((Map<String, ConfigValue>) -> Unit)? = null
) {
    var loading by mutableStateOf(true)
        private set
    var loaded by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var profiles by mutableStateOf<List<ProviderConfigProfile>>(emptyList())
        private set
    var activeProfileId by mutableStateOf(ProviderConfigStore.DEFAULT_PROFILE_ID)
        private set
    var values by mutableStateOf<Map<String, ConfigValue>>(emptyMap())
        private set
    var formRevision by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<ProviderConfigErrorKind?>(null)
        private set

    fun load() {
        loading = true
        error = null
        val targetStore = store
        val targetProviderId = providerId
        val pendingLoad = ProviderConfigPersistenceQueue.submit {
            targetStore.read(targetProviderId)
        }
        scope.launch {
            try {
                val config = pendingLoad.await().getOrThrow()
                applyLoadedConfig(config, resetForm = true)
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loaded = false
                handleFailure(ProviderConfigErrorKind.LOAD, "load", e)
            } finally {
                loading = false
            }
        }
    }

    fun clearError() {
        error = null
    }

    fun onValuesChange(updates: Map<String, ConfigValue>) {
        if (!loaded || busy || updates.isEmpty()) return
        val targetStore = store
        val targetProviderId = providerId
        val targetProfileId = activeProfileId
        val targetProfileName = profiles.first { it.id == targetProfileId }.name
        val targetMultiProfile = multiProfile
        val targetUpdates = updates.toMap()
        values = values + targetUpdates
        val pendingSave = ProviderConfigPersistenceQueue.submit {
            targetStore.update(targetProviderId) { existing ->
                updateProfileValues(
                    existing = existing,
                    profileId = targetProfileId,
                    profileName = targetProfileName,
                    updates = targetUpdates,
                    multiProfile = targetMultiProfile
                )
            }
        }
        scope.launch {
            val failure = pendingSave.await().exceptionOrNull()
            if (failure != null) {
                handleFailure(ProviderConfigErrorKind.SAVE, "save", failure)
            } else {
                onValuesPersisted?.invoke(targetUpdates)
            }
        }
    }

    fun selectProfile(profileId: String) {
        if (!multiProfile || !loaded || busy) return
        if (profileId == activeProfileId) return
        if (profiles.none { it.id == profileId }) return
        runProfileOperation(
            kind = ProviderConfigErrorKind.SWITCH,
            operation = "switch_profile",
            transform = { existing -> switchProfileConfig(existing, profileId) }
        ) { updated ->
            applyLoadedConfig(updated, resetForm = true)
        }
    }

    fun createProfile(rawName: String) {
        val name = rawName.trim()
        if (!multiProfile || !loaded || busy || name.isEmpty()) return
        runProfileOperation(
            kind = ProviderConfigErrorKind.CREATE,
            operation = "create_profile",
            transform = { existing -> createProfileConfig(existing, name) }
        ) { updated ->
            applyLoadedConfig(updated, resetForm = true)
        }
    }

    fun onProfileNameChange(profileId: String, name: String) {
        if (!multiProfile || !loaded || busy || activeProfileId != profileId) return
        if (profiles.first { it.id == profileId }.name == name) return
        profiles = profiles.map { profile ->
            if (profile.id == profileId) profile.copy(name = name) else profile
        }

        val targetStore = store
        val targetProviderId = providerId
        val pendingRename = ProviderConfigPersistenceQueue.submit {
            targetStore.update(targetProviderId) { existing ->
                renameProfileConfig(existing, profileId, name)
            }
        }
        scope.launch {
            val failure = pendingRename.await().exceptionOrNull()
            if (failure != null) {
                handleFailure(ProviderConfigErrorKind.RENAME, "rename_profile", failure)
            }
        }
    }

    fun deleteProfile(profileId: String) {
        if (!multiProfile || !loaded || busy) return
        if (profiles.size <= 1) {
            error = ProviderConfigErrorKind.LAST_PROFILE
            return
        }
        if (profiles.none { it.id == profileId }) return
        val previousActiveId = activeProfileId
        runProfileOperation(
            kind = ProviderConfigErrorKind.DELETE,
            operation = "delete_profile",
            transform = { existing -> deleteProfileConfig(existing, profileId) }
        ) { updated ->
            applyLoadedConfig(
                config = updated,
                resetForm = updated.activeProfileId != previousActiveId
            )
        }
    }

    private fun runProfileOperation(
        kind: ProviderConfigErrorKind,
        operation: String,
        transform: (ProviderConfigProfiles?) -> ProviderConfigProfiles,
        onSuccess: (ProviderConfigProfiles) -> Unit
    ) {
        if (busy) return
        busy = true
        val targetStore = store
        val targetProviderId = providerId
        val pendingUpdate = ProviderConfigPersistenceQueue.submit {
            targetStore.update(targetProviderId, transform)
        }
        scope.launch {
            try {
                val updated = pendingUpdate.await().getOrThrow()
                onSuccess(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFailure(kind, operation, e)
            } finally {
                busy = false
            }
        }
    }

    private fun applyLoadedConfig(
        config: ProviderConfigProfiles?,
        resetForm: Boolean
    ) {
        if (config == null) {
            profiles = listOf(newDefaultProfile())
            activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID
            values = emptyMap()
        } else if (multiProfile) {
            val active = config.profiles.first { it.id == config.activeProfileId }
            profiles = config.profiles
            activeProfileId = active.id
            values = active.values
        } else {
            val source = config.profiles.firstOrNull {
                it.id == ProviderConfigStore.DEFAULT_PROFILE_ID
            } ?: config.profiles.first { it.id == config.activeProfileId }
            val normalized = if (source.id == ProviderConfigStore.DEFAULT_PROFILE_ID) {
                source
            } else {
                source.copy(id = ProviderConfigStore.DEFAULT_PROFILE_ID)
            }
            profiles = listOf(normalized)
            activeProfileId = normalized.id
            values = normalized.values
        }
        if (resetForm) {
            formRevision += 1
        }
    }

    private fun handleFailure(
        kind: ProviderConfigErrorKind,
        operation: String,
        failure: Throwable
    ) {
        if (failure is LastProfileException) {
            error = ProviderConfigErrorKind.LAST_PROFILE
            return
        }
        logFailure(operation, failure)
        error = kind
    }

    private fun logFailure(operation: String, failure: Throwable) {
        DebugLogManager.logError(
            category = "storage",
            event = "provider_config_panel_${operation}_failed",
            data = mapOf(
                "providerId" to providerId.value,
                "errorType" to failure.javaClass.simpleName
            )
        )
    }
}

// Process-scoped FIFO persistence lane. Submitted closures capture only the app-scoped store and
// immutable operation payloads, so queued writes survive UI disposal without retaining UI state.
private object ProviderConfigPersistenceQueue {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tasks = Channel<() -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (task in tasks) {
                task()
            }
        }
    }

    fun <T> submit(block: () -> T): Deferred<Result<T>> {
        val result = CompletableDeferred<Result<T>>()
        val accepted = tasks.trySend {
            result.complete(runCatching(block))
        }
        if (!accepted.isSuccess) {
            result.complete(
                Result.failure<T>(IllegalStateException("Provider config queue is closed"))
            )
        }
        return result
    }
}

private fun newDefaultProfile(
    name: String = "",
    values: Map<String, ConfigValue> = emptyMap()
): ProviderConfigProfile = ProviderConfigProfile(
    id = ProviderConfigStore.DEFAULT_PROFILE_ID,
    name = name,
    values = values
)

private fun updateProfileValues(
    existing: ProviderConfigProfiles?,
    profileId: String,
    profileName: String,
    updates: Map<String, ConfigValue>,
    multiProfile: Boolean
): ProviderConfigProfiles {
    if (!multiProfile) {
        return updateSingleProfileValues(existing, updates)
    }
    if (existing == null) {
        return ProviderConfigProfiles(
            activeProfileId = profileId,
            profiles = listOf(
                ProviderConfigProfile(
                    id = profileId,
                    name = profileName,
                    values = updates
                )
            )
        )
    }
    if (existing.profiles.none { it.id == profileId }) {
        throw IllegalStateException("Provider profile is missing")
    }
    return existing.copy(
        profiles = existing.profiles.map { profile ->
            if (profile.id == profileId) {
                profile.copy(values = profile.values + updates)
            } else {
                profile
            }
        }
    )
}

private fun updateSingleProfileValues(
    existing: ProviderConfigProfiles?,
    updates: Map<String, ConfigValue>
): ProviderConfigProfiles {
    if (existing == null) {
        return ProviderConfigProfiles(
            activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID,
            profiles = listOf(newDefaultProfile(values = updates))
        )
    }
    val defaultProfile = existing.profiles.firstOrNull {
        it.id == ProviderConfigStore.DEFAULT_PROFILE_ID
    }
    if (defaultProfile != null) {
        return existing.copy(
            activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID,
            profiles = existing.profiles.map { profile ->
                if (profile.id == ProviderConfigStore.DEFAULT_PROFILE_ID) {
                    profile.copy(values = profile.values + updates)
                } else {
                    profile
                }
            }
        )
    }
    val source = existing.profiles.first { it.id == existing.activeProfileId }
    val materialized = newDefaultProfile(
        name = source.name,
        values = source.values + updates
    )
    return existing.copy(
        activeProfileId = materialized.id,
        profiles = existing.profiles + materialized
    )
}

private fun createProfileConfig(
    existing: ProviderConfigProfiles?,
    name: String
): ProviderConfigProfiles {
    val base = existing ?: ProviderConfigProfiles(
        activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID,
        profiles = listOf(newDefaultProfile())
    )
    val newProfile = ProviderConfigProfile(
        id = UUID.randomUUID().toString(),
        name = name,
        values = emptyMap()
    )
    return ProviderConfigProfiles(
        activeProfileId = newProfile.id,
        profiles = base.profiles + newProfile
    )
}

private fun renameProfileConfig(
    existing: ProviderConfigProfiles?,
    profileId: String,
    name: String
): ProviderConfigProfiles {
    if (existing == null) {
        return ProviderConfigProfiles(
            activeProfileId = ProviderConfigStore.DEFAULT_PROFILE_ID,
            profiles = listOf(newDefaultProfile(name = name))
        )
    }
    if (existing.profiles.none { it.id == profileId }) {
        throw IllegalStateException("Provider profile is missing")
    }
    return existing.copy(
        profiles = existing.profiles.map { profile ->
            if (profile.id == profileId) profile.copy(name = name) else profile
        }
    )
}

private fun switchProfileConfig(
    existing: ProviderConfigProfiles?,
    profileId: String
): ProviderConfigProfiles {
    val current = existing ?: throw IllegalStateException("Provider config is missing")
    if (current.profiles.none { it.id == profileId }) {
        throw IllegalStateException("Provider profile is missing")
    }
    return current.copy(activeProfileId = profileId)
}

private fun deleteProfileConfig(
    existing: ProviderConfigProfiles?,
    profileId: String
): ProviderConfigProfiles {
    val current = existing ?: throw IllegalStateException("Provider config is missing")
    val index = current.profiles.indexOfFirst { it.id == profileId }
    if (index < 0) throw IllegalStateException("Provider profile is missing")
    if (current.profiles.size <= 1) throw LastProfileException()
    val remaining = current.profiles.filterIndexed { profileIndex, _ -> profileIndex != index }
    val nextActiveId = if (current.activeProfileId == profileId) {
        remaining[index.coerceAtMost(remaining.lastIndex)].id
    } else {
        current.activeProfileId
    }
    return current.copy(
        activeProfileId = nextActiveId,
        profiles = remaining
    )
}

private class LastProfileException : IllegalStateException()
