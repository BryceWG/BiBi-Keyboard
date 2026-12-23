package com.brycewg.asrkb.ime

import android.util.Log
import com.brycewg.asrkb.asr.AsrTimeoutCalculator
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.BackupAwareAsrEngine
import com.brycewg.asrkb.asr.LOCAL_MODEL_READY_WAIT_MAX_MS
import com.brycewg.asrkb.asr.ProgressiveRetryStatusOwner
import com.brycewg.asrkb.asr.awaitLocalAsrReady
import com.brycewg.asrkb.asr.isLocalAsrProvider
import com.brycewg.asrkb.asr.isLocalAsrVendor
import com.brycewg.asrkb.asr.promptSelectionSessionSlackMs
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.store.getAsrRuntimeStatsSnapshotOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class ProcessingTimeoutController(
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val logTag: String,
    private val currentStateProvider: () -> KeyboardState,
    private val opSeqProvider: () -> Long,
    private val audioMsProvider: () -> Long,
    private val backupEngineProvider: () -> BackupAwareAsrEngine?,
    private val pendingRetryOwnerProvider: () -> ProgressiveRetryStatusOwner?,
    private val primaryVendorProvider: () -> AsrVendor?,
    private val primaryVendorIdProvider: () -> String?,
    private val onTimeout: () -> Unit,
    private val backupVendorProvider: () -> AsrVendor? = { null },
    private val backupVendorIdProvider: () -> String? = { null }
) {
    private var job: Job? = null

    fun cancel() {
        val previous = job ?: return
        try {
            previous.cancel()
        } catch (t: Throwable) {
            Log.w(logTag, "Cancel processing timeout failed", t)
        }
        job = null
    }

    fun schedule(audioMsOverride: Long? = null) {
        cancel()

        val audioMs = audioMsOverride ?: safeAudioMs()
        val backupEngine = safeBackupEngine()
        val primaryVendor = backupEngine?.primaryVendor ?: safePrimaryVendor()
        val backupVendor = backupEngine?.backupVendor ?: safeBackupVendor()
        val primaryVendorId = backupEngine?.primaryProviderId?.takeIf { it.isNotBlank() }
            ?: safePrimaryVendorId()?.takeIf { it.isNotBlank() }
            ?: primaryVendor?.id
        val backupVendorId = backupEngine?.backupProviderId?.takeIf { it.isNotBlank() }
            ?: safeBackupVendorId()?.takeIf { it.isNotBlank() }
            ?: backupVendor?.id
        val primarySnapshot = primaryVendorId
            ?.takeIf { it.isNotBlank() }
            ?.let { prefs.getAsrRuntimeStatsSnapshotOrNull(it, audioMs) }
        val backupSnapshot = backupVendorId
            ?.takeIf { it.isNotBlank() }
            ?.let { prefs.getAsrRuntimeStatsSnapshotOrNull(it, audioMs) }
        val primaryProvider = primaryVendorId?.let(::parseProviderIdOrNull)
        val backupProvider = backupVendorId?.let(::parseProviderIdOrNull)
        val timeoutMs = AsrTimeoutCalculator.calculateBackupAwareProcessingTimeoutMs(
            audioMs = audioMs,
            primaryVendor = primaryVendor,
            primaryStatsSnapshot = primarySnapshot,
            backupStrategy = backupEngine?.backupStrategy,
            backupVendor = backupVendor,
            backupStatsSnapshot = backupSnapshot,
            sensitivityTier = safeBackupSensitivityTier(),
            primaryStreaming = backupEngine?.primaryStreamingForSwitchPlan ?: true,
            pendingRetryCount = safePendingRetryCount(),
            extraAiBudgetMs = promptSelectionSessionSlackMs(prefs),
            primaryProviderId = primaryProvider,
            backupProviderId = backupProvider
        )

        val shouldDeferForLocalModel = shouldDeferForLocalModel(
            usingBackupEngine = backupEngine != null,
            primaryVendor = primaryVendor,
            primaryProviderId = primaryProvider
        )
        job = scope.launch {
            if (shouldDeferForLocalModel) {
                // 本地模型：将超时计时起点推移到“模型加载完成”之后，避免首次加载期间误触发超时
                val ok = awaitLocalAsrReady(
                    prefs,
                    maxWaitMs = LOCAL_MODEL_READY_WAIT_MAX_MS,
                    providerId = primaryProvider
                )
                if (!ok) {
                    // 读取配置失败等异常场景：回退为原有策略（不阻塞、继续计时）
                    Log.w(
                        logTag,
                        "awaitLocalAsrReady returned false, fallback to immediate timeout countdown"
                    )
                }
                // 若等待期间状态已变化，则不再继续计时
                if (currentStateProvider() !is KeyboardState.Processing) return@launch
            }
            delay(timeoutMs)
            // 若仍处于 Processing，则回到 Idle
            if (currentStateProvider() is KeyboardState.Processing) {
                debugLog(
                    "processing_timeout_fired",
                    mapOf(
                        "opSeq" to opSeqProvider(),
                        "audioMs" to audioMs,
                        "timeoutMs" to timeoutMs
                    )
                )
                onTimeout()
            }
        }
        debugLog(
            "processing_timeout_scheduled",
            mapOf("opSeq" to opSeqProvider(), "audioMs" to audioMs, "timeoutMs" to timeoutMs)
        )
    }

    private fun safeAudioMs(): Long = try {
        audioMsProvider()
    } catch (_: Throwable) {
        0L
    }

    private fun safeBackupEngine(): BackupAwareAsrEngine? = try {
        backupEngineProvider()
    } catch (_: Throwable) {
        null
    }

    private fun safePendingRetryCount(): Int = try {
        pendingRetryOwnerProvider()?.peekPendingRetryCount() ?: 0
    } catch (_: Throwable) {
        0
    }

    private fun safePrimaryVendor(): AsrVendor? = try {
        primaryVendorProvider()
    } catch (_: Throwable) {
        null
    }

    private fun safePrimaryVendorId(): String? = try {
        primaryVendorIdProvider()
    } catch (_: Throwable) {
        null
    }

    private fun safeBackupVendor(): AsrVendor? = try {
        backupVendorProvider()
    } catch (_: Throwable) {
        null
    }

    private fun safeBackupVendorId(): String? = try {
        backupVendorIdProvider()
    } catch (_: Throwable) {
        null
    }

    private fun safeBackupSensitivityTier(): Int = try {
        prefs.backupAsrTimeoutSensitivity
    } catch (_: Throwable) {
        1
    }

    private fun shouldDeferForLocalModel(
        usingBackupEngine: Boolean,
        primaryVendor: AsrVendor?,
        primaryProviderId: ProviderId?
    ): Boolean = try {
        !usingBackupEngine &&
            (
                (primaryVendor != null && isLocalAsrVendor(primaryVendor)) ||
                    (primaryProviderId != null && isLocalAsrProvider(primaryProviderId))
                )
    } catch (t: Throwable) {
        Log.w(logTag, "Failed to determine local ASR vendor for timeout gating", t)
        false
    }

    private fun parseProviderIdOrNull(raw: String): ProviderId? = raw
        .takeIf { ProviderId.ID_REGEX.matches(it) }
        ?.let { runCatching { ProviderId(it) }.getOrNull() }

    private fun debugLog(event: String, data: Map<String, Any?>) {
        try {
            DebugLogManager.log("ime", event, data)
        } catch (_: Throwable) {
        }
    }
}
