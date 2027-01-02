// AsrProvider + local lifecycle implementation for runtime:"local_sherpa" plugins.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycle
import com.brycewg.asrkb.asr.AsrLocalVendorPreloadRequest
import com.brycewg.asrkb.asr.GenericPushFileAsrAdapter
import com.brycewg.asrkb.asr.LocalAsrCallLogger
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.LocalModelLoadCoordinator
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.XAsrModelFiles
import com.brycewg.asrkb.asr.XAsrOnnxManager
import com.brycewg.asrkb.asr.XAsrRuntimeConfig
import com.brycewg.asrkb.asr.XAsrStreamAsrEngine
import com.brycewg.asrkb.asr.createNonStreamingChunkResultCollector
import com.brycewg.asrkb.asr.plugin.AsrPluginManifest
import com.brycewg.asrkb.asr.plugin.LocalModelVariantSpec
import com.brycewg.asrkb.asr.plugin.LocalSherpaEngine
import com.brycewg.asrkb.asr.plugin.PluginScriptRegistrationMetadata
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.preloadXAsrWithConfig
import com.brycewg.asrkb.asr.provider.AsrProvider
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderAvailabilityRequest
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderEngineRequest
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CancellationException

internal class LocalSherpaAsrProvider(
    val metadata: PluginScriptRegistrationMetadata,
    private val snapshotLoader: suspend () -> PluginScriptSnapshot
) : AsrProvider,
    AsrLocalVendorLifecycle {
    private val manifest: AsrPluginManifest = metadata.manifest
    private val spec = requireNotNull(manifest.localSherpa) {
        "local_sherpa manifest missing localSherpa spec"
    }
    override val providerId: ProviderId
        get() = metadata.providerId

    override val descriptor: ProviderDescriptor = manifest.toLocalProviderDescriptor(
        source = metadata.source,
        hasBuiltinBaseline = metadata.hasBuiltinBaseline
    )

    override val vendor: com.brycewg.asrkb.asr.AsrVendor? = null

    private val isXAsrStreaming: Boolean
        get() = spec.engine == LocalSherpaEngine.X_ASR_STREAMING

    private val hookRunner: LocalSherpaHookRunner by lazy {
        LocalSherpaHookRunner(
            providerId = metadata.providerId,
            pluginVersion = metadata.version,
            snapshotLoader = { loadVerifiedSnapshot() }
        )
    }

    override fun isAvailable(request: ProviderAvailabilityRequest): Boolean {
        if (request.providerId != descriptor.id) return false
        if (!SherpaCapabilityProbe.isFamilySupported(spec)) return false
        val values = request.config.takeIf { it.isNotEmpty() }
            ?: LocalSherpaConfig.loadActiveValues(request.context, descriptor.id)
        val params = LocalSherpaConfig.runtimeParams(manifest, spec, values)
        return GenericLocalModelResolver.resolve(request.context, spec, params.variant) is LocalModelCheck.Ready
    }

    override fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? {
        if (request.providerId != descriptor.id) return null
        if (isXAsrStreaming) return null
        val prefs = Prefs(request.context)
        return GenericSherpaOfflineEngine(
            providerId = descriptor.id,
            manifest = manifest,
            localSpec = spec,
            configValues = resolveConfigValues(request),
            hookRunner = hookRunner,
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            onRequestDuration = request.onRequestDuration,
            hotwords = request.session.hotwords
        )
    }

    override fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine? {
        if (request.providerId != descriptor.id) return null
        if (!SherpaCapabilityProbe.isFamilySupported(spec)) return null
        if (isXAsrStreaming) return createXAsrStreamingEngine(request)
        val prefs = Prefs(request.context)
        val configValues = resolveConfigValues(request)
        val hotwords = request.session.hotwords
        val params = LocalSherpaConfig.runtimeParams(manifest, spec, configValues)
        val usePseudoStream = !request.forceBatch &&
            spec.supportsPseudoStreaming &&
            ProviderCapability.PSEUDO_STREAMING in manifest.capabilities &&
            params.pseudoStreamEnabled
        if (usePseudoStream) {
            return if (request.externalPcm) {
                GenericLocalPushPcmPseudoStreamEngine(
                    providerId = descriptor.id,
                    manifest = manifest,
                    localSpec = spec,
                    configValues = configValues,
                    hookRunner = hookRunner,
                    context = request.context,
                    scope = request.scope,
                    prefs = prefs,
                    listener = request.listener,
                    onRequestDuration = request.onRequestDuration,
                    hotwords = hotwords
                )
            } else {
                GenericLocalPseudoStreamEngine(
                    providerId = descriptor.id,
                    manifest = manifest,
                    localSpec = spec,
                    configValues = configValues,
                    hookRunner = hookRunner,
                    context = request.context,
                    scope = request.scope,
                    prefs = prefs,
                    listener = request.listener,
                    onRequestDuration = request.onRequestDuration,
                    hotwords = hotwords
                )
            }
        }
        if (request.externalPcm) {
            val collector = createNonStreamingChunkResultCollector(
                context = request.context,
                listener = request.listener,
                onRequestDuration = request.onRequestDuration
            )
            val recognizer = GenericSherpaOfflineEngine(
                providerId = descriptor.id,
                manifest = manifest,
                localSpec = spec,
                configValues = configValues,
                hookRunner = hookRunner,
                context = request.context,
                scope = request.scope,
                prefs = prefs,
                listener = collector,
                onRequestDuration = null,
                hotwords = hotwords
            )
            return GenericPushFileAsrAdapter(
                context = request.context,
                scope = request.scope,
                prefs = prefs,
                listener = request.listener,
                recognizer = recognizer,
                applyAudioPreprocess = request.applyAudioPreprocess,
                progressiveResults = collector
            )
        }
        return GenericSherpaOfflineEngine(
            providerId = descriptor.id,
            manifest = manifest,
            localSpec = spec,
            configValues = configValues,
            hookRunner = hookRunner,
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            onRequestDuration = request.onRequestDuration,
            hotwords = hotwords
        )
    }

    private fun createXAsrStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine {
        val prefs = Prefs(request.context)
        val configValues = resolveConfigValues(request)
        val params = LocalSherpaConfig.runtimeParams(manifest, spec, configValues)
        val useItn = LocalSherpaConfig.configBoolean(params.effectiveValues["useItn"]) ?: true
        return XAsrStreamAsrEngine(
            context = request.context,
            scope = request.scope,
            prefs = prefs,
            listener = request.listener,
            externalPcmMode = request.externalPcm,
            runtimeConfig = buildXAsrRuntimeConfig(request.context, params, useItn)
        )
    }

    private fun buildXAsrRuntimeConfig(
        context: Context,
        params: LocalSherpaRuntimeParams,
        useItn: Boolean
    ): XAsrRuntimeConfig {
        val appContext = context.applicationContext ?: context
        val summary = LocalSherpaConfig.buildConfigSummary(manifest, spec, params)
        val loggerContext = LocalAsrCallLogger.ProviderContext(
            providerId = providerId.value,
            model = params.variant.id,
            configSummary = summary
        )
        return XAsrRuntimeConfig(
            variantId = params.variant.id,
            numThreads = params.numThreads,
            keepAliveMs = params.keepAliveMs,
            alwaysKeep = params.alwaysKeep,
            useItn = useItn,
            loggerContext = loggerContext,
            missingModelMessage = { check -> xAsrMissingModelMessage(appContext, check) },
            resolveModelFiles = { resolveXAsrModelFiles(appContext, params.variant) }
        )
    }

    private fun xAsrMissingModelMessage(context: Context, check: LocalModelCheck<*>): String = when (check) {
        is LocalModelCheck.IntegrityError -> context.getString(
            R.string.error_local_model_integrity_failed,
            check.fileName
        )
        LocalModelCheck.Missing ->
            spec.missingModelMessage
                ?.resolveText(context)
                ?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.error_x_asr_model_missing)
        is LocalModelCheck.Ready<*> -> ""
    }

    private fun resolveXAsrModelFiles(
        context: Context,
        variant: LocalModelVariantSpec
    ): LocalModelCheck<XAsrModelFiles> = when (
        val check = GenericLocalModelResolver.resolve(context, spec, variant)
    ) {
        is LocalModelCheck.Ready -> {
            val tokens = check.value.fileFor("tokens")
            val encoder = check.value.fileFor("encoder")
            val decoder = check.value.fileFor("decoder")
            val joiner = check.value.fileFor("joiner")
            if (tokens == null || encoder == null || decoder == null || joiner == null) {
                LocalModelCheck.Missing
            } else {
                LocalModelCheck.Ready(
                    XAsrModelFiles(
                        dir = check.value.modelDir,
                        tokens = tokens,
                        encoder = encoder,
                        decoder = decoder,
                        joiner = joiner
                    )
                )
            }
        }
        is LocalModelCheck.IntegrityError -> LocalModelCheck.IntegrityError(check.fileName)
        LocalModelCheck.Missing -> LocalModelCheck.Missing
    }

    private fun preloadXAsrPlugin(request: AsrLocalVendorPreloadRequest) {
        try {
            val context = request.context
            val prefs = request.prefs
            val savedValues = LocalSherpaConfig.loadActiveValues(context, providerId)
            val params = LocalSherpaConfig.runtimeParams(manifest, spec, savedValues)
            if (!SherpaCapabilityProbe.isFamilySupported(spec)) {
                val loggerContext = LocalAsrCallLogger.ProviderContext(
                    providerId = providerId.value,
                    model = params.variant.id,
                    configSummary = LocalSherpaConfig.buildConfigSummary(manifest, spec, params)
                )
                LocalAsrCallLogger.recordProviderLoadFailure(
                    prefs = prefs,
                    context = loggerContext,
                    source = "preload",
                    error = context.getString(R.string.error_local_asr_not_ready)
                )
                return
            }
            val useItn = LocalSherpaConfig.configBoolean(params.effectiveValues["useItn"]) ?: true
            preloadXAsrWithConfig(
                context = context,
                prefs = prefs,
                runtimeConfig = buildXAsrRuntimeConfig(context, params, useItn),
                onLoadStart = request.onLoadStart,
                onLoadDone = request.onLoadDone,
                suppressToastOnStart = request.suppressToastOnStart,
                forImmediateUse = request.forImmediateUse
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to preload X-ASR plugin $providerId", t)
        }
    }

    override fun preload(request: AsrLocalVendorPreloadRequest) {
        if (isXAsrStreaming) {
            preloadXAsrPlugin(request)
            return
        }
        try {
            val context = request.context
            val prefs = request.prefs
            val savedValues = LocalSherpaConfig.loadActiveValues(context, providerId)
            val runtime = LocalSherpaRuntime(
                context = context,
                prefs = prefs,
                providerId = providerId,
                manifest = manifest,
                spec = spec,
                savedValues = savedValues,
                hookRunner = hookRunner,
                listener = null,
                tag = "LocalSherpaPreload[${providerId.value}]"
            )
            if (!SherpaCapabilityProbe.isFamilySupported(spec)) {
                LocalAsrCallLogger.recordProviderLoadFailure(
                    prefs = prefs,
                    context = runtime.loggerContext,
                    source = "preload",
                    error = context.getString(R.string.error_local_asr_not_ready)
                )
                return
            }
            val check = runtime.resolveModel()
            val resolved = (check as? LocalModelCheck.Ready)?.value
            if (resolved == null) {
                LocalAsrCallLogger.recordProviderLoadFailure(
                    prefs = prefs,
                    context = runtime.loggerContext,
                    source = "preload",
                    error = runtime.missingModelMessage(check)
                )
                return
            }
            val mainHandler = Handler(Looper.getMainLooper())
            val key = "local:${providerId.value}|${LocalSherpaConfig.configFingerprint(spec, runtime.params)}"
            LocalModelLoadCoordinator.request(key) {
                val t0 = SystemClock.uptimeMillis()
                val ok = runtime.prepareModel(
                    resolved = resolved,
                    sourceForLoad = "preload",
                    notifyLoadUi = false,
                    onLoadStart = {
                        if (!request.suppressToastOnStart) {
                            mainHandler.post {
                                try {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.sv_loading_model),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Throwable) {
                                }
                            }
                        }
                        request.onLoadStart?.invoke()
                    },
                    onLoadDone = {
                        request.onLoadDone?.invoke()
                    }
                )
                try {
                    runtime.prepareSharedPunctuation()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to prepare punctuation during preload", t)
                }
                if (ok && !request.forImmediateUse) {
                    val dt = (SystemClock.uptimeMillis() - t0).coerceAtLeast(0)
                    mainHandler.post {
                        try {
                            Toast.makeText(
                                context,
                                context.getString(R.string.sv_model_ready_with_ms, dt),
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to preload local plugin $providerId", t)
        }
    }

    override fun unload() {
        try {
            LocalModelLoadCoordinator.cancel()
            if (isXAsrStreaming) {
                XAsrOnnxManager.getInstance().unload()
            } else {
                GenericSherpaOfflineManagerRegistry.unload(providerId)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to unload local plugin $providerId", t)
        }
    }

    override fun isPrepared(): Boolean = if (isXAsrStreaming) {
        XAsrOnnxManager.getInstance().let { it.isPrepared() || it.isPreparing() }
    } else {
        GenericSherpaOfflineManagerRegistry.isPrepared(providerId) ||
            GenericSherpaOfflineManagerRegistry.isPreparing(providerId)
    }

    override fun isReady(): Boolean = if (isXAsrStreaming) {
        XAsrOnnxManager.getInstance().let { it.isPrepared() && !it.isPreparing() }
    } else {
        GenericSherpaOfflineManagerRegistry.isPrepared(providerId) &&
            !GenericSherpaOfflineManagerRegistry.isPreparing(providerId)
    }

    override fun modelStatus(context: Context, prefs: Prefs): LocalModelCheck<*> {
        val values = LocalSherpaConfig.loadActiveValues(context, providerId)
        val params = LocalSherpaConfig.runtimeParams(manifest, spec, values)
        return GenericLocalModelResolver.resolve(context, spec, params.variant)
    }

    override fun isPreloadEnabled(context: Context, prefs: Prefs): Boolean {
        val values = LocalSherpaConfig.loadActiveValues(context, providerId)
        return LocalSherpaConfig.runtimeParams(manifest, spec, values).preloadEnabled
    }

    private fun resolveConfigValues(request: ProviderEngineRequest): Map<String, ConfigValue> = request.config.takeIf { it.isNotEmpty() }
        ?: LocalSherpaConfig.loadActiveValues(request.context, descriptor.id)

    private suspend fun loadVerifiedSnapshot(): PluginScriptSnapshot {
        val snapshot = snapshotLoader()
        require(snapshot.providerId == descriptor.id) {
            "Local plugin snapshot provider id mismatch"
        }
        require(
            snapshot.source == metadata.source &&
                snapshot.version == metadata.version &&
                snapshot.scriptRef == metadata.scriptRef &&
                snapshot.scriptSha256 == metadata.scriptSha256 &&
                snapshot.manifest == metadata.manifest
        ) {
            "Local plugin snapshot does not match registered metadata"
        }
        return snapshot
    }

    private companion object {
        const val TAG = "LocalSherpaAsrProvider"
    }
}

internal fun AsrPluginManifest.toLocalProviderDescriptor(
    source: com.brycewg.asrkb.asr.provider.ProviderSource,
    hasBuiltinBaseline: Boolean = false
): ProviderDescriptor {
    val spec = requireNotNull(localSherpa) { "local_sherpa manifest requires localSherpa" }
    return ProviderDescriptor(
        id = id,
        legacyIds = legacyIds.mapTo(linkedSetOf()) { it.value },
        displayName = name,
        description = description,
        releaseNotes = releaseNotes,
        icon = icon,
        version = version,
        source = source,
        hasBuiltinBaseline = hasBuiltinBaseline,
        tags = tags,
        capabilities = capabilities,
        allowedDomains = allowedDomains,
        allowUserConfiguredEndpointHost = allowUserConfiguredEndpointHost,
        minApiVersion = minApiVersion,
        configUi = ProviderConfigUi.LocalSherpaSchema(
            modelSpec = spec,
            fields = configSchema
        ),
        audioPreference = audioEncodingSpec,
        nativeVoiceEdit = nativeVoiceEdit,
        recordedAudioReplay = recordedAudioReplay,
        hotwordSync = hotwordSync,
        hotwords = hotwords,
        contextInput = contextInput
    )
}
