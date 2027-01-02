/**
 * Declarative schema provider config panel with profile management and background persistence.
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.AsrLocalVendorPreloadRequest
import com.brycewg.asrkb.asr.TencentAsrModelCatalog
import com.brycewg.asrkb.asr.provider.AsrContextPromptResolver
import com.brycewg.asrkb.asr.provider.ConfigFieldRole
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.ProviderCapability
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderConfigUi
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.SelectOption
import com.brycewg.asrkb.asr.provider.normalizeConstrainedConfigValues
import com.brycewg.asrkb.store.LegacyProviderConfigFields
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import com.brycewg.asrkb.ui.settings.compose.screens.ProviderActionConfirmDialog
import com.brycewg.asrkb.ui.settings.compose.state.ProviderConfigEditorState
import com.brycewg.asrkb.ui.settings.compose.state.ProviderConfigErrorKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.overlay.OverlayDialog

private data class ProviderConfigFormKey(
    val state: ProviderConfigEditorState,
    val profileId: String,
    val revision: Int
)

private data class DeleteProfileDialogState(
    val profileId: String,
    val displayName: String
)

@Composable
internal fun ProviderConfigPanel(
    uiMode: BibiUiMode,
    descriptor: ProviderDescriptor,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    store: ProviderConfigStore? = null
) {
    val localSchema = descriptor.configUi as? ProviderConfigUi.LocalSherpaSchema
    val schemaFields = when (val ui = descriptor.configUi) {
        is ProviderConfigUi.Schema -> ui.fields
        is ProviderConfigUi.LocalSherpaSchema -> ui.fields
        else -> return
    }
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val prefs = remember(appContext) { Prefs(appContext) }
    val scope = rememberCoroutineScope()
    val defaultStore = remember(appContext) { ProviderConfigStore(appContext) }
    val configStore = store ?: defaultStore
    val multiProfile = ProviderCapability.MULTI_PROFILE in descriptor.capabilities
    val onLocalConfigPersisted: ((Map<String, ConfigValue>) -> Unit)? = remember(scope, descriptor, localSchema) {
        localSchema?.let { schema ->
            val runtimeKeys = schema.modelSpec.runtimeConfigKeys
            val ignoredKeys = buildSet {
                schema.fields.filter { it.role == ConfigFieldRole.PROMPT }.forEach { add(it.key) }
                add(runtimeKeys.pseudoStream)
                add(runtimeKeys.keepAliveMinutes)
                add(runtimeKeys.preloadEnabled)
            }
            val preloadKey = runtimeKeys.preloadEnabled
            val callback: (Map<String, ConfigValue>) -> Unit = { updates ->
                val needsUnload = updates.keys.any { it !in ignoredKeys }
                val shouldTryPreload = needsUnload || preloadKey in updates
                scope.launch(Dispatchers.IO) {
                    val prefs = Prefs(appContext)
                    val active = prefs.primaryProviderId == descriptor.id
                    if (needsUnload) {
                        AsrLocalVendorLifecycles.unload(descriptor.id)
                    }
                    if (active &&
                        shouldTryPreload &&
                        AsrLocalVendorLifecycles.isLocalProvider(descriptor.id) &&
                        AsrLocalVendorLifecycles.isPreloadEnabled(appContext, prefs, descriptor.id)
                    ) {
                        AsrLocalVendorLifecycles.preload(
                            descriptor.id,
                            AsrLocalVendorPreloadRequest.create(
                                context = appContext,
                                prefs = prefs
                            )
                        )
                    }
                }
            }
            callback
        }
    }
    val state = remember(scope, configStore, descriptor, multiProfile) {
        ProviderConfigEditorState(
            store = configStore,
            providerId = descriptor.id,
            multiProfile = multiProfile,
            scope = scope,
            onValuesPersisted = onLocalConfigPersisted
        )
    }
    LaunchedEffect(state) {
        state.load()
    }

    val untitledProfile = stringResource(R.string.plugin_config_profile_untitled)
    val loadingLabel = stringResource(R.string.plugin_config_loading)
    val selectProfileTitle = stringResource(R.string.plugin_config_profile_select_title)

    var profileChoiceSheet by remember(descriptor.id) {
        mutableStateOf<SettingsChoiceSheetState?>(null)
    }
    var showCreateProfile by remember(descriptor.id) { mutableStateOf(false) }
    var deleteDialog by remember(descriptor.id) {
        mutableStateOf<DeleteProfileDialogState?>(null)
    }
    var messageDialog by remember(descriptor.id) {
        mutableStateOf<SettingsMessageDialogState?>(null)
    }
    var asrInputContextEnabled by remember(descriptor.id) {
        mutableStateOf(prefs.asrInputContextEnabled)
    }
    var asrInputContextExplainer by remember(descriptor.id) {
        mutableStateOf<SettingsFeatureExplainerDialogState?>(null)
    }
    LaunchedEffect(descriptor.id) {
        asrInputContextEnabled = prefs.asrInputContextEnabled
    }

    val error = state.error
    LaunchedEffect(error) {
        val kind = error ?: return@LaunchedEffect
        val title = context.getString(R.string.plugin_config_error_title)
        val message = context.getString(kind.messageRes())
        messageDialog = if (kind == ProviderConfigErrorKind.LOAD) {
            SettingsMessageDialogState(
                title = title,
                message = message,
                confirmText = context.getString(R.string.plugin_config_retry),
                dismissText = context.getString(R.string.btn_cancel),
                onConfirm = { state.load() }
            )
        } else {
            SettingsMessageDialogState(
                title = title,
                message = message,
                confirmText = context.getString(android.R.string.ok)
            )
        }
        state.clearError()
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
    ) {
        if (multiProfile && state.loaded) {
            val activeProfile = state.profiles.first { it.id == state.activeProfileId }
            val activeDisplayName = activeProfile.name.takeIf { it.isNotBlank() } ?: untitledProfile
            SettingsSectionContainer(
                uiMode = uiMode,
                titleRes = R.string.plugin_config_profile_title
            ) {
                SettingsPreference(
                    entry = SettingsEntry.Action(
                        id = "provider_profile_select_${descriptor.id.value}",
                        titleRes = R.string.plugin_config_profile_select_title,
                        summary = activeDisplayName,
                        enabled = !state.busy,
                        onClick = {
                            val profileIds = state.profiles.map { it.id }
                            val profileNames = state.profiles.map { profile ->
                                profile.name.takeIf { it.isNotBlank() } ?: untitledProfile
                            }
                            profileChoiceSheet = settingsChoiceSheetState(
                                title = selectProfileTitle,
                                items = profileNames,
                                selectedIndex = profileIds.indexOf(state.activeProfileId)
                            ) { selectedIndex ->
                                profileIds.getOrNull(selectedIndex)?.let(state::selectProfile)
                            }
                        }
                    ),
                    index = 0,
                    count = 4
                )
                key(activeProfile.id) {
                    SettingsTextField(
                        uiMode = uiMode,
                        value = activeProfile.name,
                        onValueChange = { state.onProfileNameChange(activeProfile.id, it) },
                        label = stringResource(R.string.plugin_config_profile_name_label),
                        enabled = !state.busy,
                        index = 1,
                        count = 4
                    )
                }
                SettingsPreference(
                    entry = SettingsEntry.Action(
                        id = "provider_profile_create_${descriptor.id.value}",
                        titleRes = R.string.plugin_config_profile_create_action,
                        enabled = !state.busy,
                        onClick = { showCreateProfile = true }
                    ),
                    index = 2,
                    count = 4
                )
                SettingsPreference(
                    entry = SettingsEntry.Action(
                        id = "provider_profile_delete_${descriptor.id.value}",
                        titleRes = R.string.plugin_config_profile_delete_action,
                        enabled = !state.busy && state.profiles.size > 1,
                        onClick = {
                            deleteDialog = DeleteProfileDialogState(
                                profileId = activeProfile.id,
                                displayName = activeDisplayName
                            )
                        }
                    ),
                    index = 3,
                    count = 4
                )
            }
        }

        if (state.loaded) {
            val builtinTencent = descriptor.isBuiltinTencentConfig()
            val formFields = if (builtinTencent) {
                tencentConfigFields(schemaFields, state.values)
            } else {
                schemaFields
            }
            val onFormValueChange: (String, ConfigValue) -> Unit = { key, value ->
                val category = (value as? ConfigValue.StringValue)?.value
                    ?.trim()
                    ?.let(TencentAsrModelCatalog::categoryById)
                val updates = if (builtinTencent &&
                    key == LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY &&
                    category != null
                ) {
                    mapOf(
                        key to ConfigValue.StringValue(category.id),
                        LegacyProviderConfigFields.Tencent.ENGINE_TYPE to ConfigValue.StringValue(
                            TencentAsrModelCatalog.defaultModel(category).id
                        )
                    )
                } else {
                    mapOf(key to value)
                }
                val currentValues = state.values
                val nextValues = normalizeConstrainedConfigValues(schemaFields, currentValues + updates)
                state.onValuesChange(nextValues.filter { (key, value) -> currentValues[key] != value })
            }
            val formStateKey = ProviderConfigFormKey(
                state = state,
                profileId = state.activeProfileId,
                revision = state.formRevision
            )
            if (localSchema != null) {
                LocalModelCard(
                    uiMode = uiMode,
                    descriptor = descriptor,
                    modelSpec = localSchema.modelSpec,
                    fields = localSchema.fields,
                    values = state.values,
                    onVariantChange = { variantId ->
                        state.onValuesChange(
                            mapOf(
                                localSchema.modelSpec.variantConfigKey to
                                    ConfigValue.StringValue(variantId)
                            )
                        )
                    },
                    onValueChange = onFormValueChange,
                    onOpenUrl = onOpenUrl,
                    explainerPreferenceKey = descriptor::switchExplainerPreferenceKey,
                    stateKey = formStateKey,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                val showAsrInputContext = AsrContextPromptResolver.isContextInputActive(
                    descriptor = descriptor,
                    effectiveValues = state.values
                )
                SchemaConfigForm(
                    uiMode = uiMode,
                    fields = formFields,
                    values = state.values,
                    onValueChange = onFormValueChange,
                    explainerPreferenceKey = descriptor::switchExplainerPreferenceKey,
                    onOpenUrl = onOpenUrl,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    stateKey = formStateKey,
                    trailingRowCount = if (showAsrInputContext) 1 else 0,
                    trailingContent = if (showAsrInputContext) {
                        { startIndex: Int, totalCount: Int ->
                            SettingsPreference(
                                entry = SettingsEntry.Switch(
                                    id = "asr_input_context_enabled",
                                    titleRes = R.string.label_asr_input_context_enabled,
                                    checked = asrInputContextEnabled,
                                    enabled = !state.busy,
                                    onCheckedChange = { next ->
                                        asrInputContextExplainer =
                                            settingsFeatureExplainerDialogState(
                                                context = context,
                                                titleRes = R.string.label_asr_input_context_enabled,
                                                offDescRes = R.string.feature_asr_input_context_off_desc,
                                                onDescRes = R.string.feature_asr_input_context_on_desc,
                                                currentState = asrInputContextEnabled,
                                                preferenceKey = "asr_input_context_enabled_explained",
                                                onConfirm = {
                                                    prefs.asrInputContextEnabled = next
                                                    asrInputContextEnabled = next
                                                }
                                            )
                                    }
                                ),
                                index = startIndex,
                                count = totalCount
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }

        if (state.loading) {
            SettingsProgressDialog(
                state = SettingsProgressDialogState(message = loadingLabel),
                uiMode = uiMode,
                onDismiss = {}
            )
        }

        SettingsChoiceSheet(
            state = profileChoiceSheet,
            uiMode = uiMode,
            onDismiss = { profileChoiceSheet = null }
        )

        if (showCreateProfile) {
            CreateProfileDialog(
                uiMode = uiMode,
                onDismiss = { showCreateProfile = false },
                onConfirm = state::createProfile
            )
        }

        deleteDialog?.let { pending ->
            ProviderActionConfirmDialog(
                uiMode = uiMode,
                dialogKey = pending,
                title = stringResource(R.string.plugin_config_profile_delete_title),
                message = stringResource(
                    R.string.plugin_config_profile_delete_message,
                    pending.displayName
                ),
                confirmText = stringResource(R.string.plugin_config_profile_delete_action),
                dismissText = stringResource(R.string.btn_cancel),
                destructive = true,
                onConfirm = {
                    deleteDialog = null
                    state.deleteProfile(pending.profileId)
                },
                onDismiss = { deleteDialog = null }
            )
        }

        SettingsMessageDialog(
            state = messageDialog,
            uiMode = uiMode,
            onDismiss = { messageDialog = null }
        )
        SettingsFeatureExplainerDialog(
            state = asrInputContextExplainer,
            uiMode = uiMode,
            onDismiss = { asrInputContextExplainer = null }
        )
    }
}

private fun ProviderDescriptor.switchExplainerPreferenceKey(fieldKey: String): String {
    val legacyKey = if (hasBuiltinBaseline) {
        legacySwitchExplainerKeys[id]?.get(fieldKey)
    } else {
        null
    }
    return legacyKey ?: "asr_plugin_switch:${id.value}:$fieldKey"
}

private val legacySwitchExplainerKeys = mapOf(
    ProviderId.VOLC to mapOf(
        "useNewAuth" to "volc_use_new_auth_explained",
        "ddcEnabled" to "volc_ddc_explained",
        "nonstreamEnabled" to "volc_nonstream_explained",
        "vadEnabled" to "volc_vad_explained"
    ),
    ProviderId.ELEVENLABS to mapOf("streamingEnabled" to "eleven_streaming_explained"),
    ProviderId.OPENAI to mapOf(
        "streamingEnabled" to "openai_streaming_explained",
        "useCompletions" to "openai_use_completions_explained",
        "usePrompt" to "openai_use_prompt_explained"
    ),
    ProviderId.DASHSCOPE to mapOf(
        "keepDialect" to "dash_keep_dialect_explained",
        "autoPolish" to "dash_auto_polish_explained"
    ),
    ProviderId.GEMINI to mapOf(
        "disableThinking" to "gemini_disable_thinking_explained",
        "transcribeSmartEnabled" to "gemini_transcribe_smart_explained",
        "transcribeLiveEnabled" to "gemini_transcribe_live_explained"
    ),
    ProviderId.SONIOX to mapOf(
        "streamingEnabled" to "soniox_streaming_explained",
        "languageHintsStrict" to "soniox_language_strict_explained"
    ),
    ProviderId.STEP_AUDIO to mapOf("useItn" to "stepaudio_use_itn_explained"),
    ProviderId.MIMO to mapOf("disableThinking" to "mimo_disable_thinking_explained"),
    ProviderId.TENCENT to mapOf("vadEnabled" to "tencent_vad_explained")
)

private fun ProviderDescriptor.isBuiltinTencentConfig(): Boolean = id == ProviderId.TENCENT && source == ProviderSource.JS_BUILTIN

private fun tencentConfigFields(
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>
): List<ConfigFieldSpec> {
    val modelField = fields.firstOrNull { it.key == LegacyProviderConfigFields.Tencent.ENGINE_TYPE }
        ?: return fields
    val categoryField = fields.firstOrNull { it.key == LegacyProviderConfigFields.Tencent.ENGINE_CATEGORY }
    val rawCategory = (categoryField?.effectiveConfigValue(values) as? ConfigValue.StringValue)
        ?.value
        .orEmpty()
    val rawModel = (modelField.effectiveConfigValue(values) as? ConfigValue.StringValue)
        ?.value
        .orEmpty()
    val category = TencentAsrModelCatalog.categoryById(rawCategory.trim())
        ?: TencentAsrModelCatalog.resolveSelection("", rawModel).category
    val optionByValue = modelField.options.associateBy { it.value }
    val filteredOptions = TencentAsrModelCatalog.models(category).map { model ->
        optionByValue[model.id] ?: SelectOption(
            value = model.id,
            label = LocalizedText.fromStringRes(model.displayNameRes)
        )
    }
    return fields.map { field ->
        if (field.key == modelField.key) field.copy(options = filteredOptions) else field
    }
}

@Composable
private fun CreateProfileDialog(
    uiMode: BibiUiMode,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val title = stringResource(R.string.plugin_config_profile_create_title)
    val label = stringResource(R.string.plugin_config_profile_name_label)
    val cancelText = stringResource(R.string.btn_cancel)
    val saveText = stringResource(R.string.btn_save)
    val exit = rememberSettingsDialogExitController()
    val canConfirm = draft.trim().isNotEmpty()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(160)
        focusRequester.requestFocus()
        keyboardController?.show()
    }
    val actions = listOf(
        SettingsDialogAction(
            text = cancelText,
            onClick = { exit.dismiss(onDismiss) }
        ),
        SettingsDialogAction(
            text = saveText,
            enabled = canConfirm,
            primary = true,
            onClick = {
                if (canConfirm) {
                    val name = draft.trim()
                    exit.dismiss {
                        onConfirm(name)
                        onDismiss()
                    }
                }
            }
        )
    )

    when (uiMode) {
        BibiUiMode.Material -> {
            val alpha = animateSettingsDialogExitAlpha(
                show = exit.show,
                label = "CreateProviderProfileDialogAlpha"
            )
            MaterialSettingsDialogExitEffect(show = exit.show, onFinished = exit::finish)
            MaterialSettingsAlertDialog(
                title = title,
                onDismissRequest = { exit.dismiss(onDismiss) },
                modifier = Modifier.graphicsLayer(alpha = alpha),
                text = {
                    SettingsTextField(
                        uiMode = uiMode,
                        value = draft,
                        onValueChange = { draft = it },
                        label = label,
                        modifier = Modifier.focusRequester(focusRequester),
                        singleLine = true,
                        materialContainer = false,
                        applyEdgePadding = false,
                        contentPadding = PaddingValues(0.dp)
                    )
                },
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
            MiuixDialogTitle(
                text = title,
                horizontalPadding = SettingsLayoutMetrics.ComponentSpacing
            )
            SettingsTextField(
                uiMode = uiMode,
                value = draft,
                onValueChange = { draft = it },
                label = label,
                modifier = Modifier
                    .padding(horizontal = SettingsLayoutMetrics.ComponentSpacing)
                    .focusRequester(focusRequester),
                singleLine = true,
                materialContainer = false,
                applyEdgePadding = false,
                contentPadding = PaddingValues(bottom = SettingsLayoutMetrics.ComponentSpacing)
            )
            SettingsDialogActionRow(
                uiMode = uiMode,
                actions = actions,
                contentPadding = PaddingValues(horizontal = SettingsLayoutMetrics.ComponentSpacing)
            )
        }
    }
}

private fun ProviderConfigErrorKind.messageRes(): Int = when (this) {
    ProviderConfigErrorKind.LOAD -> R.string.plugin_config_load_failed
    ProviderConfigErrorKind.SAVE -> R.string.plugin_config_save_failed
    ProviderConfigErrorKind.SWITCH -> R.string.plugin_config_profile_switch_failed
    ProviderConfigErrorKind.CREATE -> R.string.plugin_config_profile_create_failed
    ProviderConfigErrorKind.RENAME -> R.string.plugin_config_profile_rename_failed
    ProviderConfigErrorKind.DELETE -> R.string.plugin_config_profile_delete_failed
    ProviderConfigErrorKind.LAST_PROFILE -> R.string.plugin_config_profile_delete_last_blocked
}
