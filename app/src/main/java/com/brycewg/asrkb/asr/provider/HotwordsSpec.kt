// Declarative raw-hotword capability metadata carried by provider descriptors.
package com.brycewg.asrkb.asr.provider

internal data class HotwordsSpec(
    val whenConditions: List<VisibilityCondition> = emptyList(),
    val maxWords: Int? = null
)
