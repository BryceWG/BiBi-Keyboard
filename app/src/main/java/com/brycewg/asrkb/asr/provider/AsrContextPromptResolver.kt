/**
 * ASR 识别上下文与热词条件能力的统一解析工具：
 * 1. 按插件 manifest 声明的条件判断当前配置/模型是否支持热词与上下文注入；
 * 2. 按「选中文本 > 光标前后文本 > 全局场景 Prompt」优先级生成方向感知裁切后的结构化上下文片段与兼容文本。
 *
 * 归属模块：asr/provider
 */
package com.brycewg.asrkb.asr.provider

import android.content.Context
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.store.LegacyProviderConfigFields

internal data class ResolvedAsrContext(
    val segments: List<AsrContextSegment> = emptyList(),
    val prompt: String? = null
) {
    val isEmpty: Boolean
        get() = segments.isEmpty() && prompt.isNullOrBlank()
}

internal object AsrContextPromptResolver {
    private const val DEFAULT_TOTAL_INPUT_CONTEXT_CHARS = 360
    private const val DEFAULT_BEFORE_CURSOR_CHARS = 240
    private const val DEFAULT_AFTER_CURSOR_CHARS = 120

    fun isContextInputActive(
        descriptor: ProviderDescriptor?,
        context: Context,
        modelOverride: String? = null
    ): Boolean {
        if (descriptor == null) return true
        if (ProviderCapability.CONTEXT_PROMPT !in descriptor.capabilities) return false
        val spec = descriptor.contextInput ?: return true
        if (spec.whenConditions.isEmpty()) return true
        return conditionsMatch(
            descriptor,
            spec.whenConditions,
            resolveEffectiveConfigValues(descriptor, context, modelOverride)
        )
    }

    fun isContextInputActive(
        descriptor: ProviderDescriptor?,
        effectiveValues: Map<String, ConfigValue>
    ): Boolean {
        if (descriptor == null) return true
        if (ProviderCapability.CONTEXT_PROMPT !in descriptor.capabilities) return false
        val spec = descriptor.contextInput ?: return true
        return conditionsMatch(descriptor, spec.whenConditions, effectiveValues)
    }

    fun isRawHotwordsActive(
        descriptor: ProviderDescriptor?,
        context: Context,
        modelOverride: String? = null
    ): Boolean {
        if (descriptor == null) return true
        if (ProviderCapability.HOTWORDS !in descriptor.capabilities) return false
        val spec = descriptor.hotwords ?: return true
        if (spec.whenConditions.isEmpty()) return true
        return conditionsMatch(
            descriptor,
            spec.whenConditions,
            resolveEffectiveConfigValues(descriptor, context, modelOverride)
        )
    }

    fun isRawHotwordsActive(
        descriptor: ProviderDescriptor?,
        effectiveValues: Map<String, ConfigValue>
    ): Boolean {
        if (descriptor == null) return true
        if (ProviderCapability.HOTWORDS !in descriptor.capabilities) return false
        val spec = descriptor.hotwords ?: return true
        return conditionsMatch(descriptor, spec.whenConditions, effectiveValues)
    }

    fun isHotwordSyncActive(
        descriptor: ProviderDescriptor?,
        context: Context,
        modelOverride: String? = null
    ): Boolean {
        if (descriptor == null) return false
        val spec = descriptor.hotwordSync
        if (spec == null) return ProviderCapability.PRECOMPILED_HOTWORDS in descriptor.capabilities
        if (spec.whenConditions.isEmpty()) return true
        return conditionsMatch(
            descriptor,
            spec.whenConditions,
            resolveEffectiveConfigValues(descriptor, context, modelOverride)
        )
    }

    fun isHotwordSyncActive(
        descriptor: ProviderDescriptor?,
        effectiveValues: Map<String, ConfigValue>
    ): Boolean {
        if (descriptor == null) return false
        val spec = descriptor.hotwordSync
        if (spec == null) return ProviderCapability.PRECOMPILED_HOTWORDS in descriptor.capabilities
        return conditionsMatch(descriptor, spec.whenConditions, effectiveValues)
    }

    private fun conditionsMatch(
        descriptor: ProviderDescriptor,
        whenConditions: List<VisibilityCondition>,
        values: Map<String, ConfigValue>
    ): Boolean {
        if (whenConditions.isEmpty()) return true
        val fields = descriptor.schemaFields
        return whenConditions.matchesAll(fields, fields.withConfigDefaults(values))
    }

    fun effectiveContextMaxChars(descriptor: ProviderDescriptor?): Int? = descriptor?.contextInput?.maxChars?.takeIf { it > 0 }

    fun effectiveRawHotwordsMaxWords(descriptor: ProviderDescriptor?): Int? = descriptor?.hotwords?.maxWords?.takeIf { it > 0 }

