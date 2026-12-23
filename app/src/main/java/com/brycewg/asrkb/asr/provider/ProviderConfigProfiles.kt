// Configuration profile models persisted by ProviderConfigStore.
package com.brycewg.asrkb.asr.provider

internal data class ProviderConfigProfile(
    val id: String,
    val name: String,
    val values: Map<String, ConfigValue> = emptyMap()
)

internal data class ProviderConfigProfiles(
    val activeProfileId: String,
    val profiles: List<ProviderConfigProfile>
) {
    val activeProfile: ProviderConfigProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId }
}
