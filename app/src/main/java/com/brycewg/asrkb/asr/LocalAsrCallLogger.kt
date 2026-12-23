/**
 * 本地 ASR 调用日志封装：把模型加载与离线推理摘要写入 API Log。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

import android.os.SystemClock
import com.brycewg.asrkb.store.ApiLogStore
import com.brycewg.asrkb.store.Prefs
import java.util.concurrent.atomic.AtomicBoolean

internal object LocalAsrCallLogger {
    private const val MAX_ERROR = 240
    private const val PCM_BYTES_PER_SAMPLE = 2

    data class ProviderContext(
        val providerId: String,
        val model: String,
        val configSummary: String
    )

    fun startInference(
        prefs: Prefs,
        vendor: AsrVendor,
        source: String,
        audioBytes: Int,
        sampleRate: Int,
        startedMs: Long = SystemClock.uptimeMillis()
    ): Session = createInference(
        prefs = prefs,
        vendor = vendor,
        providerId = vendor.id,
        model = null,
        configSummary = null,
        source = source,
        audioBytes = audioBytes,
        sampleRate = sampleRate,
        startedMs = startedMs
    )

    fun startProviderInference(
        prefs: Prefs,
        context: ProviderContext,
        source: String,
        audioBytes: Int,
        sampleRate: Int,
        startedMs: Long = SystemClock.uptimeMillis()
    ): Session = createInference(
        prefs = prefs,
        vendor = null,
        providerId = context.providerId,
        model = context.model,
        configSummary = context.configSummary,
        source = source,
        audioBytes = audioBytes,
        sampleRate = sampleRate,
        startedMs = startedMs
    )

    private fun createInference(
        prefs: Prefs,
        vendor: AsrVendor?,
        providerId: String,
        model: String?,
        configSummary: String?,
        source: String,
        audioBytes: Int,
        sampleRate: Int,
        startedMs: Long
    ): Session {
        val durationMs = if (sampleRate > 0) {
            (audioBytes / PCM_BYTES_PER_SAMPLE) * 1_000L / sampleRate
        } else {
            0L
        }
        return Session(
            recordBase = RecordBase(
                prefs = prefs,
                vendor = vendor,
                providerId = providerId,
                fixedModel = model,
                fixedConfigSummary = configSummary,
                source = source,
                method = "INFER",
                path = "/local/infer",
                requestSummary = "audio=pcm16le; bytes=$audioBytes; durationMs=$durationMs; sampleRate=$sampleRate; source=$source"
            ),
            startedMs = startedMs
        )
    }

    fun startProviderLoad(
        prefs: Prefs,
        context: ProviderContext,
        source: String
    ): Session = Session(
        recordBase = RecordBase(
            prefs = prefs,
            vendor = null,
            providerId = context.providerId,
            fixedModel = context.model,
            fixedConfigSummary = context.configSummary,
            source = source,
            method = "LOAD",
            path = "/local/load",
            requestSummary = "operation=model_load; source=$source"
        )
    )

    fun recordProviderLoadFailure(
        prefs: Prefs,
        context: ProviderContext,
        source: String,
        error: String
    ) {
        startProviderLoad(prefs, context, source).failure(error)
    }

    class Session internal constructor(
        private val recordBase: RecordBase,
        private val startedMs: Long = SystemClock.uptimeMillis()
    ) {
        private val recorded = AtomicBoolean(false)

        fun success(responseSummary: String = "ok=true") {
            complete(success = true, responseSummary = responseSummary)
        }

        fun successWithText(text: String?) {
            val trimmed = text?.trim().orEmpty()
            complete(
                success = trimmed.isNotEmpty(),
                responseSummary = "resultChars=${trimmed.length}; empty=${trimmed.isEmpty()}",
                errorSummary = if (trimmed.isEmpty()) "Empty ASR result" else ""
            )
        }

        fun failure(error: String) {
            complete(success = false, errorSummary = error)
        }

        fun cancel(reason: String = "Canceled by user") {
            complete(success = false, canceled = true, errorSummary = reason)
        }

        private fun complete(
            success: Boolean,
            responseSummary: String = "",
            canceled: Boolean = false,
            errorSummary: String = ""
        ) {
            if (!recorded.compareAndSet(false, true)) return
            val durationMs = (SystemClock.uptimeMillis() - startedMs).coerceAtLeast(0)
            val base = recordBase
            ApiLogStore.add(
                ApiLogStore.ApiLogRecord(
                    category = "ASR",
                    vendor = base.providerId,
                    model = base.fixedModel ?: base.vendor?.id ?: base.providerId,
                    source = base.source,
                    protocol = "Local",
                    method = base.method,
                    host = "",
                    path = base.path,
                    requestSummary = base.requestSummary,
                    requestStructure = base.fixedConfigSummary
                        ?: base.vendor?.let { "engine=local; source=${base.source}; provider=cpu" }
                        ?: "",
                    responseSummary = responseSummary,
                    success = success,
                    canceled = canceled,
                    durationMs = durationMs,
                    errorSummary = errorSummary.take(MAX_ERROR)
                )
            )
        }
    }

    internal data class RecordBase(
        val prefs: Prefs,
        val vendor: AsrVendor?,
        val providerId: String,
        val fixedModel: String?,
        val fixedConfigSummary: String?,
        val source: String,
        val method: String,
        val path: String,
        val requestSummary: String
    )
}
