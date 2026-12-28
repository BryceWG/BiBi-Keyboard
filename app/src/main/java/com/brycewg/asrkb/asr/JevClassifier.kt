package com.brycewg.asrkb.asr

import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.JevClassifierProvider
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptSelectionFailReason
import com.brycewg.asrkb.store.apiKey
import com.brycewg.asrkb.store.jevModelId
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

internal data class JevSelectionResult(
    val choice: String?,
    val vendorId: String,
    val model: String,
    val elapsedMs: Long,
    val requestSent: Boolean,
    val failureReason: PromptSelectionFailReason? = null,
    /** Probability of the finally chosen key in `answers.selected_prompt.probabilities`, if present. */
    val matchProbability: Double? = null
)

/** Client for decision-only choice APIs used by automatic prompt selection. */
internal class JevClassifier(
    private val client: OkHttpClient = LlmPostProcessor.defaultSharedHttpClient().newBuilder()
        .callTimeout(PromptSelector.TOTAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()
) {
    companion object {
        const val GEMINI_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/decisions"
        const val LIQUID_ENDPOINT = "https://api.liquid.ai/decisions/v1/systemone"
        const val BASETEN_ENDPOINT = "https://inference.baseten.co/v1/systemone"
        private const val TAG = "JevClassifier"
        private const val QUESTION_ID = "selected_prompt"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    @Volatile
    private var activeCall: Call? = null

    suspend fun select(
        prefs: Prefs,
        provider: JevClassifierProvider,
        candidates: List<com.brycewg.asrkb.store.PromptSelectionCandidate>,
        asrText: String,
        inputContext: LlmPostProcessor.InputFieldContext? = null
    ): JevSelectionResult {
        val startedAt = System.nanoTime()
        val request = buildRequest(prefs, provider, candidates, asrText, inputContext)
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            activeCall = call
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    activeCall = null
                    if (!continuation.isActive) return
                    val reason = if (e is InterruptedIOException) {
                        PromptSelectionFailReason.TIMEOUT
                    } else if (call.isCanceled()) {
                        PromptSelectionFailReason.CANCELLED
                    } else {
                        PromptSelectionFailReason.REQUEST_FAILED
                    }
                    continuation.resumeWith(
                        Result.success(
                            JevSelectionResult(
                                choice = null,
                                vendorId = provider.id,
                                model = jevModelId(prefs, provider),
                                elapsedMs = elapsedMs(startedAt),
                                requestSent = true,
                                failureReason = reason
                            )
                        )
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    activeCall = null
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    response.use {
                        val body = it.body.string()
                        val responseJson = if (it.isSuccessful) {
                            runCatching { JSONObject(body) }.getOrNull()
                        } else {
                            null
                        }
                        val parsed = if (it.isSuccessful && responseJson != null) {
                            parseChoiceAndProbability(responseJson)
                        } else {
                            if (!it.isSuccessful) {
                                Log.w(TAG, "Jev request failed with HTTP ${it.code}")
                            }
                            null
                        }
                        val choice = parsed?.first
                        val matchProbability = parsed?.second
                        continuation.resumeWith(
                            Result.success(
                                JevSelectionResult(
                                    choice = choice,
                                    vendorId = provider.id,
                                    model = responseJson?.optString("model")
                                        ?.takeIf(String::isNotBlank)
                                        ?: jevModelId(prefs, provider),
                                    elapsedMs = elapsedMs(startedAt),
                                    requestSent = true,
                                    failureReason = when {
                                        !it.isSuccessful -> PromptSelectionFailReason.REQUEST_FAILED
                                        choice == null -> PromptSelectionFailReason.INVALID_OUTPUT
                                        else -> null
                                    },
                                    matchProbability = matchProbability
                                )
                            )
                        )
                    }
                }
            })
        }
    }

    fun cancel() {
        activeCall?.cancel()
    }

    private fun buildRequest(
        prefs: Prefs,
        provider: JevClassifierProvider,
        candidates: List<com.brycewg.asrkb.store.PromptSelectionCandidate>,
        asrText: String,
        inputContext: LlmPostProcessor.InputFieldContext?
    ): Request {
        val criteria = JSONObject().apply {
            candidates.forEachIndexed { index, candidate ->
                put("p${index + 1}", candidate.skill.trim())
            }
        }
        val contextAvailable = inputContext?.hasText() == true
        val instructions = prefs.getLocalizedString(R.string.prompt_selection_jev_instructions).let {
            if (contextAvailable) {
                it + "\n" + prefs.getLocalizedString(R.string.prompt_selection_context_instruction)
            } else {
                it
            }
        }
        val questions = JSONObject().put(
            QUESTION_ID,
            JSONObject()
                .put("type", "choice")
                .put("instructions", instructions)
                .put("criteria", criteria)
        )
        val decisionInput = inputContext?.takeIf { contextAvailable }?.let { context ->
            JSONObject()
                .put("transcript", asrText)
                .put(
                    "inputContext",
                    JSONObject().apply {
                        if (context.beforeCursor.isNotBlank()) {
                            put("beforeCursor", context.beforeCursor)
                        }
                        if (context.afterCursor.isNotBlank()) {
                            put("afterCursor", context.afterCursor)
                        }
                        if (context.selectedText.isNotBlank()) {
                            put("selectedText", context.selectedText)
                        }
                    }
                )
                .toString()
        } ?: asrText
        val model = jevModelId(prefs, provider)
        val payload = JSONObject().put("model", model)
        val requestStructure = when (provider) {
            JevClassifierProvider.GEMINI -> {
                payload.put("input", decisionInput).put("questions", questions)
                "json object keys=model, input, questions"
            }

            JevClassifierProvider.CLOUDFLARE -> {
                payload.put("input", JSONObject().put("state", decisionInput).put("questions", questions))
                "json object keys=model,input; input keys=state,questions"
            }

            JevClassifierProvider.TYPESAFE,
            JevClassifierProvider.LIQUID,
            JevClassifierProvider.BASETEN,
            JevClassifierProvider.OPENROUTER,
            JevClassifierProvider.CUSTOM -> {
                payload.put("state", decisionInput).put("questions", questions)
                "json object keys=model, state, questions"
            }
        }
        val url = when (provider) {
            JevClassifierProvider.TYPESAFE -> "https://api.typesafe.ai/v1/systemone"
            JevClassifierProvider.GEMINI -> GEMINI_ENDPOINT
            JevClassifierProvider.LIQUID -> LIQUID_ENDPOINT
            JevClassifierProvider.BASETEN -> BASETEN_ENDPOINT
            JevClassifierProvider.OPENROUTER -> "https://openrouter.ai/api/alpha/decisions"
            JevClassifierProvider.CLOUDFLARE ->
                "https://api.cloudflare.com/client/v4/accounts/${prefs.jevCloudflareAccountId}/ai/run/$model"
            JevClassifierProvider.CUSTOM -> prefs.jevCustomEndpoint.trim()
        }
        val apiKey = provider.apiKey(prefs)
        val request = Request.Builder().url(url)
        if (provider == JevClassifierProvider.GEMINI) {
            request.header("x-goog-api-key", apiKey)
        } else {
            request.header("Authorization", "Bearer $apiKey")
        }
        val logVendor = when (provider) {
            JevClassifierProvider.GEMINI,
            JevClassifierProvider.LIQUID,
            JevClassifierProvider.BASETEN -> provider.id
            else -> LlmVendor.TYPESAFE.id
        }
        return request
            .header("Content-Type", "application/json")
            .tag(
                ApiLogMeta::class.java,
                ApiLogRecorder.meta(
                    category = "LLM",
                    vendor = logVendor,
                    model = model,
                    requestStructure = buildString {
                        append(requestStructure)
                        append("; channel=")
                        append(provider.id)
                        append("; ")
                        append(LlmPostProcessor.formatInputContextLog(inputContext))
                    },
                    redactErrorBody = provider == JevClassifierProvider.GEMINI ||
                        provider == JevClassifierProvider.LIQUID ||
                        provider == JevClassifierProvider.BASETEN
                )
            )
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis((System.nanoTime() - startedAt).coerceAtLeast(0L))

    /**
     * Reads `answers.selected_prompt.choice` and, when present, the probability for that same key.
     * Does not alter request payload or selection decision.
     */
    private fun parseChoiceAndProbability(responseJson: JSONObject): Pair<String, Double?>? {
        return runCatching {
            val answer = responseJson
                .getJSONObject("answers")
                .getJSONObject(QUESTION_ID)
            val choice = answer.getString("choice").trim()
            if (choice.isEmpty()) return@runCatching null
            val probability = answer.optJSONObject("probabilities")
                ?.takeIf { it.has(choice) }
                ?.optDouble(choice, Double.NaN)
                ?.takeIf { it.isFinite() && it in 0.0..1.0 }
                ?: answer.takeIf { it.has("confidence") }
                    ?.optDouble("confidence", Double.NaN)
                    ?.takeIf { it.isFinite() && it in 0.0..1.0 }
            choice to probability
        }.getOrNull()
    }
}
