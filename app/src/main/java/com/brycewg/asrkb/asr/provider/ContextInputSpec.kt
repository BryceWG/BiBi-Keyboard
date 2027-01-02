// Declarative recognition-context capability metadata carried by provider descriptors.
package com.brycewg.asrkb.asr.provider

internal data class ContextInputSpec(
    val whenConditions: List<VisibilityCondition> = emptyList(),
    val maxChars: Int? = null
)
