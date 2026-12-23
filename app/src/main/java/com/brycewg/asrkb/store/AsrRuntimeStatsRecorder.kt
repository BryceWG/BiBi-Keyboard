/**
 * ASR 成功请求耗时统计的通道接入辅助。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import android.util.Log
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.BackupAwareAsrEngine
import com.brycewg.asrkb.asr.StreamingAsrEngine

private const val TAG_ASR_RUNTIME_RECORDER = "AsrRuntimeRecorder"

internal fun Prefs.recordPrimaryAsrRuntimeRequestIfSuccessful(
    engine: StreamingAsrEngine?,
    fallbackPrimaryVendor: AsrVendor,
    audioMs: Long,
    requestMs: Long?
) = recordPrimaryAsrRuntimeRequestIfSuccessful(
    engine = engine,
    fallbackPrimaryVendorId = fallbackPrimaryVendor.id,
    audioMs = audioMs,
    requestMs = requestMs
)

internal fun Prefs.recordPrimaryAsrRuntimeRequestIfSuccessful(
    engine: StreamingAsrEngine?,
    fallbackPrimaryVendorId: String,
    audioMs: Long,
    requestMs: Long?
) {
    val attribution = resolveSuccessfulRuntimeAttribution(
        engine = engine,
        fallbackProviderId = fallbackPrimaryVendorId,
        requestMs = requestMs
    ) ?: return
    if (audioMs <= 0L || attribution.durationMs <= 0L) return
    try {
        recordAsrRuntimeRequest(
            vendorId = attribution.providerId,
            audioMs = audioMs,
            requestMs = attribution.durationMs
        )
    } catch (t: Throwable) {
        Log.w(TAG_ASR_RUNTIME_RECORDER, "Failed to record ASR runtime request", t)
    }
}

private data class AsrRuntimeRequestAttribution(
    val providerId: String,
    val durationMs: Long
)

private fun resolveSuccessfulRuntimeAttribution(
    engine: StreamingAsrEngine?,
    fallbackProviderId: String,
    requestMs: Long?
): AsrRuntimeRequestAttribution? {
    if (engine !is BackupAwareAsrEngine) {
        val durationMs = requestMs?.takeIf { it > 0L } ?: return null
        if (fallbackProviderId.isBlank()) return null
        return AsrRuntimeRequestAttribution(
            providerId = fallbackProviderId,
            durationMs = durationMs
        )
    }
    val fromBackup = engine.wasLastResultFromBackup()
    val legProviderId = if (fromBackup) engine.backupProviderId else engine.primaryProviderId
    if (fromBackup) {
        // A backup hit must use its own measured request duration; never borrow the primary
        // callback or collector wait time, and skip when no valid measurement exists.
        val measuredDurationMs = engine.lastFinalRequestDurationMs()?.takeIf { it > 0L } ?: return null
        if (legProviderId.isBlank()) return null
        return AsrRuntimeRequestAttribution(legProviderId, measuredDurationMs)
    }
    val providerId = legProviderId.ifBlank { fallbackProviderId }
    if (providerId.isBlank()) return null
    // Primary hits keep the existing entry-adjusted callback semantics.
    val durationMs = requestMs?.takeIf { it > 0L } ?: return null
    return AsrRuntimeRequestAttribution(
        providerId = providerId,
        durationMs = durationMs
    )
}

internal fun Prefs.getAsrRuntimeStatsSnapshotOrNull(
    vendor: AsrVendor?,
    targetAudioMs: Long
): AsrRuntimeVendorSnapshot? {
    vendor ?: return null
    return try {
        getAsrRuntimeStatsSnapshot(
            vendor = vendor,
            targetAudioMs = targetAudioMs
        )
    } catch (t: Throwable) {
        Log.w(TAG_ASR_RUNTIME_RECORDER, "Failed to read ASR runtime stats snapshot", t)
        null
    }
}

internal fun Prefs.getAsrRuntimeStatsSnapshotOrNull(
    vendorId: String,
    targetAudioMs: Long
): AsrRuntimeVendorSnapshot? = try {
    getAsrRuntimeStatsSnapshot(
        vendorId = vendorId,
        targetAudioMs = targetAudioMs
    )
} catch (t: Throwable) {
    Log.w(TAG_ASR_RUNTIME_RECORDER, "Failed to read ASR runtime stats snapshot", t)
    null
}
