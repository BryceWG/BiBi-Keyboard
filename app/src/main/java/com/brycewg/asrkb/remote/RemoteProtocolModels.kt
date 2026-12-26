/**
 * 远程 ASR 服务的 BiBi Remote Protocol v1.x 扩展模型与可插拔接缝。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.util.Log

private const val MAX_TEXT_BEFORE_CHARS = 500
private const val MAX_TEXT_AFTER_CHARS = 200
private const val MAX_TEXT_SELECTED_CHARS = 500

internal data class RemoteClientInfo(
    val name: String? = null,
    val version: String? = null,
    val platform: String? = null
)

internal enum class RemotePostProcessOption {
    SERVER_DEFAULT,
    NONE
}

internal data class RemoteSessionOptions(
    val postProcess: RemotePostProcessOption = RemotePostProcessOption.SERVER_DEFAULT
)

internal data class RemoteAppContext(
    val id: String? = null,
    val name: String? = null
)

internal data class RemoteTextContext(
    val before: String? = null,
    val after: String? = null,
    val selected: String? = null
) {
    companion object {
        fun sanitized(
            before: String? = null,
            after: String? = null,
            selected: String? = null
        ): RemoteTextContext = RemoteTextContext(
            before = before?.take(MAX_TEXT_BEFORE_CHARS),
            after = after?.take(MAX_TEXT_AFTER_CHARS),
            selected = selected?.take(MAX_TEXT_SELECTED_CHARS)
        )
    }
}

internal data class RemoteInputContext(
    val app: RemoteAppContext? = null,
    val text: RemoteTextContext? = null
)

internal data class RemoteSessionStartRequest(
    val client: RemoteClientInfo? = null,
    val options: RemoteSessionOptions = RemoteSessionOptions(),
    val context: RemoteInputContext? = null
)

internal data class RemoteFeedbackEvent(
    val version: Int = 1,
    val sessionId: String? = null,
    val event: String,
    val originalText: String,
    val editedText: String? = null,
    val app: RemoteAppContext? = null,
    val timestampMs: Long? = null
)

internal fun interface RemoteContextConsumer {
    fun onSessionContext(sessionId: String, context: RemoteInputContext)
}

internal fun interface RemoteFeedbackHandler {
    fun onFeedback(event: RemoteFeedbackEvent): Boolean
}

internal object RemoteProtocolSeams {
    private const val TAG = "RemoteProtocolSeams"

    @Volatile
    var contextConsumer: RemoteContextConsumer? = null

    @Volatile
    var feedbackHandler: RemoteFeedbackHandler? = null

    fun registerContextConsumer(consumer: RemoteContextConsumer) {
        contextConsumer = consumer
    }

    fun registerFeedbackHandler(handler: RemoteFeedbackHandler) {
        feedbackHandler = handler
    }

    fun advertisedCapabilities(): List<String> {
        val hasContextConsumer = contextConsumer != null
        val hasFeedbackHandler = feedbackHandler != null
        return buildList {
            add("post_process_control")
            if (hasContextConsumer) add("context_text")
            if (hasFeedbackHandler) add("edit_feedback")
        }
    }

    fun dispatchContext(sessionId: String, context: RemoteInputContext) {
        val consumer = contextConsumer ?: return
        try {
            consumer.onSessionContext(sessionId, context)
        } catch (t: Throwable) {
            Log.w(TAG, "Remote context consumer failed: ${t.javaClass.simpleName}")
        }
    }

    fun dispatchFeedback(event: RemoteFeedbackEvent): Boolean {
        val handler = feedbackHandler ?: return false
        return try {
            handler.onFeedback(event)
        } catch (t: Throwable) {
            Log.w(TAG, "Remote feedback handler failed: ${t.javaClass.simpleName}")
            false
        }
    }
}
