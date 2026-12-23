// Settings UI contract attached to an ASR provider descriptor.
package com.brycewg.asrkb.asr.provider

import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec

internal sealed interface ProviderConfigUi {
    data class Schema(val fields: List<ConfigFieldSpec>) : ProviderConfigUi

    data class LocalSherpaSchema(
        val modelSpec: LocalSherpaSpec,
        val fields: List<ConfigFieldSpec>
    ) : ProviderConfigUi

    data class NativeScreen(val screenKey: String) : ProviderConfigUi
}

internal val ProviderDescriptor.localSherpaSpec: LocalSherpaSpec?
    get() = (configUi as? ProviderConfigUi.LocalSherpaSchema)?.modelSpec

internal val ProviderDescriptor.isLocalSherpaProvider: Boolean
    get() = configUi is ProviderConfigUi.LocalSherpaSchema

internal val ProviderDescriptor.schemaFields: List<ConfigFieldSpec>
    get() = when (val ui = configUi) {
        is ProviderConfigUi.Schema -> ui.fields
        is ProviderConfigUi.LocalSherpaSchema -> ui.fields
        is ProviderConfigUi.NativeScreen -> emptyList()
    }
