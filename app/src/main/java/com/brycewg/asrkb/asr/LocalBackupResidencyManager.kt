// Manages idle unloading for lazy local backup ASR models.
package com.brycewg.asrkb.asr

import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun interface LocalBackupResidencyHandle {
    fun cancel()
}

internal interface LocalBackupResidencyScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): LocalBackupResidencyHandle
}

internal fun interface LocalBackupResidencyLifecycle {
    fun unload(vendor: AsrVendor)

    fun unloadProvider(providerId: ProviderId) {
        LegacyVendorIdMapper.legacyVendorFor(providerId)?.let { unload(it) }
    }
}

internal interface LocalBackupResidencyController {
    fun onSessionStarted()

    fun onBackupUsed(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency)

    fun onBackupUsed(
        primaryProviderId: String,
        primaryVendor: AsrVendor?,
        mode: BackupAsrLocalResidency
    ) = onBackupUsed(primaryVendor ?: AsrVendor.Volc, mode)

    fun onSessionFinished(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency)

    fun onSessionFinished(
        primaryProviderId: String,
        primaryVendor: AsrVendor?,
        mode: BackupAsrLocalResidency
    ) = onSessionFinished(primaryVendor ?: AsrVendor.Volc, mode)
}

internal class LocalBackupResidencyManager(
    backupVendor: AsrVendor? = null,
    private val idleTtlMs: Long = DEFAULT_IDLE_TTL_MS,
    private val lifecycle: LocalBackupResidencyLifecycle = ProviderAwareLocalBackupResidencyLifecycle,
    private val scheduler: LocalBackupResidencyScheduler = CoroutineLocalBackupResidencyScheduler(),
    backupProviderId: ProviderId? = null
) : LocalBackupResidencyController {
    private val backupVendor: AsrVendor? = backupVendor
    private val backupProviderId: ProviderId = backupProviderId
        ?: backupVendor?.let(LegacyVendorIdMapper::providerIdFor)
        ?: error("LocalBackupResidencyManager requires backupVendor or backupProviderId")
    private val lock = Any()
    private var activeSessions: Int = 0
    private var pendingUse: Boolean = false
    private var pendingHandle: LocalBackupResidencyHandle? = null

    override fun onSessionStarted() {
        synchronized(lock) {
            activeSessions += 1
            cancelPendingLocked(keepPendingUse = pendingUse || pendingHandle != null)
        }
    }

    override fun onBackupUsed(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency) = onBackupUsed(
        primaryProviderId = LegacyVendorIdMapper.providerIdFor(primaryVendor).value,
        primaryVendor = primaryVendor,
        mode = mode
    )

    override fun onBackupUsed(
        primaryProviderId: String,
        primaryVendor: AsrVendor?,
        mode: BackupAsrLocalResidency
    ) {
        synchronized(lock) {
            pendingUse = true
            if (activeSessions == 0) {
                scheduleIfAllowedLocked(primaryProviderId, mode)
            }
        }
    }

    override fun onSessionFinished(primaryVendor: AsrVendor, mode: BackupAsrLocalResidency) = onSessionFinished(
        primaryProviderId = LegacyVendorIdMapper.providerIdFor(primaryVendor).value,
        primaryVendor = primaryVendor,
        mode = mode
    )

    override fun onSessionFinished(
        primaryProviderId: String,
        primaryVendor: AsrVendor?,
        mode: BackupAsrLocalResidency
    ) {
        synchronized(lock) {
            if (activeSessions > 0) {
                activeSessions -= 1
            }
            if (activeSessions == 0 && pendingUse) {
                scheduleIfAllowedLocked(primaryProviderId, mode)
            }
        }
    }

    private fun scheduleIfAllowedLocked(primaryProviderId: String, mode: BackupAsrLocalResidency) {
        if (mode != BackupAsrLocalResidency.OnDemand || primaryProviderId == backupProviderId.value) {
            pendingUse = false
            cancelPendingLocked(keepPendingUse = false)
            return
        }
        cancelPendingLocked(keepPendingUse = true)
        pendingHandle = scheduler.schedule(idleTtlMs) {
            val shouldUnload = synchronized(lock) {
                if (activeSessions > 0) {
                    pendingUse = true
                    false
                } else {
                    pendingUse = false
                    pendingHandle = null
                    true
                }
            }
            if (shouldUnload) {
                lifecycle.unloadProvider(backupProviderId)
            }
        }
    }

    private fun cancelPendingLocked(keepPendingUse: Boolean) {
        pendingHandle?.cancel()
        pendingHandle = null
        if (!keepPendingUse) {
            pendingUse = false
        }
    }

    private class CoroutineLocalBackupResidencyScheduler(
        private val scope: CoroutineScope = sharedScope
    ) : LocalBackupResidencyScheduler {
        override fun schedule(delayMs: Long, task: () -> Unit): LocalBackupResidencyHandle {
            val job = scope.launch {
                delay(delayMs.coerceAtLeast(0L))
                task()
            }
            return LocalBackupResidencyHandle { job.cancel() }
        }
    }

    companion object {
        const val DEFAULT_IDLE_TTL_MS: Long = 5 * 60 * 1000L
        private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

private object ProviderAwareLocalBackupResidencyLifecycle : LocalBackupResidencyLifecycle {
    override fun unload(vendor: AsrVendor) {
        AsrLocalVendorLifecycles.unload(vendor)
    }

    override fun unloadProvider(providerId: ProviderId) {
        AsrLocalVendorLifecycles.unload(providerId)
    }
}

internal object LocalBackupResidencyManagers {
    private val managers = mutableMapOf<ProviderId, LocalBackupResidencyManager>()

    fun forVendor(vendor: AsrVendor): LocalBackupResidencyManager = forProvider(LegacyVendorIdMapper.providerIdFor(vendor), vendor)

    fun forProvider(providerId: ProviderId): LocalBackupResidencyManager = forProvider(providerId, LegacyVendorIdMapper.legacyVendorFor(providerId))

    private fun forProvider(
        providerId: ProviderId,
        vendor: AsrVendor?
    ): LocalBackupResidencyManager = synchronized(managers) {
        managers.getOrPut(providerId) {
            LocalBackupResidencyManager(
                backupVendor = vendor,
                backupProviderId = providerId
            )
        }
    }
}
