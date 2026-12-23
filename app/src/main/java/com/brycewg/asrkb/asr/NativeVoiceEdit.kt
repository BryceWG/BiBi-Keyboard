// Declarative native voice-edit eligibility shared by IME and floating entry points.
package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.asr.provider.AsrEntryRoute
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.NativeVoiceEditSpec
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.matchesAll
import com.brycewg.asrkb.asr.provider.readEffectiveActiveValues
import com.brycewg.asrkb.asr.provider.resolvePrimaryAsrEntryRoute
import com.brycewg.asrkb.asr.provider.schemaFields
import com.brycewg.asrkb.store.Prefs

internal fun resolveNativeVoiceEditSpec(
    context: Context,
    prefs: Prefs
): NativeVoiceEditSpec? {
    if (!prefs.aiEditNativeEnabled) return null
    val route = resolvePrimaryAsrEntryRoute(prefs)
    val descriptor = when (route) {
        is AsrEntryRoute.JsProvider ->
            route.provider?.descriptor
                ?: AsrProviderRegistry.descriptorFor(route.providerId)
        is AsrEntryRoute.Legacy ->
            route.provider?.descriptor
                ?: AsrProviderRegistry.descriptorFor(route.providerId)
        is AsrEntryRoute.Unavailable -> null
    } ?: return null
    if (ProviderCapability.VOICE_EDIT_NATIVE !in descriptor.capabilities) return null
    val spec = descriptor.nativeVoiceEdit ?: NativeVoiceEditSpec()
    if (spec.whenConditions.isNotEmpty()) {
        val fields = descriptor.schemaFields
        val values = ProviderConfigStore(context).readEffectiveActiveValues(descriptor.id, fields)
        if (!spec.whenConditions.matchesAll(fields, values)) return null
    }
    return spec
}

internal fun Prefs.usesNativeVoiceEdit(): Boolean = resolveNativeVoiceEditSpec(appContext, this) != null

internal fun String.fitsNativeVoiceEditSource(
    maxBytes: Int
): Boolean = toByteArray(Charsets.UTF_8).size <= maxBytes
