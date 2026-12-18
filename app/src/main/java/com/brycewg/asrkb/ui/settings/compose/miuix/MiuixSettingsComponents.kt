/**
 * Miuix 风格设置组件。
 *
 * 归属模块：ui/settings/compose/miuix
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.miuix

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MiuixSettingsEntry(entry: SettingsEntry) {
    val hapticTap = LocalSettingsHapticTap.current
    val insideMargin = SettingsLayoutMetrics.PreferenceRowInsideMargin
    when (entry) {
        is SettingsEntry.Action -> ArrowPreference(
            title = entry.title ?: stringResource(entry.titleRes),
            summary = settingsEntrySummary(entry),
            enabled = entry.enabled,
            insideMargin = insideMargin,
            startAction = entry.icon?.let { icon -> { SettingsEntryIcon(icon) } },
            onClick = {
                hapticTap()
                entry.onClick()
            }
        )

        is SettingsEntry.Switch -> SwitchPreference(
            title = entry.title ?: stringResource(entry.titleRes),
            summary = settingsEntrySummary(entry),
            enabled = entry.enabled,
            insideMargin = insideMargin,
            checked = entry.checked,
            startAction = entry.icon?.let { icon -> { SettingsEntryIcon(icon) } },
            onCheckedChange = { checked ->
                hapticTap()
                entry.onCheckedChange(checked)
            }
        )

        is SettingsEntry.Dropdown -> {
            val multiSelect = entry.selectedOptionIds != null
            val selectedIndex = entry.options.indexOfFirst { entry.isSelected(it.id) }.coerceAtLeast(0)
            val systemHaptics = LocalHapticFeedback.current
            val dropdownHaptics = remember(systemHaptics, hapticTap) {
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        // Miuix 已在点选时请求 Confirm，由应用设置决定这一次震动。
                        if (hapticFeedbackType == HapticFeedbackType.Confirm) {
                            hapticTap()
                        } else {
                            systemHaptics.performHapticFeedback(hapticFeedbackType)
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalHapticFeedback provides dropdownHaptics) {
                OverlayDropdownPreference(
                    title = entry.title ?: stringResource(entry.titleRes),
                    summary = settingsEntrySummary(entry),
                    enabled = entry.enabled,
                    insideMargin = insideMargin,
                    entry = DropdownEntry(
                        items = entry.options.mapIndexed { index, option ->
                            DropdownItem(
                                text = option.label,
                                summary = option.summary,
                                enabled = option.enabled,
                                selected = if (multiSelect) entry.isSelected(option.id) else index == selectedIndex,
                                onClick = { entry.onSelectedOptionChange(option.id) }
                            )
                        }
                    ),
                    startAction = entry.icon?.let { icon -> { SettingsEntryIcon(icon) } },
                    showValue = !multiSelect,
                    collapseOnSelection = !multiSelect
                )
            }
        }
    }
}

@Composable
private fun SettingsEntryIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp),
        tint = MiuixTheme.colorScheme.onBackground
    )
}

@Composable
private fun settingsEntrySummary(entry: SettingsEntry): String? = entry.summary ?: entry.summaryRes?.let { stringResource(it) }
