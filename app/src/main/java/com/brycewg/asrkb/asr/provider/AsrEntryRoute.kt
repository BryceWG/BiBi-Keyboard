// Shared primary/backup ProviderId routing and ProviderEngineRequest construction for ASR entry points.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.BackupAwareAsrEngine
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.asr.SiliconFlowServiceMode
import com.brycewg.asrkb.asr.StreamingAsrEngine
import com.brycewg.asrkb.asr.checkAsrProviderAvailability
import com.brycewg.asrkb.asr.isLocalAsrProvider
import com.brycewg.asrkb.asr.isLocalAsrVendor
import com.brycewg.asrkb.asr.isSiliconFlowServiceModeConfigured
import com.brycewg.asrkb.asr.siliconFlowServiceModeForProvider
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull

private const val DEFERRED_INPUT_CONTEXT_WAIT_MS = 350L

internal enum class AsrEntryUnavailableReason {
    /** The JS plugin metadata catalog is still loading; retry after initialization completes. */
    INITIALIZING,

    /** No registered provider exists for this id. */
    MISSING,

    /** The provider is registered but its declared mode/runtime is not supported by the entry. */
    UNSUPPORTED
}

internal sealed interface AsrEntryRoute {
    val providerId: ProviderId

    /**
     * Provider instance locked when the route was resolved for a recording session.
     * Engine construction and reuse checks use this instance instead of re-querying the registry.
     */
    val provider: AsrProvider?
        get() = null

    data class Legacy(
        override val providerId: ProviderId,
        val vendor: AsrVendor,
        val siliconFlowServiceMode: SiliconFlowServiceMode? = null,
        override val provider: AsrProvider? = null
    ) : AsrEntryRoute

    data class JsProvider(
        override val providerId: ProviderId,
        override val provider: AsrProvider? = null
    ) : AsrEntryRoute

    data class Unavailable(
        override val providerId: ProviderId,
        val reason: AsrEntryUnavailableReason = AsrEntryUnavailableReason.MISSING
    ) : AsrEntryRoute
}

internal fun resolvePrimaryAsrEntryRoute(prefs: Prefs): AsrEntryRoute = resolveAsrEntryRoute(prefs, prefs.primaryProviderId)

internal fun resolveBackupAsrEntryRoute(prefs: Prefs): AsrEntryRoute = resolveAsrEntryRoute(prefs, prefs.backupProviderId)

internal fun resolveAsrEntryRoute(prefs: Prefs, configuredProviderId: ProviderId): AsrEntryRoute {
    val providerId = AsrProviderRegistry.providerIdForLegacyId(configuredProviderId.value)
        ?: configuredProviderId
    val provider = AsrProviderRegistry.findById(providerId)
    return when (provider?.descriptor?.source) {
        ProviderSource.JS_BUILTIN,
        ProviderSource.JS_USER -> {
            if (provider.descriptor.supportsPrimaryJsExecution) {
                AsrEntryRoute.JsProvider(providerId, provider)
            } else {
                AsrEntryRoute.Unavailable(providerId, AsrEntryUnavailableReason.UNSUPPORTED)
            }
        }
        ProviderSource.NATIVE_BUILTIN,
        ProviderSource.LEGACY_ONLINE -> {
            val vendor = LegacyVendorIdMapper.legacyVendorFor(providerId)
            if (vendor != null) {
                AsrEntryRoute.Legacy(
                    providerId = providerId,
                    vendor = vendor,
                    siliconFlowServiceMode = siliconFlowServiceModeForProvider(providerId),
                    provider = provider
                )
            } else {
                AsrEntryRoute.Unavailable(providerId, AsrEntryUnavailableReason.UNSUPPORTED)
            }
        }
        null -> AsrEntryRoute.Unavailable(
            providerId = providerId,
            reason = if (AsrProviderRegistry.isPluginCatalogInitializing()) {
                AsrEntryUnavailableReason.INITIALIZING
            } else {
                AsrEntryUnavailableReason.MISSING
            }
        )
    }
}

