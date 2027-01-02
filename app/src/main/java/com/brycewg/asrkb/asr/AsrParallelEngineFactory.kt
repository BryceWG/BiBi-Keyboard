// Builds the top-level ParallelAsrEngine wrapper when backup ASR policy allows it.
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderRequestSource
import com.brycewg.asrkb.asr.provider.resolveAsrEntryRoute
import com.brycewg.asrkb.asr.provider.supportsBackupJsExecution
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred

internal data class AsrParallelEnginePlan(
    val decision: AsrParallelEngineDecision,
    val primaryVendor: AsrVendor?,
    val backupVendor: AsrVendor?,
    val externalPcmInput: Boolean,
    val primarySiliconFlowServiceMode: SiliconFlowServiceMode? = null,
    val backupSiliconFlowServiceMode: SiliconFlowServiceMode? = null,
    val primaryLeg: AsrParallelLeg? = null,
    val backupLeg: AsrParallelLeg? = null
) {
    val primaryProviderId: String
        get() = (primaryLeg ?: primaryVendor?.let { legacyParallelLeg(it, primarySiliconFlowServiceMode) })
            ?.recordId
            .orEmpty()

    val backupProviderId: String
        get() = (backupLeg ?: backupVendor?.let { legacyParallelLeg(it, backupSiliconFlowServiceMode) })
            ?.recordId
            .orEmpty()

    val shouldUseParallel: Boolean
        get() = decision == AsrParallelEngineDecision.UseParallel

    val shouldUseLazyLocalBackup: Boolean
        get() = decision == AsrParallelEngineDecision.UseLazyLocalBackup

    val shouldUseBackupWrapper: Boolean
        get() = decision != AsrParallelEngineDecision.UsePrimaryOnly

    val engineClassName: String?
        get() = when (decision) {
            AsrParallelEngineDecision.UseParallel -> "ParallelAsrEngine"
            AsrParallelEngineDecision.UseLazyLocalBackup -> "LazyLocalBackupAsrEngine"
            AsrParallelEngineDecision.UsePrimaryOnly -> null
        }
}

enum class AsrParallelEngineDecision {
    UseParallel,
    UsePrimaryOnly,
    UseLazyLocalBackup
}

