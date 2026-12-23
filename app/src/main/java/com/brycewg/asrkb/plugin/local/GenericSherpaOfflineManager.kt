// Generic sherpa-onnx offline recognizer manager and reflection config builder for local plugins.
package com.brycewg.asrkb.plugin.local

import android.content.res.AssetManager
import android.util.Log
import com.brycewg.asrkb.asr.BaseSherpaOfflineRecognizerManager
import com.brycewg.asrkb.asr.ReflectiveRecognizer
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ProviderHotword
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.sherpaCreateOfflineRecognizer
import com.brycewg.asrkb.asr.sherpaTrySetField
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

internal data class GenericFieldAssignment(
    val candidates: List<String>,
    val value: Any?
)

internal data class GenericOfflineConfig(
    val providerId: ProviderId,
    val pluginVersion: String,
    val variantId: String,
    val modelDir: String,
    val familyClassName: String,
    val modelConfigProperty: List<String>,
    val sampleRate: Int = 16000,
    val featureDim: Int = 80,
    val dither: Float = 0.0f,
    val familyAssignments: List<GenericFieldAssignment> = emptyList(),
    val modelAssignments: List<GenericFieldAssignment> = emptyList(),
    val recognizerAssignments: List<GenericFieldAssignment> = emptyList()
)

internal object GenericOfflineConfigBuilder {
    private const val TAG = "GenericOfflineConfigBuilder"

    fun build(
        providerId: ProviderId,
        pluginVersion: String,
        spec: LocalSherpaSpec,
        resolved: ResolvedLocalModel,
        params: LocalSherpaRuntimeParams,
        hookOverrides: LocalSherpaHookOverrides?,
        hotwords: List<ProviderHotword> = emptyList()
    ): GenericOfflineConfig? {
        val familyAssignments = ArrayList<GenericFieldAssignment>()
        val modelAssignments = ArrayList<GenericFieldAssignment>()
        val recognizerAssignments = ArrayList<GenericFieldAssignment>()

        modelAssignments += GenericFieldAssignment(listOf("tokens"), "")
        modelAssignments += GenericFieldAssignment(listOf("numThreads"), params.numThreads)
        modelAssignments += GenericFieldAssignment(listOf("provider"), "cpu")
        modelAssignments += GenericFieldAssignment(listOf("debug"), false)
        recognizerAssignments += GenericFieldAssignment(
            listOf("decodingMethod", "decoding_method"),
            "greedy_search"
        )
        recognizerAssignments += GenericFieldAssignment(
            listOf("maxActivePaths", "max_active_paths"),
            4
        )

        for (binding in spec.bindings) {
            val value = resolveBindingValue(binding, resolved, params.effectiveValues, hotwords) ?: continue
            if (binding.omitIfBlank && value is String && value.isBlank()) continue
            val targetList = when (binding.target) {
                com.brycewg.asrkb.asr.plugin.SherpaFieldTarget.FAMILY -> familyAssignments
                com.brycewg.asrkb.asr.plugin.SherpaFieldTarget.MODEL -> modelAssignments
                com.brycewg.asrkb.asr.plugin.SherpaFieldTarget.RECOGNIZER -> recognizerAssignments
            }
            targetList += GenericFieldAssignment(binding.fields, value)
        }

        for ((field, rawValue) in resolved.variant.extraSherpaFields) {
            modelAssignments += GenericFieldAssignment(
                listOf(field),
                LocalSherpaConfig.toPlainValue(rawValue)
            )
        }

        hookOverrides?.let { overrides ->
            overrides.family.forEach { (field, value) ->
                familyAssignments += GenericFieldAssignment(listOf(field), value)
            }
            overrides.model.forEach { (field, value) ->
                modelAssignments += GenericFieldAssignment(listOf(field), value)
            }
            overrides.recognizer.forEach { (field, value) ->
                recognizerAssignments += GenericFieldAssignment(listOf(field), value)
            }
        }

        return GenericOfflineConfig(
            providerId = providerId,
            pluginVersion = pluginVersion,
            variantId = resolved.variant.id,
            modelDir = resolved.modelDir.absolutePath,
            familyClassName = spec.familyConfigClass,
            modelConfigProperty = spec.modelConfigProperty,
            familyAssignments = familyAssignments,
            modelAssignments = modelAssignments,
            recognizerAssignments = recognizerAssignments
        )
    }

