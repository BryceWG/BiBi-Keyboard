// Runtime reflection probe for the sherpa-onnx families bundled in the current APK.
package com.brycewg.asrkb.plugin.local

import com.brycewg.asrkb.asr.plugin.LocalSherpaEngine
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.sherpaIsClassAvailable
import java.util.concurrent.ConcurrentHashMap

internal object SherpaCapabilityProbe {
    private const val TAG = "SherpaCapabilityProbe"
    private const val OFFLINE_RECOGNIZER = "com.k2fsa.sherpa.onnx.OfflineRecognizer"
    private const val OFFLINE_RECOGNIZER_CONFIG = "com.k2fsa.sherpa.onnx.OfflineRecognizerConfig"
    private const val OFFLINE_MODEL_CONFIG = "com.k2fsa.sherpa.onnx.OfflineModelConfig"
    private const val ONLINE_RECOGNIZER = "com.k2fsa.sherpa.onnx.OnlineRecognizer"
    private const val ONLINE_RECOGNIZER_CONFIG = "com.k2fsa.sherpa.onnx.OnlineRecognizerConfig"
    private const val ONLINE_MODEL_CONFIG = "com.k2fsa.sherpa.onnx.OnlineModelConfig"
    private const val ONLINE_TRANSDUCER_MODEL_CONFIG = "com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig"
    private const val FEATURE_CONFIG = "com.k2fsa.sherpa.onnx.FeatureConfig"

    private val classAvailabilityCache = ConcurrentHashMap<String, Boolean>()
    private val propertyAvailabilityCache = ConcurrentHashMap<String, Boolean>()

    fun isOfflineRecognizerAvailable(): Boolean = isClassAvailable(
        OFFLINE_RECOGNIZER,
        OFFLINE_RECOGNIZER_CONFIG,
        OFFLINE_MODEL_CONFIG,
        FEATURE_CONFIG
    )

    fun isOnlineRecognizerAvailable(): Boolean = isClassAvailable(
        ONLINE_RECOGNIZER,
        ONLINE_RECOGNIZER_CONFIG,
        ONLINE_MODEL_CONFIG,
        ONLINE_TRANSDUCER_MODEL_CONFIG,
        FEATURE_CONFIG
    )

    fun isFamilySupported(spec: LocalSherpaSpec): Boolean = when (spec.engine) {
        LocalSherpaEngine.X_ASR_STREAMING -> isOnlineRecognizerAvailable()
        LocalSherpaEngine.OFFLINE_SHERPA -> isOfflineFamilySupported(spec)
    }

    fun isSherpaClassAvailable(className: String): Boolean {
        if (className.isBlank()) return false
        return isClassAvailable(className)
    }

    private fun isOfflineFamilySupported(spec: LocalSherpaSpec): Boolean {
        if (!isOfflineRecognizerAvailable()) return false
        if (!isClassAvailable(spec.familyConfigClass)) return false
        val familyClass = loadClass(spec.familyConfigClass) ?: return false
        if (!hasNoArgConstructor(familyClass)) return false
        val modelConfigClass = loadClass(OFFLINE_MODEL_CONFIG) ?: return false
        return spec.modelConfigProperty.any { prop ->
            hasFieldOrSetter(modelConfigClass, prop)
        }
    }

    private fun isClassAvailable(vararg classNames: String): Boolean = classNames.all { className ->
        classAvailabilityCache.getOrPut(className) {
            sherpaIsClassAvailable(TAG, className)
        }
    }

    private fun loadClass(className: String): Class<*>? = try {
        Class.forName(className)
    } catch (_: Throwable) {
        null
    }

    private fun hasNoArgConstructor(cls: Class<*>): Boolean = try {
        cls.getDeclaredConstructor()
        true
    } catch (_: Throwable) {
        false
    }

    private fun hasFieldOrSetter(cls: Class<*>, property: String): Boolean {
        val key = "${cls.name}#$property"
        return propertyAvailabilityCache.getOrPut(key) {
            val hasField = try {
                cls.getDeclaredField(property)
                true
            } catch (_: Throwable) {
                false
            }
            if (hasField) {
                true
            } else {
                val setterName = "set" + property.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase() else it.toString()
                }
                cls.methods.any { method ->
                    method.name == setterName && method.parameterCount == 1
                }
            }
        }
    }
}
