/**
 * Compose 设置页文本输入组件，统一 Material 与 Miuix 的输入框密度。
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextFieldColors
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsTextField(
    uiMode: BibiUiMode,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    password: Boolean = false,
    placeholder: String? = null,
    helper: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardType: KeyboardType = KeyboardType.Text,
    keyboardOptions: KeyboardOptions? = null,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation? = null,
    index: Int = 0,
    count: Int = 1,
    materialContainer: Boolean = true,
    applyEdgePadding: Boolean = true,
    topPadding: Dp? = null,
    bottomPadding: Dp? = null,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = SettingsLayoutMetrics.TextFieldHorizontalPadding,
        vertical = SettingsLayoutMetrics.TextFieldVerticalPadding
    )
) {
    var passwordVisible by remember(password) { mutableStateOf(false) }
    val hapticTap = LocalSettingsHapticTap.current
    val togglePasswordVisibility = {
        hapticTap()
        passwordVisible = !passwordVisible
    }
    val showPasswordToggle = password && enabled
    val passwordToggleLabel = stringResource(
        if (passwordVisible) {
            R.string.cd_hide_password
        } else {
            R.string.cd_show_password
        }
    )
    val passwordToggleIcon = if (passwordVisible) {
        Icons.Rounded.VisibilityOff
    } else {
        Icons.Rounded.Visibility
    }
    val resolvedVisualTransformation = visualTransformation ?: if (password) {
        if (passwordVisible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        }
    } else {
        VisualTransformation.None
    }
    val effectiveKeyboardType = if (password && keyboardType == KeyboardType.Text) {
        KeyboardType.Password
    } else {
        keyboardType
    }
    val resolvedKeyboardOptions = keyboardOptions ?: KeyboardOptions(
        keyboardType = effectiveKeyboardType,
        imeAction = if (singleLine) ImeAction.Done else ImeAction.None
    )
    val miuixHelper = helper ?: placeholder
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()
    val layoutDirection = LocalLayoutDirection.current
    val materialLabelCutoutInset = if (uiMode == BibiUiMode.Material) {
        materialTextFieldLabelCutoutTopInset()
    } else {
        0.dp
    }
    val effectiveContentPadding = contentPadding.adjustedTextFieldPadding(
        layoutDirection = layoutDirection,
        index = index,
        count = count,
        applyEdgePadding = applyEdgePadding,
        horizontalEdges = materialContainer,
        verticalEdges = uiMode != BibiUiMode.Material,
        topPadding = topPadding,
        bottomPadding = bottomPadding,
        materialTopInset = materialLabelCutoutInset
    )
    val containerModifier = modifier
        .fillMaxWidth()
        .bringIntoViewRequester(bringIntoViewRequester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                coroutineScope.launch {
                    delay(250)
                    bringIntoViewRequester.bringIntoView()
                }
            }
        }
    val fieldModifier = containerModifier.padding(effectiveContentPadding)

    when (uiMode) {
        BibiUiMode.Material -> {
            val containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(
                SettingsLayoutMetrics.MaterialSectionElevation
            )
            val content: @Composable () -> Unit = {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(effectiveContentPadding),
                    enabled = enabled,
                    readOnly = readOnly,
                    label = { Text(label) },
                    placeholder = placeholder?.let { { Text(it) } },
                    supportingText = helper?.let { { Text(it) } },
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    shape = RoundedCornerShape(SettingsLayoutMetrics.TextFieldCorner),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = containerColor,
                        unfocusedContainerColor = containerColor,
                        disabledContainerColor = containerColor
                    ),
                    visualTransformation = resolvedVisualTransformation,
                    keyboardOptions = resolvedKeyboardOptions,
                    keyboardActions = keyboardActions,
                    trailingIcon = if (showPasswordToggle) {
                        {
                            IconButton(onClick = togglePasswordVisibility) {
                                Icon(
                                    imageVector = passwordToggleIcon,
                                    contentDescription = passwordToggleLabel
                                )
                            }
                        }
                    } else {
                        null
                    }
                )
            }
            if (materialContainer) {
                SettingsMaterialItemSurface(
                    index = index,
                    count = count,
                    modifier = containerModifier
                ) {
                    content()
                }
            } else {
                Column(modifier = containerModifier) {
                    content()
                }
            }
        }

        BibiUiMode.Miuix -> Column(
            modifier = fieldModifier
        ) {
            SingleLineLabelMiuixTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                readOnly = readOnly,
                label = label,
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                cornerRadius = SettingsLayoutMetrics.TextFieldCorner,
                visualTransformation = resolvedVisualTransformation,
                keyboardOptions = resolvedKeyboardOptions,
                keyboardActions = keyboardActions,
                trailingIcon = if (showPasswordToggle) {
                    {
                        MiuixIconButton(onClick = togglePasswordVisibility) {
                            MiuixIcon(
                                imageVector = passwordToggleIcon,
                                contentDescription = passwordToggleLabel,
                                modifier = Modifier.size(20.dp),
                                tint = MiuixTheme.colorScheme.onSurfaceVariantActions
                            )
                        }
                    }
                } else {
                    null
                }
            )
            if (!miuixHelper.isNullOrBlank()) {
                MiuixText(
                    text = miuixHelper,
                    modifier = Modifier.padding(top = 6.dp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = MiuixTheme.textStyles.footnote1
                )
            }
        }
    }
}

private enum class MiuixLabelAnimState { Hidden, Placeholder, Normal, Floating }

/**
 * 复刻 Miuix TextField 的原生外观与浮标动画，仅将框内浮标限制为单行省略显示。
 */
