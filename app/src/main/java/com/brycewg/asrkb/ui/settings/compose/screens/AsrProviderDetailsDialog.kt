// Shared detail, install confirm, action confirm and notice dialogs for plugin market and provider manager screens.
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.plugin.formatPluginSourceLabel
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.ui.AsrVendorTag
import com.brycewg.asrkb.ui.settings.compose.components.ChoiceTags
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsAlertDialog
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsDialogExitEffect
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.ProviderIconBadge
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceTag
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.components.animateSettingsDialogExitAlpha
import com.brycewg.asrkb.ui.settings.compose.components.rememberSettingsDialogExitController
import com.brycewg.asrkb.ui.settings.compose.components.resolveLocalizedText
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class ProviderDetailsDialogModel(
    val key: Any,
    val icon: PluginIconSpec?,
    val isLocal: Boolean,
    val name: String,
    val idText: String,
    val metaLines: List<String>,
    val description: String?,
    val releaseNotes: String? = null,
    val tags: List<SettingsChoiceTag>,
    val capabilities: List<SettingsChoiceTag>,
    val showCapabilitiesSection: Boolean = true,
    val footerLines: List<String> = emptyList()
)

@Composable
internal fun ProviderDetailsDialog(
    uiMode: BibiUiMode,
    dialogTitle: String,
    model: ProviderDetailsDialogModel,
    actions: List<SettingsDialogAction>,
    onDismiss: () -> Unit
) {
    val exit = rememberSettingsDialogExitController(model.key)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val wrappedActions = actions.map { action ->
        action.copy(
            onClick = {
                exit.dismiss {
                    currentOnDismiss()
                    action.onClick()
                }
            }
        )
    }
    val content: @Composable (Modifier) -> Unit = { modifier ->
        ProviderDetailsDialogContent(
            uiMode = uiMode,
            model = model,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = SettingsLayoutMetrics.DialogContentMaxHeight)
                .verticalScroll(rememberScrollState())
        )
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "ProviderDetailsDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = dialogTitle,
                onDismissRequest = { exit.dismiss { currentOnDismiss() } },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                maxWidth = 420.dp,
                text = { content(Modifier) },
                hasButtons = wrappedActions.isNotEmpty(),
                buttons = {
                    SettingsDialogActionRow(
                        uiMode = BibiUiMode.Material,
                        actions = wrappedActions
                    )
                }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = { exit.dismiss { currentOnDismiss() } },
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            val spacing = SettingsLayoutMetrics.ComponentSpacing
            MiuixDialogTitle(text = dialogTitle, horizontalPadding = spacing)
            content(Modifier.padding(horizontal = spacing))
            if (wrappedActions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(SettingsLayoutMetrics.DialogContentBottomPadding))
                SettingsDialogActionRow(
                    uiMode = BibiUiMode.Miuix,
                    actions = wrappedActions,
                    modifier = Modifier.padding(horizontal = spacing)
                )
            }
        }
    }
}

