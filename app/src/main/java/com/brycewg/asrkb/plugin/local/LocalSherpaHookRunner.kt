// Optional QuickJS hooks for local_sherpa plugins; declarative plugins never start QuickJS.
package com.brycewg.asrkb.plugin.local

import android.util.Log
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_EXPORT_LOAD_SNIPPET
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_LOAD_FILENAME
import com.brycewg.asrkb.asr.plugin.PluginScriptSnapshot
import com.brycewg.asrkb.asr.plugin.asrPluginModuleLoader
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.plugin.core.QuickJsRuntimeManager
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val TAG = "LocalSherpaHook"
private const val HOOK_EVALUATION_TIMEOUT_MILLIS = 500L
private const val HOOK_MEMORY_LIMIT_BYTES = 64L * 1024L * 1024L
private const val POST_PROCESS_HOOK = "postProcessText"
private const val BUILD_CONFIG_HOOK = "buildSherpaConfig"
private val STRICT_JSON = Json { isLenient = false }

internal data class LocalSherpaHookOverrides(
    val family: Map<String, Any?> = emptyMap(),
    val model: Map<String, Any?> = emptyMap(),
    val recognizer: Map<String, Any?> = emptyMap()
) {
    val isEmpty: Boolean
        get() = family.isEmpty() && model.isEmpty() && recognizer.isEmpty()
}

