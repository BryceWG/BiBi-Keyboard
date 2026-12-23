// Extension points for enriching ProviderSessionContext without coupling core providers to Pro logic.
package com.brycewg.asrkb.asr.provider

import android.content.Context
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.CopyOnWriteArrayList

internal fun interface ProviderSessionContextContributor {
    fun enrich(
        providerId: ProviderId,
        context: Context,
        modelOverride: String?,
        base: ProviderSessionContext
    ): ProviderSessionContext
}

internal object ProviderSessionContextContributors {
    private val contributors = CopyOnWriteArrayList<ProviderSessionContextContributor>()

    fun register(contributor: ProviderSessionContextContributor) {
        contributors.addIfAbsent(contributor)
    }

    fun unregister(contributor: ProviderSessionContextContributor) {
        contributors.remove(contributor)
    }

    fun enrich(
        providerId: ProviderId,
        context: Context,
        modelOverride: String?,
        base: ProviderSessionContext
    ): ProviderSessionContext {
        var current = base
        for (contributor in contributors) {
            current = runCatching {
                contributor.enrich(providerId, context, modelOverride, current)
            }.getOrElse { error ->
                DebugLogManager.logWarning(
                    context,
                    "asr",
                    "provider_session_context_enrich_failed",
                    error,
                    mapOf("providerId" to providerId.value)
                )
                current
            }
        }
        return current
    }
}
