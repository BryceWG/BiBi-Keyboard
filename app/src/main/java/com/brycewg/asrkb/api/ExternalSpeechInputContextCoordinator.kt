/**
 * AIDL 外部输入上下文的纯 Kotlin 状态管理。
 *
 * 归属模块：api
 */
package com.brycewg.asrkb.api

import com.brycewg.asrkb.ui.ExternalEditorPrivacy

internal data class ExternalSpeechInputContext(
    val generation: Long,
    val beforeCursor: String,
    val afterCursor: String
)

internal data class ExternalSpeechContextAttachResult(
    val accepted: Boolean,
    val shouldClearSessionContext: Boolean,
    val context: ExternalSpeechInputContext? = null
)

internal class ExternalSpeechInputContextCoordinator {
    private data class ActiveSession(
        val ownerUid: Int,
        var inputContext: ExternalSpeechInputContext? = null,
        var lastGeneration: Long = 0L
    )

    private val activeSessions = mutableMapOf<Int, ActiveSession>()

    @Synchronized
    fun registerSession(sessionId: Int, ownerUid: Int) {
        activeSessions[sessionId] = ActiveSession(ownerUid)
    }

    @Synchronized
    fun inputRequirements(
        sessionId: Int,
        callerUid: Int,
        aiContextEnabled: Boolean
    ): Int {
        if (activeSessions[sessionId]?.ownerUid != callerUid) return 0
        return if (aiContextEnabled) REQUIREMENT_AI_CONTEXT else 0
    }

    @Synchronized
    fun attachInputContext(
        sessionId: Int,
        callerUid: Int,
        generation: Long,
        inputType: Int,
        imeOptions: Int,
        beforeCursor: String,
        afterCursor: String,
        aiContextEnabled: Boolean
    ): ExternalSpeechContextAttachResult {
        val active = activeSessions[sessionId]
        if (active == null ||
            active.ownerUid != callerUid ||
            generation <= 0L ||
            generation < active.lastGeneration
        ) {
            return ExternalSpeechContextAttachResult(
                accepted = false,
                shouldClearSessionContext = false
            )
        }
        active.lastGeneration = generation
        if (!aiContextEnabled || !ExternalEditorPrivacy.isEligible(inputType, imeOptions)) {
            active.inputContext = null
            return ExternalSpeechContextAttachResult(
                accepted = false,
                shouldClearSessionContext = true
            )
        }
        val context = ExternalSpeechInputContext(
            generation = generation,
            beforeCursor = beforeCursor.takeLast(MAX_CONTEXT_CHARS),
            afterCursor = afterCursor.take(MAX_CONTEXT_CHARS)
        )
        active.inputContext = context
        return ExternalSpeechContextAttachResult(
            accepted = true,
            shouldClearSessionContext = false,
            context = context
        )
    }

    @Synchronized
    fun clearSession(sessionId: Int) {
        activeSessions.remove(sessionId)
    }

    @Synchronized
    fun clear() {
        activeSessions.clear()
    }

    companion object {
        const val REQUIREMENT_AI_CONTEXT = 1
        const val MAX_CONTEXT_CHARS = 1500
    }
}
