package com.brycewg.asrkb.store

import kotlinx.serialization.Serializable

/**
 * 应用与 Prompt 的映射配置。
 * 用于根据当前前台应用自动切换后处理 Prompt。
 */
@Serializable
data class AppPromptMapping(
    /** 应用包名 */
    val packageName: String,
    /** 对应的 PromptPreset ID */
    val promptId: String,
    /** 应用显示名称（用于 UI 展示，也参与名称回退匹配） */
    val appLabel: String = ""
)
