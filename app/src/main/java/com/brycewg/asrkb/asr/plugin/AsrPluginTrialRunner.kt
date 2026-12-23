// Isolated in-memory trial runner for validated batch-only ASR plugin candidates.
package com.brycewg.asrkb.asr.plugin

import android.content.Context
import android.util.Log
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrTimeoutCalculator
import com.brycewg.asrkb.asr.plugin.bridge.PluginHostLogLevel
import com.brycewg.asrkb.asr.plugin.bridge.PluginHostLogSink
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpLogEntry
import com.brycewg.asrkb.asr.plugin.bridge.PluginHttpLogSink
import com.brycewg.asrkb.asr.plugin.bridge.defaultPluginHttpClient
import com.brycewg.asrkb.asr.plugin.provider.toJsProviderDescriptor
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderSessionContext
import com.brycewg.asrkb.asr.provider.ProviderSessionContextContributors
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.supportsBatchOnlyJsExecution
import com.brycewg.asrkb.plugin.core.AudioHandle
import com.brycewg.asrkb.plugin.core.PluginCacheScope
import com.brycewg.asrkb.plugin.core.PluginSecretsScope
import com.brycewg.asrkb.plugin.core.PluginSessionConnectionTracker
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AsrPluginTrial"
private const val RESPONSE_PREVIEW_MAX_CHARS = 1024
private const val HOST_LOG_MAX_CHARS = 4096
private const val PATH_MAX_CHARS = 2048
private const val REDACTED_VALUE = "***"
private val SAFE_ERROR_CODE_REGEX = Regex("^[A-Z][A-Z0-9_]{0,63}$")
private val SAFE_FAILURE_TYPE_REGEX = Regex("^[A-Za-z0-9_$]{1,80}$")

internal enum class AsrPluginTrialLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

internal sealed interface AsrPluginTrialDebugEvent {
    val elapsedMs: Long

    data class HostLog(
        override val elapsedMs: Long,
        val level: AsrPluginTrialLogLevel,
        val message: String
    ) : AsrPluginTrialDebugEvent

    data class Http(
        override val elapsedMs: Long,
        val requestId: String,
        val method: String,
        val host: String,
        val path: String,
        val status: Int,
        val durationMs: Long,
        val canceled: Boolean,
        val failureType: String?,
        val responsePreview: String?,
        val responsePreviewTruncated: Boolean,
        val responsePreviewRedacted: Boolean
    ) : AsrPluginTrialDebugEvent
}

internal sealed interface AsrPluginTrialResult {
    data class Success(
        val text: String,
        val elapsedMs: Long
    ) : AsrPluginTrialResult

    data class Error(
        val message: String,
        val code: String? = null,
        val elapsedMs: Long
    ) : AsrPluginTrialResult
}

internal data class AsrPluginTrialConfigGuard(
    val stripsSavedCredentials: Boolean,
    val sensitiveCredentialKeys: Set<String>
) {
    fun sanitize(configValues: Map<String, ConfigValue>): Map<String, ConfigValue> {
        if (!stripsSavedCredentials || configValues.isEmpty()) return configValues
        return configValues.filterKeys { it !in sensitiveCredentialKeys }
    }
}

internal fun resolveAsrPluginTrialConfigGuard(
    candidateManifest: AsrPluginManifest,
    installedManifest: AsrPluginManifest?
): AsrPluginTrialConfigGuard {
    val installedKeys = installedManifest?.sensitiveCredentialFieldKeys().orEmpty()
    val candidateKeys = candidateManifest.sensitiveCredentialFieldKeys()
    val downgradedCredential = installedManifest != null &&
        installedManifest.configSchema.any { installedField ->
            installedField.isCredentialField() &&
                candidateManifest.configSchema.any { candidateField ->
                    candidateField.key == installedField.key && !candidateField.isCredentialField()
                }
        }
    val addedDomain = installedManifest != null &&
        candidateManifest.allowedDomains.any { it !in installedManifest.allowedDomains }
    val newlyAllowsEndpoint = installedManifest != null &&
        !installedManifest.allowUserConfiguredEndpointHost &&
        candidateManifest.allowUserConfiguredEndpointHost
    return AsrPluginTrialConfigGuard(
        stripsSavedCredentials = installedManifest != null &&
            (downgradedCredential || addedDomain || newlyAllowsEndpoint),
        sensitiveCredentialKeys = installedKeys + candidateKeys
    )
}

