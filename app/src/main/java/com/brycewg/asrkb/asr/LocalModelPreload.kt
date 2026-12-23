package com.brycewg.asrkb.asr

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

// 本地模型就绪等待上限：用于避免“等待模型就绪”无限期阻塞后续兜底逻辑（如 Processing 超时）。
internal const val LOCAL_MODEL_READY_WAIT_MAX_MS = 60_000L

/**
 * 统一的本地 ASR 预加载入口：根据当前供应商调用对应实现。
 */
fun preloadLocalAsrIfConfigured(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)? = null,
    onLoadDone: (() -> Unit)? = null,
    suppressToastOnStart: Boolean = false,
    forImmediateUse: Boolean = false
) = preloadLocalAsrIfConfiguredForProvider(
    context = context,
    prefs = prefs,
    onLoadStart = onLoadStart,
    onLoadDone = onLoadDone,
    suppressToastOnStart = suppressToastOnStart,
    forImmediateUse = forImmediateUse,
    providerId = null
)

internal fun preloadLocalAsrIfConfigured(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)? = null,
    onLoadDone: (() -> Unit)? = null,
    suppressToastOnStart: Boolean = false,
    forImmediateUse: Boolean = false,
    providerId: ProviderId?
) = preloadLocalAsrIfConfiguredForProvider(
    context = context,
    prefs = prefs,
    onLoadStart = onLoadStart,
    onLoadDone = onLoadDone,
    suppressToastOnStart = suppressToastOnStart,
    forImmediateUse = forImmediateUse,
    providerId = providerId
)

private fun preloadLocalAsrIfConfiguredForProvider(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)?,
    onLoadDone: (() -> Unit)?,
    suppressToastOnStart: Boolean,
    forImmediateUse: Boolean,
    providerId: ProviderId?
) {
    try {
        val targetProviderId = providerId ?: prefs.primaryProviderId
        AsrLocalVendorLifecycles.preload(
            targetProviderId,
            AsrLocalVendorPreloadRequest.create(
                context = context,
                prefs = prefs,
                onLoadStart = onLoadStart,
                onLoadDone = onLoadDone,
                suppressToastOnStart = suppressToastOnStart,
                forImmediateUse = forImmediateUse
            )
        )
    } catch (t: Throwable) {
        Log.e("LocalModelPreload", "preloadLocalAsrIfConfigured failed", t)
    }
}

/**
 * 录音会话即将开始时的本地模型预热。
 */
fun preloadLocalAsrForImmediateUse(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)? = null,
    onLoadDone: (() -> Unit)? = null
) = preloadLocalAsrForImmediateUseForProvider(
    context = context,
    prefs = prefs,
    onLoadStart = onLoadStart,
    onLoadDone = onLoadDone,
    providerId = null
)

internal fun preloadLocalAsrForImmediateUse(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)? = null,
    onLoadDone: (() -> Unit)? = null,
    providerId: ProviderId?
) = preloadLocalAsrForImmediateUseForProvider(
    context = context,
    prefs = prefs,
    onLoadStart = onLoadStart,
    onLoadDone = onLoadDone,
    providerId = providerId
)

private fun preloadLocalAsrForImmediateUseForProvider(
    context: Context,
    prefs: Prefs,
    onLoadStart: (() -> Unit)?,
    onLoadDone: (() -> Unit)?,
    providerId: ProviderId?
) {
    val targetProviderId = try {
        providerId ?: prefs.primaryProviderId
    } catch (t: Throwable) {
        Log.e("LocalModelPreload", "preloadLocalAsrForImmediateUse: read provider failed", t)
        return
    }
    if (!AsrLocalVendorLifecycles.isLocalProvider(targetProviderId)) return
    if (AsrLocalVendorLifecycles.isPrepared(targetProviderId)) return
    preloadLocalAsrIfConfiguredForProvider(
        context = context,
        prefs = prefs,
        onLoadStart = onLoadStart,
        onLoadDone = onLoadDone,
        suppressToastOnStart = true,
        forImmediateUse = true,
        providerId = targetProviderId
    )
}

/**
 * 统一检查本地 ASR 是否已准备（模型已加载或正在加载中）
 */
fun isLocalAsrPrepared(prefs: Prefs): Boolean = isLocalAsrPreparedForProvider(prefs, providerId = null)

