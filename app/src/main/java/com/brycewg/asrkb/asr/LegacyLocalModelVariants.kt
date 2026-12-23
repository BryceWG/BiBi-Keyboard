// Legacy local-model variant normalization kept for preference migration.
package com.brycewg.asrkb.asr

internal fun normalizeFunAsrNanoVariant(variant: String?): String {
    val normalized = variant?.trim()?.lowercase().orEmpty()
    return if (normalized.contains("mlt")) "mlt-int8" else "nano-int8"
}