internal fun AsrPluginManifest.sensitiveCredentialFieldKeys(): Set<String> = configSchema
    .asSequence()
    .filter { it.isCredentialField() }
    .map { it.key }
    .toSet()

private fun ConfigFieldSpec.isCredentialField(): Boolean = type == ConfigFieldType.SECRET ||
    type == ConfigFieldType.SECRET_LIST ||
    role == ConfigFieldRole.CREDENTIAL

/**
 * Runs one validated plugin candidate against one fixed config snapshot and one 16 kHz mono PCM16
 * buffer without installing it or touching persisted provider/history/usage/API-log state.
 *
 * The PCM byte array is copied before dispatch so the caller may reuse its recording buffer once
 * this call has been entered. A fresh QuickJS execution session, audio registry, cache/secret
 * scopes, connection tracker, and in-memory debug sinks are created for this call only. Debug
 * events are delivered serially on a background thread and stop after the session closes.
 * Cancellation is propagated and terminal cleanup (connections, QuickJS runtime, audio session)
 * runs in [NonCancellable].
 */
internal object AsrPluginTrialRunner {
    suspend fun run(
        context: Context,
        candidate: PluginInstallCandidate,
        configValues: Map<String, ConfigValue>,
        pcm16kMono: ByteArray,
        installedManifest: AsrPluginManifest? = null,
        onDebugEvent: (AsrPluginTrialDebugEvent) -> Unit = {}
    ): AsrPluginTrialResult {
        val appContext = context.applicationContext ?: context
        val manifest = candidate.manifest
        val scriptSource = candidate.scriptSource
        val version = candidate.version
        val scriptSha256 = candidate.scriptSha256
        val fixedConfigValues = configValues.mapValues { (_, value) ->
            if (value is ConfigValue.StringListValue) {
                ConfigValue.StringListValue(value.value.toList())
            } else {
                value
            }
        }
        val pcmSnapshot = pcm16kMono.copyOf()
        val startedNanos = System.nanoTime()
        val timeoutMs = AsrTimeoutCalculator.calculateTimeoutMs(pcmAudioDurationMs(pcmSnapshot))
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) {
                executeTrial(
                    appContext = appContext,
                    manifest = manifest,
                    installedManifest = installedManifest,
                    scriptSource = scriptSource,
                    version = version,
                    scriptSha256 = scriptSha256,
                    fixedConfigValues = fixedConfigValues,
                    pcm16kMono = pcmSnapshot,
                    onDebugEvent = onDebugEvent
                )
            } ?: hostErrorResult(appContext, "PLUGIN_TIMEOUT", startedNanos)
        }
    }

    private suspend fun executeTrial(
        appContext: Context,
        manifest: AsrPluginManifest,
        installedManifest: AsrPluginManifest?,
        scriptSource: String,
        version: String,
        scriptSha256: String,
        fixedConfigValues: Map<String, ConfigValue>,
        pcm16kMono: ByteArray,
        onDebugEvent: (AsrPluginTrialDebugEvent) -> Unit
    ): AsrPluginTrialResult {
        val startedNanos = System.nanoTime()
        currentCoroutineContext().ensureActive()

        if (pcm16kMono.isEmpty()) {
            return errorResult(
                message = appContext.getString(R.string.error_audio_empty),
                code = "EMPTY_AUDIO",
                startedNanos = startedNanos
            )
        }
        if (pcm16kMono.size % 2 != 0) {
            return errorResult(
                message = hostFailureMessage(appContext, "invalid_audio"),
                code = "INVALID_AUDIO",
                startedNanos = startedNanos
            )
        }
        if (manifest.runtime != AsrPluginRuntime.JS ||
            !manifest.toJsProviderDescriptor(ProviderSource.JS_USER).supportsBatchOnlyJsExecution
        ) {
            return errorResult(
                message = hostFailureMessage(appContext, "mode_not_supported"),
                code = "MODE_NOT_SUPPORTED",
                startedNanos = startedNanos
            )
        }

        val dispatcher = TrialEventDispatcher(startedNanos, onDebugEvent)
        val redactor = TrialSecretRedactor(
            schema = installedManifest?.configSchema.orEmpty() + manifest.configSchema,
            configValues = fixedConfigValues
        )
        val configGuard = resolveAsrPluginTrialConfigGuard(manifest, installedManifest)
        val executionConfigValues = configGuard.sanitize(fixedConfigValues)
        var audioSession: AsrPluginAudioSession? = null
        var executionSession: JsPluginExecutionSession? = null
        var audioHandle: AudioHandle? = null
        var connectionTracker: PluginSessionConnectionTracker? = null

        try {
            val sessionId = UUID.randomUUID().toString()
            val baseSession = ProviderSessionContext(
                sessionId = sessionId,
                appLocale = LocaleHelper.locale(appContext).toLanguageTag()
            )
            val enrichedSession = ProviderSessionContextContributors.enrich(
                providerId = manifest.id,
                context = appContext,
                modelOverride = null,
                base = baseSession
            )
            val sessionContext = buildAsrSessionContext(
                manifest = manifest,
                savedConfigValues = executionConfigValues,
                session = enrichedSession
            )
            val snapshot = PluginScriptSnapshot(
                providerId = manifest.id,
                source = ProviderSource.JS_USER,
                version = version,
                scriptRef = "trial",
                scriptSha256 = scriptSha256,
                scriptSource = scriptSource,
                manifest = manifest
            )
            val createdAudio = AsrPluginAudioSession(appContext, sessionId)
            audioSession = createdAudio
            val createdTracker = PluginSessionConnectionTracker()
            connectionTracker = createdTracker
            val environment = JsPluginHostEnvironment(
                cacheScope = PluginCacheScope(),
                secretsScope = PluginSecretsScope(),
                profileId = "trial",
                connectionTracker = createdTracker,
                baseClient = defaultPluginHttpClient(),
                logSource = "plugin_test",
                httpLogSink = TrialHttpLogSink(redactor, dispatcher),
                hostLogSink = TrialHostLogSink(redactor, dispatcher)
            )
            val createdExecution = JsPluginExecutionSession(
                snapshot = snapshot,
                sessionContext = sessionContext,
                savedConfigValues = executionConfigValues,
                audioSession = createdAudio,
                environment = environment
            )
            executionSession = createdExecution
            val result = when (
                val path = createdExecution.resolveBatchPath(
                    uploadAudioCompressionEnabled = false
                )
            ) {
                is JsPluginBatchPathResolution.Streaming -> errorResult(
                    message = hostFailureMessage(appContext, "mode_not_supported"),
                    code = "MODE_NOT_SUPPORTED",
                    startedNanos = startedNanos
                )

                is JsPluginBatchPathResolution.Batch -> {
                    currentCoroutineContext().ensureActive()
                    val handle = try {
                        createdAudio.registerBatchPcm(pcm16kMono, path.effectiveBatchFormat)
                    } catch (_: UnsupportedPluginAudioFormatException) {
                        null
                    }
                    if (handle == null) {
                        errorResult(
                            message = hostFailureMessage(appContext, "unsupported_audio_format"),
                            code = "UNSUPPORTED_AUDIO_FORMAT",
                            startedNanos = startedNanos
                        )
                    } else {
                        audioHandle = handle
                        val batchResult = createdExecution.recognize(handle)
                        when (batchResult) {
                            is JsPluginBatchResult.Success -> AsrPluginTrialResult.Success(
                                text = batchResult.text,
                                elapsedMs = elapsedMsSince(startedNanos)
                            )

                            is JsPluginBatchResult.Failure -> batchFailureResult(
                                context = appContext,
                                failure = batchResult,
                                startedNanos = startedNanos
                            )
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: JsPluginExecutionException) {
            return hostErrorResult(appContext, e.code, startedNanos)
        } catch (_: UnsupportedPluginAudioFormatException) {
            return errorResult(
                message = hostFailureMessage(appContext, "unsupported_audio_format"),
                code = "UNSUPPORTED_AUDIO_FORMAT",
                startedNanos = startedNanos
            )
        } catch (_: Throwable) {
            return errorResult(
                message = hostFailureMessage(appContext, "plugin_error"),
                code = "PLUGIN_ERROR",
                startedNanos = startedNanos
            )
        } finally {
            withContext(NonCancellable) {
                try {
                    executionSession?.let { session ->
                        try {
                            session.closeSession()
                        } catch (t: Throwable) {
                            logCleanupFailure("execution", t)
                        }
                    }
                    connectionTracker?.let { tracker ->
                        try {
                            tracker.close()
                        } catch (t: Throwable) {
                            logCleanupFailure("connection tracker", t)
                        }
                    }
                    val activeAudio = audioSession
                    if (activeAudio != null) {
                        val handle = audioHandle
                        if (handle != null) {
                            try {
                                activeAudio.release(handle)
                            } catch (t: Throwable) {
                                logCleanupFailure("audio release", t)
                            }
                        }
                        try {
                            activeAudio.close()
                        } catch (t: Throwable) {
                            logCleanupFailure("audio", t)
                        }
                    }
                } finally {
                    dispatcher.close()
                }
            }
        }
    }
}

private fun errorResult(
    message: String,
    code: String,
    startedNanos: Long
): AsrPluginTrialResult.Error = AsrPluginTrialResult.Error(
    message = message,
    code = code,
    elapsedMs = elapsedMsSince(startedNanos)
)

private fun hostFailureMessage(context: Context, reason: String): String = context.getString(
    R.string.error_recognize_failed_with_reason,
    reason
)

private fun hostErrorResult(
    context: Context,
    rawCode: String,
    startedNanos: Long
): AsrPluginTrialResult.Error {
    val code = rawCode.takeIf(SAFE_ERROR_CODE_REGEX::matches) ?: "PLUGIN_ERROR"
    return errorResult(
        message = hostFailureMessage(context, code),
        code = code,
        startedNanos = startedNanos
    )
}

private fun batchFailureResult(
    context: Context,
    failure: JsPluginBatchResult.Failure,
    startedNanos: Long
): AsrPluginTrialResult.Error {
    val elapsedMs = elapsedMsSince(startedNanos)
    if (failure.emptyResult) {
        return AsrPluginTrialResult.Error(
            message = context.getString(R.string.error_asr_empty_result),
            code = "EMPTY_RESULT",
            elapsedMs = elapsedMs
        )
    }
    return AsrPluginTrialResult.Error(
        message = hostFailureMessage(context, "plugin_error"),
        code = "PLUGIN_ERROR",
        elapsedMs = elapsedMs
    )
}

private fun elapsedMsSince(startNanos: Long): Long = TimeUnit.NANOSECONDS.toMillis(
    (System.nanoTime() - startNanos).coerceAtLeast(0L)
)

private fun pcmAudioDurationMs(pcm16kMono: ByteArray): Long = pcm16kMono.size.toLong() * 1000L / (16_000L * 2L)

private class TrialEventDispatcher(
    private val startedNanos: Long,
    private val callback: (AsrPluginTrialDebugEvent) -> Unit
) {
    private val lock = Any()
    private var active = true

    fun elapsedMs(): Long = elapsedMsSince(startedNanos)

    fun emit(event: AsrPluginTrialDebugEvent) {
        synchronized(lock) {
            if (!active) return
            try {
                callback(event)
            } catch (_: Throwable) {
                // Debug callbacks must never break plugin execution or cancellation cleanup.
            }
        }
    }

    fun close() {
        synchronized(lock) {
            active = false
        }
    }
}

private class TrialHostLogSink(
    private val redactor: TrialSecretRedactor,
    private val dispatcher: TrialEventDispatcher
) : PluginHostLogSink {
    override fun log(level: PluginHostLogLevel, message: String) {
        dispatcher.emit(
            AsrPluginTrialDebugEvent.HostLog(
                elapsedMs = dispatcher.elapsedMs(),
                level = level.toTrialLevel(),
                message = redactor.redactHostLog(message)
            )
        )
    }

    private fun PluginHostLogLevel.toTrialLevel(): AsrPluginTrialLogLevel = when (this) {
        PluginHostLogLevel.DEBUG -> AsrPluginTrialLogLevel.DEBUG
        PluginHostLogLevel.INFO -> AsrPluginTrialLogLevel.INFO
        PluginHostLogLevel.WARN -> AsrPluginTrialLogLevel.WARN
        PluginHostLogLevel.ERROR -> AsrPluginTrialLogLevel.ERROR
    }
}

private class TrialHttpLogSink(
    private val redactor: TrialSecretRedactor,
    private val dispatcher: TrialEventDispatcher
) : PluginHttpLogSink {
    override val captureResponsePreview: Boolean = true

    override fun record(entry: PluginHttpLogEntry) {
        val url = entry.request.url
        val bodyRedacted = entry.meta.redactErrorBody && entry.httpCode != 0
        val preview = if (bodyRedacted) {
            null
        } else {
            entry.responseText?.let(redactor::redactPreview)
        }
        val path = if (entry.meta.redactPath) {
            "/redacted"
        } else {
            redactor.redactPath(url.encodedPath)
        }
        val failureType = entry.failureType?.let { raw ->
            if (SAFE_FAILURE_TYPE_REGEX.matches(raw)) raw else "RequestFailed"
        }
        dispatcher.emit(
            AsrPluginTrialDebugEvent.Http(
                elapsedMs = dispatcher.elapsedMs(),
                requestId = entry.requestId,
                method = entry.request.method,
                host = redactor.redactHost(url.host),
                path = path,
                status = entry.httpCode,
                durationMs = entry.durationMs,
                canceled = entry.canceled,
                failureType = failureType,
                responsePreview = preview?.text,
                responsePreviewTruncated = preview?.truncated == true,
                responsePreviewRedacted = bodyRedacted || preview?.masked == true
            )
        )
    }

    override fun markBusinessError(recordId: String, errorSummary: String): Boolean = false
}

private class TrialSecretRedactor(
    schema: List<ConfigFieldSpec>,
    configValues: Map<String, ConfigValue>
) {
    private val secretVariants: List<String>

    init {
        val secrets = LinkedHashSet<String>()
        schema.forEach { field ->
            if (!field.isCredentialField()) return@forEach
            val value = configValues[field.key] ?: field.defaultValue
            when (value) {
                is ConfigValue.StringValue -> addSecret(secrets, value.value)
                is ConfigValue.StringListValue -> value.value.forEach { addSecret(secrets, it) }
                else -> Unit
            }
        }
        val variants = LinkedHashSet<String>()
        secrets.forEach { secret ->
            addSecret(variants, secret)
            val encoded = runCatching { URLEncoder.encode(secret, Charsets.UTF_8.name()) }.getOrNull()
            if (!encoded.isNullOrBlank()) {
                addSecret(variants, encoded)
                if (encoded.contains('+')) {
                    addSecret(variants, encoded.replace("+", "%20"))
                }
            }
        }
        secretVariants = variants.sortedByDescending(String::length)
    }

    fun redactHostLog(message: String): String {
        val redacted = redactSecrets(message)
        if (redacted.length <= HOST_LOG_MAX_CHARS) return redacted
        return takePrefixSafely(redacted, HOST_LOG_MAX_CHARS - 1) + "…"
    }

    fun redactHost(host: String): String = redactSecrets(host)

    fun redactPath(path: String): String {
        val redacted = redactSecrets(path)
        if (redacted.length <= PATH_MAX_CHARS) return redacted
        return takePrefixSafely(redacted, PATH_MAX_CHARS - 1) + "…"
    }

    fun redactPreview(raw: String): Preview {
        val redacted = redactSecrets(raw)
        val truncated = redacted.length > RESPONSE_PREVIEW_MAX_CHARS
        return Preview(
            text = if (truncated) {
                takePrefixSafely(redacted, RESPONSE_PREVIEW_MAX_CHARS)
            } else {
                redacted
            },
            truncated = truncated,
            masked = redacted != raw
        )
    }

    data class Preview(
        val text: String,
        val truncated: Boolean,
        val masked: Boolean
    )

    private fun redactSecrets(text: String): String {
        if (text.isEmpty() || secretVariants.isEmpty()) return text
        var result = text
        for (secret in secretVariants) {
            if (result.contains(secret)) {
                result = result.replace(secret, REDACTED_VALUE)
            }
        }
        return result
    }

    private fun addSecret(target: MutableSet<String>, raw: String) {
        if (raw.isNotBlank()) target += raw
    }
}

private fun takePrefixSafely(text: String, maxChars: Int): String {
    if (maxChars <= 0) return ""
    if (text.length <= maxChars) return text
    val end = if (Character.isHighSurrogate(text[maxChars - 1])) maxChars - 1 else maxChars
    return text.substring(0, end)
}

private fun logCleanupFailure(stage: String, t: Throwable) {
    Log.w(TAG, "Plugin trial cleanup failed during $stage: ${t.javaClass.simpleName}")
}