internal class AsrParallelEngineFactory(
    private val constructors: AsrParallelEngineConstructorTable =
        RealAsrParallelEngineConstructorTable
) {
    fun createOrNull(
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        primaryProviderId: ProviderId,
        backupProviderId: ProviderId,
        externalPcmInput: Boolean = false,
        modePreferences: AsrEngineModePreferences = prefs.asrEngineModePreferencesSnapshot(),
        onPrimaryRequestDuration: ((Long) -> Unit)? = null,
        onBackupRequestDuration: ((Long) -> Unit)? = null,
        modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
        providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
        providerLanguage: String? = null,
        providerSessionId: String? = null,
        providerHotwords: List<ProviderHotword> = emptyList(),
        providerInputContext: LlmPostProcessor.InputFieldContext? = null,
        providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
    ): StreamingAsrEngine? {
        val plan = resolvePlan(
            context = context,
            prefs = prefs,
            primaryProviderId = primaryProviderId,
            backupProviderId = backupProviderId,
            externalPcmInput = externalPcmInput
        ) ?: return null
        return createWithPlan(
            plan = plan,
            context = context,
            scope = scope,
            prefs = prefs,
            listener = listener,
            modePreferences = modePreferences,
            onPrimaryRequestDuration = onPrimaryRequestDuration,
            onBackupRequestDuration = onBackupRequestDuration,
            modelOverride = modelOverride,
            providerRequestSource = providerRequestSource,
            providerLanguage = providerLanguage,
            providerSessionId = providerSessionId,
            providerHotwords = providerHotwords,
            providerInputContext = providerInputContext,
            providerDeferredInputContext = providerDeferredInputContext
        )
    }

    fun createOrNull(
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        primaryRoute: AsrEntryRoute,
        backupRoute: AsrEntryRoute,
        externalPcmInput: Boolean = false,
        modePreferences: AsrEngineModePreferences = prefs.asrEngineModePreferencesSnapshot(),
        onPrimaryRequestDuration: ((Long) -> Unit)? = null,
        onBackupRequestDuration: ((Long) -> Unit)? = null,
        modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
        providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
        providerLanguage: String? = null,
        providerSessionId: String? = null,
        providerHotwords: List<ProviderHotword> = emptyList(),
        providerInputContext: LlmPostProcessor.InputFieldContext? = null,
        providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
    ): StreamingAsrEngine? {
        val plan = resolvePlan(
            context = context,
            prefs = prefs,
            primaryRoute = primaryRoute,
            backupRoute = backupRoute,
            externalPcmInput = externalPcmInput
        ) ?: return null
        return createWithPlan(
            plan = plan,
            context = context,
            scope = scope,
            prefs = prefs,
            listener = listener,
            modePreferences = modePreferences,
            onPrimaryRequestDuration = onPrimaryRequestDuration,
            onBackupRequestDuration = onBackupRequestDuration,
            modelOverride = modelOverride,
            providerRequestSource = providerRequestSource,
            providerLanguage = providerLanguage,
            providerSessionId = providerSessionId,
            providerHotwords = providerHotwords,
            providerInputContext = providerInputContext,
            providerDeferredInputContext = providerDeferredInputContext
        )
    }

    /** Constructs a wrapper from a plan resolved once by the caller (e.g. re-recognition preflight). */
    fun createOrNull(
        plan: AsrParallelEnginePlan,
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        modePreferences: AsrEngineModePreferences,
        onPrimaryRequestDuration: ((Long) -> Unit)? = null,
        onBackupRequestDuration: ((Long) -> Unit)? = null,
        modelOverride: AsrRequestModelOverride = AsrRequestModelOverride(),
        providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
        providerLanguage: String? = null,
        providerSessionId: String? = null,
        providerHotwords: List<ProviderHotword> = emptyList(),
        forceBatch: Boolean = false,
        providerInputContext: LlmPostProcessor.InputFieldContext? = null,
        providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
    ): StreamingAsrEngine? {
        if (!plan.shouldUseBackupWrapper) return null
        return createWithPlan(
            plan = plan,
            context = context,
            scope = scope,
            prefs = prefs,
            listener = listener,
            modePreferences = modePreferences,
            onPrimaryRequestDuration = onPrimaryRequestDuration,
            onBackupRequestDuration = onBackupRequestDuration,
            modelOverride = modelOverride,
            providerRequestSource = providerRequestSource,
            providerLanguage = providerLanguage,
            providerSessionId = providerSessionId,
            providerHotwords = providerHotwords,
            forceBatch = forceBatch,
            providerInputContext = providerInputContext,
            providerDeferredInputContext = providerDeferredInputContext
        )
    }

    fun createPlanned(
        plan: AsrParallelEnginePlan,
        engineFactory: () -> StreamingAsrEngine
    ): StreamingAsrEngine? {
        if (!plan.shouldUseBackupWrapper) return null
        return constructors.create(plan, engineFactory)
    }

    fun resolvePlan(
        context: Context,
        prefs: Prefs,
        primaryProviderId: ProviderId,
        backupProviderId: ProviderId,
        externalPcmInput: Boolean = false
    ): AsrParallelEnginePlan? {
        val primaryRoute = resolveAsrEntryRoute(prefs, primaryProviderId)
        val backupRoute = resolveAsrEntryRoute(prefs, backupProviderId)
        return resolvePlan(
            context = context,
            prefs = prefs,
            primaryRoute = primaryRoute,
            backupRoute = backupRoute,
            externalPcmInput = externalPcmInput
        )
    }

    /**
     * Plans backup execution from session-locked routes. Provider instances are carried in the
     * legs so construction never resolves them again from the mutable registry.
     */
    fun resolvePlan(
        context: Context,
        prefs: Prefs,
        primaryRoute: AsrEntryRoute,
        backupRoute: AsrEntryRoute,
        externalPcmInput: Boolean = false
    ): AsrParallelEnginePlan? {
        val primaryLeg = primaryRoute.toParallelLegOrNull() ?: return null
        val backupLeg = backupRoute.toParallelLegOrNull()
        val decision = resolveProviderBackupDecision(
            context = context,
            prefs = prefs,
            primaryLeg = primaryLeg,
            backupLeg = backupLeg
        )
        return planFor(
            primaryLeg = primaryLeg,
            backupLeg = backupLeg,
            externalPcmInput = externalPcmInput,
            decision = decision
        )
    }

    fun resolvePlan(
        backupPolicyInput: AsrBackupPolicyInput,
        externalPcmInput: Boolean = false
    ): AsrParallelEnginePlan = planFor(
        primaryVendor = backupPolicyInput.primaryVendor,
        backupVendor = backupPolicyInput.backupVendor,
        externalPcmInput = externalPcmInput,
        decision = resolveBackupAsrDecision(backupPolicyInput)
    )

    private fun createWithPlan(
        plan: AsrParallelEnginePlan,
        context: Context,
        scope: CoroutineScope,
        prefs: Prefs,
        listener: StreamingAsrEngine.Listener,
        modePreferences: AsrEngineModePreferences,
        onPrimaryRequestDuration: ((Long) -> Unit)?,
        onBackupRequestDuration: ((Long) -> Unit)?,
        modelOverride: AsrRequestModelOverride,
        providerRequestSource: ProviderRequestSource = ProviderRequestSource.APP,
        providerLanguage: String? = null,
        providerSessionId: String? = null,
        providerHotwords: List<ProviderHotword> = emptyList(),
        forceBatch: Boolean = false,
        providerInputContext: LlmPostProcessor.InputFieldContext? = null,
        providerDeferredInputContext: Deferred<LlmPostProcessor.InputFieldContext?>? = null
    ): StreamingAsrEngine? = createPlanned(plan) {
        val primaryLeg = plan.primaryLeg ?: legacyParallelLeg(
            plan.primaryVendor ?: error("Missing primary ASR leg"),
            plan.primarySiliconFlowServiceMode
        )
        val backupLeg = plan.backupLeg ?: legacyParallelLeg(
            plan.backupVendor ?: error("Missing backup ASR leg"),
            plan.backupSiliconFlowServiceMode
        )
        when (plan.decision) {
            AsrParallelEngineDecision.UseParallel -> ParallelAsrEngine(
                context = context,
                scope = scope,
                prefs = prefs,
                listener = listener,
                primaryLeg = primaryLeg,
                backupLeg = backupLeg,
                onPrimaryRequestDuration = onPrimaryRequestDuration,
                onBackupRequestDuration = onBackupRequestDuration,
                externalPcmInput = plan.externalPcmInput,
                providerRequestSource = providerRequestSource,
                providerLanguage = providerLanguage,
                providerSessionId = providerSessionId,
                providerHotwords = providerHotwords,
                providerInputContext = providerInputContext,
                providerDeferredInputContext = providerDeferredInputContext
            ).also {
                it.modePreferencesOverride = modePreferences
                it.modelOverride = modelOverride
                it.forceProviderBatch = forceBatch
            }
            AsrParallelEngineDecision.UseLazyLocalBackup -> {
                LazyLocalBackupAsrEngine(
                    context = context,
                    scope = scope,
                    prefs = prefs,
                    listener = listener,
                    primaryVendor = primaryLeg.vendor,
                    backupVendor = backupLeg.vendor,
                    onPrimaryRequestDuration = onPrimaryRequestDuration,
                    onBackupRequestDuration = onBackupRequestDuration,
                    externalPcmInput = plan.externalPcmInput,
                    modePreferences = modePreferences,
                    modelOverride = modelOverride,
                    primaryLeg = primaryLeg,
                    backupLeg = backupLeg,
                    providerRequestSource = providerRequestSource,
                    providerLanguage = providerLanguage,
                    providerSessionId = providerSessionId,
                    providerHotwords = providerHotwords,
                    providerInputContext = providerInputContext,
                    providerDeferredInputContext = providerDeferredInputContext
                ).also {
                    it.forceProviderBatch = forceBatch
                }
            }
            AsrParallelEngineDecision.UsePrimaryOnly ->
                error("Primary-only plan cannot construct a backup wrapper")
        }
    }

    private fun resolveProviderBackupDecision(
        context: Context,
        prefs: Prefs,
        primaryLeg: AsrParallelLeg,
        backupLeg: AsrParallelLeg?
    ): AsrBackupPolicyDecision {
        if (backupLeg == null) return AsrBackupPolicyDecision.UsePrimaryOnly
        // Routes carry canonical ProviderIds; duplicate primary/backup is a no-op plan.
        if (backupLeg.providerId == primaryLeg.providerId) {
            return AsrBackupPolicyDecision.UsePrimaryOnly
        }
        val backupEnabled = try {
            prefs.backupAsrEnabled
        } catch (_: Throwable) {
            false
        }
        if (!backupEnabled) return AsrBackupPolicyDecision.UsePrimaryOnly
        val backupProvider = backupLeg.provider
        if (backupProvider == null || backupProvider.descriptor.id != backupLeg.providerId) {
            return AsrBackupPolicyDecision.UsePrimaryOnly
        }
        if (backupLeg.vendor == null && !backupProvider.descriptor.supportsBackupJsExecution) {
            return AsrBackupPolicyDecision.UsePrimaryOnly
        }
        val readiness = try {
            checkAsrProviderAvailability(backupProvider, context)
        } catch (_: Throwable) {
            return AsrBackupPolicyDecision.UsePrimaryOnly
        }
        if (!readiness.isUsable) return AsrBackupPolicyDecision.UsePrimaryOnly
        val localResidency = try {
            prefs.backupAsrLocalResidency
        } catch (_: Throwable) {
            BackupAsrLocalResidency.OnDemand
        }
        return when (readiness.classification) {
            AsrVendorAvailabilityClassification.LocalModelReadiness ->
                if (localResidency == BackupAsrLocalResidency.Resident) {
                    AsrBackupPolicyDecision.UseParallel
                } else {
                    AsrBackupPolicyDecision.UseLazyLocalBackup
                }
            AsrVendorAvailabilityClassification.OnlineConfiguration ->
                AsrBackupPolicyDecision.UseParallel
            null -> AsrBackupPolicyDecision.UsePrimaryOnly
        }
    }

    private fun planFor(
        primaryVendor: AsrVendor,
        backupVendor: AsrVendor,
        externalPcmInput: Boolean,
        decision: AsrBackupPolicyDecision,
        primarySiliconFlowServiceMode: SiliconFlowServiceMode? = null,
        backupSiliconFlowServiceMode: SiliconFlowServiceMode? = null
    ): AsrParallelEnginePlan = planFor(
        primaryLeg = legacyParallelLeg(primaryVendor, primarySiliconFlowServiceMode),
        backupLeg = legacyParallelLeg(backupVendor, backupSiliconFlowServiceMode),
        externalPcmInput = externalPcmInput,
        decision = decision
    )

    private fun planFor(
        primaryLeg: AsrParallelLeg,
        backupLeg: AsrParallelLeg?,
        externalPcmInput: Boolean,
        decision: AsrBackupPolicyDecision
    ): AsrParallelEnginePlan = AsrParallelEnginePlan(
        decision = decision.toParallelEngineDecision(),
        primaryVendor = primaryLeg.vendor,
        backupVendor = backupLeg?.vendor,
        externalPcmInput = externalPcmInput,
        primarySiliconFlowServiceMode = primaryLeg.siliconFlowServiceMode,
        backupSiliconFlowServiceMode = backupLeg?.siliconFlowServiceMode,
        primaryLeg = primaryLeg,
        backupLeg = backupLeg
    )
}

private fun AsrBackupPolicyDecision.toParallelEngineDecision(): AsrParallelEngineDecision = when (this) {
    AsrBackupPolicyDecision.UsePrimaryOnly -> AsrParallelEngineDecision.UsePrimaryOnly
    AsrBackupPolicyDecision.UseParallel -> AsrParallelEngineDecision.UseParallel
    AsrBackupPolicyDecision.UseLazyLocalBackup -> AsrParallelEngineDecision.UseLazyLocalBackup
}

internal fun interface AsrParallelEngineConstructorTable {
    fun create(
        plan: AsrParallelEnginePlan,
        engineFactory: () -> StreamingAsrEngine
    ): StreamingAsrEngine
}

internal object RealAsrParallelEngineConstructorTable : AsrParallelEngineConstructorTable {
    override fun create(
        plan: AsrParallelEnginePlan,
        engineFactory: () -> StreamingAsrEngine
    ): StreamingAsrEngine {
        require(plan.shouldUseBackupWrapper) {
            "Backup ASR wrapper can only be constructed from an approved backup plan"
        }
        return engineFactory()
    }
}