@Composable
private fun ProviderDetailsDialogContent(
    uiMode: BibiUiMode,
    model: ProviderDetailsDialogModel,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderIconBadge(
                uiMode = uiMode,
                icon = model.icon,
                isLocal = model.isLocal,
                size = 48.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                DetailsTitleText(
                    uiMode = uiMode,
                    text = model.name,
                    maxLines = 2
                )
                DetailsSecondaryText(
                    uiMode = uiMode,
                    text = model.idText,
                    maxLines = 1
                )
            }
        }
        if (model.metaLines.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                model.metaLines.forEach { line ->
                    DetailsSecondaryText(uiMode = uiMode, text = line)
                }
            }
        }
        if (!model.description.isNullOrBlank()) {
            DetailsBodyText(uiMode = uiMode, text = model.description)
        }
        if (!model.releaseNotes.isNullOrBlank()) {
            ReleaseNotesSection(uiMode = uiMode, text = model.releaseNotes)
        }
        if (model.tags.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DetailsSectionTitle(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_market_details_tags)
                )
                ChoiceTags(tags = model.tags, modifier = Modifier.fillMaxWidth())
            }
        }
        if (model.showCapabilitiesSection) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DetailsSectionTitle(
                    uiMode = uiMode,
                    text = stringResource(R.string.asr_plugin_market_details_capabilities)
                )
                if (model.capabilities.isNotEmpty()) {
                    ChoiceTags(tags = model.capabilities, modifier = Modifier.fillMaxWidth())
                } else {
                    DetailsSecondaryText(
                        uiMode = uiMode,
                        text = stringResource(R.string.asr_plugin_market_details_capabilities_none)
                    )
                }
            }
        }
        if (model.footerLines.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                model.footerLines.forEach { line ->
                    DetailsSecondaryText(uiMode = uiMode, text = line)
                }
            }
        }
    }
}

private data class CapabilityTagStyle(
    @param:StringRes val labelRes: Int,
    @param:ColorRes val bgColorResId: Int,
    @param:ColorRes val textColorResId: Int
)

private fun capabilityTagStyleForRaw(raw: String): CapabilityTagStyle? = when (raw.trim().lowercase(Locale.ROOT)) {
    "batch" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_batch,
        bgColorResId = R.color.asr_tag_bg_non_streaming,
        textColorResId = R.color.asr_tag_fg_non_streaming
    )

    "streaming" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_streaming,
        bgColorResId = R.color.asr_tag_bg_streaming,
        textColorResId = R.color.asr_tag_fg_streaming
    )

    "pseudo_streaming" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_pseudo_streaming,
        bgColorResId = R.color.asr_tag_bg_pseudo_streaming,
        textColorResId = R.color.asr_tag_fg_pseudo_streaming
    )

    "local",
    "local_sherpa" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_local,
        bgColorResId = R.color.asr_tag_bg_local,
        textColorResId = R.color.asr_tag_fg_local
    )

    "hotwords" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_hotwords,
        bgColorResId = R.color.asr_tag_bg_recommended,
        textColorResId = R.color.asr_tag_fg_recommended
    )

    "precompiled_hotwords" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_precompiled_hotwords,
        bgColorResId = R.color.asr_tag_bg_recommended,
        textColorResId = R.color.asr_tag_fg_recommended
    )

    "context_prompt" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_context_prompt,
        bgColorResId = R.color.asr_tag_bg_online,
        textColorResId = R.color.asr_tag_fg_online
    )

    "language_hint" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_language_hint,
        bgColorResId = R.color.asr_tag_bg_online,
        textColorResId = R.color.asr_tag_fg_online
    )

    "voice_edit_native" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_voice_edit_native,
        bgColorResId = R.color.asr_tag_bg_custom,
        textColorResId = R.color.asr_tag_fg_custom
    )

    "multi_profile" -> CapabilityTagStyle(
        labelRes = R.string.asr_plugin_market_capability_multi_profile,
        bgColorResId = R.color.asr_tag_bg_custom,
        textColorResId = R.color.asr_tag_fg_custom
    )

    else -> null
}

internal fun capabilityChoiceTagsFromStrings(
    context: Context,
    rawCapabilities: Collection<String>
): List<SettingsChoiceTag> = rawCapabilities.mapNotNull { raw ->
    capabilityTagStyleForRaw(raw)?.let { style ->
        SettingsChoiceTag(
            label = context.getString(style.labelRes),
            bgColorResId = style.bgColorResId,
            textColorResId = style.textColorResId
        )
    }
}.distinctBy { it.label }