internal fun isLocalAsrPrepared(prefs: Prefs, providerId: ProviderId?): Boolean = isLocalAsrPreparedForProvider(prefs, providerId)

private fun isLocalAsrPreparedForProvider(prefs: Prefs, providerId: ProviderId?): Boolean = try {
    AsrLocalVendorLifecycles.isPrepared(providerId ?: prefs.primaryProviderId)
} catch (t: Throwable) {
    Log.e("LocalModelPreload", "isLocalAsrPrepared failed", t)
    false
}

/**
 * 判断当前 vendor 是否为“本地模型”。
 */
fun isLocalAsrVendor(vendor: AsrVendor): Boolean = AsrLocalVendorLifecycles.isLocalVendor(vendor)

internal fun isLocalAsrProvider(providerId: ProviderId): Boolean = AsrLocalVendorLifecycles.isLocalProvider(providerId)

/**
 * Whether the local provider should preload its model at startup/recording start.
 * Local plugin providers read the manifest runtimeConfigKeys.preloadEnabled option.
 */
internal fun isLocalAsrPreloadEnabled(
    context: Context,
    prefs: Prefs,
    providerId: ProviderId? = null
): Boolean = try {
    val target = providerId ?: prefs.primaryProviderId
    AsrLocalVendorLifecycles.isLocalProvider(target) &&
        AsrLocalVendorLifecycles.isPreloadEnabled(context, prefs, target)
} catch (t: Throwable) {
    Log.e("LocalModelPreload", "isLocalAsrPreloadEnabled failed", t)
    false
}

/**
 * 本地 ASR 是否已就绪（模型已加载完成）。
 * 注意：与 [isLocalAsrPrepared] 不同，这里不把“正在加载中”视为就绪。
 */
fun isLocalAsrReady(prefs: Prefs): Boolean = isLocalAsrReadyForProvider(prefs, providerId = null)

internal fun isLocalAsrReady(prefs: Prefs, providerId: ProviderId?): Boolean = isLocalAsrReadyForProvider(prefs, providerId)

private fun isLocalAsrReadyForProvider(prefs: Prefs, providerId: ProviderId?): Boolean = try {
    AsrLocalVendorLifecycles.isReady(providerId ?: prefs.primaryProviderId)
} catch (t: Throwable) {
    Log.e("LocalModelPreload", "isLocalAsrReady failed", t)
    false
}

/**
 * 等待本地 ASR 进入“已就绪”状态。
 * - 非本地 provider：直接返回 true
 * - 本地 provider：仅在模型加载完成后返回 true
 *
 * @param maxWaitMs 0 表示不设上限（直到协程取消或模型就绪）
 * @return true 表示已就绪；false 表示超时（仅当 maxWaitMs > 0 时可能发生）
 */
suspend fun awaitLocalAsrReady(
    prefs: Prefs,
    pollIntervalMs: Long = 50L,
    maxWaitMs: Long = 0L
): Boolean = awaitLocalAsrReadyForProvider(prefs, pollIntervalMs, maxWaitMs, providerId = null)

internal suspend fun awaitLocalAsrReady(
    prefs: Prefs,
    pollIntervalMs: Long = 50L,
    maxWaitMs: Long = 0L,
    providerId: ProviderId?
): Boolean = awaitLocalAsrReadyForProvider(prefs, pollIntervalMs, maxWaitMs, providerId)

private suspend fun awaitLocalAsrReadyForProvider(
    prefs: Prefs,
    pollIntervalMs: Long,
    maxWaitMs: Long,
    providerId: ProviderId?
): Boolean {
    val targetProviderId = try {
        providerId ?: prefs.primaryProviderId
    } catch (t: Throwable) {
        Log.e("LocalModelPreload", "awaitLocalAsrReady: read provider failed", t)
        return false
    }
    if (!AsrLocalVendorLifecycles.isLocalProvider(targetProviderId)) return true
    if (AsrLocalVendorLifecycles.isReady(targetProviderId)) return true

    val interval = pollIntervalMs.coerceAtLeast(10L)
    val started = SystemClock.uptimeMillis()
    while (true) {
        currentCoroutineContext().ensureActive()
        if (AsrLocalVendorLifecycles.isReady(targetProviderId)) return true
        if (maxWaitMs > 0L) {
            val now = SystemClock.uptimeMillis()
            if ((now - started) >= maxWaitMs) return false
        }
        delay(interval)
    }
}
