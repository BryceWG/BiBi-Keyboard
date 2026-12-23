// Local ASR model runtime catalog shared by recording entry points.
package com.brycewg.asrkb.asr

import android.content.Context
import androidx.annotation.StringRes
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs

internal data class AsrLocalModelCatalogEntry(
    val vendor: AsrVendor,
    val lifecycle: AsrLocalVendorLifecycle,
    @param:StringRes val missingModelErrorRes: Int
)

internal object AsrLocalModelCatalog {
    private val missingModelErrorResByVendor: Map<AsrVendor, Int> = mapOf(
        AsrVendor.SenseVoice to R.string.error_sensevoice_model_missing,
        AsrVendor.FunAsrNano to R.string.error_funasr_model_missing,
        AsrVendor.Qwen3Asr to R.string.error_qwen3_asr_model_missing,
        AsrVendor.Parakeet to R.string.error_parakeet_model_missing,
        AsrVendor.GigaAm to R.string.error_giga_am_model_missing,
        AsrVendor.FireRedAsr to R.string.error_firered_asr_model_missing,
        AsrVendor.XAsr to R.string.error_x_asr_model_missing
    )

    fun all(): List<AsrLocalModelCatalogEntry> = missingModelErrorResByVendor.keys.mapNotNull(::entryFor)

    fun entryFor(vendor: AsrVendor): AsrLocalModelCatalogEntry? {
        val missingRes = missingModelErrorResByVendor[vendor] ?: return null
        val lifecycle = AsrLocalVendorLifecycles.lifecycleFor(vendor) ?: return null
        return AsrLocalModelCatalogEntry(
            vendor = vendor,
            lifecycle = lifecycle,
            missingModelErrorRes = missingRes
        )
    }

    @StringRes
    fun missingModelErrorRes(vendor: AsrVendor): Int? = missingModelErrorResByVendor[vendor]

    fun modelStatus(context: Context, prefs: Prefs, vendor: AsrVendor): LocalModelCheck<*>? = entryFor(vendor)?.lifecycle?.modelStatus(context, prefs)

    fun isModelReady(context: Context, prefs: Prefs, vendor: AsrVendor): Boolean = modelStatus(context, prefs, vendor) is LocalModelCheck.Ready

    fun unload(vendor: AsrVendor): Boolean {
        val lifecycle = entryFor(vendor)?.lifecycle ?: return false
        lifecycle.unload()
        return true
    }
}
