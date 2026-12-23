// Provider-scoped leg identity shared by primary/backup ASR wrappers.
package com.brycewg.asrkb.asr

import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.AsrProvider
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderId

/**
 * One fixed leg of a recording session.
 *
 * [provider] is the instance captured when the route was selected; wrappers must construct the
 * engine from this instance rather than resolving [providerId] against the current registry.
 */
internal data class AsrParallelLeg(
    val providerId: ProviderId,
    val vendor: AsrVendor? = null,
    val siliconFlowServiceMode: SiliconFlowServiceMode? = null,
    val provider: AsrProvider? = null
) {
    val recordId: String
        get() = providerId.value

    val isLegacyVendor: Boolean
        get() = vendor != null

    val isLocalVendor: Boolean
        get() = vendor?.let(::isLocalAsrVendor) == true

    /** True for both legacy local vendors and local_sherpa provider legs. */
    val isLocalProvider: Boolean
        get() = isLocalVendor ||
            provider?.descriptor?.let { ProviderCapability.LOCAL in it.capabilities } == true ||
            AsrLocalVendorLifecycles.isLocalProvider(providerId)
}

internal fun legacyParallelLeg(
    vendor: AsrVendor,
    siliconFlowServiceMode: SiliconFlowServiceMode? = null
): AsrParallelLeg {
    val providerId = when {
        vendor == AsrVendor.SiliconFlow && siliconFlowServiceMode == SiliconFlowServiceMode.FREE ->
            ProviderId.SILICONFLOW_FREE
        else -> LegacyVendorIdMapper.providerIdFor(vendor)
    }
    return AsrParallelLeg(
        providerId = providerId,
        vendor = vendor,
        siliconFlowServiceMode = siliconFlowServiceMode
    )
}

internal fun AsrEntryRoute.toParallelLegOrNull(): AsrParallelLeg? = when (this) {
    is AsrEntryRoute.Legacy -> AsrParallelLeg(
        providerId = providerId,
        vendor = vendor,
        siliconFlowServiceMode = siliconFlowServiceMode,
        provider = provider
    )
    is AsrEntryRoute.JsProvider -> AsrParallelLeg(
        providerId = providerId,
        vendor = null,
        provider = provider
    )
    is AsrEntryRoute.Unavailable -> null
}
