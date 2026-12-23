// Declarative background hotword-sync metadata carried by provider descriptors.
package com.brycewg.asrkb.asr.provider

internal data class HotwordSyncSpec(
    val whenConditions: List<VisibilityCondition> = emptyList(),
    val scopeConfigKeys: List<String>,
    val maxWords: Int? = null
)