internal fun capabilityChoiceTags(
    context: Context,
    capabilities: Collection<ProviderCapability>
): List<SettingsChoiceTag> {
    val ordered = listOf(
        ProviderCapability.STREAMING,
        ProviderCapability.PSEUDO_STREAMING,
        ProviderCapability.BATCH,
        ProviderCapability.LOCAL,
        ProviderCapability.HOTWORDS,
        ProviderCapability.PRECOMPILED_HOTWORDS,
        ProviderCapability.CONTEXT_PROMPT,
        ProviderCapability.LANGUAGE_HINT,
        ProviderCapability.VOICE_EDIT_NATIVE,
        ProviderCapability.MULTI_PROFILE
    )
    return ordered.filter { it in capabilities }.mapNotNull { cap ->
        capabilityTagStyleForRaw(cap.name.lowercase(Locale.ROOT))?.let { style ->
            SettingsChoiceTag(
                label = context.getString(style.labelRes),
                bgColorResId = style.bgColorResId,
                textColorResId = style.textColorResId
            )
        }
    }.distinctBy { it.label }
}

internal fun rawVendorTagsToChoiceTags(
    context: Context,
    rawTags: List<String>
): List<SettingsChoiceTag> = rawTags.mapNotNull { raw ->
    val text = raw.trim()
    if (text.isEmpty()) return@mapNotNull null
    val vendorTag = when (text.lowercase(Locale.ROOT)) {
        "online" -> AsrVendorTag.Online
        "local" -> AsrVendorTag.Local
        "recommended" -> AsrVendorTag.Recommended
        "streaming" -> AsrVendorTag.Streaming
        "non_streaming" -> AsrVendorTag.NonStreaming
        "pseudo_streaming" -> AsrVendorTag.PseudoStreaming
        "custom" -> AsrVendorTag.Custom
        "chinese_dialect" -> AsrVendorTag.ChineseDialect
        "russian" -> AsrVendorTag.Russian
        "accurate" -> AsrVendorTag.Accurate
        else -> null
    }
    if (vendorTag != null) {
        listOf(vendorTag).toChoiceTags(context, includeRecommended = true).firstOrNull()
    } else {
        SettingsChoiceTag(
            label = text,
            bgColorResId = R.color.asr_tag_bg_accurate,
            textColorResId = R.color.asr_tag_fg_accurate
        )
    }
}

@Composable
private fun ReleaseNotesSection(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    @StringRes titleRes: Int = R.string.asr_plugin_market_details_release_notes
) {
    val shape = RoundedCornerShape(12.dp)
    val containerColor = detailsCardContainerColor(uiMode)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DetailsSectionTitle(
            uiMode = uiMode,
            text = stringResource(titleRes)
        )
        when (uiMode) {
            BibiUiMode.Material -> Text(
                text = text,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium
            )

            BibiUiMode.Miuix -> MiuixText(
                text = text,
                color = MiuixTheme.colorScheme.onSurface,
                style = MiuixTheme.textStyles.body2
            )
        }
    }
}

@Composable
private fun DetailsTitleText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MiuixTheme.textStyles.body1,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailsBodyText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyLarge
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            style = MiuixTheme.textStyles.body1
        )
    }
}

@Composable
private fun DetailsSectionTitle(
    uiMode: BibiUiMode,
    text: String,
    color: Color? = null
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            color = color ?: MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleSmall
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            color = color ?: MiuixTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            style = MiuixTheme.textStyles.body1
        )
    }
}

@Composable
private fun DetailsSecondaryText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) {
                TextOverflow.Clip
            } else {
                TextOverflow.Ellipsis
            }
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) {
                TextOverflow.Clip
            } else {
                TextOverflow.Ellipsis
            }
        )
    }
}

@Composable
private fun DetailsMetaText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 2
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.body2,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailsValueText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurface,
            style = MiuixTheme.textStyles.body2
        )
    }
}

@Composable
private fun detailsCardContainerColor(uiMode: BibiUiMode): Color = when (uiMode) {
    BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    BibiUiMode.Miuix -> MiuixTheme.colorScheme.secondaryVariant
}