    /**
     * 按优先级与方向感知规则解析本次识别可用的上下文：
     * - 有选中文本 -> 1 段 selected；
     * - 否则有光标前/后文本 -> 1~2 段（beforeCursor 取末尾，afterCursor 取开头，优先保靠近光标处）；
     * - 否则回退全局场景 Prompt -> 1 段 global_prompt。
     */
    fun resolve(
        inputContext: LlmPostProcessor.InputFieldContext?,
        globalContextPrompt: String? = null,
        maxChars: Int? = null
    ): ResolvedAsrContext {
        val boundedMax = maxChars?.takeIf { it > 0 }
        val inputBudget = boundedMax ?: DEFAULT_TOTAL_INPUT_CONTEXT_CHARS

        val selected = inputContext?.selectedText?.trim().orEmpty()
        if (selected.isNotEmpty()) {
            val clipped = selected.take(inputBudget)
            val segments = listOf(AsrContextSegment(AsrContextSegmentKind.SELECTED, clipped))
            return ResolvedAsrContext(segments = segments, prompt = clipped)
        }

        val rawBefore = inputContext?.beforeCursor?.trim().orEmpty()
        val rawAfter = inputContext?.afterCursor?.trim().orEmpty()
        if (rawBefore.isNotEmpty() || rawAfter.isNotEmpty()) {
            val segments = ArrayList<AsrContextSegment>(2)
            if (rawBefore.isNotEmpty() && rawAfter.isNotEmpty()) {
                val (beforeBudget, afterBudget) = splitBeforeAfterBudget(
                    totalBudget = inputBudget,
                    hasExplicitMax = boundedMax != null,
                    beforeLen = rawBefore.length,
                    afterLen = rawAfter.length
                )
                val before = rawBefore.takeLast(beforeBudget).trim()
                val after = rawAfter.take(afterBudget).trim()
                if (before.isNotEmpty()) {
                    segments.add(AsrContextSegment(AsrContextSegmentKind.BEFORE_CURSOR, before))
                }
                if (after.isNotEmpty()) {
                    segments.add(AsrContextSegment(AsrContextSegmentKind.AFTER_CURSOR, after))
                }
            } else if (rawBefore.isNotEmpty()) {
                val before = rawBefore.takeLast(inputBudget).trim()
                if (before.isNotEmpty()) {
                    segments.add(AsrContextSegment(AsrContextSegmentKind.BEFORE_CURSOR, before))
                }
            } else {
                val after = rawAfter.take(inputBudget).trim()
                if (after.isNotEmpty()) {
                    segments.add(AsrContextSegment(AsrContextSegmentKind.AFTER_CURSOR, after))
                }
            }
            if (segments.isNotEmpty()) {
                val prompt = segments.joinToString("\n") { it.text }
                return ResolvedAsrContext(segments = segments, prompt = prompt)
            }
        }

        val global = globalContextPrompt?.trim().orEmpty()
        if (global.isNotEmpty()) {
            val clipped = if (boundedMax != null) global.take(boundedMax) else global
            val segments = listOf(AsrContextSegment(AsrContextSegmentKind.GLOBAL_PROMPT, clipped))
            return ResolvedAsrContext(segments = segments, prompt = clipped)
        }

        return ResolvedAsrContext()
    }

    /** 将已有预算按 2:1 分配给光标前/后，并把一侧未用完的余量让渡给另一侧。 */
    private fun splitBeforeAfterBudget(
        totalBudget: Int,
        hasExplicitMax: Boolean,
        beforeLen: Int,
        afterLen: Int
    ): Pair<Int, Int> {
        if (totalBudget <= 1) return totalBudget.coerceAtLeast(0) to 0
        val baseBefore = if (hasExplicitMax) {
            ((totalBudget * 2) / 3).coerceAtLeast(1)
        } else {
            DEFAULT_BEFORE_CURSOR_CHARS
        }
        val baseAfter = if (hasExplicitMax) {
            (totalBudget - baseBefore).coerceAtLeast(1)
        } else {
            DEFAULT_AFTER_CURSOR_CHARS
        }
        val usedBefore = beforeLen.coerceAtMost(baseBefore)
        val usedAfter = afterLen.coerceAtMost(baseAfter)
        val remainBefore = (baseBefore - usedBefore).coerceAtLeast(0)
        val remainAfter = (baseAfter - usedAfter).coerceAtLeast(0)
        val finalBefore = (baseBefore + remainAfter).coerceAtMost(totalBudget)
        val finalAfter = (baseAfter + remainBefore).coerceAtMost((totalBudget - usedBefore).coerceAtLeast(1))
        return finalBefore to finalAfter
    }

    internal fun resolveEffectiveConfigValues(
        descriptor: ProviderDescriptor,
        context: Context,
        modelOverride: String? = null
    ): Map<String, ConfigValue> {
        val fields = descriptor.schemaFields
        val raw = ProviderConfigStore(context).readActiveValues(descriptor.id).orEmpty()
        val effective = fields.withConfigDefaults(raw).toMutableMap()
        val override = modelOverride?.trim()?.takeIf { it.isNotEmpty() } ?: return effective
        val roleModelKeys = fields.asSequence()
            .filter { !LegacyProviderConfigFields.isMigrationOnlyField(it.key) }
            .filter { it.role == ConfigFieldRole.MODEL }
            .map { it.key }
            .toSet()
        val targetKeys = roleModelKeys.ifEmpty {
            fields.asSequence()
                .filter { !LegacyProviderConfigFields.isMigrationOnlyField(it.key) }
                .map { it.key }
                .filter { it == "model" }
                .toSet()
        }
        for (key in targetKeys) {
            effective[key] = ConfigValue.StringValue(override)
        }
        return effective
    }
}
