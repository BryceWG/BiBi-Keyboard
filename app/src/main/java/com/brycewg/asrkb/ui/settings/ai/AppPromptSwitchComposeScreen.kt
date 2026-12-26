/**
 * 应用专属 Prompt Compose 页面。
 *
 * 归属模块：ui/settings/ai
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.ai

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.AppPromptMapping
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptPreset
import com.brycewg.asrkb.ui.findInstalledAppInfo
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsAlertDialog
import com.brycewg.asrkb.ui.settings.compose.components.MaterialSettingsDialogExitEffect
import com.brycewg.asrkb.ui.settings.compose.components.MiuixDialogTitle
import com.brycewg.asrkb.ui.settings.compose.components.SettingsAppIcon
import com.brycewg.asrkb.ui.settings.compose.components.SettingsAppMultiSelectScreen
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheet
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFeatureExplainerDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsFeatureExplainerDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMaterialItemSurface
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContainer
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContent
import com.brycewg.asrkb.ui.settings.compose.components.SettingsTextField
import com.brycewg.asrkb.ui.settings.compose.components.animateSettingsDialogExitAlpha
import com.brycewg.asrkb.ui.settings.compose.components.rememberSettingsDialogExitController
import com.brycewg.asrkb.ui.settings.compose.components.settingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.settingsFeatureExplainerDialogState
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.core.SettingsNavDisplay
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Serializable
private sealed interface AppPromptRoute : NavKey {
    @Serializable
    data object Mappings : AppPromptRoute

    @Serializable
    data object AppPicker : AppPromptRoute
}

@Composable
fun AppPromptSwitchScreen(
    uiMode: BibiUiMode,
    swipeBackEnabled: Boolean,
    onBack: () -> Unit,
    onHapticTap: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: AppPromptSwitchViewModel = viewModel()
    val mappings by viewModel.mappings.collectAsStateWithLifecycle()
    val backStack = rememberNavBackStack<AppPromptRoute>(AppPromptRoute.Mappings)
    val swipeDismiss = if (swipeBackEnabled) NavSwipeDirection.LeftToRight else NavSwipeDirection.None
    val configuredPackages = remember(mappings) { mappings.mapTo(mutableSetOf()) { it.packageName } }

    LaunchedEffect(context) {
        viewModel.initialize(context)
    }

    CompositionLocalProvider(LocalSettingsHapticTap provides onHapticTap) {
        SettingsNavDisplay(backStack = backStack) {
            entry<AppPromptRoute.Mappings> {
                AppPromptMappingsScreen(
                    uiMode = uiMode,
                    viewModel = viewModel,
                    mappings = mappings,
                    onBack = onBack,
                    onManageApps = { backStack.add(AppPromptRoute.AppPicker) }
                )
            }
            entry<AppPromptRoute.AppPicker>(swipeDismiss = swipeDismiss) {
                SettingsAppMultiSelectScreen(
                    uiMode = uiMode,
                    titleRes = R.string.title_select_app,
                    selectedOnOpen = configuredPackages,
                    onBack = { backStack.removeLastOrNull() },
                    onSave = { addedApps, removedPackages ->
                        if (viewModel.updateSelectedApps(context, addedApps, removedPackages)) {
                            backStack.removeLastOrNull()
                        } else {
                            Toast.makeText(context, R.string.toast_no_prompt_available, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}

private data class AddCustomAppDraft(
    val appId: String = "",
    val appLabel: String = "",
    val selectedPromptId: String
)

@Composable
private fun AppPromptMappingsScreen(
    uiMode: BibiUiMode,
    viewModel: AppPromptSwitchViewModel,
    mappings: List<AppPromptMapping>,
    onBack: () -> Unit,
    onManageApps: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val promptPresets by viewModel.promptPresets.collectAsStateWithLifecycle()

    var choiceSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var messageDialog by remember { mutableStateOf<SettingsMessageDialogState?>(null) }
    var featureExplainerDialog by remember { mutableStateOf<SettingsFeatureExplainerDialogState?>(null) }
    var addCustomAppDraft by remember { mutableStateOf<AddCustomAppDraft?>(null) }
    var promptPickerForAddDialog by remember { mutableStateOf(false) }

    fun showMessage(message: String) {
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.label_app_prompt_switch_title),
            message = message,
            confirmText = context.getString(android.R.string.ok)
        )
    }

    fun openAddCustomAppDialog() {
        val activePreset = promptPresets.firstOrNull { it.id == prefs.activePromptId }
            ?: promptPresets.firstOrNull()
        if (activePreset == null) {
            showMessage(context.getString(R.string.toast_no_prompt_available))
            return
        }
        promptPickerForAddDialog = false
        addCustomAppDraft = AddCustomAppDraft(selectedPromptId = activePreset.id)
    }

    fun applyEnabledChange(target: Boolean) {
        featureExplainerDialog = settingsFeatureExplainerDialogState(
            context = context,
            titleRes = R.string.label_app_prompt_enabled,
            offDescRes = R.string.feature_app_prompt_off_desc,
            onDescRes = R.string.feature_app_prompt_on_desc,
            currentState = enabled,
            preferenceKey = "app_prompt_explained",
            onConfirm = {
                val permissionRequest = viewModel.toggleEnabled(context, target)
                if (permissionRequest == AppPromptSwitchViewModel.PermissionRequest.ACCESSIBILITY) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_app_prompt_need_accessibility),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }

    fun showPromptSelector(mapping: AppPromptMapping) {
        if (promptPresets.isEmpty()) {
            showMessage(context.getString(R.string.toast_no_prompt_available))
            return
        }
        promptPickerForAddDialog = false
        val selectedIndex = promptPresets.indexOfFirst { it.id == mapping.promptId }.let { if (it < 0) 0 else it }
        choiceSheet = settingsChoiceSheetState(
            title = context.getString(R.string.label_llm_prompt_presets),
            items = promptPresets.map { it.title.ifBlank { context.getString(R.string.untitled_preset) } },
            selectedIndex = selectedIndex,
            onSelected = { which ->
                promptPresets.getOrNull(which)?.let { preset ->
                    if (preset.id != mapping.promptId) {
                        viewModel.updateMappingPrompt(context, mapping.packageName, preset.id)
                    }
                }
            }
        )
    }

    fun showAddDialogPromptSelector() {
        val draft = addCustomAppDraft ?: return
        if (promptPresets.isEmpty()) {
            showMessage(context.getString(R.string.toast_no_prompt_available))
            return
        }
        val selectedIndex = promptPresets.indexOfFirst { it.id == draft.selectedPromptId }
            .let { if (it < 0) 0 else it }
        val fallbackPromptId = promptPresets.getOrNull(selectedIndex)?.id
        if (fallbackPromptId != null && fallbackPromptId != draft.selectedPromptId) {
            addCustomAppDraft = draft.copy(selectedPromptId = fallbackPromptId)
        }
        promptPickerForAddDialog = true
        choiceSheet = settingsChoiceSheetState(
            title = context.getString(R.string.label_llm_prompt_presets),
            items = promptPresets.map { it.title.ifBlank { context.getString(R.string.untitled_preset) } },
            selectedIndex = selectedIndex,
            onSelected = { which ->
                promptPresets.getOrNull(which)?.let { preset ->
                    addCustomAppDraft = addCustomAppDraft?.copy(selectedPromptId = preset.id)
                }
            }
        )
    }

    fun confirmDelete(mapping: AppPromptMapping) {
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.dialog_delete_mapping_title),
            message = context.getString(
                R.string.dialog_delete_mapping_message,
                mapping.appLabel.ifBlank { mapping.packageName }
            ),
            confirmText = context.getString(R.string.btn_delete),
            dismissText = context.getString(R.string.btn_cancel),
            onConfirm = {
                viewModel.removeMapping(context, mapping.packageName)
                Toast.makeText(
                    context,
                    context.getString(
                        R.string.toast_app_removed,
                        mapping.appLabel.ifBlank { mapping.packageName }
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.label_app_prompt_switch_title,
        onBack = onBack
    ) { innerPadding, scrollModifier ->
        SettingsChoiceSheet(
            state = choiceSheet,
            uiMode = uiMode,
            onDismiss = {
                choiceSheet = null
                if (promptPickerForAddDialog) {
                    promptPickerForAddDialog = false
                }
            }
        )
        SettingsMessageDialog(
            state = messageDialog,
            uiMode = uiMode,
            onDismiss = { messageDialog = null }
        )
        SettingsFeatureExplainerDialog(
            state = featureExplainerDialog,
            uiMode = uiMode,
            onDismiss = { featureExplainerDialog = null }
        )
        addCustomAppDraft?.let { draft ->
            if (!promptPickerForAddDialog) {
                val promptTitle = promptPresets.firstOrNull { it.id == draft.selectedPromptId }
                    ?.title
                    ?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.untitled_preset)
                AddCustomAppMappingDialog(
                    uiMode = uiMode,
                    draft = draft,
                    promptTitle = promptTitle,
                    onDraftChange = { addCustomAppDraft = it },
                    onPickPrompt = ::showAddDialogPromptSelector,
                    onDismiss = {
                        addCustomAppDraft = null
                        promptPickerForAddDialog = false
                    },
                    onConfirm = { appId, appLabel, selectedPromptId ->
                        val saved = viewModel.addCustomAppMapping(appId, appLabel, selectedPromptId)
                        if (!saved) {
                            Toast.makeText(
                                context,
                                R.string.toast_no_prompt_available,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }
        }
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("enabled") {
                SettingsSectionContainer(
                    uiMode = uiMode,
                    titleRes = R.string.label_app_prompt_switch_title
                ) {
                    SettingsPreference(
                        entry = SettingsEntry.Switch(
                            id = "app_prompt_enabled",
                            titleRes = R.string.label_app_prompt_enabled,
                            checked = enabled,
                            onCheckedChange = {
                                applyEnabledChange(it)
                            }
                        )
                    )
                }
            }

            item("mappings") {
                val hasMappings = mappings.isNotEmpty()
                val itemCount = if (hasMappings) mappings.size + 2 else 3
                SettingsSectionContainer(
                    uiMode = uiMode,
                    titleRes = R.string.section_configured_apps
                ) {
                    if (!hasMappings) {
                        SettingsSectionContent(
                            uiMode = uiMode,
                            index = 0,
                            count = itemCount,
                            contentPadding = SettingsLayoutMetrics.PreferenceRowInsideMargin
                        ) {
                            AppPromptBodyText(
                                text = stringResource(R.string.hint_no_app_configured),
                                uiMode = uiMode
                            )
                        }
                    } else {
                        mappings.forEachIndexed { index, mapping ->
                            key(mapping.packageName) {
                                AppPromptMappingRow(
                                    mapping = mapping,
                                    promptPresets = promptPresets,
                                    uiMode = uiMode,
                                    index = index,
                                    count = itemCount,
                                    onSelectPrompt = { showPromptSelector(mapping) },
                                    onDelete = { confirmDelete(mapping) }
                                )
                            }
                        }
                    }
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "manage_apps",
                            titleRes = R.string.btn_manage_app_prompt_apps,
                            icon = Icons.Rounded.Apps,
                            enabled = promptPresets.isNotEmpty() || mappings.isNotEmpty(),
                            onClick = onManageApps
                        ),
                        index = if (hasMappings) mappings.size else 1,
                        count = itemCount
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "add_custom_app",
                            titleRes = R.string.action_add_custom_app,
                            icon = Icons.Rounded.Add,
                            enabled = promptPresets.isNotEmpty(),
                            onClick = ::openAddCustomAppDialog
                        ),
                        index = if (hasMappings) mappings.size + 1 else 2,
                        count = itemCount
                    )
                }
            }
        }
    }
}

@Composable
private fun AppPromptMappingRow(
    mapping: AppPromptMapping,
    promptPresets: List<PromptPreset>,
    uiMode: BibiUiMode,
    index: Int,
    count: Int,
    onSelectPrompt: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val isInstalledApp = remember(mapping.packageName) {
        context.packageManager.findInstalledAppInfo(mapping.packageName) != null
    }
    val promptTitle = promptPresets.firstOrNull { it.id == mapping.promptId }
        ?.title
        .orEmpty()
        .ifBlank { stringResource(R.string.untitled_preset) }
    val appLabel = mapping.appLabel.ifBlank { mapping.packageName }
    val showPackageSubtitle = !isInstalledApp && mapping.packageName != appLabel
    val changePromptLabel = stringResource(R.string.label_llm_prompt_presets)
    val deleteLabel = stringResource(R.string.btn_delete)
    val hapticTap = LocalSettingsHapticTap.current
    val deleteWithHaptic = {
        hapticTap()
        onDelete()
    }
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = changePromptLabel) {
                        hapticTap()
                        onSelectPrompt()
                    }
                    .heightIn(min = SettingsLayoutMetrics.SettingsPreferenceMinHeight)
                    .padding(
                        start = SettingsLayoutMetrics.SettingsPreferenceHorizontalPadding,
                        top = SettingsLayoutMetrics.SettingsPreferenceVerticalPadding,
                        bottom = SettingsLayoutMetrics.SettingsPreferenceVerticalPadding
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SettingsPreferenceIconSpacing)
            ) {
                SettingsAppIcon(uiMode, mapping.packageName)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppPromptBodyText(text = appLabel, uiMode = uiMode, strong = true)
                    if (showPackageSubtitle) {
                        AppPromptBodyText(text = mapping.packageName, uiMode = uiMode)
                    }
                    AppPromptBodyText(text = promptTitle, uiMode = uiMode)
                }
                when (uiMode) {
                    BibiUiMode.Material -> MaterialIcon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    BibiUiMode.Miuix -> MiuixIcon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions
                    )
                }
            }
            when (uiMode) {
                BibiUiMode.Material -> MaterialIconButton(onClick = deleteWithHaptic) {
                    MaterialIcon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = deleteLabel,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                BibiUiMode.Miuix -> MiuixIconButton(
                    onClick = deleteWithHaptic,
                    minWidth = 48.dp,
                    minHeight = 48.dp,
                    modifier = Modifier.size(48.dp)
                ) {
                    MiuixIcon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = deleteLabel,
                        modifier = Modifier.size(20.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions
                    )
                }
            }
        }
    }
    when (uiMode) {
        BibiUiMode.Material -> SettingsMaterialItemSurface(index = index, count = count, content = content)
        BibiUiMode.Miuix -> content()
    }
}

@Composable
private fun AppPromptBodyText(
    text: String,
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier,
    strong: Boolean = false
) {
    when (uiMode) {
        BibiUiMode.Material -> MaterialText(
            text = text,
            modifier = modifier,
            color = if (strong) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            style = if (strong) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            color = if (strong) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = if (strong) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.body2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AddCustomAppMappingDialog(
    uiMode: BibiUiMode,
    draft: AddCustomAppDraft,
    promptTitle: String,
    onDraftChange: (AddCustomAppDraft) -> Unit,
    onPickPrompt: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (appId: String, appLabel: String, selectedPromptId: String) -> Unit
) {
    val context = LocalContext.current
    val exit = rememberSettingsDialogExitController()
    val title = stringResource(R.string.dialog_add_custom_app_title)

    fun confirm() {
        val id = draft.appId.trim()
        if (id.isEmpty()) {
            Toast.makeText(context, R.string.toast_app_id_required, Toast.LENGTH_SHORT).show()
            return
        }
        val label = draft.appLabel.trim()
        exit.dismiss {
            onConfirm(id, label, draft.selectedPromptId)
            onDismiss()
        }
    }

    val actions = listOf(
        SettingsDialogAction(
            text = stringResource(R.string.btn_cancel),
            onClick = { exit.dismiss(onDismiss) }
        ),
        SettingsDialogAction(
            text = stringResource(R.string.btn_add_custom_app),
            primary = true,
            onClick = ::confirm
        )
    )
    val fields: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTextField(
                uiMode = uiMode,
                value = draft.appId,
                onValueChange = { onDraftChange(draft.copy(appId = it)) },
                label = stringResource(R.string.label_app_id),
                placeholder = stringResource(R.string.hint_app_id),
                modifier = Modifier.fillMaxWidth(),
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(0.dp)
            )
            SettingsTextField(
                uiMode = uiMode,
                value = draft.appLabel,
                onValueChange = { onDraftChange(draft.copy(appLabel = it)) },
                label = stringResource(R.string.label_app_display_name),
                modifier = Modifier.fillMaxWidth(),
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(0.dp)
            )
            AddCustomAppPromptSelector(
                uiMode = uiMode,
                promptTitle = promptTitle,
                onClick = onPickPrompt
            )
        }
    }

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "AddCustomAppMappingDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss(onDismiss) },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                text = { fields(Modifier.fillMaxWidth()) },
                buttons = {
                    SettingsDialogActionRow(uiMode = uiMode, actions = actions)
                }
            )
        }

        BibiUiMode.Miuix -> OverlayDialog(
            show = exit.show,
            onDismissRequest = { exit.dismiss(onDismiss) },
            onDismissFinished = exit::finish,
            insideMargin = DpSize(0.dp, SettingsLayoutMetrics.ComponentSpacing)
        ) {
            val spacing = SettingsLayoutMetrics.ComponentSpacing
            MiuixDialogTitle(text = title, horizontalPadding = spacing)
            fields(
                Modifier
                    .fillMaxWidth()
                    .padding(start = spacing, end = spacing, bottom = spacing)
            )
            SettingsDialogActionRow(
                uiMode = uiMode,
                actions = actions,
                contentPadding = PaddingValues(horizontal = spacing)
            )
        }
    }
}

@Composable
private fun AddCustomAppPromptSelector(
    uiMode: BibiUiMode,
    promptTitle: String,
    onClick: () -> Unit
) {
    val label = stringResource(R.string.label_llm_prompt_presets)
    val hapticTap = LocalSettingsHapticTap.current
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = label) {
                    hapticTap()
                    onClick()
                }
                .heightIn(min = SettingsLayoutMetrics.SettingsPreferenceMinHeight)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                AppPromptBodyText(text = label, uiMode = uiMode)
                AppPromptBodyText(text = promptTitle, uiMode = uiMode, strong = true)
            }
            when (uiMode) {
                BibiUiMode.Material -> MaterialIcon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )

                BibiUiMode.Miuix -> MiuixIcon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions
                )
            }
        }
    }
    when (uiMode) {
        BibiUiMode.Material -> SettingsMaterialItemSurface(
            index = 0,
            count = 1,
            content = content
        )

        BibiUiMode.Miuix -> content()
    }
}
