/**
 * Generic local_sherpa model rows embedded at the top of the plugin config schema.
 *
 * 归属模块：ui/settings/compose/components
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.ConfigFieldSpec
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.plugin.local.GenericLocalModelResolver
import com.brycewg.asrkb.plugin.local.LocalSherpaConfig
import com.brycewg.asrkb.plugin.local.ResolvedLocalModel
import com.brycewg.asrkb.plugin.local.SherpaCapabilityProbe
import com.brycewg.asrkb.plugin.local.localSherpaModelStatus
import com.brycewg.asrkb.ui.DownloadSourceConfig
import com.brycewg.asrkb.ui.settings.asr.ModelDownloadService
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.model.DropdownOption
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "LocalModelCard"

@Composable
internal fun LocalModelCard(
    uiMode: BibiUiMode,
    descriptor: ProviderDescriptor,
    modelSpec: LocalSherpaSpec,
    fields: List<ConfigFieldSpec>,
    values: Map<String, ConfigValue>,
    onVariantChange: (String) -> Unit,
    onValueChange: (String, ConfigValue) -> Unit,
    onOpenUrl: (String) -> Unit,
    explainerPreferenceKey: (String) -> String,
    stateKey: Any? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val selectedVariant = remember(modelSpec, values) {
        LocalSherpaConfig.resolveVariant(modelSpec, values)
    }
    val supported = remember(modelSpec) { SherpaCapabilityProbe.isFamilySupported(modelSpec) }
    var check by remember(descriptor.id, selectedVariant.id) {
        mutableStateOf<LocalModelCheck<ResolvedLocalModel>?>(null)
    }
    var checkVersion by remember { mutableIntStateOf(0) }
    var pending by remember(descriptor.id, selectedVariant.id) { mutableStateOf(false) }
    var operationMessage by remember(descriptor.id, selectedVariant.id) {
        mutableStateOf<String?>(null)
    }
    var operationError by remember(descriptor.id, selectedVariant.id) { mutableStateOf(false) }
    var showDownloadSourceDialog by remember { mutableStateOf(false) }
    var clearDialog by remember { mutableStateOf<SettingsMessageDialogState?>(null) }

    LaunchedEffect(descriptor.id, selectedVariant.id, fields, values, checkVersion) {
        try {
            val result = withContext(Dispatchers.IO) {
                localSherpaModelStatus(appContext, descriptor, values)
            }
            if (result is LocalModelCheck.Ready) {
                check = result
                if (pending) {
                    pending = false
                    operationMessage = null
                    operationError = false
                }
            } else if (!pending) {
                check = result
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to check local model status", t)
            pending = false
            check = null
            operationMessage = context.getString(R.string.local_model_status_check_failed)
            operationError = true
        }
    }

    DisposableEffect(lifecycleOwner, descriptor.id) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                checkVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(pending, descriptor.id, selectedVariant.id, fields, values) {
        if (!pending) return@LaunchedEffect
        try {
            var inactiveChecks = 0
            while (true) {
                delay(2_000L)
                val result = withContext(Dispatchers.IO) {
                    localSherpaModelStatus(appContext, descriptor, values)
                }
                if (result is LocalModelCheck.Ready) {
                    check = result
                    pending = false
                    operationMessage = null
                    operationError = false
                    return@LaunchedEffect
                }
                if (ModelDownloadService.isLocalPluginTaskActive(descriptor.id, selectedVariant.id)) {
                    inactiveChecks = 0
                    continue
                }
                inactiveChecks++
                if (inactiveChecks < 3) continue
                check = result
                pending = false
                operationMessage = when (result) {
                    is LocalModelCheck.IntegrityError -> context.getString(
                        R.string.error_local_model_integrity_failed,
                        result.fileName
                    )

                    else -> context.getString(R.string.local_plugin_download_status_failed)
                }
                operationError = true
                return@LaunchedEffect
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to poll local model status", t)
            check = null
            pending = false
            operationMessage = context.getString(R.string.local_model_status_check_failed)
            operationError = true
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ModelDownloadService.startLocalPluginImport(
                    appContext,
                    uri,
                    descriptor.id,
                    selectedVariant.id
                )
                operationMessage = context.getString(R.string.local_model_import_started)
                operationError = false
                pending = true
            }.onFailure { t ->
                operationMessage = context.getString(
                    R.string.local_plugin_import_failed,
                    t.message ?: ""
                )
                operationError = true
            }
        }
    }

    val statusText = when {
        !supported -> stringResource(R.string.error_local_sherpa_unsupported)
        check is LocalModelCheck.Ready -> stringResource(R.string.local_model_status_ready)
        check is LocalModelCheck.IntegrityError -> stringResource(
            R.string.error_local_model_integrity_failed,
            (check as LocalModelCheck.IntegrityError).fileName
        )

        else -> selectedVariant.estimatedSizeMb?.let {
            stringResource(R.string.local_model_status_missing_size, it.roundToInt())
        } ?: stringResource(R.string.local_model_status_missing)
    }
    val statusIsError = !supported || check is LocalModelCheck.IntegrityError
    val statusColor = if (statusIsError) {
        when (uiMode) {
            BibiUiMode.Material -> MaterialTheme.colorScheme.error
            BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
        }
    } else {
        null
    }
    val operationColor = if (operationError) {
        when (uiMode) {
            BibiUiMode.Material -> MaterialTheme.colorScheme.error
            BibiUiMode.Miuix -> MiuixTheme.colorScheme.error
        }
    } else {
        null
    }

    val modelReady = check is LocalModelCheck.Ready
    val manageEnabled = supported && enabled && !pending && modelReady

    SchemaConfigForm(
        uiMode = uiMode,
        fields = fields,
        values = values,
        onValueChange = onValueChange,
        onOpenUrl = onOpenUrl,
        explainerPreferenceKey = explainerPreferenceKey,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        stateKey = stateKey,
        headerRowCount = 2,
        headerContent = { startIndex, totalCount ->
            SettingsPreference(
                entry = SettingsEntry.Dropdown(
                    id = "local_model_variant_${descriptor.id.value}",
                    titleRes = R.string.local_model_variant_label,
                    options = modelSpec.variants.map { variant ->
                        DropdownOption(
                            id = variant.id,
                            label = variant.label.resolveLocalizedText().ifBlank { variant.id }
                        )
                    },
                    selectedOptionId = selectedVariant.id,
                    enabled = enabled && !pending,
                    onSelectedOptionChange = { variantId ->
                        operationMessage = null
                        operationError = false
                        onVariantChange(variantId)
                        checkVersion++
                    }
                ),
                index = startIndex,
                count = totalCount
            )
            SettingsPreference(
                entry = SettingsEntry.Action(
                    id = "local_model_status_${descriptor.id.value}",
                    titleRes = R.string.local_model_status_label,
                    summary = statusText,
                    enabled = manageEnabled,
                    onClick = {
                        if (check is LocalModelCheck.Ready) {
                            clearDialog = SettingsMessageDialogState(
                                title = context.getString(R.string.local_model_status_label),
                                message = "$statusText\n\n" +
                                    context.getString(R.string.local_model_clear_confirm_message),
                                confirmText = context.getString(R.string.local_model_clear),
                                dismissText = context.getString(R.string.btn_cancel),
                                onConfirm = {
                                    clearDialog = null
                                    scope.launch {
                                        val success = withContext(Dispatchers.IO) {
                                            runCatching {
                                                AsrLocalVendorLifecycles.unload(descriptor.id)
                                                GenericLocalModelResolver.clearInstalled(
                                                    appContext,
                                                    modelSpec,
                                                    selectedVariant
                                                )
                                            }.getOrDefault(false)
                                        }
                                        operationMessage = context.getString(
                                            if (success) {
                                                R.string.local_model_clear_done
                                            } else {
                                                R.string.local_model_clear_failed
                                            }
                                        )
                                        operationError = !success
                                        checkVersion++
                                    }
                                }
                            )
                        }
                    }
                ),
                index = startIndex + 1,
                count = totalCount
            )
        },
        footerContent = {
            val message = operationMessage
            if (!message.isNullOrBlank()) {
                SettingsSectionBodyText(
                    uiMode = uiMode,
                    text = message,
                    index = 0,
                    count = 1,
                    topPadding = androidx.compose.ui.unit.Dp.Hairline,
                    bottomPadding = androidx.compose.ui.unit.Dp.Hairline,
                    compact = true,
                    color = operationColor
                )
            } else if (statusColor != null) {
                SettingsSectionBodyText(
                    uiMode = uiMode,
                    text = statusText,
                    index = 0,
                    count = 1,
                    topPadding = androidx.compose.ui.unit.Dp.Hairline,
                    bottomPadding = androidx.compose.ui.unit.Dp.Hairline,
                    compact = true,
                    color = statusColor
                )
            }

            if (supported && enabled && !pending && !modelReady) {
                SettingsActionButtonRow(uiMode = uiMode) {
                    SettingsActionButton(
                        uiMode = uiMode,
                        text = stringResource(R.string.local_model_download),
                        onClick = { showDownloadSourceDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    SettingsActionButton(
                        uiMode = uiMode,
                        text = stringResource(R.string.local_model_import),
                        onClick = { importLauncher.launch("application/zip") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    )

    if (showDownloadSourceDialog) {
        val options = remember(selectedVariant.downloadUrl) {
            DownloadSourceConfig.buildOptions(context, selectedVariant.downloadUrl)
        }
        SettingsDownloadSourceDialog(
            options = options,
            uiMode = uiMode,
            onDismiss = { showDownloadSourceDialog = false },
            onSelect = { option ->
                runCatching {
                    ModelDownloadService.startLocalPluginDownload(
                        appContext,
                        option.url,
                        descriptor.id,
                        selectedVariant.id
                    )
                    operationMessage = context.getString(R.string.local_model_download_started)
                    operationError = false
                    pending = true
                }.onFailure { t ->
                    operationMessage = context.getString(
                        R.string.local_plugin_download_status_failed
                    )
                    operationError = true
                }
                showDownloadSourceDialog = false
            }
        )
    }

    SettingsMessageDialog(
        state = clearDialog,
        uiMode = uiMode,
        onDismiss = { clearDialog = null }
    )
}