internal fun buildProviderEngineRequest(
    providerId: ProviderId,
    context: Context,
    scope: CoroutineScope,
    listener: StreamingAsrEngine.Listener,
    source: ProviderRequestSource,
    sessionId: String,
    language: String? = null,
    hotwords: List<ProviderHotword> = emptyList(),
    onRequestDuration: ((Long) -> Unit)? = null,
    modelOverride: String? = null,
    nativeVoiceEditSourceText: String? = null,
    isBackup: Boolean = false,
    externalPcm: Boolean = false,
    applyAudioPreprocess: Boolean = true,
    forceBatch: Boolean = false,
    precompiledHotwordId: String? = null,
    contextPrompt: String? = null,
    inputContext: LlmPostProcessor.InputFieldContext? = null,
    deferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
): ProviderEngineRequest {
    val canonicalId = AsrProviderRegistry.providerIdForLegacyId(providerId.value) ?: providerId
    val descriptor = AsrProviderRegistry.descriptorFor(canonicalId)
    val contextAllowed = AsrContextPromptResolver.isContextInputActive(
        descriptor = descriptor,
        context = context,
        modelOverride = modelOverride
    )
    val asrInputContextEnabled = try {
        Prefs(context).asrInputContextEnabled
    } catch (_: Throwable) {
        true
    }
    val consumeInputContext = contextAllowed && asrInputContextEnabled
    val effectiveInputContext = inputContext.takeIf { consumeInputContext }
    val effectiveDeferredInputContext = deferredInputContext.takeIf { consumeInputContext }
    val maxContextChars = AsrContextPromptResolver.effectiveContextMaxChars(descriptor)
    val appLocale = LocaleHelper.locale(context).toLanguageTag()

    fun buildSessionFor(resolvedInput: LlmPostProcessor.InputFieldContext?): ProviderSessionContext {
        val resolvedContext = if (contextAllowed) {
            AsrContextPromptResolver.resolve(
                inputContext = resolvedInput,
                globalContextPrompt = contextPrompt,
                maxChars = maxContextChars
            )
        } else {
            ResolvedAsrContext()
        }
        val baseSession = ProviderSessionContext(
            sessionId = sessionId,
            isBackup = isBackup,
            language = language,
            hotwords = hotwords,
            precompiledHotwordId = precompiledHotwordId,
            contextPrompt = resolvedContext.prompt,
            contextSegments = resolvedContext.segments,
            appLocale = appLocale
        )
        return ProviderSessionContextContributors.enrich(
            providerId = providerId,
            context = context,
            modelOverride = modelOverride,
            base = baseSession
        )
    }

    val session = buildSessionFor(effectiveInputContext)
    val deferredSessionResolver: (suspend () -> ProviderSessionContext)? =
        if (consumeInputContext && effectiveDeferredInputContext != null) {
            {
                val lateInput = withTimeoutOrNull(DEFERRED_INPUT_CONTEXT_WAIT_MS) {
                    effectiveDeferredInputContext.await()
                }
                buildSessionFor(lateInput ?: effectiveInputContext)
            }
        } else {
            null
        }
    return ProviderEngineRequest(
        providerId = providerId,
        context = context,
        scope = scope,
        listener = listener,
        onRequestDuration = onRequestDuration,
        modelOverride = modelOverride,
        nativeVoiceEditSourceText = nativeVoiceEditSourceText,
        session = session,
        source = source,
        externalPcm = externalPcm,
        applyAudioPreprocess = applyAudioPreprocess,
        forceBatch = forceBatch,
        deferredSessionResolver = deferredSessionResolver
    )
}

internal fun AsrEntryRoute.recordVendorId(): String = providerId.value

/** Actual delivering leg's ProviderId value, falling back to the session primary route id. */
internal fun StreamingAsrEngine?.resolvedResultProviderIdOr(fallback: String): String = (this as? BackupAwareAsrEngine)?.lastResultProviderId()?.takeIf { it.isNotBlank() } ?: fallback

/**
 * Binds the user-facing processing duration to the delivering leg. Primary hits keep the
 * entry-adjusted callback value. Backup hits keep the backup callback's display value when
 * present (preserving local-model-wait adjustment), otherwise fall back to measured request time.
 */
internal fun StreamingAsrEngine?.resolvedFinalRequestDurationMsOr(current: Long?): Long? {
    if (this !is BackupAwareAsrEngine) return current
    if (!wasLastResultFromBackup()) return current
    val processingMs = lastFinalProcessingDurationMs()
    if (processingMs != null) {
        if (processingMs <= 0L) return processingMs
        return current?.takeIf { it > 0L } ?: processingMs
    }
    return lastFinalRequestDurationMs()
}

internal fun AsrEntryRoute.legacyVendorOrNull(): AsrVendor? = (this as? AsrEntryRoute.Legacy)?.vendor

internal fun AsrEntryRoute.providerIdOrNull(): ProviderId? = when (this) {
    is AsrEntryRoute.Unavailable -> null
    else -> providerId
}

/** True for legacy local vendors and declarative local_sherpa plugin routes. */
internal val AsrEntryRoute.isLocalModelRoute: Boolean
    get() = when (this) {
        is AsrEntryRoute.Legacy -> isLocalAsrVendor(vendor)
        is AsrEntryRoute.JsProvider ->
            provider?.descriptor?.isLocalSherpaProvider == true || isLocalAsrProvider(providerId)
        is AsrEntryRoute.Unavailable -> false
    }

internal fun AsrEntryRoute.localProviderIdOrNull(): ProviderId? = if (isLocalModelRoute) providerId else null

internal fun parseProviderIdOrNull(raw: String?): ProviderId? = raw
    ?.trim()
    ?.takeIf { ProviderId.ID_REGEX.matches(it) }
    ?.let { runCatching { ProviderId(it) }.getOrNull() }

internal fun AsrEntryRoute.unavailableReasonOrNull(): AsrEntryUnavailableReason? = (this as? AsrEntryRoute.Unavailable)?.reason

internal fun isAsrEntryRouteConfigured(
    context: Context,
    prefs: Prefs,
    route: AsrEntryRoute
): Boolean = when (route) {
    is AsrEntryRoute.Legacy -> {
        val serviceMode = route.siliconFlowServiceMode
        when {
            route.vendor == AsrVendor.SiliconFlow && serviceMode != null ->
                isSiliconFlowServiceModeConfigured(prefs, serviceMode)
            isLocalAsrVendor(route.vendor) -> true
            else -> prefs.hasVendorKeys(route.vendor)
        }
    }
    is AsrEntryRoute.JsProvider -> {
        val provider = route.provider ?: AsrProviderRegistry.findById(route.providerId)
        if (provider == null || !provider.descriptor.supportsPrimaryJsExecution) {
            false
        } else if (provider.descriptor.isLocalSherpaProvider) {
            // Local plugins keep the same flow as legacy local vendors: model presence is
            // checked separately so entry points can show the manifest/model-missing message.
            true
        } else {
            checkAsrProviderAvailability(provider, context).isUsable
        }
    }
    is AsrEntryRoute.Unavailable -> false
}
