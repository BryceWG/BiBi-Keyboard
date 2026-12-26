/**
 * Compose 远程语音服务设置页：服务控制、连接信息与服务参数。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brycewg.asrkb.R
import com.brycewg.asrkb.remote.RemoteAsrAddressKind
import com.brycewg.asrkb.remote.RemoteAsrNetworkAddress
import com.brycewg.asrkb.remote.RemoteAsrServerRuntime
import com.brycewg.asrkb.remote.RemoteAsrServerService
import com.brycewg.asrkb.remote.RemoteAsrServerStatus
import com.brycewg.asrkb.remote.RemoteAsrSessionPhase
import com.brycewg.asrkb.remote.RemoteNetworkAddresses
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceGroup
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceItem
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheet
import com.brycewg.asrkb.ui.settings.compose.components.SettingsChoiceSheetState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsHighlightContainer
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSectionContainer
import com.brycewg.asrkb.ui.settings.compose.components.SettingsTextField
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REMOTE_ASR_TAG = "RemoteAsrSettings"
private const val CLIP_LABEL_REMOTE_ASR = "remote_asr"
private const val CONTROL_ITEM_COUNT = 3
private const val CONNECTION_ITEM_COUNT = 5
private const val PARAMETER_ITEM_COUNT = 2
private const val PORT_RESTART_DEBOUNCE_MS = 600L

@Composable
internal fun RemoteAsrSettingsScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    onOpenKeepAliveSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val snapshot by RemoteAsrServerRuntime.state.collectAsStateWithLifecycle()
    var localAddresses by remember { mutableStateOf<List<RemoteAsrNetworkAddress>>(emptyList()) }
    val addresses = snapshot.addresses.ifEmpty { localAddresses }

    var serviceEnabled by rememberSaveable { mutableStateOf(prefs.remoteAsrEnabled) }
    var notificationEnabled by rememberSaveable { mutableStateOf(prefs.remoteAsrNotificationEnabled) }
    var selectedHost by rememberSaveable { mutableStateOf<String?>(null) }
    var port by rememberSaveable { mutableStateOf(prefs.remoteAsrPort) }
    var portDraft by rememberSaveable { mutableStateOf(prefs.remoteAsrPort.toString()) }
    var allowNoAuth by rememberSaveable { mutableStateOf(prefs.remoteAsrAllowNoAuth) }
    var token by remember { mutableStateOf(prefs.remoteAsrToken) }

    var addressChoiceSheet by remember { mutableStateOf<SettingsChoiceSheetState?>(null) }
    var showRegenerateConfirm by rememberSaveable { mutableStateOf(false) }
    var showNoAuthConfirm by rememberSaveable { mutableStateOf(false) }

    val kindLabels = mapOf(
        RemoteAsrAddressKind.TAILSCALE to stringResource(R.string.remote_asr_address_tailscale),
        RemoteAsrAddressKind.VPN to stringResource(R.string.remote_asr_address_vpn),
        RemoteAsrAddressKind.WIFI to stringResource(R.string.remote_asr_address_wifi),
        RemoteAsrAddressKind.HOTSPOT to stringResource(R.string.remote_asr_address_hotspot),
        RemoteAsrAddressKind.USB to stringResource(R.string.remote_asr_address_usb),
        RemoteAsrAddressKind.OTHER to stringResource(R.string.remote_asr_address_lan)
    )

    val syncPrefs: () -> Unit = {
        serviceEnabled = prefs.remoteAsrEnabled
        notificationEnabled = prefs.remoteAsrNotificationEnabled
        port = prefs.remoteAsrPort
        portDraft = prefs.remoteAsrPort.toString()
        allowNoAuth = prefs.remoteAsrAllowNoAuth
        token = prefs.remoteAsrToken
    }

    val restoreServiceIfNeeded: () -> Unit = {
        val enabled = try {
            prefs.remoteAsrEnabled
        } catch (_: Throwable) {
            false
        }
        if (enabled && RemoteAsrServerRuntime.state.value.status == RemoteAsrServerStatus.STOPPED) {
            RemoteAsrServerService.start(context)
        }
    }

    LaunchedEffect(Unit) {
        val scanned = withContext(Dispatchers.IO) { RemoteNetworkAddresses.scan() }
        localAddresses = scanned
        RemoteAsrServerRuntime.updateAddresses(scanned)
        syncPrefs()
        restoreServiceIfNeeded()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncPrefs()
                restoreServiceIfNeeded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(snapshot.status) {
        if (snapshot.status == RemoteAsrServerStatus.STOPPED) {
            serviceEnabled = try {
                prefs.remoteAsrEnabled
            } catch (_: Throwable) {
                false
            }
        }
    }

    val statusSummary = when (snapshot.status) {
        RemoteAsrServerStatus.STOPPED -> stringResource(R.string.remote_asr_status_stopped)
        RemoteAsrServerStatus.STARTING -> stringResource(R.string.remote_asr_status_starting)
        RemoteAsrServerStatus.RUNNING -> when (snapshot.sessionPhase) {
            RemoteAsrSessionPhase.IDLE ->
                stringResource(R.string.remote_asr_status_running_idle, snapshot.port)
            RemoteAsrSessionPhase.RECORDING,
            RemoteAsrSessionPhase.PROCESSING -> {
                val protocol = protocolDisplayName(snapshot.activeProtocol)
                stringResource(R.string.remote_asr_status_recognizing, protocol)
            }
        }
        RemoteAsrServerStatus.ERROR ->
            snapshot.errorMessage
                ?.takeIf { it.isNotBlank() }
                ?.let { stringResource(R.string.remote_asr_status_error_detail, it) }
                ?: stringResource(R.string.remote_asr_status_error)
    }

    val activeAddress = addresses.firstOrNull { it.host == selectedHost } ?: addresses.firstOrNull()
    val addressSummary = activeAddress?.let { address ->
        val kindLabel = kindLabels[address.kind] ?: kindLabels.getValue(RemoteAsrAddressKind.OTHER)
        "${address.host} · $kindLabel"
    } ?: stringResource(R.string.remote_asr_address_empty)
    val urlHost = activeAddress?.urlHost()
    val openAiBaseUrl = urlHost?.let { "http://$it:$port/v1" }
    val bibiWsUrl = urlHost?.let { "ws://$it:$port/v1/bibi/ws" }
    val portMin = Prefs.REMOTE_ASR_PORT_MIN
    val portMax = Prefs.REMOTE_ASR_PORT_MAX
    val parsedPort = portDraft.toIntOrNull()
    val portValid = parsedPort != null && parsedPort in portMin..portMax

    LaunchedEffect(port) {
        if (RemoteAsrServerRuntime.state.value.port == port) return@LaunchedEffect
        delay(PORT_RESTART_DEBOUNCE_MS)
        RemoteAsrServerService.restartIfRunning(context)
    }

    val onAddressClick: () -> Unit = {
        scope.launch {
            val scanned = withContext(Dispatchers.IO) { RemoteNetworkAddresses.scan() }
            localAddresses = scanned
            RemoteAsrServerRuntime.updateAddresses(scanned)
            if (scanned.isEmpty()) {
                Toast.makeText(context, R.string.remote_asr_address_not_found, Toast.LENGTH_SHORT).show()
            } else {
                val selectedIndex = scanned.indexOfFirst { it.host == selectedHost }.let { index ->
                    if (index >= 0) index else 0
                }
                addressChoiceSheet = SettingsChoiceSheetState(
                    title = context.getString(R.string.remote_asr_address_title),
                    groups = listOf(
                        SettingsChoiceGroup(
                            label = "",
                            items = scanned.mapIndexed { index, address ->
                                val kindLabel = kindLabels[address.kind]
                                    ?: context.getString(R.string.remote_asr_address_lan)
                                val subtitle = if (address.interfaceName.isBlank()) {
                                    kindLabel
                                } else {
                                    context.getString(
                                        R.string.remote_asr_address_subtitle,
                                        kindLabel,
                                        address.interfaceName
                                    )
                                }
                                SettingsChoiceItem(
                                    title = address.host,
                                    originalIndex = index,
                                    subtitle = subtitle
                                )
                            }
                        )
                    ),
                    selectedIndex = selectedIndex,
                    onSelected = { index ->
                        scanned.getOrNull(index)?.let { selectedHost = it.host }
                    },
                    presentationKey = scanned.map { it.host }
                )
            }
        }
    }

    if (showRegenerateConfirm) {
        ProviderActionConfirmDialog(
            uiMode = uiMode,
            dialogKey = "remote_asr_regenerate_token",
            title = stringResource(R.string.remote_asr_regenerate_confirm_title),
            message = stringResource(R.string.remote_asr_regenerate_confirm_message),
            confirmText = stringResource(R.string.remote_asr_regenerate_confirm_action),
            dismissText = stringResource(R.string.btn_cancel),
            destructive = true,
            onConfirm = {
                showRegenerateConfirm = false
                token = prefs.regenerateRemoteAsrToken()
                Toast.makeText(context, R.string.remote_asr_token_regenerated, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showRegenerateConfirm = false }
        )
    }

    if (showNoAuthConfirm) {
        ProviderActionConfirmDialog(
            uiMode = uiMode,
            dialogKey = "remote_asr_allow_no_auth",
            title = stringResource(R.string.remote_asr_allow_no_auth_confirm_title),
            message = stringResource(R.string.remote_asr_allow_no_auth_confirm_message),
            confirmText = stringResource(R.string.remote_asr_allow_no_auth_confirm_action),
            dismissText = stringResource(R.string.btn_cancel),
            destructive = true,
            onConfirm = {
                showNoAuthConfirm = false
                allowNoAuth = true
                prefs.remoteAsrAllowNoAuth = true
            },
            onDismiss = { showNoAuthConfirm = false }
        )
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = R.string.remote_asr_title,
        onBack = onBack
    ) { innerPadding, scrollModifier ->
        SettingsChoiceSheet(
            state = addressChoiceSheet,
            uiMode = uiMode,
            onDismiss = { addressChoiceSheet = null }
        )
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("remote_asr_control") {
                SettingsSectionContainer(
                    uiMode = uiMode,
                    titleRes = R.string.remote_asr_section_control
                ) {
                    SettingsPreference(
                        entry = SettingsEntry.Switch(
                            id = "remote_asr_enabled",
                            titleRes = R.string.remote_asr_enable_title,
                            summary = statusSummary,
                            checked = serviceEnabled,
                            onCheckedChange = { enabled ->
                                serviceEnabled = enabled
                                prefs.remoteAsrEnabled = enabled
                                if (enabled) {
                                    RemoteAsrServerService.start(context)
                                } else {
                                    RemoteAsrServerService.stop(context)
                                }
                            }
                        ),
                        index = 0,
                        count = CONTROL_ITEM_COUNT
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Switch(
                            id = "remote_asr_notification_enabled",
                            titleRes = R.string.remote_asr_notification_title,
                            summaryRes = R.string.remote_asr_notification_summary,
                            checked = notificationEnabled,
                            onCheckedChange = { enabled ->
                                notificationEnabled = enabled
                                prefs.remoteAsrNotificationEnabled = enabled
                                RemoteAsrServerService.syncNotificationMode(context)
                            }
                        ),
                        index = 1,
                        count = CONTROL_ITEM_COUNT
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "remote_asr_keep_alive_settings",
                            titleRes = R.string.remote_asr_keep_alive_title,
                            summaryRes = R.string.remote_asr_keep_alive_summary,
                            onClick = onOpenKeepAliveSettings
                        ),
                        index = 2,
                        count = CONTROL_ITEM_COUNT
                    )
                }
            }

            item("remote_asr_connection") {
                SettingsSectionContainer(
                    uiMode = uiMode,
                    titleRes = R.string.remote_asr_section_connection
                ) {
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "remote_asr_address",
                            titleRes = R.string.remote_asr_address_title,
                            summary = addressSummary,
                            onClick = onAddressClick
                        ),
                        index = 0,
                        count = CONNECTION_ITEM_COUNT
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "remote_asr_openai_url",
                            titleRes = R.string.remote_asr_openai_url_title,
                            summary = openAiBaseUrl
                                ?: stringResource(R.string.remote_asr_url_unavailable),
                            enabled = openAiBaseUrl != null,
                            onClick = { openAiBaseUrl?.let { copyRemoteAsrText(context, it) } }
                        ),
                        index = 1,
                        count = CONNECTION_ITEM_COUNT
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Action(
                            id = "remote_asr_bibi_ws_url",
                            titleRes = R.string.remote_asr_bibi_ws_url_title,
                            summary = bibiWsUrl
                                ?: stringResource(R.string.remote_asr_url_unavailable),
                            enabled = bibiWsUrl != null,
                            onClick = { bibiWsUrl?.let { copyRemoteAsrText(context, it) } }
                        ),
                        index = 2,
                        count = CONNECTION_ITEM_COUNT
                    )
                    SettingsHighlightContainer(
                        entryId = "remote_asr_token_title",
                        uiMode = uiMode
                    ) {
                        SettingsTextField(
                            uiMode = uiMode,
                            value = token,
                            onValueChange = {},
                            label = stringResource(R.string.remote_asr_token_title),
                            readOnly = true,
                            password = true,
                            index = 3,
                            count = CONNECTION_ITEM_COUNT
                        )
                    }
                    SettingsActionButtonRow(
                        uiMode = uiMode,
                        topPadding = SettingsLayoutMetrics.TextFieldVerticalPadding,
                        index = 4,
                        count = CONNECTION_ITEM_COUNT
                    ) {
                        SettingsActionButton(
                            uiMode = uiMode,
                            text = stringResource(R.string.remote_asr_copy_token),
                            modifier = Modifier.weight(1f),
                            onClick = { copyRemoteAsrText(context, token) }
                        )
                        SettingsActionButton(
                            uiMode = uiMode,
                            text = stringResource(R.string.remote_asr_regenerate_token),
                            modifier = Modifier.weight(1f),
                            onClick = { showRegenerateConfirm = true }
                        )
                    }
                }
            }

            item("remote_asr_parameters") {
                SettingsSectionContainer(
                    uiMode = uiMode,
                    titleRes = R.string.remote_asr_section_parameters
                ) {
                    SettingsHighlightContainer(
                        entryId = "remote_asr_port_title",
                        uiMode = uiMode
                    ) {
                        SettingsTextField(
                            uiMode = uiMode,
                            value = portDraft,
                            onValueChange = { raw ->
                                val digits = raw.filter(Char::isDigit).take(5)
                                portDraft = digits
                                val parsed = digits.toIntOrNull()
                                if (parsed != null && parsed in portMin..portMax) {
                                    port = parsed
                                    if (prefs.remoteAsrPort != parsed) {
                                        prefs.remoteAsrPort = parsed
                                    }
                                }
                            },
                            label = stringResource(R.string.remote_asr_port_title),
                            helper = if (portValid) {
                                null
                            } else {
                                stringResource(R.string.remote_asr_port_range, portMin, portMax)
                            },
                            keyboardType = KeyboardType.Number,
                            index = 0,
                            count = PARAMETER_ITEM_COUNT
                        )
                    }
                    SettingsPreference(
                        entry = SettingsEntry.Switch(
                            id = "remote_asr_allow_no_auth_title",
                            titleRes = R.string.remote_asr_allow_no_auth_title,
                            summaryRes = R.string.remote_asr_allow_no_auth_summary,
                            checked = allowNoAuth,
                            onCheckedChange = { target ->
                                if (target) {
                                    showNoAuthConfirm = true
                                } else {
                                    allowNoAuth = false
                                    prefs.remoteAsrAllowNoAuth = false
                                }
                            }
                        ),
                        index = 1,
                        count = PARAMETER_ITEM_COUNT
                    )
                }
            }
        }
    }
}

@Composable
private fun protocolDisplayName(protocol: String?): String = when (protocol) {
    "openai_http" -> stringResource(R.string.remote_asr_protocol_openai_http)
    "bibi_ws" -> stringResource(R.string.remote_asr_protocol_bibi_ws)
    null, "" -> stringResource(R.string.remote_asr_protocol_unknown)
    else -> protocol
}

private fun copyRemoteAsrText(context: Context, text: String) {
    try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL_REMOTE_ASR, text))
        Toast.makeText(context, R.string.toast_copied, Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Log.w(REMOTE_ASR_TAG, "Failed to copy remote ASR text", e)
    }
}