internal class LocalSherpaHookRunner(
    private val providerId: ProviderId,
    private val pluginVersion: String,
    private val snapshotLoader: suspend () -> PluginScriptSnapshot
) {
    private val sourceCache = AtomicReference<String?>(null)
    private val sourceMutex = Mutex()

    suspend fun postProcessText(
        text: String,
        variantId: String,
        config: Map<String, Any?>
    ): String? {
        val source = scriptSourceWithHook(POST_PROCESS_HOOK) ?: return null
        val argsJson = buildJsonObject {
            put("text", text)
            put(
                "ctx",
                buildJsonObject {
                    put("variantId", variantId)
                    put("config", config.toJsonElement())
                }
            )
        }.toString()
        val result = runHook(
            scriptSource = source,
            hookName = POST_PROCESS_HOOK,
            argsJson = argsJson,
            invokeExpression = "__result = __hook(__args.text, __args.ctx);"
        ) ?: return null
        return (result as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    suspend fun buildSherpaConfig(
        variantId: String,
        modelDir: String,
        files: Map<String, String>,
        config: Map<String, Any?>
    ): LocalSherpaHookOverrides? {
        val source = scriptSourceWithHook(BUILD_CONFIG_HOOK) ?: return null
        val argsJson = buildJsonObject {
            put("variantId", variantId)
            put("modelDir", modelDir)
            put(
                "files",
                buildJsonObject {
                    files.forEach { (key, value) -> put(key, value) }
                }
            )
            put("config", config.toJsonElement())
        }.toString()
        val result = runHook(
            scriptSource = source,
            hookName = BUILD_CONFIG_HOOK,
            argsJson = argsJson,
            invokeExpression = "__result = __hook(__args);"
        ) ?: return null
        val obj = result as? JsonObject ?: return null
        return LocalSherpaHookOverrides(
            family = obj["family"].toPrimitiveMap(),
            model = obj["model"].toPrimitiveMap(),
            recognizer = obj["recognizer"].toPrimitiveMap()
        )
    }

    private suspend fun scriptSourceWithHook(hookName: String): String? {
        val source = scriptSource() ?: return null
        return if (source.contains(hookName)) source else null
    }

    private suspend fun scriptSource(): String? {
        sourceCache.get()?.let { return it }
        return sourceMutex.withLock {
            sourceCache.get()?.let { return@withLock it }
            try {
                val snapshot = snapshotLoader()
                val source = snapshot.scriptSource
                sourceCache.set(source)
                source
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to load plugin script for hooks ($providerId)", t)
                null
            }
        }
    }

    private suspend fun runHook(
        scriptSource: String,
        hookName: String,
        argsJson: String,
        invokeExpression: String
    ): JsonElement? {
        val code = buildHookCode(scriptSource, hookName, argsJson, invokeExpression)
        return try {
            val runtimeManager = QuickJsRuntimeManager(
                evaluationTimeoutMillis = HOOK_EVALUATION_TIMEOUT_MILLIS,
                memoryLimitBytes = HOOK_MEMORY_LIMIT_BYTES,
                createModuleLoader = { asrPluginModuleLoader(scriptSource) }
            )
            val envelopeJson = runtimeManager.withSession(
                providerId = providerId.value,
                pluginVersion = pluginVersion
            ) {
                evaluate<String>(
                    code = code,
                    filename = ASR_PLUGIN_LOAD_FILENAME,
                    asModule = false
                )
            }
            parseHookEnvelope(envelopeJson, hookName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: QuickJsInterruptedException) {
            Log.w(TAG, "Local plugin hook '$hookName' timed out ($providerId)")
            null
        } catch (e: QuickJsException) {
            Log.w(TAG, "Local plugin hook '$hookName' failed ($providerId): ${e.message?.lineSequence()?.firstOrNull()}")
            null
        } catch (t: Throwable) {
            Log.w(TAG, "Local plugin hook '$hookName' failed ($providerId)", t)
            null
        }
    }

    private fun buildHookCode(
        scriptSource: String,
        hookName: String,
        argsJson: String,
        invokeExpression: String
    ): String {
        val hookLiteral = JsonPrimitive(hookName).toString()
        val argsLiteral = JsonPrimitive(argsJson).toString()
        return """
            await (async () => {
                $ASR_PLUGIN_EXPORT_LOAD_SNIPPET
                const __exported = __bibiExported;
                if (__exported === null || (typeof __exported !== "object" && typeof __exported !== "function")) {
                    return JSON.stringify({ ok: false, code: "INVALID_EXPORT" });
                }
                let __hook;
                try {
                    __hook = __exported[$hookLiteral];
                } catch (_) {
                    return JSON.stringify({ ok: false, code: "INVALID_HOOK" });
                }
                if (typeof __hook !== "function") {
                    return JSON.stringify({ ok: false, code: "NO_HOOK" });
                }
                const __args = JSON.parse($argsLiteral);
                let __result;
                try {
                    $invokeExpression
                } catch (__error) {
                    return JSON.stringify({ ok: false, code: "HOOK_FAILED" });
                }
                let __encoded;
                try {
                    __encoded = JSON.stringify(__result === undefined ? null : __result);
                } catch (_) {
                    return JSON.stringify({ ok: false, code: "INVALID_RESULT" });
                }
                return "{\"ok\":true,\"value\":" + __encoded + "}";
            })()
        """.trimIndent()
    }

    private fun parseHookEnvelope(rawJson: String, hookName: String): JsonElement? {
        val envelope = try {
            STRICT_JSON.parseToJsonElement(rawJson) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: run {
            Log.w(TAG, "Hook '$hookName' returned an invalid envelope ($providerId)")
            return null
        }
        val ok = (envelope["ok"] as? JsonPrimitive)?.content == "true"
        if (!ok) {
            val code = (envelope["code"] as? JsonPrimitive)?.content ?: "UNKNOWN"
            Log.w(TAG, "Hook '$hookName' returned $code ($providerId)")
            return null
        }
        return envelope["value"]
    }

    private fun Map<String, Any?>.toJsonElement(): JsonElement = buildJsonObject {
        forEach { (key, value) ->
            when (value) {
                null -> put(key, JsonNull)
                is String -> put(key, JsonPrimitive(value))
                is Boolean -> put(key, JsonPrimitive(value))
                is Int -> put(key, JsonPrimitive(value))
                is Long -> put(key, JsonPrimitive(value))
                is Float -> put(key, JsonPrimitive(value))
                is Double -> put(key, JsonPrimitive(value))
                is List<*> -> put(
                    key,
                    kotlinx.serialization.json.JsonArray(
                        value.mapNotNull { item ->
                            when (item) {
                                is String -> JsonPrimitive(item)
                                is Boolean -> JsonPrimitive(item)
                                is Int -> JsonPrimitive(item)
                                is Long -> JsonPrimitive(item)
                                is Double -> JsonPrimitive(item)
                                else -> null
                            }
                        }
                    )
                )
                else -> put(key, JsonPrimitive(value.toString()))
            }
        }
    }

    private fun JsonElement?.toPrimitiveMap(): Map<String, Any?> {
        val obj = this as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((key, element) in obj) {
                val primitive = element as? JsonPrimitive ?: continue
                val converted: Any? = when {
                    primitive.isString -> primitive.content
                    primitive.content == "true" -> true
                    primitive.content == "false" -> false
                    else -> {
                        val content = primitive.content
                        val asLong = content.toLongOrNull()
                        if (asLong != null) {
                            if (asLong in Int.MIN_VALUE..Int.MAX_VALUE) asLong.toInt() else asLong
                        } else {
                            content.toDoubleOrNull()?.takeIf { it.isFinite() }
                        }
                    }
                }
                if (converted != null) put(key, converted)
            }
        }
    }
}