@Composable
private fun SingleLineLabelMiuixTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: DpSize = DpSize(16.dp, 16.dp),
    colors: TextFieldColors = TextFieldDefaults.textFieldColors(),
    cornerRadius: Dp = TextFieldDefaults.CornerRadius,
    label: String = "",
    useLabelAsPlaceholder: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MiuixTheme.textStyles.main,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val labelState = remember(value, label, useLabelAsPlaceholder) {
        when {
            label.isEmpty() -> MiuixLabelAnimState.Hidden
            useLabelAsPlaceholder && value.isNotEmpty() -> MiuixLabelAnimState.Placeholder
            value.isNotEmpty() -> MiuixLabelAnimState.Floating
            else -> MiuixLabelAnimState.Normal
        }
    }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val contentColor = LocalContentColor.current
    val resolvedTextStyle = remember(textStyle, contentColor) {
        val textColor = textStyle.color.takeOrElse { contentColor }
        textStyle.copy(textColor)
    }
    BasicTextField(
        value = value,
        onValueChange = currentOnValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = resolvedTextStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        cursorBrush = SolidColor(colors.borderColor),
        decorationBox = @Composable { innerTextField ->
            val borderWidth by animateDpAsState(if (isFocused) 2.dp else 0.dp)
            val borderColor by animateColorAsState(
                if (isFocused) colors.borderColor else colors.backgroundColor
            )
            val labelAnim by animateDpAsState(
                when (labelState) {
                    MiuixLabelAnimState.Floating -> -insideMargin.height / 2
                    else -> 0.dp
                }
            )
            val labelFontSize by animateDpAsState(
                if (labelState == MiuixLabelAnimState.Floating) 10.dp else 17.dp
            )
            val hasLeadingIcon = leadingIcon != null
            val hasTrailingIcon = trailingIcon != null
            val paddingModifier = remember(hasLeadingIcon, hasTrailingIcon, insideMargin) {
                when {
                    !hasLeadingIcon && !hasTrailingIcon ->
                        Modifier.padding(insideMargin.width, vertical = insideMargin.height)
                    !hasLeadingIcon ->
                        Modifier
                            .padding(start = insideMargin.width)
                            .padding(vertical = insideMargin.height)
                    !hasTrailingIcon ->
                        Modifier
                            .padding(end = insideMargin.width)
                            .padding(vertical = insideMargin.height)
                    else -> Modifier.padding(vertical = insideMargin.height)
                }
            }
            Box(
                modifier = Modifier
                    .squircleBackground(color = colors.backgroundColor, cornerRadius = cornerRadius)
                    .squircleBorder(
                        width = borderWidth,
                        color = borderColor,
                        cornerRadius = cornerRadius
                    ),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    leadingIcon?.invoke()
                    Box(
                        modifier = Modifier.weight(1f).then(paddingModifier),
                        contentAlignment = Alignment.TopStart
                    ) {
                        if (labelState != MiuixLabelAnimState.Hidden &&
                            labelState != MiuixLabelAnimState.Placeholder
                        ) {
                            MiuixText(
                                text = label,
                                fontSize = labelFontSize.value.sp,
                                color = colors.labelColor,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.offset { IntOffset(0, labelAnim.roundToPx()) },
                                textAlign = TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier.offset(
                                y = if (labelState == MiuixLabelAnimState.Floating) {
                                    insideMargin.height / 2
                                } else {
                                    0.dp
                                }
                            ),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            innerTextField()
                        }
                    }
                    trailingIcon?.invoke()
                }
            }
        }
    )
}

/**
 * Material 3 的 OutlinedTextField 会在 Cutout 标签上方保留半个标签高度，
 * 该留白位于组件内部；先从外部顶部间距中扣除，避免输入框视觉上下不居中。
 */
@Composable
private fun materialTextFieldLabelCutoutTopInset(): Dp {
    val lineHeight = MaterialTheme.typography.bodySmall.lineHeight
    val resolvedLineHeight = if (lineHeight.isSp) lineHeight else 16.sp
    return with(LocalDensity.current) { resolvedLineHeight.toDp() / 2 }
}

private fun PaddingValues.adjustedTextFieldPadding(
    layoutDirection: LayoutDirection,
    index: Int,
    count: Int,
    applyEdgePadding: Boolean,
    horizontalEdges: Boolean,
    verticalEdges: Boolean,
    topPadding: Dp?,
    bottomPadding: Dp?,
    materialTopInset: Dp
): PaddingValues {
    val safeCount = count.coerceAtLeast(1)
    val edgePadding = SettingsLayoutMetrics.TextFieldEdgePadding
    val baseStart = calculateStartPadding(layoutDirection)
    val baseEnd = calculateEndPadding(layoutDirection)
    val baseTop = calculateTopPadding()
    val baseBottom = calculateBottomPadding()
    val resolvedTop = topPadding ?: if (applyEdgePadding && verticalEdges && index <= 0) {
        maxOf(baseTop, edgePadding)
    } else {
        baseTop
    }
    val resolvedBottom = bottomPadding ?: if (applyEdgePadding && verticalEdges && index >= safeCount - 1) {
        maxOf(baseBottom, edgePadding)
    } else {
        baseBottom
    }
    return PaddingValues(
        start = if (applyEdgePadding && horizontalEdges) maxOf(baseStart, edgePadding) else baseStart,
        top = maxOf(0.dp, resolvedTop - materialTopInset),
        end = if (applyEdgePadding && horizontalEdges) maxOf(baseEnd, edgePadding) else baseEnd,
        bottom = resolvedBottom
    )
}