    private fun resolveBindingValue(
        binding: com.brycewg.asrkb.asr.plugin.LocalSherpaBinding,
        resolved: ResolvedLocalModel,
        effectiveConfig: Map<String, com.brycewg.asrkb.asr.provider.ConfigValue>,
        hotwords: List<ProviderHotword>
    ): Any? {
        val raw: Any? = when (val source = binding.source) {
            is com.brycewg.asrkb.asr.plugin.LocalSherpaBindingSource.File -> {
                val file = resolved.fileFor(source.slot)
                if (file == null) {
                    Log.w(TAG, "Binding references missing file slot '${source.slot}'")
                    return null
                }
                file.absolutePath
            }
            is com.brycewg.asrkb.asr.plugin.LocalSherpaBindingSource.Dir -> {
                val dir = resolved.resolveDir(source.relativePath, source.slot)
                if (dir == null) {
                    Log.w(TAG, "Binding references missing dir slot '${source.slot}'")
                    return null
                }
                dir.absolutePath
            }
            is com.brycewg.asrkb.asr.plugin.LocalSherpaBindingSource.Config -> {
                val value = effectiveConfig[source.key]
                if (value == null) {
                    Log.w(TAG, "Binding references missing config key '${source.key}'")
                    return null
                }
                LocalSherpaConfig.toPlainValue(value)
            }
            is com.brycewg.asrkb.asr.plugin.LocalSherpaBindingSource.Const -> {
                LocalSherpaConfig.toPlainValue(source.value)
            }
            is com.brycewg.asrkb.asr.plugin.LocalSherpaBindingSource.Hotwords -> {
                LocalSherpaHotwords.format(hotwords)
            }
        }
        return applyCast(raw, binding.cast)
    }

    private fun applyCast(
        raw: Any?,
        cast: com.brycewg.asrkb.asr.plugin.SherpaValueCast?
    ): Any? {
        if (cast == null) return raw
        return when (cast) {
            com.brycewg.asrkb.asr.plugin.SherpaValueCast.STRING -> when (raw) {
                null -> null
                is String -> raw
                is Number -> if (raw.toDouble() == raw.toLong().toDouble()) raw.toLong().toString() else raw.toString()
                else -> raw.toString()
            }
            com.brycewg.asrkb.asr.plugin.SherpaValueCast.INT -> when (raw) {
                is Int -> raw
                is Long -> raw.toInt()
                is Double -> raw.toInt()
                is Float -> raw.toInt()
                is String -> raw.trim().toDoubleOrNull()?.toInt()
                is Boolean -> if (raw) 1 else 0
                else -> null
            }
            com.brycewg.asrkb.asr.plugin.SherpaValueCast.FLOAT -> when (raw) {
                is Number -> raw.toFloat()
                is String -> raw.trim().toFloatOrNull()
                else -> null
            }
            com.brycewg.asrkb.asr.plugin.SherpaValueCast.BOOLEAN -> when (raw) {
                is Boolean -> raw
                is Number -> raw.toDouble() != 0.0
                is String -> when (raw.trim().lowercase()) {
                    "true", "1", "yes", "on" -> true
                    "false", "0", "no", "off", "" -> false
                    else -> null
                }
                else -> null
            }
        }
    }
}

