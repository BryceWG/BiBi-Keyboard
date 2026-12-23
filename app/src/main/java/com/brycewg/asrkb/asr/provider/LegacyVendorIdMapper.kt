// Maps legacy ASR vendor identifiers and aliases to unified ProviderId values.
package com.brycewg.asrkb.asr.provider

import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorRegistry

internal object LegacyVendorIdMapper {
    private val legacyVendorIds: Map<AsrVendor, ProviderId> =
        AsrVendorRegistry.descriptors.associate { descriptor ->
            descriptor.vendor to ProviderId(descriptor.id)
        }

    private val legacyVendorByProviderId: Map<ProviderId, AsrVendor> = buildMap {
        legacyVendorIds.forEach { (vendor, providerId) -> put(providerId, vendor) }
        // SiliconFlow free keeps using the legacy engine in M0; route matching is enforced by the adapter.
        put(ProviderId.SILICONFLOW_FREE, AsrVendor.SiliconFlow)
    }

    private val providerIdByAlias: Map<String, ProviderId> = buildMap {
        AsrVendorRegistry.descriptors.forEach { descriptor ->
            val providerId = legacyVendorIds.getValue(descriptor.vendor)
            addAlias(this, descriptor.id, providerId)
            descriptor.legacyIds.forEach { legacyId -> addAlias(this, legacyId, providerId) }
        }
        addAlias(this, ProviderId.SILICONFLOW_FREE.value, ProviderId.SILICONFLOW_FREE)
    }

    val allProviderIds: List<ProviderId> = buildList {
        AsrVendorRegistry.descriptors.forEach { descriptor ->
            add(legacyVendorIds.getValue(descriptor.vendor))
        }
        add(ProviderId.SILICONFLOW_FREE)
    }

    fun findProviderId(rawId: String?): ProviderId? {
        val normalized = normalize(rawId) ?: return null
        return providerIdByAlias[normalized]
    }

    fun providerIdFor(vendor: AsrVendor): ProviderId = legacyVendorIds[vendor] ?: error("Unsupported legacy ASR vendor: $vendor")

    fun legacyVendorFor(providerId: ProviderId): AsrVendor? = legacyVendorByProviderId[providerId]

    internal fun normalize(rawId: String?): String? = rawId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun addAlias(
        target: MutableMap<String, ProviderId>,
        rawAlias: String,
        providerId: ProviderId
    ) {
        val normalized = normalize(rawAlias) ?: return
        val existing = target[normalized]
        require(existing == null || existing == providerId) {
            "Legacy ASR vendor alias '$rawAlias' maps to both $existing and $providerId"
        }
        target[normalized] = providerId
    }
}
