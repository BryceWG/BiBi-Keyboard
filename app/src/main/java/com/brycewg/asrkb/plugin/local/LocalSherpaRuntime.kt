// Shared local_sherpa decode/finalize runtime used by batch, pseudo-stream, and preload paths.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.ChineseItn
import com.brycewg.asrkb.asr.LocalAsrCallLogger
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.LocalModelLoadUi
import com.brycewg.asrkb.asr.SherpaPunctuationManager
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.util.TextSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val LOCAL_SHERPA_SAMPLE_RATE = 16_000

internal class LocalSherpaRuntime(
    val context: Context,
    val prefs: Prefs,
    val providerId: ProviderId,
    val manifest: AsrPluginManifest,
    val spec: LocalSherpaSpec,
    val savedValues: Map<String, ConfigValue>,
    private val hookRunner: LocalSherpaHookRunner?,
    val listener: StreamingAsrEngine.Listener? = null,
    val onRequestDuration: ((Long) -> Unit)? = null,
    val tag: String = "LocalSherpaRuntime",
    val hotwords: List<ProviderHotword> = emptyList()
) {
    val params: LocalSherpaRuntimeParams = LocalSherpaConfig.runtimeParams(manifest, spec, savedValues)
    val loggerContext: LocalAsrCallLogger.ProviderContext
    private val hookConfigValues: Map<String, Any?>
    private val configMutex = Mutex()

    @Volatile
    private var cachedConfigKey: String? = null

    @Volatile
    private var cachedConfig: GenericOfflineConfig? = null

    init {
        val summary = LocalSherpaConfig.buildConfigSummary(manifest, spec, params)
        loggerContext = LocalAsrCallLogger.ProviderContext(
            providerId = providerId.value,
            model = params.variant.id,
            configSummary = summary
        )
        hookConfigValues = params.effectiveValues.mapValues { (_, value) ->
            LocalSherpaConfig.toPlainValue(value)
        }
    }

    fun resolveModel(): LocalModelCheck<ResolvedLocalModel> = GenericLocalModelResolver.resolve(context, spec, params.variant)

    fun modelStatus(): LocalModelCheck<ResolvedLocalModel> = resolveModel()

    fun missingModelMessage(check: LocalModelCheck<*>): String = when (check) {
        is LocalModelCheck.IntegrityError -> context.getString(
            R.string.error_local_model_integrity_failed,
            check.fileName
        )
        LocalModelCheck.Missing ->
            spec.missingModelMessage
                ?.resolveText(context)
                ?.takeIf { it.isNotBlank() }
                ?: legacyMissingModelMessage()
        is LocalModelCheck.Ready<*> -> ""
    }

    private fun legacyMissingModelMessage(): String = when (providerId) {
        ProviderId.SENSEVOICE -> context.getString(R.string.error_sensevoice_model_missing)
        ProviderId.FUNASR_NANO -> context.getString(R.string.error_funasr_model_missing)
        ProviderId.QWEN3_ASR -> context.getString(R.string.error_qwen3_asr_model_missing)
        ProviderId.PARAKEET -> context.getString(R.string.error_parakeet_model_missing)
        ProviderId.GIGA_AM -> context.getString(R.string.error_giga_am_model_missing)
        ProviderId.FIRERED_ASR -> context.getString(R.string.error_firered_asr_model_missing)
        ProviderId.X_ASR -> context.getString(R.string.error_x_asr_model_missing)
        else -> context.getString(R.string.error_local_asr_not_ready)
    }

    suspend fun offlineConfigFor(resolved: ResolvedLocalModel): GenericOfflineConfig? {
        val hotwordFingerprint = LocalSherpaHotwords.format(hotwords)
        val key = LocalSherpaConfig.configFingerprint(spec, params, hotwordFingerprint) + "|" +
            resolved.modelDir.absolutePath + "|" + resolved.files.entries
                .sortedBy { it.key }
                .joinToString(";") { "${it.key}=${it.value.absolutePath}" }
        cachedConfig?.takeIf { cachedConfigKey == key }?.let { return it }
        return configMutex.withLock {
            cachedConfig?.takeIf { cachedConfigKey == key }?.let { return@withLock it }
            val overrides = hookRunner?.buildSherpaConfig(
                variantId = resolved.variant.id,
                modelDir = resolved.modelDir.absolutePath,
                files = resolved.files.mapValues { (_, file) -> file.absolutePath },
                config = hookConfigValues
            )
            val built = GenericOfflineConfigBuilder.build(
                providerId = providerId,
                pluginVersion = manifest.version,
                spec = spec,
                resolved = resolved,
                params = params,
                hookOverrides = overrides,
                hotwords = hotwords
            ) ?: return@withLock null
            cachedConfig = built
            cachedConfigKey = key
            built
        }
    }

    suspend fun prepareModel(
        resolved: ResolvedLocalModel,
        sourceForLoad: String,
        notifyLoadUi: Boolean,
        onLoadStart: (() -> Unit)? = null,
        onLoadDone: (() -> Unit)? = null
    ): Boolean {
        val config = offlineConfigFor(resolved) ?: return false
        val manager = GenericSherpaOfflineManagerRegistry.managerFor(providerId)
        var loadLog: LocalAsrCallLogger.Session? = null
        return try {
            manager.prepare(
                config = config,
                keepAliveMs = params.keepAliveMs,
                alwaysKeep = params.alwaysKeep,
                onLoadStart = {
                    loadLog = LocalAsrCallLogger.startProviderLoad(
                        prefs = prefs,
                        context = loggerContext,
                        source = sourceForLoad
                    )
                    if (notifyLoadUi) notifyLoadStart()
                    onLoadStart?.invoke()
                },
                onLoadDone = {
                    loadLog?.success("loaded=true")
                    loadLog = null
                    if (notifyLoadUi) notifyLoadDone()
                    onLoadDone?.invoke()
                }
            )
        } finally {
            loadLog?.failure("Model load did not complete")
            loadLog = null
        }
    }

    suspend fun decodePcm(
        resolved: ResolvedLocalModel,
        pcm: ByteArray,
        sourceForLoad: String,
        notifyLoadUi: Boolean,
        onLoadStart: (() -> Unit)? = null,
        onLoadDone: (() -> Unit)? = null
    ): String? {
        if (pcm.isEmpty()) return ""
        val config = offlineConfigFor(resolved) ?: return null
        val samples = localPcm16ToFloatArray(pcm)
        if (samples.isEmpty()) return ""
        val manager = GenericSherpaOfflineManagerRegistry.managerFor(providerId)
        var loadLog: LocalAsrCallLogger.Session? = null
        try {
            val raw = manager.decodeOffline(
                config = config,
                samples = samples,
                sampleRate = LOCAL_SHERPA_SAMPLE_RATE,
                keepAliveMs = params.keepAliveMs,
                alwaysKeep = params.alwaysKeep,
                onLoadStart = {
                    loadLog = LocalAsrCallLogger.startProviderLoad(
                        prefs = prefs,
                        context = loggerContext,
                        source = sourceForLoad
                    )
                    if (notifyLoadUi) notifyLoadStart()
                    onLoadStart?.invoke()
                },
                onLoadDone = {
                    loadLog?.success("loaded=true")
                    loadLog = null
                    if (notifyLoadUi) notifyLoadDone()
                    onLoadDone?.invoke()
                }
            )
            if (raw == null) return null
            return postProcessDecodedText(raw, resolved.variant.id).trim()
        } finally {
            loadLog?.failure("Model load did not complete")
            loadLog = null
        }
    }

    private suspend fun postProcessDecodedText(raw: String, variantId: String): String {
        val runner = hookRunner ?: return raw
        val processed = runner.postProcessText(raw, variantId, hookConfigValues)
        return processed ?: raw
    }

    suspend fun finalizeText(text: String): String {
        var out = text.trim()
        if (out.isEmpty()) return out
        if (params.chineseItnEnabled) {
            out = try {
                ChineseItn.normalize(out)
            } catch (t: Throwable) {
                Log.w(tag, "Chinese ITN failed", t)
                out
            }
        }
        if (spec.finalizeText.offlinePunctuation) {
            try {
                SherpaPunctuationManager.maybeWarnModelMissing(context)
            } catch (t: Throwable) {
                Log.w(tag, "Failed to warn punctuation model missing", t)
            }
            out = try {
                SherpaPunctuationManager.getInstance().addOfflinePunctuation(
                    context = context,
                    text = out,
                    numThreads = params.numThreads
                )
            } catch (t: Throwable) {
                Log.e(tag, "Failed to apply offline punctuation", t)
                out
            }
        }
        return out
    }

    fun previewText(text: String): String {
        var out = text.trim()
        if (out.isEmpty()) return out
        if (params.chineseItnEnabled) {
            out = try {
                ChineseItn.normalize(out)
            } catch (t: Throwable) {
                Log.w(tag, "Chinese ITN failed for preview", t)
                out
            }
        }
        return try {
            TextSanitizer.trimTrailingPunctAndEmoji(out)
        } catch (t: Throwable) {
            Log.w(tag, "trimTrailingPunctAndEmoji failed for preview", t)
            out
        }
    }

    suspend fun prepareSharedPunctuation() {
        if (!spec.finalizeText.offlinePunctuation) return
        try {
            SherpaPunctuationManager.getInstance().ensureOfflineLoaded(
                context = context,
                numThreads = params.numThreads
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(tag, "Failed to preload shared punctuation model", t)
        }
    }

    private fun notifyLoadStart() {
        val ui = listener as? LocalModelLoadUi
        if (ui != null) {
            try {
                ui.onLocalModelLoadStart()
            } catch (t: Throwable) {
                Log.e(tag, "Failed to notify load start", t)
            }
        } else {
            showLoadingToast()
        }
    }

    private fun notifyLoadDone() {
        val ui = listener as? LocalModelLoadUi
        if (ui != null) {
            try {
                ui.onLocalModelLoadDone()
            } catch (t: Throwable) {
                Log.e(tag, "Failed to notify load done", t)
            }
        }
    }

    private fun showLoadingToast() {
        try {
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(
                        context,
                        context.getString(R.string.sv_loading_model),
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (t: Throwable) {
                    Log.e(tag, "Failed to show toast", t)
                }
            }
        } catch (t: Throwable) {
            Log.e(tag, "Failed to post toast", t)
        }
    }
}

internal fun localPcm16ToFloatArray(pcm: ByteArray): FloatArray {
    if (pcm.isEmpty()) return FloatArray(0)
    val sampleCount = pcm.size / 2
    val out = FloatArray(sampleCount)
    var index = 0
    var offset = 0
    while (index < sampleCount) {
        val sample = (pcm[offset + 1].toInt() shl 8) or (pcm[offset].toInt() and 0xFF)
        var value = sample / 32768.0f
        if (value > 1f) {
            value = 1f
        } else if (value < -1f) {
            value = -1f
        }
        out[index] = value
        index++
        offset += 2
    }
    return out
}