private data class InstallInfoRow(
    val label: String,
    val value: String
)

@Composable
internal fun ProviderManagerInstallConfirmDialog(
    uiMode: BibiUiMode,
    pending: AsrProviderManagerPendingInstall,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val exit = rememberSettingsDialogExitController(pending)
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val name = pending.displayName.resolveLocalizedText().ifBlank { pending.providerId.value }
    val isUpdate = pending.installedVersion != null
    val title = stringResource(
        if (isUpdate) {
            R.string.asr_provider_manager_update_confirm_title
        } else {
            R.string.asr_provider_manager_install_confirm_title
        }
    )
    val confirmText = stringResource(
        if (isUpdate) {
            R.string.asr_provider_manager_update_confirm_action
        } else {
            R.string.asr_provider_manager_install_confirm_action
        }
    )
    val dismissText = stringResource(R.string.btn_cancel)
    val identity = buildString {
        append(
            stringResource(
                R.string.asr_provider_manager_install_confirm_id,
                pending.providerId.value
            )
        )
        append(" · ")
        if (isUpdate) {
            append(
                stringResource(
                    R.string.asr_provider_manager_update_versions,
                    pending.installedVersion,
                    pending.version
                )
            )
        } else {
            append(
                stringResource(
                    R.string.asr_provider_manager_install_confirm_version,
                    pending.version
                )
            )
        }
    }
    val releaseNotes = pending.releaseNotes?.resolveLocalizedText()?.trim()?.takeIf { it.isNotEmpty() }
    val domainValue = if (pending.allowedDomains.isEmpty()) {
        stringResource(R.string.asr_provider_manager_install_domains_none)
    } else {
        pending.allowedDomains.sorted().joinToString(", ")
    }
    val endpointValue = stringResource(
        if (pending.allowUserConfiguredEndpointHost) {
            R.string.asr_provider_manager_install_endpoint_allowed
        } else {
            R.string.asr_provider_manager_install_endpoint_blocked
        }
    )
    val infoRows = buildList {
        pending.downloadHost?.takeIf { it.isNotBlank() }?.let { host ->
            add(
                InstallInfoRow(
                    label = stringResource(R.string.asr_provider_manager_install_label_download_source),
                    value = host
                )
            )
        }
        add(
            InstallInfoRow(
                label = stringResource(R.string.asr_provider_manager_install_label_allowed_domains),
                value = domainValue
            )
        )
        add(
            InstallInfoRow(
                label = stringResource(R.string.asr_provider_manager_install_label_custom_endpoint),
                value = endpointValue
            )
        )
    }
    val permissionChangeLines = buildList {
        if (isUpdate) {
            val addedDomains = (pending.allowedDomains - pending.previousAllowedDomains).sorted()
            if (addedDomains.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_new_domains,
                        addedDomains.joinToString(", ")
                    )
                )
            }
            if (!pending.previousAllowUserConfiguredEndpointHost &&
                pending.allowUserConfiguredEndpointHost
            ) {
                add(stringResource(R.string.asr_provider_manager_permission_endpoint_newly_allowed))
            }
            val addedCredentials =
                (pending.credentialFieldKeys - pending.previousCredentialFieldKeys).sorted()
            if (addedCredentials.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_credentials_added,
                        addedCredentials.joinToString(", ")
                    )
                )
            }
            val removedCredentials =
                (pending.previousCredentialFieldKeys - pending.credentialFieldKeys).sorted()
            if (removedCredentials.isNotEmpty()) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_credentials_removed,
                        removedCredentials.joinToString(", ")
                    )
                )
            }
        }
        val previousUpdateUrl = pending.previousUpdateUrl
        val declaredUpdateUrl = pending.declaredUpdateUrl
        if (declaredUpdateUrl != null) {
            if (previousUpdateUrl == null) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_update_source_declared,
                        formatPluginSourceLabel(declaredUpdateUrl)
                    )
                )
            } else if (declaredUpdateUrl != previousUpdateUrl) {
                add(
                    stringResource(
                        R.string.asr_provider_manager_permission_update_source_changed,
                        formatPluginSourceLabel(previousUpdateUrl),
                        formatPluginSourceLabel(declaredUpdateUrl)
                    )
                )
            }
        }
    }
    val wrappedActions = listOf(
        SettingsDialogAction(
            text = dismissText,
            onClick = { exit.dismiss { currentOnCancel() } },
            primary = false
        ),
        SettingsDialogAction(
            text = confirmText,
            onClick = { exit.dismiss { currentOnConfirm() } },
            primary = true
        )
    )
    val content: @Composable (Modifier) -> Unit = { modifier ->
        ProviderManagerInstallConfirmContent(
            uiMode = uiMode,
            pending = pending,
            name = name,
            identity = identity,
            releaseNotes = releaseNotes,
            infoRows = infoRows,
            permissionChangeLines = permissionChangeLines,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = SettingsLayoutMetrics.DialogContentMaxHeight)
                .verticalScroll(rememberScrollState())
        )
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "ProviderManagerInstallConfirmDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss { currentOnCancel() } },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                maxWidth = 420.dp,
                text = { content(Modifier) },
                hasButtons = true,
                buttons = {
                    SettingsDialogActionRow(
                        uiMode = BibiUiMode.Material,
                        actions = wrappedActions
                    )
                }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = { exit.dismiss { currentOnCancel() } },
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            val spacing = SettingsLayoutMetrics.ComponentSpacing
            MiuixDialogTitle(text = title, horizontalPadding = spacing)
            content(Modifier.padding(horizontal = spacing))
            Spacer(modifier = Modifier.height(SettingsLayoutMetrics.DialogContentBottomPadding))
            SettingsDialogActionRow(
                uiMode = BibiUiMode.Miuix,
                actions = wrappedActions,
                modifier = Modifier.padding(horizontal = spacing)
            )
        }
    }
}

