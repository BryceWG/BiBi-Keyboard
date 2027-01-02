/**
 * 基于 ConfigFieldSpec 的无状态动态配置表单，统一 Material 与 Miuix 渲染。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldType
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.areRequiredFieldsSatisfied
import com.brycewg.asrkb.asr.provider.asDecimalOrNull
import com.brycewg.asrkb.asr.provider.isVisible
import com.brycewg.asrkb.asr.provider.normalizeConstrainedConfigValues
import com.brycewg.asrkb.asr.provider.selectionLimit
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.roundToInt

private data class SchemaRenderEntry(
    val spec: ConfigFieldSpec,
    val customInput: Boolean = false,
    val customModeActive: Boolean = false
) {
    val key: String
        get() = if (customInput) "${spec.key}:custom" else spec.key
}

@Composable
internal fun SchemaConfigForm(
    uiMode: BibiUiMode,
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>,
    onValueChange: (String, ConfigValue) -> Unit,
    onOpenUrl: (String) -> Unit,
    explainerPreferenceKey: (String) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stateKey: Any? = null,
    headerRowCount: Int = 0,
    headerContent: (@Composable (startIndex: Int, totalCount: Int) -> Unit)? = null,
    trailingRowCount: Int = 0,
    trailingContent: (@Composable (startIndex: Int, totalCount: Int) -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null
) {
    key(stateKey) {
        val context = LocalContext.current
        var choiceSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
        var multiChoiceSheet by remember { mutableStateOf<SettingsMultiChoiceSheetState?>(null) }
        var explainerDialog by remember { mutableStateOf<SettingsFeatureExplainerDialogState?>(null) }
        var forcedCustomKeys by remember { mutableStateOf(emptySet<String>()) }

        val displayValues = normalizeConstrainedConfigValues(fields, values)
        val visibleFields = ArrayList<ConfigFieldSpec>(fields.size)
        for (field in fields) {
            if (field.isVisible(fields, displayValues, forcedCustomKeys)) {
                visibleFields += field
            }
        }
        val renderEntries = ArrayList<SchemaRenderEntry>(visibleFields.size)
        for (field in visibleFields) {
            val customModeActive = when {
                !field.allowCustom -> false
                field.key in forcedCustomKeys -> true
                field.type == ConfigFieldType.SELECT ->
                    field.options.none { it.value == field.effectiveString(displayValues) }

                field.type == ConfigFieldType.MULTI_SELECT ->
                    field.customValues(displayValues).isNotEmpty()

                else -> false
            }
            renderEntries += SchemaRenderEntry(field, customModeActive = customModeActive)
            if (customModeActive) {
                renderEntries += SchemaRenderEntry(field, customInput = true)
            }
        }

        Column(modifier = modifier) {
            if (headerContent != null ||
                renderEntries.isNotEmpty() ||
                trailingContent != null ||
                footerContent != null
            ) {
                SettingsSectionContainer(uiMode = uiMode) {
                    val count = headerRowCount + renderEntries.size + trailingRowCount
                    val actionLinkStart = renderEntries.indexOfLast {
                        it.spec.type != ConfigFieldType.ACTION_LINK
                    } + 1
                    val renderEntry: @Composable (Int, SchemaRenderEntry) -> Unit = { rowIndex, entry ->
                        key(entry.key) {
                            if (entry.customInput) {
                                if (entry.spec.type == ConfigFieldType.MULTI_SELECT) {
                                    SchemaCustomMultiSelectInput(
                                        uiMode = uiMode,
                                        field = entry.spec,
                                        values = displayValues,
                                        enabled = enabled,
                                        index = rowIndex,
                                        count = count,
                                        onValueChange = onValueChange
                                    )
                                } else {
                                    SchemaCustomSelectInput(
                                        uiMode = uiMode,
                                        field = entry.spec,
                                        values = displayValues,
                                        enabled = enabled,
                                        index = rowIndex,
                                        count = count,
                                        onValueChange = onValueChange
                                    )
                                }
                            } else {
                                SchemaFieldRow(
                                    uiMode = uiMode,
                                    field = entry.spec,
                                    values = displayValues,
                                    selectionLimit = entry.spec.selectionLimit(fields, displayValues),
                                    enabled = enabled,
                                    index = rowIndex,
                                    count = count,
                                    customModeActive = entry.customModeActive,
                                    context = context,
                                    explainerPreferenceKey = explainerPreferenceKey,
                                    onValueChange = onValueChange,
                                    onOpenUrl = onOpenUrl,
                                    onCustomModeChange = { key, active ->
                                        forcedCustomKeys = if (active) {
                                            forcedCustomKeys + key
                                        } else {
                                            forcedCustomKeys - key
                                        }
                                    },
                                    onChoiceSheetChange = { choiceSheet = it },
                                    onMultiChoiceSheetChange = { multiChoiceSheet = it },
                                    onExplainerDialogChange = { explainerDialog = it }
                                )
                            }
                        }
                    }
                    headerContent?.invoke(0, count)
                    for (index in 0 until actionLinkStart) {
                        renderEntry(headerRowCount + index, renderEntries[index])
                    }
                    trailingContent?.invoke(headerRowCount + actionLinkStart, count)
                    for (index in actionLinkStart until renderEntries.size) {
                        renderEntry(
                            headerRowCount + index + trailingRowCount,
                            renderEntries[index]
                        )
                    }
                    footerContent?.invoke()
                }
            }
            SettingsChoiceSheet(
                state = choiceSheet,
                uiMode = uiMode,
                onDismiss = { choiceSheet = null }
            )
            SettingsMultiChoiceSheet(
                state = multiChoiceSheet,
                uiMode = uiMode,
                onDismiss = { multiChoiceSheet = null }
            )
            SettingsFeatureExplainerDialog(
                state = explainerDialog,
                uiMode = uiMode,
                onDismiss = { explainerDialog = null }
            )
        }
    }
}

@Composable
private fun SchemaFieldRow(
    uiMode: BibiUiMode,
    field: ConfigFieldSpec,
    values: Map<String, ConfigValue>,
    selectionLimit: Int?,
    enabled: Boolean,
    index: Int,
    count: Int,
    customModeActive: Boolean,
    context: Context,
    explainerPreferenceKey: (String) -> String,
    onValueChange: (String, ConfigValue) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCustomModeChange: (String, Boolean) -> Unit,
    onChoiceSheetChange: (SettingsChoiceSheetState?) -> Unit,
    onMultiChoiceSheetChange: (SettingsMultiChoiceSheetState?) -> Unit,
    onExplainerDialogChange: (SettingsFeatureExplainerDialogState?) -> Unit
) {
    val label = field.label.resolveLocalizedText().ifBlank { field.key }
    val description = field.description?.resolveLocalizedText()?.takeIf { it.isNotBlank() }
    val placeholder = field.placeholder?.resolveLocalizedText()?.takeIf { it.isNotBlank() }
    val fieldRegex = remember(field.key, field.regex) {
        field.regex?.let { pattern -> runCatching { Regex(pattern) }.getOrNull() }
    }

    when (field.type) {
        ConfigFieldType.TEXT,
        ConfigFieldType.SECRET -> {
            val value = field.effectiveString(values)
            val validationMessage = when {
                field.required && value.isBlank() -> stringResource(R.string.plugin_config_required)
                fieldRegex != null && value.isNotEmpty() && !fieldRegex.matches(value) ->
                    stringResource(R.string.plugin_config_invalid_format)
                else -> null
            }
            SettingsTextField(
                uiMode = uiMode,
                value = value,
                onValueChange = { updated ->
                    onValueChange(field.key, ConfigValue.StringValue(updated))
                },
                label = label,
                enabled = enabled,
                password = field.type == ConfigFieldType.SECRET,
                placeholder = placeholder,
                helper = validationMessage ?: description,
                singleLine = !field.multiline,
                minLines = if (field.multiline) 2 else 1,
                maxLines = if (field.multiline) 6 else 1,
                keyboardType = when {
                    field.type == ConfigFieldType.SECRET -> KeyboardType.Password
                    field.role == ConfigFieldRole.ENDPOINT -> KeyboardType.Uri
                    else -> KeyboardType.Text
                },
                index = index,
                count = count
            )
        }

        ConfigFieldType.SECRET_LIST -> {
            val list = field.secretLines(values)
            if (field.multiline) {
                var draft by remember(field.key) { mutableStateOf(list.joinToString("\n")) }
                LaunchedEffect(list) {
                    if (parseSecretLines(draft) != list) draft = list.joinToString("\n")
                }
                SettingsTextField(
                    uiMode = uiMode,
                    value = draft,
                    onValueChange = { updated ->
                        draft = updated
                        onValueChange(field.key, ConfigValue.StringListValue(parseSecretLines(updated)))
                    },
                    label = label,
                    enabled = enabled,
                    password = true,
                    placeholder = placeholder,
                    helper = description,
                    singleLine = false,
                    minLines = 2,
                    maxLines = 6,
                    index = index,
                    count = count
                )
            } else {
                SchemaSecretListFieldRow(
                    uiMode = uiMode,
                    title = label,
                    description = description,
                    placeholder = placeholder,
                    values = field.effectiveStringList(values),
                    enabled = enabled,
                    index = index,
                    count = count,
                    onValuesChange = { updated ->
                        onValueChange(field.key, ConfigValue.StringListValue(updated))
                    }
                )
            }
        }

        ConfigFieldType.SELECT -> {
            val current = field.effectiveString(values)
            val optionLabels = ArrayList<String>(field.options.size)
            val optionDescriptions = ArrayList<String?>(field.options.size)
            for (option in field.options) {
                optionLabels += option.label.resolveLocalizedText()
                optionDescriptions += option.description?.resolveLocalizedText()?.takeIf { it.isNotBlank() }
            }
            val selectedOptionIndex = field.options.indexOfFirst { it.value == current }
            val customMode = field.allowCustom && (customModeActive || selectedOptionIndex < 0)
            val displayValue = when {
                customMode -> if (selectedOptionIndex < 0 && current.isNotBlank()) {
                    current
                } else {
                    stringResource(R.string.plugin_config_custom_value)
                }
                selectedOptionIndex >= 0 -> optionLabels[selectedOptionIndex]
                else -> current
            }
            val summary = combineSummary(displayValue, description)
            val customSheetLabel = stringResource(R.string.plugin_config_select_custom)
            val openChoice = {
                val items = ArrayList<String>(field.options.size + if (field.allowCustom) 1 else 0)
                for (i in field.options.indices) {
                    val base = optionLabels[i]
                    val optionDescription = optionDescriptions[i]
                    items += if (optionDescription == null) base else "$base\n$optionDescription"
                }
                if (field.allowCustom) {
                    items += customSheetLabel
                }
                val selectedIndex = when {
                    field.allowCustom && customModeActive -> field.options.size
                    selectedOptionIndex >= 0 -> selectedOptionIndex
                    field.allowCustom -> field.options.size
                    else -> -1
                }
                val sheetState = settingsChoiceSheetState(
                    title = label,
                    items = items,
                    selectedIndex = selectedIndex
                ) { selected ->
                    val option = field.options.getOrNull(selected)
                    if (option != null) {
                        onCustomModeChange(field.key, false)
                        onValueChange(field.key, ConfigValue.StringValue(option.value))
                    } else if (field.allowCustom) {
                        onCustomModeChange(field.key, true)
                    }
                }
                onChoiceSheetChange(sheetState)
            }
            SettingsPreference(
                entry = SettingsEntry.Action(
                    id = "schema_${field.key}",
                    titleRes = 0,
                    title = label,
                    summary = summary,
                    enabled = enabled && (field.options.isNotEmpty() || field.allowCustom),
                    onClick = openChoice
                ),
                index = index,
                count = count
            )
        }

        ConfigFieldType.MULTI_SELECT -> {
            val selectedValues = field.effectiveStringList(values)
            val optionValues = field.options.map { it.value }
            val optionLabels = field.options.map { it.label.resolveLocalizedText() }
            val customValues = field.customValues(values)
            val customLabel = stringResource(R.string.plugin_config_select_custom)
            val displayValues = selectedValues.map { value ->
                optionLabels.getOrNull(optionValues.indexOf(value)) ?: value
            }.ifEmpty { if (customModeActive) listOf(customLabel) else listOfNotNull(placeholder) }
            val summary = combineSummary(displayValues.joinToString(", "), description)
            val confirmText = stringResource(R.string.btn_confirm)
            val cancelText = stringResource(R.string.btn_cancel)
            val maxSelectionMessage = selectionLimit?.let {
                stringResource(R.string.plugin_config_multi_select_max, it)
            }
            val optionEntries = field.options.mapIndexed { optionIndex, option ->
                combineSummary(optionLabels[optionIndex], option.description?.resolveLocalizedText())
                    ?: optionLabels[optionIndex]
            }
            val openMultiChoice = {
                if (selectionLimit == 1 && !field.allowCustom && placeholder != null) {
                    onChoiceSheetChange(
                        settingsChoiceSheetState(
                            title = label,
                            items = listOf(placeholder) + optionEntries,
                            selectedIndex = 1 + optionValues.indexOf(selectedValues.firstOrNull())
                        ) { selected ->
                            val next = optionValues.getOrNull(selected - 1)
                            onValueChange(field.key, ConfigValue.StringListValue(listOfNotNull(next)))
                        }
                    )
                } else {
                    val extras = if (field.allowCustom) listOf(customLabel) else customValues
                    val items = optionEntries + extras
                    val allValues = if (field.allowCustom) optionValues else optionValues + customValues
                    val customIndex = optionValues.size
                    val selectedOrder = selectedValues.mapNotNull { value ->
                        allValues.indexOf(value).takeIf { it >= 0 }
                    }
                    val selected = if (field.allowCustom && customModeActive) {
                        selectedOrder + customIndex
                    } else {
                        selectedOrder
                    }
                    onMultiChoiceSheetChange(
                        SettingsMultiChoiceSheetState(
                            title = label,
                            items = items,
                            checkedIndices = selected.toSet(),
                            selectedOrder = selected,
                            confirmText = confirmText,
                            cancelText = cancelText,
                            maxSelectionCount = selectionLimit,
                            maxSelectionMessage = maxSelectionMessage,
                            onSelectionRejected = { message ->
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            },
                            onConfirm = { selectedIndices ->
                                val keepCustom = field.allowCustom && customIndex in selectedIndices
                                val indices = if (field.maxSelectionWhen != null || field.allowCustom) {
                                    selectedIndices
                                } else {
                                    selectedIndices.sorted()
                                }
                                val nextValues = indices.mapNotNull { allValues.getOrNull(it) }
                                onCustomModeChange(field.key, keepCustom)
                                onValueChange(
                                    field.key,
                                    ConfigValue.StringListValue(
                                        if (keepCustom) nextValues + customValues else nextValues
                                    )
                                )
                                true
                            }
                        )
                    )
                }
            }
            SettingsPreference(
                entry = SettingsEntry.Action(
                    id = "schema_${field.key}",
                    titleRes = 0,
                    title = label,
                    summary = summary,
                    enabled = enabled && (optionEntries.isNotEmpty() || customValues.isNotEmpty() || field.allowCustom),
                    onClick = openMultiChoice
                ),
                index = index,
                count = count
            )
        }

        ConfigFieldType.SWITCH -> {
            val checked = field.effectiveBoolean(values)
            val explainer = field.explainer
            val explainerTitle = explainer?.title?.resolveLocalizedText()?.ifBlank { label } ?: label
            val explainerOffDescription = explainer?.offDesc?.resolveLocalizedText()
            val explainerOnDescription = explainer?.onDesc?.resolveLocalizedText()
            SettingsPreference(
                entry = SettingsEntry.Switch(
                    id = "schema_${field.key}",
                    titleRes = 0,
                    title = label,
                    summary = description,
                    enabled = enabled,
                    checked = checked,
                    onCheckedChange = { next ->
                        if (explainerOffDescription != null && explainerOnDescription != null) {
                            onExplainerDialogChange(
                                settingsFeatureExplainerDialogState(
                                    context = context,
                                    title = explainerTitle,
                                    offDescription = explainerOffDescription,
                                    onDescription = explainerOnDescription,
                                    currentState = checked,
                                    preferenceKey = explainerPreferenceKey(field.key),
                                    onConfirm = { onValueChange(field.key, ConfigValue.BooleanValue(next)) }
                                )
                            )
                        } else {
                            onValueChange(field.key, ConfigValue.BooleanValue(next))
                        }
                    }
                ),
                index = index,
                count = count
            )
        }

        ConfigFieldType.INT -> {
            SchemaIntFieldRow(
                uiMode = uiMode,
                title = label,
                description = description,
                value = field.effectiveInt(values),
                min = field.min,
                max = field.max,
                step = field.step,
                enabled = enabled,
                index = index,
                count = count,
                onValueChange = { updated ->
                    onValueChange(field.key, ConfigValue.IntValue(updated))
                }
            )
        }

        ConfigFieldType.SLIDER -> {
            val range = checkNotNull(field.sliderRange)
            val defaultValue = checkNotNull(field.defaultValue.asDecimalOrNull())
            val current = field.effectiveConfigValue(values).asDecimalOrNull() ?: defaultValue
            val start = BigDecimal.valueOf(range.min)
            val step = BigDecimal.valueOf(range.step)
            fun valueAt(position: Float): BigDecimal = start + step * BigDecimal.valueOf(position.roundToInt().toLong())
            SettingsSliderPreference(
                uiMode = uiMode,
                title = label,
                valueLabel = { valueAt(it).stripTrailingZeros().toPlainString() },
                value = ((current.coerceIn(range.min, range.max) - range.min) / range.step).toFloat(),
                valueRange = 0f..range.intervals.toFloat(),
                steps = range.intervals - 1,
                index = index,
                count = count,
                enabled = enabled,
                onValueChange = { onValueChange(field.key, ConfigValue.DecimalValue(valueAt(it).toDouble())) }
            )
        }

        ConfigFieldType.ACTION_LINK -> {
            val url = field.url?.resolveLocalizedText()?.trim().orEmpty()
            SettingsPreference(
                entry = SettingsEntry.Action(
                    id = "schema_${field.key}",
                    titleRes = 0,
                    title = label,
                    summary = description,
                    enabled = enabled && url.isNotEmpty(),
                    onClick = { onOpenUrl(url) }
                ),
                index = index,
                count = count
            )
        }
    }
}

@Composable
private fun SchemaCustomMultiSelectInput(
    uiMode: BibiUiMode,
    field: ConfigFieldSpec,
    values: Map<String, ConfigValue>,
    enabled: Boolean,
    index: Int,
    count: Int,
    onValueChange: (String, ConfigValue) -> Unit
) {
    val current = field.customValues(values)
    var draft by remember(field.key) { mutableStateOf(current.joinToString(", ")) }
    LaunchedEffect(current) {
        if (parseCustomSelections(draft) != current) draft = current.joinToString(", ")
    }
    SettingsTextField(
        uiMode = uiMode,
        value = draft,
        onValueChange = { updated ->
            draft = updated
            val presets = field.effectiveStringList(values) - current.toSet()
            onValueChange(
                field.key,
                ConfigValue.StringListValue((presets + parseCustomSelections(updated)).distinct())
            )
        },
        label = field.customPlaceholder?.resolveLocalizedText() ?: stringResource(R.string.plugin_config_custom_value),
        enabled = enabled,
        index = index,
        count = count
    )
}

private fun parseCustomSelections(raw: String): List<String> = raw.split(',', '，').map(String::trim).filter(String::isNotEmpty).distinct()

private fun ConfigFieldSpec.customValues(values: Map<String, ConfigValue>): List<String> = effectiveStringList(values)
    .filterNot { value -> options.any { it.value == value } }

@Composable
private fun SchemaCustomSelectInput(
    uiMode: BibiUiMode,
    field: ConfigFieldSpec,
    values: Map<String, ConfigValue>,
    enabled: Boolean,
    index: Int,
    count: Int,
    onValueChange: (String, ConfigValue) -> Unit
) {
    val current = field.effectiveString(values)
    val currentIsPreset = field.options.any { it.value == current }
    val initialDraft = if (currentIsPreset) "" else current
    var draft by remember(field.key) { mutableStateOf(initialDraft) }
    LaunchedEffect(current) {
        val nextDraft = if (field.options.any { it.value == current }) "" else current
        if (draft != nextDraft) {
            draft = nextDraft
        }
    }
    val placeholder = field.customPlaceholder?.resolveLocalizedText()?.takeIf { it.isNotBlank() }
        ?: field.placeholder?.resolveLocalizedText()?.takeIf { it.isNotBlank() }
    val fieldRegex = remember(field.key, field.regex) {
        field.regex?.let { pattern -> runCatching { Regex(pattern) }.getOrNull() }
    }
    val validationMessage = when {
        field.required && draft.isBlank() -> stringResource(R.string.plugin_config_required)
        fieldRegex != null && draft.isNotEmpty() && !fieldRegex.matches(draft) ->
            stringResource(R.string.plugin_config_invalid_format)
        else -> null
    }
    SettingsTextField(
        uiMode = uiMode,
        value = draft,
        onValueChange = { updated ->
            draft = updated
            if (updated.isNotEmpty()) {
                onValueChange(field.key, ConfigValue.StringValue(updated))
            }
        },
        label = stringResource(R.string.plugin_config_custom_value),
        enabled = enabled,
        placeholder = placeholder,
        helper = validationMessage,
        singleLine = true,
        keyboardType = if (field.role == ConfigFieldRole.ENDPOINT) {
            KeyboardType.Uri
        } else {
            KeyboardType.Text
        },
        index = index,
        count = count
    )
}

private fun combineSummary(primary: String?, secondary: String?): String? {
    val parts = ArrayList<String>(2)
    if (!primary.isNullOrBlank()) parts += primary
    if (!secondary.isNullOrBlank()) parts += secondary
    return if (parts.isEmpty()) null else parts.joinToString("\n")
}

internal fun ConfigFieldSpec.effectiveConfigValue(values: Map<String, ConfigValue>): ConfigValue? = values[key] ?: defaultValue

private fun ConfigFieldSpec.effectiveString(values: Map<String, ConfigValue>): String = (effectiveConfigValue(values) as? ConfigValue.StringValue)?.value.orEmpty()

private fun ConfigFieldSpec.effectiveStringList(values: Map<String, ConfigValue>): List<String> = (effectiveConfigValue(values) as? ConfigValue.StringListValue)?.value.orEmpty()

private fun ConfigFieldSpec.secretLines(values: Map<String, ConfigValue>): List<String> = when (val saved = effectiveConfigValue(values)) {
    is ConfigValue.StringListValue -> parseSecretLines(saved.value.joinToString("\n"))
    is ConfigValue.StringValue -> parseSecretLines(saved.value)
    else -> emptyList()
}

private fun parseSecretLines(value: String): List<String> = value.lineSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .toList()

private fun ConfigFieldSpec.effectiveBoolean(values: Map<String, ConfigValue>): Boolean = (effectiveConfigValue(values) as? ConfigValue.BooleanValue)?.value ?: false

private fun ConfigFieldSpec.effectiveInt(values: Map<String, ConfigValue>): Int = when (val effective = effectiveConfigValue(values)) {
    is ConfigValue.IntValue -> effective.value
    is ConfigValue.DecimalValue -> effective.value.toInt()
    else -> min ?: 0
}

internal fun isConfigFieldVisible(
    field: ConfigFieldSpec,
    allFields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>
): Boolean = field.isVisible(allFields, values)

internal fun isSchemaRequiredConfigSatisfied(
    fields: List<ConfigFieldSpec>,
    activeValues: Map<String, ConfigValue>
): Boolean = fields.areRequiredFieldsSatisfied(activeValues)

private data class ResolvedLocalizedText(
    val resourceResId: Int? = null,
    val text: String? = null
)

@Composable
internal fun LocalizedText.resolveLocalizedText(): String {
    val resolved = matchLocalizedText(LocalConfiguration.current.locales[0])
    resolved.resourceResId?.let { return stringResource(it) }
    return resolved.text ?: default
}

internal fun LocalizedText.resolveLocalizedText(context: Context): String {
    val resolved = matchLocalizedText(context.resources.configuration.locales[0])
    resolved.resourceResId?.let { return context.getString(it) }
    return resolved.text ?: default
}

private fun LocalizedText.matchLocalizedText(locale: Locale): ResolvedLocalizedText {
    val candidates = localizedLocaleCandidates(locale)
    for (candidate in candidates) {
        val resourceEntry = translationResIds.entries.firstOrNull { (key, _) ->
            normalizeLocaleKey(key) == candidate
        }
        if (resourceEntry != null) {
            return ResolvedLocalizedText(resourceResId = resourceEntry.value)
        }
    }
    for (candidate in candidates) {
        val translationEntry = translations.entries.firstOrNull { (key, _) ->
            normalizeLocaleKey(key) == candidate
        }
        if (translationEntry != null && translationEntry.value.isNotBlank()) {
            return ResolvedLocalizedText(text = translationEntry.value)
        }
    }
    stringResId?.let { return ResolvedLocalizedText(resourceResId = it) }
    return ResolvedLocalizedText(text = default)
}

private fun localizedLocaleCandidates(locale: Locale): List<String> {
    val candidates = LinkedHashSet<String>()
    candidates += normalizeLocaleKey(locale.toLanguageTag())
    if (locale.script.isNotBlank()) {
        candidates += normalizeLocaleKey("${locale.language}-${locale.script}")
        if (locale.country.isNotBlank()) {
            candidates += normalizeLocaleKey("${locale.language}-${locale.script}-${locale.country}")
        }
    }
    if (locale.country.isNotBlank()) {
        candidates += normalizeLocaleKey("${locale.language}-${locale.country}")
    }
    candidates += normalizeLocaleKey(locale.language)
    return candidates.toList()
}

private fun normalizeLocaleKey(raw: String): String = raw.trim().lowercase().replace('_', '-')
