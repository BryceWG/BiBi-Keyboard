// Declarative provider configuration schema rendered by the host settings UI.
package com.brycewg.asrkb.asr.provider

internal enum class ConfigFieldType {
    TEXT,
    SECRET,
    SECRET_LIST,
    SELECT,
    MULTI_SELECT,
    SWITCH,
    INT,
    SLIDER,
    ACTION_LINK
}

internal enum class ConfigFieldRole {
    CREDENTIAL,
    ENDPOINT,
    MODEL,
    LANGUAGE,
    PROMPT,
    STREAMING_TOGGLE,
    RUNTIME_OPTION
}

internal sealed interface ConfigValue {
    data class StringValue(val value: String) : ConfigValue

    data class IntValue(val value: Int) : ConfigValue

    data class DecimalValue(val value: Double) : ConfigValue

    data class BooleanValue(val value: Boolean) : ConfigValue

    data class StringListValue(val value: List<String>) : ConfigValue
}

internal data class VisibilityCondition(
    val field: String,
    val equals: ConfigValue? = null,
    val notEquals: ConfigValue? = null,
    val inValues: List<ConfigValue>? = null,
    val custom: Boolean? = null
)

internal data class ConditionalSelectionLimit(val condition: VisibilityCondition, val count: Int)

internal data class SelectOption(
    val value: String,
    val label: LocalizedText,
    val description: LocalizedText? = null
)

internal data class SwitchExplainer(
    val title: LocalizedText? = null,
    val offDesc: LocalizedText,
    val onDesc: LocalizedText
)

internal data class ConfigSliderRange(val min: Double, val max: Double, val step: Double, val intervals: Int)

internal data class ConfigFieldSpec(
    val key: String,
    val type: ConfigFieldType,
    val label: LocalizedText,
    val description: LocalizedText? = null,
    val placeholder: LocalizedText? = null,
    val role: ConfigFieldRole? = null,
    val required: Boolean = false,
    val defaultValue: ConfigValue? = null,
    val multiline: Boolean = false,
    val regex: String? = null,
    val options: List<SelectOption> = emptyList(),
    val allowCustom: Boolean = false,
    val customPlaceholder: LocalizedText? = null,
    val maxSelection: Int? = null,
    val min: Int? = null,
    val max: Int? = null,
    val step: Int? = null,
    val explainer: SwitchExplainer? = null,
    val url: LocalizedText? = null,
    val visibleWhen: List<VisibilityCondition> = emptyList(),
    val sliderRange: ConfigSliderRange? = null,
    val maxSelectionWhen: ConditionalSelectionLimit? = null
)

internal fun ConfigValue?.asDecimalOrNull(): Double? = when (this) {
    is ConfigValue.IntValue -> value.toDouble()
    is ConfigValue.DecimalValue -> value
    is ConfigValue.StringValue -> value.toDoubleOrNull()?.takeIf(Double::isFinite)
    else -> null
}

internal fun List<ConfigFieldSpec>.withConfigDefaults(
    values: Map<String, ConfigValue>
): Map<String, ConfigValue> {
    val missingDefaults = filter { it.key !in values && it.defaultValue != null }
    if (missingDefaults.isEmpty()) return values
    return values + missingDefaults.associate { field -> field.key to checkNotNull(field.defaultValue) }
}

internal fun ProviderConfigStore.readEffectiveActiveValues(
    providerId: ProviderId,
    schema: List<ConfigFieldSpec>
): Map<String, ConfigValue> = schema.withConfigDefaults(readActiveValues(providerId).orEmpty())

internal fun VisibilityCondition.matches(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>,
    forcedCustomKeys: Set<String> = emptySet()
): Boolean {
    val spec = fields.firstOrNull { it.key == field } ?: return false
    val actual = values[field] ?: spec.defaultValue
    if (equals != null && !actual.matchesValue(equals)) return false
    if (notEquals != null && actual.matchesValue(notEquals)) return false
    if (inValues != null && inValues.none { actual.matchesValue(it) }) return false
    if (custom != null) {
        val text = (actual as? ConfigValue.StringValue)?.value?.trim()
        val isCustom = field in forcedCustomKeys || spec.options.none { it.value == text }
        if (isCustom != custom) return false
    }
    return true
}

internal fun List<VisibilityCondition>.matchesAll(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>,
    forcedCustomKeys: Set<String> = emptySet()
): Boolean {
    if (isEmpty()) return true
    val effectiveValues = fields.withConfigDefaults(values)
    return all { it.matches(fields, effectiveValues, forcedCustomKeys) }
}

internal fun ConfigFieldSpec.isVisible(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>,
    forcedCustomKeys: Set<String> = emptySet()
): Boolean = visibleWhen.matchesAll(fields, values, forcedCustomKeys)

internal fun ConfigFieldSpec.selectionLimit(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>
): Int? = maxSelectionWhen
    ?.takeIf { it.condition.matches(fields, fields.withConfigDefaults(values), emptySet()) }
    ?.count
    ?: maxSelection

internal fun List<ConfigFieldSpec>.areRequiredFieldsSatisfied(values: Map<String, ConfigValue>): Boolean {
    val effectiveValues = withConfigDefaults(values)
    for (field in this) {
        if (!field.required || !field.isVisible(this, effectiveValues)) continue
        val value = effectiveValues[field.key] ?: field.defaultValue
        if (!value.isRequiredValueSatisfied()) return false
    }
    return true
}

private fun ConfigValue?.isRequiredValueSatisfied(): Boolean = when (this) {
    null -> false
    is ConfigValue.StringValue -> value.isNotBlank()
    is ConfigValue.StringListValue -> value.any { it.isNotBlank() }
    is ConfigValue.BooleanValue,
    is ConfigValue.IntValue,
    is ConfigValue.DecimalValue -> true
}

internal fun normalizeConstrainedConfigValues(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>
): Map<String, ConfigValue> {
    val updates = buildMap {
        for (field in fields) {
            if (field.maxSelectionWhen == null || !field.isVisible(fields, values)) continue
            val selected = values[field.key] as? ConfigValue.StringListValue ?: continue
            val allowed = field.options.mapTo(hashSetOf()) { it.value }
            val limit = field.selectionLimit(fields, values)
            val valid = selected.value.filter { field.allowCustom || it in allowed }.distinct()
            val normalized = if (limit == null) valid else valid.take(limit)
            if (normalized != selected.value) {
                put(field.key, ConfigValue.StringListValue(normalized))
            }
        }
    }
    return if (updates.isEmpty()) values else values + updates
}

private fun ConfigValue?.matchesValue(expected: ConfigValue): Boolean = when {
    this is ConfigValue.IntValue && expected is ConfigValue.DecimalValue -> value.toDouble() == expected.value
    this is ConfigValue.DecimalValue && expected is ConfigValue.IntValue -> value == expected.value.toDouble()
    else -> this == expected
}