@Composable
private fun ProviderManagerInstallConfirmContent(
    uiMode: BibiUiMode,
    pending: AsrProviderManagerPendingInstall,
    name: String,
    identity: String,
    releaseNotes: String?,
    infoRows: List<InstallInfoRow>,
    permissionChangeLines: List<String>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderIconBadge(
                uiMode = uiMode,
                icon = pending.icon,
                isLocal = pending.isLocal,
                size = 44.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                DetailsTitleText(
                    uiMode = uiMode,
                    text = name,
                    maxLines = 2
                )
                DetailsMetaText(
                    uiMode = uiMode,
                    text = identity,
                    maxLines = 2
                )
            }
        }
        if (!releaseNotes.isNullOrBlank()) {
            ReleaseNotesSection(
                uiMode = uiMode,
                text = releaseNotes,
                titleRes = R.string.asr_provider_manager_install_release_notes_title
            )
        }
        InstallInfoGroupCard(
            uiMode = uiMode,
            title = stringResource(R.string.asr_provider_manager_install_section_source_permissions),
            rows = infoRows
        )
        if (permissionChangeLines.isNotEmpty()) {
            InstallPermissionChangesCard(
                uiMode = uiMode,
                title = stringResource(R.string.asr_provider_manager_install_section_permission_changes),
                lines = permissionChangeLines
            )
        }
        DetailsSecondaryText(
            uiMode = uiMode,
            text = stringResource(R.string.asr_provider_manager_install_confirm_warning),
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun InstallInfoGroupCard(
    uiMode: BibiUiMode,
    title: String,
    rows: List<InstallInfoRow>,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(detailsCardContainerColor(uiMode), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        DetailsSectionTitle(uiMode = uiMode, text = title)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    DetailsSecondaryText(uiMode = uiMode, text = row.label)
                    DetailsValueText(uiMode = uiMode, text = row.value)
                }
            }
        }
    }
}

