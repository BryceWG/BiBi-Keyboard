// Local ASR supplier lifecycle seam.
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs

internal class AsrLocalVendorPreloadRequest private constructor(
    private val contextOrNull: Context?,
    private val prefsOrNull: Prefs?,
    val onLoadStart: (() -> Unit)?,
    val onLoadDone: (() -> Unit)?,
    val suppressToastOnStart: Boolean,
    val forImmediateUse: Boolean
) {
    val context: Context
        get() = requireNotNull(contextOrNull) { "Context is required for real local ASR preload" }

    val prefs: Prefs
        get() = requireNotNull(prefsOrNull) { "Prefs is required for real local ASR preload" }

    companion object {
        fun create(
            context: Context,
            prefs: Prefs,
            onLoadStart: (() -> Unit)? = null,
            onLoadDone: (() -> Unit)? = null,
            suppressToastOnStart: Boolean = false,
            forImmediateUse: Boolean = false
        ): AsrLocalVendorPreloadRequest = AsrLocalVendorPreloadRequest(
            contextOrNull = context,
            prefsOrNull = prefs,
            onLoadStart = onLoadStart,
            onLoadDone = onLoadDone,
            suppressToastOnStart = suppressToastOnStart,
            forImmediateUse = forImmediateUse
        )

        internal fun forTest(
            onLoadStart: (() -> Unit)? = null,
            onLoadDone: (() -> Unit)? = null,
            suppressToastOnStart: Boolean = false,
            forImmediateUse: Boolean = false
        ): AsrLocalVendorPreloadRequest = AsrLocalVendorPreloadRequest(
            contextOrNull = null,
            prefsOrNull = null,
            onLoadStart = onLoadStart,
            onLoadDone = onLoadDone,
            suppressToastOnStart = suppressToastOnStart,
            forImmediateUse = forImmediateUse
        )
    }
}

internal interface AsrLocalVendorLifecycle {
    val vendor: AsrVendor? get() = null

    val providerId: ProviderId
        get() = vendor?.let(LegacyVendorIdMapper::providerIdFor)
            ?: error("Local lifecycle requires either vendor or providerId")

    fun preload(request: AsrLocalVendorPreloadRequest)

    fun unload()

    fun isPrepared(): Boolean

    fun isReady(): Boolean

    fun modelStatus(context: Context, prefs: Prefs): LocalModelCheck<*>

    fun isModelReady(context: Context, prefs: Prefs): Boolean = modelStatus(context, prefs) is LocalModelCheck.Ready<*>

    fun isPreloadEnabled(context: Context, prefs: Prefs): Boolean = true
}

