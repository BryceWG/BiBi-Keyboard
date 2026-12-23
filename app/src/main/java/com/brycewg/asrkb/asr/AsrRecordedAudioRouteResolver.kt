/**
 * 录音重识别路由：根据当前供应商与声明式回放策略给出本次请求的文件或流式回放决策。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.AsrEntryUnavailableReason
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.RecordedAudioReplayMode
import com.brycewg.asrkb.asr.provider.areRequiredFieldsSatisfied
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.asr.provider.matchesAll
import com.brycewg.asrkb.asr.provider.readEffectiveActiveValues
import com.brycewg.asrkb.asr.provider.resolveAsrEntryRoute
import com.brycewg.asrkb.asr.provider.resolveBackupAsrEntryRoute
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.asr.provider.schemaFields
import com.brycewg.asrkb.asr.provider.supportsPrimaryJsExecution
import com.brycewg.asrkb.store.Prefs

internal enum class AsrRecordedAudioRouteKind {
    DirectFile,
    MappedFallback,
    ReplayStream,
    Unsupported,
    Unavailable
}

internal data class AsrRequestModelOverride(
    val volcAsrModel: String? = null,
    val dashAsrModel: String? = null,
    val providerModels: Map<ProviderId, String> = emptyMap()
) {
    fun withProviderModelOverride(providerId: ProviderId, model: String?): AsrRequestModelOverride {
        val normalized = model?.trim()?.takeIf { it.isNotEmpty() } ?: return this
        return copy(
            volcAsrModel = if (providerId == ProviderId.VOLC) normalized else volcAsrModel,
            dashAsrModel = if (providerId == ProviderId.DASHSCOPE) normalized else dashAsrModel,
            providerModels = providerModels + (providerId to normalized)
        )
    }
}

internal fun AsrRequestModelOverride.providerModelOverrideFor(providerId: ProviderId): String? {
    providerModels[providerId]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return when (providerId) {
        ProviderId.VOLC -> volcAsrModel
        ProviderId.DASHSCOPE -> dashAsrModel
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }
}

internal data class AsrRecordedAudioRouteDecision(
    val kind: AsrRecordedAudioRouteKind,
    val reasonCode: String,
    val canContinue: Boolean,
    val noticeKey: String,
    val noticeText: String? = null,
    val vendor: AsrVendor?,
    val currentModelKey: String?,
    val fallbackModelKey: String?,
    val currentEngineLabel: String,
    val fallbackEngineLabel: String?,
    val modePreferences: AsrEngineModePreferences,
    val modelOverride: AsrRequestModelOverride,
    val backupPolicy: AsrBackupPolicyDecision,
    val providerId: ProviderId,
    val primaryRoute: AsrEntryRoute,
    val backupRoute: AsrEntryRoute? = null,
    val parallelPlan: AsrParallelEnginePlan? = null
)

internal object AsrRecordedAudioRouteResolver {
    const val REASON_DIRECT_FILE = "direct_file"
    const val REASON_MAPPED_FALLBACK = "mapped_fallback"
    const val REASON_REPLAY_STREAM = "replay_stream"
    const val REASON_UNSUPPORTED_OPENAI_STREAMING = "unsupported_openai_streaming"
    const val REASON_UNSUPPORTED_XASR = "unsupported_xasr"
    const val REASON_UNSUPPORTED_UNKNOWN_MODEL = "unsupported_unknown_model"
    const val REASON_UNSUPPORTED_NO_FILE_FALLBACK = "unsupported_no_file_fallback"
    const val REASON_UNSUPPORTED_PROVIDER = "unsupported_provider"
    const val REASON_UNAVAILABLE_CREDENTIALS = "unavailable_credentials"
    const val REASON_UNAVAILABLE_PROVIDER_MISSING = "unavailable_provider_missing"
    const val REASON_UNAVAILABLE_PROVIDER_INITIALIZING = "unavailable_provider_initializing"

    fun resolve(
        context: Context,
        prefs: Prefs
    ): AsrRecordedAudioRouteDecision {
        val primaryRoute = resolveAsrEntryRoute(prefs, prefs.primaryProviderId)
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        return resolveRoutes(context, prefs, primaryRoute, backupRoute)
    }

    fun resolve(
        context: Context,
        prefs: Prefs,
        vendor: AsrVendor
    ): AsrRecordedAudioRouteDecision {
        val primaryRoute = resolveAsrEntryRoute(prefs, prefs.legacyVendorProviderId(vendor))
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        return resolveRoutes(context, prefs, primaryRoute, backupRoute)
    }

    fun resolve(
        context: Context,
        prefs: Prefs,
        providerId: ProviderId
    ): AsrRecordedAudioRouteDecision {
        val primaryRoute = resolveAsrEntryRoute(prefs, providerId)
        val backupRoute = resolveBackupAsrEntryRoute(prefs)
        return resolveRoutes(context, prefs, primaryRoute, backupRoute)
    }

    private fun resolveRoutes(
        context: Context,
        prefs: Prefs,
        primaryRoute: AsrEntryRoute,
        backupRoute: AsrEntryRoute
    ): AsrRecordedAudioRouteDecision {
        val snapshot = prefs.asrEngineModePreferencesSnapshot()
        val parallelPlan = if (primaryRoute is AsrEntryRoute.Unavailable) {
            null
        } else {
            AsrParallelEngineFactory().resolvePlan(
                context = context,
                prefs = prefs,
                primaryRoute = primaryRoute,
                backupRoute = backupRoute,
                externalPcmInput = true
            )
        }
        val backupPolicy = parallelPlan?.decision?.toBackupPolicyDecision()
            ?: AsrBackupPolicyDecision.UsePrimaryOnly
        val routes = RouteContext(
            primaryRoute = primaryRoute,
            backupRoute = backupRoute,
            parallelPlan = parallelPlan,
            backupPolicy = backupPolicy,
            vendor = (primaryRoute as? AsrEntryRoute.Legacy)?.vendor,
            routeLabel = routeLabel(context, primaryRoute)
        )
        val decision = when (primaryRoute) {
            is AsrEntryRoute.Unavailable ->
                resolveUnavailableProvider(context, primaryRoute, snapshot, routes)
            is AsrEntryRoute.JsProvider ->
                resolveJsProvider(context, snapshot, routes)
            is AsrEntryRoute.Legacy ->
                resolveGenericFile(snapshot, routes)
        }
        if (decision.canContinue && !isPrimaryRouteConfigured(context, prefs, primaryRoute)) {
            return decision.copy(
                kind = AsrRecordedAudioRouteKind.Unavailable,
                reasonCode = REASON_UNAVAILABLE_CREDENTIALS,
                canContinue = false,
                noticeKey = NOTICE_UNAVAILABLE_CREDENTIALS,
                noticeText = null
            )
        }
        if (!decision.canContinue) return decision
        return applyRecordedAudioBackupModelOverride(context, decision)
    }

    private fun resolveJsProvider(
        context: Context,
        snapshot: AsrEngineModePreferences,
        routes: RouteContext
    ): AsrRecordedAudioRouteDecision {
        val descriptor = routes.primaryRoute.provider?.descriptor
            ?: AsrProviderRegistry.descriptorFor(routes.primaryRoute.providerId)
            ?: return routes.decision(
                kind = AsrRecordedAudioRouteKind.Unsupported,
                reasonCode = REASON_UNSUPPORTED_PROVIDER,
                canContinue = false,
                noticeKey = NOTICE_UNSUPPORTED_PROVIDER,
                currentModelKey = null,
                fallbackModelKey = null,
                currentEngineLabel = routes.routeLabel,
                fallbackEngineLabel = null,
                modePreferences = fileModePreferences(snapshot),
                modelOverride = AsrRequestModelOverride()
            )
        val resolved = resolveRecordedAudioReplay(context, descriptor)
        val label = routes.routeLabel
        val noticeText = resolved.notice?.resolveText(context)?.takeIf { it.isNotBlank() }
        val noticeKey = pluginNoticeKey(routes.primaryRoute.providerId, resolved)
        val base = routes.decision(
            kind = AsrRecordedAudioRouteKind.DirectFile,
            reasonCode = REASON_DIRECT_FILE,
            canContinue = true,
            noticeKey = noticeKey,
            noticeText = noticeText,
            currentModelKey = null,
            fallbackModelKey = null,
            currentEngineLabel = label,
            fallbackEngineLabel = label,
            modePreferences = fileModePreferences(snapshot),
            modelOverride = AsrRequestModelOverride()
        )
        return when (resolved.mode) {
            RecordedAudioReplayMode.DIRECT_FILE -> base
            RecordedAudioReplayMode.REPLAY_STREAM -> base.copy(
                kind = AsrRecordedAudioRouteKind.ReplayStream,
                reasonCode = REASON_REPLAY_STREAM
            )
            RecordedAudioReplayMode.MAPPED_FALLBACK -> {
                val fallbackModel = resolved.fallbackModel?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return base.copy(
                        kind = AsrRecordedAudioRouteKind.Unsupported,
                        reasonCode = REASON_UNSUPPORTED_NO_FILE_FALLBACK,
                        canContinue = false,
                        fallbackEngineLabel = null
                    )
                val fallbackLabel = resolved.fallbackModelLabel
                    ?.resolveText(context)
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackModel
                base.copy(
                    kind = AsrRecordedAudioRouteKind.MappedFallback,
                    reasonCode = REASON_MAPPED_FALLBACK,
                    fallbackModelKey = fallbackModel,
                    fallbackEngineLabel = fallbackLabel,
                    modelOverride = AsrRequestModelOverride()
                        .withProviderModelOverride(routes.primaryRoute.providerId, fallbackModel)
                )
            }
            RecordedAudioReplayMode.UNSUPPORTED -> base.copy(
                kind = AsrRecordedAudioRouteKind.Unsupported,
                reasonCode = REASON_UNSUPPORTED_PROVIDER,
                canContinue = false,
                fallbackEngineLabel = null
            )
        }
    }

    private data class ResolvedRecordedAudioReplay(
        val mode: RecordedAudioReplayMode,
        val fallbackModel: String? = null,
        val fallbackModelLabel: LocalizedText? = null,
        val notice: LocalizedText? = null,
        val ruleIndex: Int? = null
    )

    private fun resolveRecordedAudioReplay(
        context: Context,
        descriptor: ProviderDescriptor
    ): ResolvedRecordedAudioReplay {
        val schema = descriptor.schemaFields
        val values = ProviderConfigStore(context).readEffectiveActiveValues(descriptor.id, schema)
        val spec = descriptor.recordedAudioReplay
        val matchedIndex = spec?.rules?.indexOfFirst {
            it.whenConditions.matchesAll(schema, values)
        } ?: -1
        val rule = matchedIndex.takeIf { it >= 0 }?.let { spec?.rules?.get(it) }
        val mode = rule?.mode
            ?: spec?.defaultMode
            ?: defaultRecordedAudioReplayMode(descriptor.capabilities)
        return ResolvedRecordedAudioReplay(
            mode = mode,
            fallbackModel = rule?.fallbackModel,
            fallbackModelLabel = rule?.fallbackModelLabel,
            notice = if (rule == null) spec?.defaultNotice else rule.notice,
            ruleIndex = matchedIndex.takeIf { it >= 0 }
        )
    }

    private fun defaultRecordedAudioReplayMode(
        capabilities: Set<ProviderCapability>
    ): RecordedAudioReplayMode = when {
        ProviderCapability.BATCH in capabilities -> RecordedAudioReplayMode.DIRECT_FILE
        ProviderCapability.STREAMING in capabilities -> RecordedAudioReplayMode.REPLAY_STREAM
        else -> RecordedAudioReplayMode.UNSUPPORTED
    }

    private fun pluginNoticeKey(
        providerId: ProviderId,
        resolved: ResolvedRecordedAudioReplay
    ): String = buildString {
        append("history_rerecognition_plugin_")
        append(providerId.value)
        append('_')
        append(resolved.mode.wireName)
        resolved.ruleIndex?.let { append("_rule").append(it) }
        resolved.fallbackModel?.trim()?.takeIf { it.isNotEmpty() }?.let { append('_').append(it) }
    }

    private fun applyRecordedAudioBackupModelOverride(
        context: Context,
        decision: AsrRecordedAudioRouteDecision
    ): AsrRecordedAudioRouteDecision {
        val plan = decision.parallelPlan ?: return decision
        if (!plan.shouldUseBackupWrapper) return decision
        val backupLeg = plan.backupLeg ?: return decision
        val descriptor = backupLeg.provider?.descriptor ?: return decision
        if (descriptor.id != backupLeg.providerId) return decision
        val resolved = resolveRecordedAudioReplay(context, descriptor)
        if (resolved.mode != RecordedAudioReplayMode.MAPPED_FALLBACK) return decision
        val fallbackModel = resolved.fallbackModel?.trim()?.takeIf { it.isNotEmpty() } ?: return decision
        return decision.copy(
            modelOverride = decision.modelOverride.withProviderModelOverride(
                backupLeg.providerId,
                fallbackModel
            )
        )
    }

    private fun resolveUnavailableProvider(
        context: Context,
        route: AsrEntryRoute.Unavailable,
        snapshot: AsrEngineModePreferences,
        routes: RouteContext
    ): AsrRecordedAudioRouteDecision {
        val label = providerLabel(context, route.providerId)
        val (kind, reasonCode, noticeKey) = when (route.reason) {
            AsrEntryUnavailableReason.MISSING -> Triple(
                AsrRecordedAudioRouteKind.Unavailable,
                REASON_UNAVAILABLE_PROVIDER_MISSING,
                NOTICE_UNAVAILABLE_PROVIDER_MISSING
            )
            AsrEntryUnavailableReason.INITIALIZING -> Triple(
                AsrRecordedAudioRouteKind.Unavailable,
                REASON_UNAVAILABLE_PROVIDER_INITIALIZING,
                NOTICE_UNAVAILABLE_PROVIDER_INITIALIZING
            )
            AsrEntryUnavailableReason.UNSUPPORTED -> Triple(
                AsrRecordedAudioRouteKind.Unsupported,
                REASON_UNSUPPORTED_PROVIDER,
                NOTICE_UNSUPPORTED_PROVIDER
            )
        }
        return routes.decision(
            kind = kind,
            reasonCode = reasonCode,
            canContinue = false,
            noticeKey = noticeKey,
            currentModelKey = null,
            fallbackModelKey = null,
            currentEngineLabel = label,
            fallbackEngineLabel = null,
            modePreferences = fileModePreferences(snapshot),
            modelOverride = AsrRequestModelOverride()
        )
    }

    private fun resolveGenericFile(
        snapshot: AsrEngineModePreferences,
        routes: RouteContext
    ): AsrRecordedAudioRouteDecision {
        val label = routes.routeLabel
        return routes.decision(
            kind = AsrRecordedAudioRouteKind.DirectFile,
            reasonCode = REASON_DIRECT_FILE,
            canContinue = true,
            noticeKey = NOTICE_GENERIC_FILE,
            currentModelKey = null,
            fallbackModelKey = null,
            currentEngineLabel = label,
            fallbackEngineLabel = label,
            modePreferences = fileModePreferences(snapshot),
            modelOverride = AsrRequestModelOverride()
        )
    }

    private fun isPrimaryRouteConfigured(
        context: Context,
        prefs: Prefs,
        route: AsrEntryRoute
    ): Boolean = when (route) {
        is AsrEntryRoute.Legacy -> {
            val serviceMode = route.siliconFlowServiceMode
            if (route.vendor == AsrVendor.SiliconFlow && serviceMode != null) {
                isSiliconFlowServiceModeConfigured(prefs, serviceMode)
            } else {
                isAsrVendorConfigured(context, prefs, route.vendor)
            }
        }
        is AsrEntryRoute.JsProvider -> {
            val provider = route.provider ?: AsrProviderRegistry.findById(route.providerId)
            if (provider == null || !provider.descriptor.supportsPrimaryJsExecution) {
                false
            } else if (provider.descriptor.isLocalSherpaProvider) {
                true
            } else {
                val fields = provider.descriptor.schemaFields
                val values = ProviderConfigStore(context)
                    .readEffectiveActiveValues(route.providerId, fields)
                fields.areRequiredFieldsSatisfied(values)
            }
        }
        is AsrEntryRoute.Unavailable -> false
    }

    // 并行/lazy backup 与主引擎共用同一份 preferences，必须关掉所有 vendor 的流式开关。
    private fun fileModePreferences(snapshot: AsrEngineModePreferences): AsrEngineModePreferences = snapshot.copy(
        volcStreamingEnabled = false,
        volcStandardFileEnabled = false,
        elevenStreamingEnabled = false,
        openAiStreamingEnabled = false,
        dashScopeStreamingEnabled = false,
        sonioxStreamingEnabled = false,
        senseVoicePseudoStreamEnabled = false,
        fireRedPseudoStreamEnabled = false,
        geminiStreamingEnabled = false
    )

    private fun providerLabel(
        context: Context,
        providerId: ProviderId,
        descriptor: ProviderDescriptor? = AsrProviderRegistry.descriptorFor(providerId)
    ): String = descriptor?.displayName?.resolveText(context)?.takeIf { it.isNotBlank() } ?: providerId.value

    private fun routeLabel(context: Context, route: AsrEntryRoute): String = when (route) {
        is AsrEntryRoute.Legacy -> providerLabel(context, route.providerId)
        is AsrEntryRoute.JsProvider -> providerLabel(context, route.providerId, route.provider?.descriptor)
        is AsrEntryRoute.Unavailable -> providerLabel(context, route.providerId)
    }

    private data class RouteContext(
        val primaryRoute: AsrEntryRoute,
        val backupRoute: AsrEntryRoute?,
        val parallelPlan: AsrParallelEnginePlan?,
        val backupPolicy: AsrBackupPolicyDecision,
        val vendor: AsrVendor?,
        val routeLabel: String
    ) {
        fun decision(
            kind: AsrRecordedAudioRouteKind,
            reasonCode: String,
            canContinue: Boolean,
            noticeKey: String,
            noticeText: String? = null,
            currentModelKey: String?,
            fallbackModelKey: String?,
            currentEngineLabel: String,
            fallbackEngineLabel: String?,
            modePreferences: AsrEngineModePreferences,
            modelOverride: AsrRequestModelOverride
        ): AsrRecordedAudioRouteDecision = AsrRecordedAudioRouteDecision(
            kind = kind,
            reasonCode = reasonCode,
            canContinue = canContinue,
            noticeKey = noticeKey,
            noticeText = noticeText,
            vendor = vendor,
            currentModelKey = currentModelKey,
            fallbackModelKey = fallbackModelKey,
            currentEngineLabel = currentEngineLabel,
            fallbackEngineLabel = fallbackEngineLabel,
            modePreferences = modePreferences,
            modelOverride = modelOverride,
            backupPolicy = backupPolicy,
            providerId = primaryRoute.providerId,
            primaryRoute = primaryRoute,
            backupRoute = backupRoute,
            parallelPlan = parallelPlan
        )
    }
}

private fun AsrParallelEngineDecision.toBackupPolicyDecision(): AsrBackupPolicyDecision = when (this) {
    AsrParallelEngineDecision.UsePrimaryOnly -> AsrBackupPolicyDecision.UsePrimaryOnly
    AsrParallelEngineDecision.UseParallel -> AsrBackupPolicyDecision.UseParallel
    AsrParallelEngineDecision.UseLazyLocalBackup -> AsrBackupPolicyDecision.UseLazyLocalBackup
}

private const val NOTICE_GENERIC_FILE = "history_rerecognition_supported_generic_file_v1"
private const val NOTICE_UNAVAILABLE_CREDENTIALS =
    "history_rerecognition_unavailable_credentials_v1"
private const val NOTICE_UNSUPPORTED_PROVIDER =
    "history_rerecognition_unsupported_provider_v1"
private const val NOTICE_UNAVAILABLE_PROVIDER_MISSING =
    "history_rerecognition_unavailable_provider_missing_v1"
private const val NOTICE_UNAVAILABLE_PROVIDER_INITIALIZING =
    "history_rerecognition_unavailable_provider_initializing_v1"