@Composable
private fun InstallPermissionChangesCard(
    uiMode: BibiUiMode,
    title: String,
    lines: List<String>,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.error.copy(alpha = 0.10f)
    }
    val accentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.error
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        DetailsSectionTitle(uiMode = uiMode, text = title, color = accentColor)
        lines.forEach { line ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top
            ) {
                when (uiMode) {
                    BibiUiMode.Material -> Text(
                        text = "•",
                        color = accentColor,
                        style = MaterialTheme.typography.bodyMedium
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = "•",
                        color = accentColor,
                        style = MiuixTheme.textStyles.body2
                    )
                }
                DetailsValueText(
                    uiMode = uiMode,
                    text = line,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

internal data class ProviderConfirmCheckbox(
    val text: String,
    val description: String? = null
)

internal data class ProviderDialogInfoCard(
    val label: String,
    val value: String
)

/**
 * Shared confirmation/notice dialog for market and provider management.
 *
 * Keeps title, body, optional info/checkbox cards, and equal-width actions on the same
 * horizontal grid in both Material and Miuix modes.
 */
@Composable
internal fun ProviderActionConfirmDialog(
    uiMode: BibiUiMode,
    dialogKey: Any?,
    title: String,
    message: String,
    confirmText: String,
    dismissText: String? = null,
    checkboxes: List<ProviderConfirmCheckbox> = emptyList(),
    infoCard: ProviderDialogInfoCard? = null,
    destructive: Boolean = false,
    onConfirm: (List<Boolean>) -> Unit,
    onDismiss: () -> Unit
) {
    val exit = rememberSettingsDialogExitController(dialogKey)
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var checkedStates by remember(dialogKey, checkboxes.size) {
        mutableStateOf(List(checkboxes.size) { false })
    }
    val dismissDialog: () -> Unit = {
        exit.dismiss { currentOnDismiss() }
    }
    val confirmDialog: () -> Unit = {
        val selected = checkedStates
        exit.dismiss { currentOnConfirm(selected) }
    }
    val toggleOption: (Int) -> Unit = { index ->
        checkedStates = checkedStates.toMutableList().also { it[index] = !it[index] }
    }
    val actions = buildList {
        if (!dismissText.isNullOrBlank()) {
            add(
                SettingsDialogAction(
                    text = dismissText,
                    onClick = dismissDialog
                )
            )
        }
        add(
            SettingsDialogAction(
                text = confirmText,
                onClick = confirmDialog,
                primary = true,
                destructive = destructive
            )
        )
    }
    val content: @Composable (Modifier) -> Unit = { modifier ->
        ProviderActionDialogContent(
            uiMode = uiMode,
            message = message,
            infoCard = infoCard,
            checkboxes = checkboxes,
            checkedStates = checkedStates,
            onToggleOption = toggleOption,
            modifier = modifier
        )
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "ProviderActionConfirmDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = dismissDialog,
                modifier = Modifier.graphicsLayer(alpha = alpha),
                maxWidth = 420.dp,
                text = { content(Modifier) },
                hasButtons = true,
                buttons = {
                    SettingsDialogActionRow(
                        uiMode = BibiUiMode.Material,
                        actions = actions
                    )
                }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = dismissDialog,
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            val spacing = SettingsLayoutMetrics.ComponentSpacing
            MiuixDialogTitle(text = title, horizontalPadding = spacing)
            content(Modifier.padding(horizontal = spacing))
            Spacer(modifier = Modifier.height(SettingsLayoutMetrics.DialogContentBottomPadding))
            SettingsDialogActionRow(
                uiMode = BibiUiMode.Miuix,
                actions = actions,
                modifier = Modifier.padding(horizontal = spacing)
            )
        }
    }
}

@Composable
internal fun ProviderNoticeDialog(
    uiMode: BibiUiMode,
    dialogKey: Any?,
    title: String,
    message: String,
    confirmText: String,
    onDismiss: () -> Unit
) {
    ProviderActionConfirmDialog(
        uiMode = uiMode,
        dialogKey = dialogKey,
        title = title,
        message = message,
        confirmText = confirmText,
        onConfirm = { onDismiss() },
        onDismiss = onDismiss
    )
}

@Composable
private fun ProviderActionDialogContent(
    uiMode: BibiUiMode,
    message: String,
    infoCard: ProviderDialogInfoCard?,
    checkboxes: List<ProviderConfirmCheckbox>,
    checkedStates: List<Boolean>,
    onToggleOption: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = SettingsLayoutMetrics.DialogContentMaxHeight)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        infoCard?.let { card ->
            ProviderDialogInfoCardBlock(uiMode = uiMode, card = card)
        }
        ProviderDialogMessageText(uiMode = uiMode, text = message)
        if (checkboxes.isNotEmpty()) {
            ProviderDialogCheckboxGroup(
                uiMode = uiMode,
                options = checkboxes,
                checkedStates = checkedStates,
                onToggleOption = onToggleOption
            )
        }
    }
}