internal class AsrLocalVendorLifecycleRegistry(
    lifecycles: List<AsrLocalVendorLifecycle>
) {
    private val lifecycleById: Map<ProviderId, AsrLocalVendorLifecycle> =
        lifecycles.associateBy { it.providerId }

    fun all(): List<AsrLocalVendorLifecycle> {
        val dynamic = AsrProviderRegistry.all.mapNotNull { it as? AsrLocalVendorLifecycle }
        val dynamicIds = dynamic.mapTo(mutableSetOf()) { it.providerId }
        return dynamic + lifecycleById.values.filterNot { it.providerId in dynamicIds }
    }

    fun lifecycleFor(providerId: ProviderId): AsrLocalVendorLifecycle? {
        val registered = AsrProviderRegistry.findById(providerId)
        if (registered is AsrLocalVendorLifecycle) return registered
        return lifecycleById[providerId]
    }

    fun lifecycleFor(vendor: AsrVendor): AsrLocalVendorLifecycle? = lifecycleFor(LegacyVendorIdMapper.providerIdFor(vendor))

    fun isLocalProvider(providerId: ProviderId): Boolean = lifecycleFor(providerId) != null

    fun isLocalVendor(vendor: AsrVendor): Boolean = lifecycleFor(vendor) != null

    fun preload(providerId: ProviderId, request: AsrLocalVendorPreloadRequest): Boolean {
        val lifecycle = lifecycleFor(providerId) ?: return false
        lifecycle.preload(request)
        return true
    }

    fun preload(vendor: AsrVendor, request: AsrLocalVendorPreloadRequest): Boolean = preload(LegacyVendorIdMapper.providerIdFor(vendor), request)

    fun unload(providerId: ProviderId): Boolean {
        val lifecycle = lifecycleFor(providerId) ?: return false
        lifecycle.unload()
        return true
    }

    fun unload(vendor: AsrVendor): Boolean = unload(LegacyVendorIdMapper.providerIdFor(vendor))

    fun isPrepared(providerId: ProviderId): Boolean = lifecycleFor(providerId)?.isPrepared() == true

    fun isPrepared(vendor: AsrVendor): Boolean = isPrepared(LegacyVendorIdMapper.providerIdFor(vendor))

    fun isReady(providerId: ProviderId): Boolean = lifecycleFor(providerId)?.isReady() == true

    fun isReady(vendor: AsrVendor): Boolean = isReady(LegacyVendorIdMapper.providerIdFor(vendor))

    fun modelStatus(context: Context, prefs: Prefs, providerId: ProviderId): LocalModelCheck<*>? = lifecycleFor(providerId)?.modelStatus(context, prefs)

    fun modelStatus(context: Context, prefs: Prefs, vendor: AsrVendor): LocalModelCheck<*>? = modelStatus(context, prefs, LegacyVendorIdMapper.providerIdFor(vendor))

    fun isModelReady(context: Context, prefs: Prefs, providerId: ProviderId): Boolean = lifecycleFor(providerId)?.isModelReady(context, prefs) == true

    fun isModelReady(context: Context, prefs: Prefs, vendor: AsrVendor): Boolean = isModelReady(context, prefs, LegacyVendorIdMapper.providerIdFor(vendor))

    fun isPreloadEnabled(context: Context, prefs: Prefs, providerId: ProviderId): Boolean = lifecycleFor(providerId)?.isPreloadEnabled(context, prefs) == true

    fun isPreloadEnabled(context: Context, prefs: Prefs, vendor: AsrVendor): Boolean = isPreloadEnabled(context, prefs, LegacyVendorIdMapper.providerIdFor(vendor))
}

internal object AsrLocalVendorLifecycles {
    private val registry = AsrLocalVendorLifecycleRegistry(emptyList())

    fun all(): List<AsrLocalVendorLifecycle> = registry.all()

    fun lifecycleFor(providerId: ProviderId): AsrLocalVendorLifecycle? = registry.lifecycleFor(providerId)

    fun lifecycleFor(vendor: AsrVendor): AsrLocalVendorLifecycle? = registry.lifecycleFor(vendor)

    fun isLocalProvider(providerId: ProviderId): Boolean = registry.isLocalProvider(providerId)

    fun isLocalVendor(vendor: AsrVendor): Boolean = registry.isLocalVendor(vendor)

    fun preload(providerId: ProviderId, request: AsrLocalVendorPreloadRequest): Boolean = registry.preload(providerId, request)

    fun preload(vendor: AsrVendor, request: AsrLocalVendorPreloadRequest): Boolean = registry.preload(vendor, request)

    fun unload(providerId: ProviderId): Boolean = registry.unload(providerId)

    fun unload(vendor: AsrVendor): Boolean = registry.unload(vendor)

    fun isPrepared(providerId: ProviderId): Boolean = registry.isPrepared(providerId)

    fun isPrepared(vendor: AsrVendor): Boolean = registry.isPrepared(vendor)

    fun isReady(providerId: ProviderId): Boolean = registry.isReady(providerId)

    fun isReady(vendor: AsrVendor): Boolean = registry.isReady(vendor)

    fun modelStatus(context: Context, prefs: Prefs, providerId: ProviderId): LocalModelCheck<*>? = registry.modelStatus(context, prefs, providerId)

    fun modelStatus(context: Context, prefs: Prefs, vendor: AsrVendor): LocalModelCheck<*>? = registry.modelStatus(context, prefs, vendor)

    fun isModelReady(context: Context, prefs: Prefs, providerId: ProviderId): Boolean = registry.isModelReady(context, prefs, providerId)

    fun isModelReady(context: Context, prefs: Prefs, vendor: AsrVendor): Boolean = registry.isModelReady(context, prefs, vendor)

    fun isPreloadEnabled(context: Context, prefs: Prefs, providerId: ProviderId): Boolean = registry.isPreloadEnabled(context, prefs, providerId)

    fun isPreloadEnabled(context: Context, prefs: Prefs, vendor: AsrVendor): Boolean = registry.isPreloadEnabled(context, prefs, vendor)
}
