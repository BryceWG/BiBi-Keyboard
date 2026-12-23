// Shared local_sherpa model status/message helpers for entry points and pickers.
package com.brycewg.asrkb.plugin.local

import android.content.Context
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.localSherpaSpec
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.store.debug.DebugLogManager

internal fun localSherpaModelStatus(
    context: Context,
    descriptor: ProviderDescriptor,
    configValues: Map<String, ConfigValue>
): LocalModelCheck<ResolvedLocalModel>? {
    val modelSpec = descriptor.localSherpaSpec ?: return null
    return localSherpaModelStatus(context, modelSpec, configValues)
}

internal fun localSherpaModelStatus(
    context: Context,
    modelSpec: LocalSherpaSpec,
    configValues: Map<String, ConfigValue>
): LocalModelCheck<ResolvedLocalModel> {
    val variant = LocalSherpaConfig.resolveVariant(modelSpec, configValues)
    return GenericLocalModelResolver.resolve(context, modelSpec, variant)
}

internal fun localSherpaMissingModelMessage(
    context: Context,
    spec: LocalSherpaSpec,
    check: LocalModelCheck<*>
): String = when (check) {
    is LocalModelCheck.IntegrityError -> context.getString(
        R.string.error_local_model_integrity_failed,
        check.fileName
    )
    LocalModelCheck.Missing ->
        spec.missingModelMessage
            ?.resolveText(context)
            ?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.error_local_asr_not_ready)
    is LocalModelCheck.Ready<*> -> ""
}

/**
 * Returns null when the local plugin provider is usable; otherwise returns a user-facing message.
 * Used by IME/floating entry checks where legacy local vendors show dedicated missing-model text.
 */
internal fun localSherpaProviderErrorMessage(
    context: Context,
    providerId: ProviderId,
    configValues: Map<String, ConfigValue>? = null
): String? = try {
    val descriptor = AsrProviderRegistry.descriptorFor(providerId) ?: return null
    val spec = descriptor.localSherpaSpec ?: return null
    if (!SherpaCapabilityProbe.isFamilySupported(spec)) {
        return context.getString(R.string.error_local_sherpa_unsupported)
    }
    val values = configValues ?: LocalSherpaConfig.loadActiveValues(context, providerId)
    val check = localSherpaModelStatus(context, descriptor, values) ?: return null
    if (check is LocalModelCheck.Ready<*>) return null
    if (check is LocalModelCheck.Missing) {
        val localized = spec.missingModelMessage
            ?.resolveText(context)
            ?.takeIf { it.isNotBlank() }
        if (!localized.isNullOrBlank()) return localized
        legacyLocalPluginMissingMessage(context, providerId)?.let { return it }
    }
    localSherpaMissingModelMessage(context, spec, check)
} catch (t: Throwable) {
    try {
        DebugLogManager.logWarning(
            context,
            "asr",
            "local_sherpa_status_check_failed",
            t,
            mapOf("providerId" to providerId.value)
        )
    } catch (_: Throwable) {
        // Status checks must stay non-throwing at keyboard/floating entry points.
    }
    context.getString(R.string.error_local_asr_not_ready)
}

private fun legacyLocalPluginMissingMessage(context: Context, providerId: ProviderId): String? = when (providerId) {
    ProviderId.SENSEVOICE -> context.getString(R.string.error_sensevoice_model_missing)
    ProviderId.FUNASR_NANO -> context.getString(R.string.error_funasr_model_missing)
    ProviderId.QWEN3_ASR -> context.getString(R.string.error_qwen3_asr_model_missing)
    ProviderId.PARAKEET -> context.getString(R.string.error_parakeet_model_missing)
    ProviderId.GIGA_AM -> context.getString(R.string.error_giga_am_model_missing)
    ProviderId.FIRERED_ASR -> context.getString(R.string.error_firered_asr_model_missing)
    ProviderId.X_ASR -> context.getString(R.string.error_x_asr_model_missing)
    else -> null
}