@Composable
private fun ProviderDialogInfoCardBlock(
    uiMode: BibiUiMode,
    card: ProviderDialogInfoCard,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(detailsCardContainerColor(uiMode), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DetailsSecondaryText(uiMode = uiMode, text = card.label)
        DetailsValueText(uiMode = uiMode, text = card.value)
    }
}

@Composable
private fun ProviderDialogMessageText(
    uiMode: BibiUiMode,
    text: String,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            style = MiuixTheme.textStyles.body1
        )
    }
}

@Composable
private fun ProviderDialogCheckboxGroup(
    uiMode: BibiUiMode,
    options: List<ProviderConfirmCheckbox>,
    checkedStates: List<Boolean>,
    onToggleOption: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(detailsCardContainerColor(uiMode), shape)
    ) {
        options.forEachIndexed { index, option ->
            ProviderDialogCheckboxRow(
                uiMode = uiMode,
                text = option.text,
                description = option.description,
                checked = checkedStates.getOrElse(index) { false },
                onCheckedChange = { onToggleOption(index) }
            )
            if (index < options.lastIndex) {
                ProviderDialogGroupDivider(uiMode = uiMode)
            }
        }
    }
}

@Composable
private fun ProviderDialogCheckboxRow(
    uiMode: BibiUiMode,
    text: String,
    description: String?,
    checked: Boolean,
    onCheckedChange: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hapticTap = LocalSettingsHapticTap.current
    val toggle: (Boolean) -> Unit = {
        hapticTap()
        onCheckedChange()
    }
    val hasDescription = !description.isNullOrBlank()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = toggle
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            when (uiMode) {
                BibiUiMode.Material -> Text(
                    text = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyLarge
                )

                BibiUiMode.Miuix -> MiuixText(
                    text = text,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    style = MiuixTheme.textStyles.body1
                )
            }
            if (hasDescription) {
                when (uiMode) {
                    BibiUiMode.Material -> Text(
                        text = description.orEmpty(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )

                    BibiUiMode.Miuix -> MiuixText(
                        text = description.orEmpty(),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        style = MiuixTheme.textStyles.body2
                    )
                }
            }
        }
        when (uiMode) {
            BibiUiMode.Material -> Checkbox(
                checked = checked,
                onCheckedChange = null,
                modifier = Modifier
                    .size(24.dp)
                    .clearAndSetSemantics {}
            )

            BibiUiMode.Miuix -> MiuixCheckbox(
                state = if (checked) ToggleableState.On else ToggleableState.Off,
                onClick = null,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

@Composable
private fun ProviderDialogGroupDivider(uiMode: BibiUiMode) {
    val color = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.dividerLine
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(1.dp)
            .background(color)
    )
}
