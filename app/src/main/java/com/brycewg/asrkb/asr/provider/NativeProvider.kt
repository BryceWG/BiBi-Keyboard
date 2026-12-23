// Native Kotlin providers for local models and the dedicated SiliconFlow free service.
package com.brycewg.asrkb.asr.provider

import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorDescriptor
import com.brycewg.asrkb.asr.AsrVendorRegistry
import com.brycewg.asrkb.asr.PcmBatchRecognizer
import com.brycewg.asrkb.asr.StreamingAsrEngine

private const val SILICONFLOW_FREE_ICON_ASSET = "icons/siliconflow.webp"

internal class NativeProvider(
    override val descriptor: ProviderDescriptor,
    private val vendor: AsrVendor
) : AsrProvider {
    private val delegate = LegacyProviderDelegate(descriptor, vendor)

    override fun isAvailable(request: ProviderAvailabilityRequest): Boolean = delegate.isAvailable(request)

    override fun createBatchRecognizer(request: ProviderEngineRequest): PcmBatchRecognizer? = delegate.createBatchRecognizer(request)

    override fun createStreamingEngine(request: ProviderEngineRequest): StreamingAsrEngine? = delegate.createStreamingEngine(request)

    companion object {
        fun fromLocalDescriptor(legacy: AsrVendorDescriptor): NativeProvider {
            val descriptor = legacy.toProviderDescriptor(
                source = ProviderSource.NATIVE_BUILTIN,
                configUi = ProviderConfigUi.NativeScreen(screenKey = "native_${legacy.id}")
            )
            return NativeProvider(descriptor, legacy.vendor)
        }

        fun fromLegacyDescriptor(legacy: AsrVendorDescriptor): NativeProvider = fromLocalDescriptor(legacy)

        fun siliconFlowFree(): NativeProvider {
            val legacy = AsrVendorRegistry.descriptorFor(AsrVendor.SiliconFlow)
            val descriptor = legacy.toProviderDescriptor(
                source = ProviderSource.NATIVE_BUILTIN,
                configUi = ProviderConfigUi.NativeScreen(screenKey = SILICONFLOW_FREE_SCREEN_KEY),
                displayName = LocalizedText.fromStringRes(R.string.vendor_sf_free),
                icon = PluginIconSpec(bundledLightAsset = SILICONFLOW_FREE_ICON_ASSET),
                pickerOrder = SILICONFLOW_FREE_PICKER_ORDER,
                id = ProviderId.SILICONFLOW_FREE,
                legacyIds = emptySet()
            )
            return NativeProvider(descriptor, AsrVendor.SiliconFlow)
        }
    }
}