internal class GenericSherpaOfflineManager(
    private val providerId: ProviderId
) : BaseSherpaOfflineRecognizerManager() {
    override val tag: String = "LocalSherpa[${providerId.value}]"

    @Volatile private var clsOfflineRecognizer: Class<*>? = null

    @Volatile private var clsOfflineRecognizerConfig: Class<*>? = null

    @Volatile private var clsOfflineModelConfig: Class<*>? = null

    @Volatile private var clsFeatureConfig: Class<*>? = null
    private val familyClassCache = ConcurrentHashMap<String, Class<*>>()

    override fun initClasses() {
        if (clsOfflineRecognizer == null) {
            clsOfflineRecognizer = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer")
            clsOfflineRecognizerConfig =
                Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizerConfig")
            clsOfflineModelConfig = Class.forName("com.k2fsa.sherpa.onnx.OfflineModelConfig")
            clsFeatureConfig = Class.forName("com.k2fsa.sherpa.onnx.FeatureConfig")
        }
    }

    override fun buildRecognizerConfig(config: Any): Any {
        config as GenericOfflineConfig
        initClasses()
        val familyClass = familyClassCache.getOrPut(config.familyClassName) {
            Class.forName(config.familyClassName)
        }
        val familyConfig = familyClass.getDeclaredConstructor().newInstance()
        applyAssignments(familyConfig, config.familyAssignments)

        val modelConfig = clsOfflineModelConfig!!.getDeclaredConstructor().newInstance()
        applyAssignments(modelConfig, config.modelAssignments)
        var mounted = false
        for (property in config.modelConfigProperty) {
            if (trySetFieldCompat(modelConfig, property, familyConfig)) {
                mounted = true
                break
            }
        }
        if (!mounted) {
            throw IllegalStateException(
                "Failed to mount ${config.familyClassName} onto OfflineModelConfig"
            )
        }

        val featureConfig = clsFeatureConfig!!.getDeclaredConstructor().newInstance()
        trySetFieldCompat(featureConfig, "sampleRate", config.sampleRate)
        trySetFieldCompat(featureConfig, "featureDim", config.featureDim)
        trySetFieldCompat(featureConfig, "dither", config.dither)

        val recognizerConfig = clsOfflineRecognizerConfig!!.getDeclaredConstructor().newInstance()
        applyAssignments(recognizerConfig, config.recognizerAssignments)
        if (!trySetFieldCompat(recognizerConfig, "featConfig", featureConfig)) {
            if (!trySetFieldCompat(recognizerConfig, "feat_config", featureConfig)) {
                throw IllegalStateException("Failed to set recognizer featConfig")
            }
        }
        if (!trySetFieldCompat(recognizerConfig, "modelConfig", modelConfig)) {
            if (!trySetFieldCompat(recognizerConfig, "model_config", modelConfig)) {
                throw IllegalStateException("Failed to set recognizer modelConfig")
            }
        }
        return recognizerConfig
    }

    override fun createRecognizer(assetManager: AssetManager?, recognizerConfig: Any): Any = sherpaCreateOfflineRecognizer(
        tag = tag,
        recognizerClass = clsOfflineRecognizer!!,
        recognizerConfigClass = clsOfflineRecognizerConfig!!,
        assetManager = assetManager,
        recognizerConfig = recognizerConfig
    )

    override fun offlineRecognizerClass(): Class<*> = clsOfflineRecognizer!!

    private fun applyAssignments(target: Any, assignments: List<GenericFieldAssignment>) {
        for (assignment in assignments) {
            var applied = false
            for (candidate in assignment.candidates) {
                if (trySetFieldCompat(target, candidate, assignment.value)) {
                    applied = true
                    break
                }
            }
            if (!applied) {
                Log.w(tag, "No compatible field/setter for ${assignment.candidates} on ${target.javaClass.simpleName}")
            }
        }
    }

    private fun trySetFieldCompat(target: Any, name: String, rawValue: Any?): Boolean {
        val adapted = adaptValue(target.javaClass, name, rawValue)
        return sherpaTrySetField(tag, target, name, adapted)
    }

    private fun adaptValue(cls: Class<*>, name: String, value: Any?): Any? {
        if (value == null) return null
        val targetType: Class<*>? = try {
            cls.getDeclaredField(name).type
        } catch (_: Throwable) {
            val setterName = "set" + name.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase() else it.toString()
            }
            cls.methods.firstOrNull { it.name == setterName && it.parameterCount == 1 }
                ?.parameterTypes?.get(0)
        }
        if (targetType == null) return value
        val boxed = boxType(targetType)
        return when {
            boxed.isInstance(value) -> value
            boxed == java.lang.Float::class.java && value is Number -> value.toFloat()
            boxed == java.lang.Double::class.java && value is Number -> value.toDouble()
            boxed == java.lang.Integer::class.java && value is Number -> value.toInt()
            boxed == java.lang.Long::class.java && value is Number -> value.toLong()
            boxed == java.lang.Short::class.java && value is Number -> value.toShort()
            boxed == java.lang.Byte::class.java && value is Number -> value.toByte()
            boxed == java.lang.Boolean::class.java && value is Number -> value.toDouble() != 0.0
            boxed == java.lang.String::class.java -> value.toString()
            else -> value
        }
    }

    private fun boxType(type: Class<*>): Class<*> = when (type) {
        Boolean::class.javaPrimitiveType -> java.lang.Boolean::class.java
        Byte::class.javaPrimitiveType -> java.lang.Byte::class.java
        Char::class.javaPrimitiveType -> java.lang.Character::class.java
        Double::class.javaPrimitiveType -> java.lang.Double::class.java
        Float::class.javaPrimitiveType -> java.lang.Float::class.java
        Int::class.javaPrimitiveType -> java.lang.Integer::class.java
        Long::class.javaPrimitiveType -> java.lang.Long::class.java
        Short::class.javaPrimitiveType -> java.lang.Short::class.java
        else -> type
    }

    suspend fun decodeOffline(
        config: GenericOfflineConfig,
        samples: FloatArray,
        sampleRate: Int,
        keepAliveMs: Long,
        alwaysKeep: Boolean,
        onLoadStart: (() -> Unit)? = null,
        onLoadDone: (() -> Unit)? = null
    ): String? = mutex.withLock {
        try {
            val recognizer: ReflectiveRecognizer = ensurePreparedLocked(
                assetManager = null,
                config = config,
                onLoadStart = onLoadStart,
                onLoadDone = onLoadDone
            ) ?: return@withLock null
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, sampleRate)
                val text = recognizer.decode(stream)
                scheduleAutoUnload(keepAliveMs, alwaysKeep)
                text
            } finally {
                stream.release()
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Log.e(tag, "Failed to decode offline: ${t.message}", t)
            null
        }
    }

    suspend fun prepare(
        config: GenericOfflineConfig,
        keepAliveMs: Long,
        alwaysKeep: Boolean,
        onLoadStart: (() -> Unit)? = null,
        onLoadDone: (() -> Unit)? = null
    ): Boolean = mutex.withLock {
        try {
            val ok = ensurePreparedLocked(
                assetManager = null,
                config = config,
                onLoadStart = onLoadStart,
                onLoadDone = onLoadDone
            ) != null
            if (!ok) return@withLock false
            scheduleAutoUnload(keepAliveMs, alwaysKeep)
            true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Log.e(tag, "Failed to prepare recognizer: ${t.message}", t)
            false
        }
    }
}

internal object GenericSherpaOfflineManagerRegistry {
    private val managers = ConcurrentHashMap<ProviderId, GenericSherpaOfflineManager>()

    fun managerFor(providerId: ProviderId): GenericSherpaOfflineManager = managers.computeIfAbsent(providerId) { GenericSherpaOfflineManager(it) }

    fun unload(providerId: ProviderId) {
        managers[providerId]?.unload()
    }

    fun unloadAll() {
        managers.values.forEach { it.unload() }
    }

    fun isPrepared(providerId: ProviderId): Boolean = managers[providerId]?.isPrepared() == true

    fun isPreparing(providerId: ProviderId): Boolean = managers[providerId]?.isPreparing() == true
}
