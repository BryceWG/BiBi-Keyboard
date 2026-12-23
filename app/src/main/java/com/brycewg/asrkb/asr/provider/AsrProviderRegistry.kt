// Unified ASR provider registry with legacy alias lookup and JS override baselines.
package com.brycewg.asrkb.asr.provider

import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorCapability
import com.brycewg.asrkb.asr.AsrVendorRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object AsrProviderRegistry {
    private val lock = Any()
    private val effectiveProviders = LinkedHashMap<ProviderId, AsrProvider>()
    private val jsBuiltinBaselines = LinkedHashMap<ProviderId, AsrProvider>()
    private val aliasOwners = HashMap<String, ProviderId>()
    private var pluginCatalogInitializing = false
    private var revisionCounter = 0L
    private val _revision = MutableStateFlow(0L)

    /** Monotonic mutation counter for UI observers; only metadata changes bump it. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    init {
        builtInProviders().forEach { registerInternal(it) }
    }

    val all: List<AsrProvider>
        get() = synchronized(lock) {
            effectiveProviders.values.sortedBy { it.descriptor.pickerOrder }
        }

    val descriptors: List<ProviderDescriptor>
        get() = all.map { it.descriptor }

    fun findById(id: ProviderId): AsrProvider? = synchronized(lock) {
        effectiveProviders[id]
    }

    /** True while the cached JS plugin metadata catalog is being loaded into the registry. */
    fun isPluginCatalogInitializing(): Boolean = synchronized(lock) { pluginCatalogInitializing }

    internal fun setPluginCatalogInitializing(initializing: Boolean) {
        synchronized(lock) {
            if (pluginCatalogInitializing == initializing) return
            pluginCatalogInitializing = initializing
            bumpRevisionLocked()
        }
    }

    fun descriptorFor(id: ProviderId): ProviderDescriptor? = findById(id)?.descriptor

    fun providerIdForLegacyId(rawId: String?): ProviderId? {
        val normalized = LegacyVendorIdMapper.normalize(rawId) ?: return null
        return synchronized(lock) {
            aliasOwners[normalized] ?: LegacyVendorIdMapper.findProviderId(rawId)
        }
    }

    fun builtinBaselineFor(id: ProviderId): AsrProvider? = synchronized(lock) {
        jsBuiltinBaselines[id]
    }

    fun hasBuiltinBaseline(id: ProviderId): Boolean = builtinBaselineFor(id) != null

    fun restoreBuiltinBaseline(id: ProviderId): Boolean = synchronized(lock) {
        val baseline = jsBuiltinBaselines[id] ?: return false
        if (effectiveProviders[id] !== baseline) {
            effectiveProviders[id] = baseline
            rebuildAliasOwnersLocked()
            bumpRevisionLocked()
        }
        true
    }

    fun unregisterUserProvider(id: ProviderId): Boolean = synchronized(lock) {
        val current = effectiveProviders[id] ?: return false
        if (current.descriptor.source != ProviderSource.JS_USER) return false
        val baseline = jsBuiltinBaselines[id]
        if (baseline != null) {
            effectiveProviders[id] = baseline
        } else {
            effectiveProviders.remove(id)
        }
        rebuildAliasOwnersLocked()
        bumpRevisionLocked()
        true
    }

    fun register(provider: AsrProvider) {
        synchronized(lock) { registerInternal(provider) }
    }

    private fun registerInternal(provider: AsrProvider) {
        val descriptor = provider.descriptor
        validateDescriptor(descriptor)
        validateAliasOwnershipLocked(descriptor)
        when (descriptor.source) {
            ProviderSource.NATIVE_BUILTIN,
            ProviderSource.LEGACY_ONLINE -> {
                require(descriptor.id !in effectiveProviders && descriptor.id !in jsBuiltinBaselines) {
                    "Provider id ${descriptor.id} is already registered"
                }
                effectiveProviders[descriptor.id] = provider
            }
            ProviderSource.JS_BUILTIN -> {
                val existing = effectiveProviders[descriptor.id]
                require(existing == null || existing.descriptor.source != ProviderSource.NATIVE_BUILTIN) {
                    "Provider id ${descriptor.id} is reserved by native built-in provider"
                }
                jsBuiltinBaselines[descriptor.id] = provider
                if (existing == null || existing.descriptor.source != ProviderSource.JS_USER) {
                    effectiveProviders[descriptor.id] = provider
                }
            }
            ProviderSource.JS_USER -> {
                val existing = effectiveProviders[descriptor.id]
                require(
                    existing == null ||
                        existing.descriptor.source == ProviderSource.JS_BUILTIN ||
                        existing.descriptor.source == ProviderSource.JS_USER
                ) {
                    "Provider id ${descriptor.id} requires a JS builtin baseline before a user override"
                }
                if (existing?.descriptor?.source == ProviderSource.JS_BUILTIN && descriptor.id !in jsBuiltinBaselines) {
                    jsBuiltinBaselines[descriptor.id] = existing
                }
                effectiveProviders[descriptor.id] = provider
            }
        }
        rebuildAliasOwnersLocked()
        bumpRevisionLocked()
    }

    private fun bumpRevisionLocked() {
        revisionCounter += 1
        _revision.value = revisionCounter
    }

    private fun validateDescriptor(descriptor: ProviderDescriptor) {
        require(descriptor.displayName.hasContent) {
            "Provider ${descriptor.id} requires display text"
        }
        require(descriptor.version.isNotBlank()) {
            "Provider ${descriptor.id} requires a version"
        }
        require(descriptor.id.value !in descriptor.legacyIds) {
            "Provider ${descriptor.id} lists its canonical id as a legacy id"
        }
    }

    private fun validateAliasOwnershipLocked(descriptor: ProviderDescriptor) {
        val aliases = buildSet {
            LegacyVendorIdMapper.normalize(descriptor.id.value)?.let { add(it) }
            descriptor.legacyIds.forEach { legacyId ->
                LegacyVendorIdMapper.normalize(legacyId)?.let { add(it) }
            }
        }
        aliases.forEach { alias ->
            val owner = aliasOwners[alias]
            require(owner == null || owner == descriptor.id) {
                "Provider alias '$alias' is already owned by $owner"
            }
            val historicalOwner = LegacyVendorIdMapper.findProviderId(alias)
            require(historicalOwner == null || historicalOwner == descriptor.id) {
                "Provider alias '$alias' is historically owned by $historicalOwner"
            }
        }
    }

    private fun rebuildAliasOwnersLocked() {
        aliasOwners.clear()
        fun addAliases(descriptor: ProviderDescriptor) {
            registerAliasLocked(descriptor.id.value, descriptor.id)
            descriptor.legacyIds.forEach { registerAliasLocked(it, descriptor.id) }
        }
        effectiveProviders.values.forEach { addAliases(it.descriptor) }
        jsBuiltinBaselines.values.forEach { addAliases(it.descriptor) }
    }

    private fun registerAliasLocked(rawAlias: String, owner: ProviderId) {
        val normalized = LegacyVendorIdMapper.normalize(rawAlias) ?: return
        val existing = aliasOwners[normalized]
        require(existing == null || existing == owner) {
            "Provider alias '$rawAlias' is owned by both $existing and $owner"
        }
        aliasOwners[normalized] = owner
    }

    private fun builtInProviders(): List<AsrProvider> = buildList {
        val localPluginVendors = setOf(
            AsrVendor.SenseVoice,
            AsrVendor.FunAsrNano,
            AsrVendor.Qwen3Asr,
            AsrVendor.Parakeet,
            AsrVendor.GigaAm,
            AsrVendor.FireRedAsr,
            AsrVendor.XAsr
        )
        val jsBaselineVendors = setOf(
            AsrVendor.Zhipu,
            AsrVendor.OpenRouter,
            AsrVendor.Cohere,
            AsrVendor.DeepSeek,
            AsrVendor.MiMo,
            // SiliconFlow paid runs from the bundled JS baseline; the free service stays native.
            AsrVendor.SiliconFlow,
            AsrVendor.Soniox,
            AsrVendor.ElevenLabs,
            AsrVendor.OpenAI,
            AsrVendor.StepAudio,
            AsrVendor.Gemini,
            AsrVendor.Tencent,
            AsrVendor.DashScope,
            AsrVendor.Volc
        )
        AsrVendorRegistry.descriptors.forEach { legacy ->
            // These vendors run from bundled JS baselines; never silently fall back to legacy.
            if (legacy.vendor in jsBaselineVendors) return@forEach
            // Local models are registered from bundled local_sherpa plugin manifests.
            if (legacy.vendor in localPluginVendors) return@forEach
            if (AsrVendorCapability.LocalRecognition in legacy.capabilities) {
                add(NativeProvider.fromLegacyDescriptor(legacy))
            } else {
                add(LegacyOnlineProviderAdapter.fromLegacyDescriptor(legacy))
            }
        }
        add(NativeProvider.siliconFlowFree())
    }
}

/** Normalizes known provider aliases to their canonical ProviderId while preserving unknown raw IDs. */
internal fun normalizeKnownProviderId(rawId: String): String = AsrProviderRegistry.providerIdForLegacyId(rawId)?.value ?: rawId
