/**
 * Compose 备份与同步设置页。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.brycewg.asrkb.R
import com.brycewg.asrkb.clipboard.ClipboardSyncRuntimeService
import com.brycewg.asrkb.ime.AsrKeyboardService
import com.brycewg.asrkb.store.BackupCipher
import com.brycewg.asrkb.store.BackupSection as ExportSection
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PrefsBackup
import com.brycewg.asrkb.ui.AsrAccessibilityService
import com.brycewg.asrkb.ui.icon.applyAppIconStyle
import com.brycewg.asrkb.ui.settings.backup.WebDavBackupHelper
import com.brycewg.asrkb.ui.settings.compose.components.BackupDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsActionController
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "BackupSettingsScreen"

@Composable
fun BackupSettingsScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    actions: SettingsActionController
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    val scope = rememberCoroutineScope()

    var webdavUrl by remember { mutableStateOf(prefs.webdavUrl) }
    var webdavUsername by remember { mutableStateOf(prefs.webdavUsername) }
    var webdavPassword by remember { mutableStateOf(prefs.webdavPassword) }
    var encryptionPassword by remember { mutableStateOf(prefs.webdavEncryptionPassword) }
    var showExport by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<ExportOptions?>(null) }
    var encryptedFile by remember { mutableStateOf<String?>(null) }
    var busyAction by remember { mutableStateOf<BackupBusyAction?>(null) }
    var messageDialog by remember { mutableStateOf<SettingsMessageDialogState?>(null) }

    fun showBackupMessage(message: String) {
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.title_backup_settings),
            message = message,
            confirmText = context.getString(android.R.string.ok)
        )
    }

    fun reloadWebdavState() {
        webdavUrl = prefs.webdavUrl
        webdavUsername = prefs.webdavUsername
        webdavPassword = prefs.webdavPassword
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val options = pendingExport
        pendingExport = null
        if (uri != null && options != null) {
            scope.launch {
                busyAction = BackupBusyAction.FileExport
                showBackupMessage(exportSettings(context, prefs, uri, options).message)
                busyAction = null
            }
        }
    }

    fun restore(json: String, password: String, webdav: Boolean) {
        scope.launch {
            busyAction = if (webdav) BackupBusyAction.WebdavDownload else BackupBusyAction.FileImport
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val plain = if (BackupCipher.isEncrypted(json)) {
                        if (password.isEmpty()) return@runCatching null
                        BackupCipher.decrypt(json, password)
                    } else {
                        json
                    }
                    prefs.importJsonString(plain)
                }
            }
            when {
                result.isFailure -> showBackupMessage(context.getString(R.string.backup_failed))
                result.getOrNull() == null -> encryptedFile = json
                result.getOrNull() == true -> {
                    context.refreshImeUi(prefs)
                    reloadWebdavState()
                    showBackupMessage(
                        context.getString(if (webdav) R.string.toast_webdav_download_success else R.string.toast_import_success)
                    )
                }
                else -> showBackupMessage(context.getString(R.string.toast_import_failed))
            }
            busyAction = null
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busyAction = BackupBusyAction.FileImport
                val json = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (json != null) {
                    restore(json, "", false)
                } else {
                    showBackupMessage(context.getString(R.string.toast_import_failed))
                    busyAction = null
                }
            }
        }
    }

    if (showExport) {
        BackupDialog(uiMode, exporting = true, onDismiss = { showExport = false }) { sections, password ->
            showExport = false
            pendingExport = ExportOptions(sections, password)
            exportLauncher.launch(buildBackupFileName())
        }
    }
    encryptedFile?.let { json ->
        BackupDialog(uiMode, exporting = false, onDismiss = { encryptedFile = null }) { _, password ->
            encryptedFile = null
            restore(json, password, false)
        }
    }

    BackupScaffold(uiMode = uiMode, onBack = onBack) { innerPadding, scrollModifier ->
        SettingsMessageDialog(
            state = messageDialog,
            uiMode = uiMode,
            onDismiss = { messageDialog = null }
        )
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("file") {
                BackupSection(uiMode = uiMode, titleRes = R.string.section_file_backup) {
                    BackupActionPreference(
                        id = "backup_export_file",
                        titleRes = R.string.btn_export_to_file,
                        icon = Icons.Rounded.Upload,
                        enabled = busyAction == null,
                        index = 0,
                        count = 2,
                        onClick = {
                            showExport = true
                        }
                    )
                    BackupActionPreference(
                        id = "backup_import_file",
                        titleRes = R.string.btn_import_from_file,
                        icon = Icons.Rounded.Download,
                        enabled = busyAction == null,
                        index = 1,
                        count = 2,
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/plain"))
                        }
                    )
                }
            }

            item("webdav") {
                BackupSection(uiMode = uiMode, titleRes = R.string.section_webdav_sync) {
                    BackupTextField(
                        value = webdavUrl,
                        onValueChange = {
                            webdavUrl = it
                            prefs.webdavUrl = it
                        },
                        label = stringResource(R.string.hint_webdav_url),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Uri,
                        index = 0,
                        count = 7
                    )
                    BackupTextField(
                        value = webdavUsername,
                        onValueChange = {
                            webdavUsername = it
                            prefs.webdavUsername = it
                        },
                        label = stringResource(R.string.hint_webdav_username),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Text,
                        index = 1,
                        count = 7
                    )
                    BackupTextField(
                        value = webdavPassword,
                        onValueChange = {
                            webdavPassword = it
                            prefs.webdavPassword = it
                        },
                        label = stringResource(R.string.hint_webdav_password),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Password,
                        password = true,
                        index = 2,
                        count = 7
                    )
                    BackupTextField(
                        value = encryptionPassword,
                        onValueChange = {
                            encryptionPassword = it
                            prefs.webdavEncryptionPassword = it
                        },
                        label = stringResource(R.string.backup_password),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Password,
                        password = true,
                        index = 3,
                        count = 7
                    )
                    BackupActionPreference(
                        id = "backup_webdav_upload",
                        titleRes = R.string.btn_webdav_upload,
                        icon = Icons.Rounded.Upload,
                        enabled = busyAction == null,
                        index = 4,
                        count = 7,
                        onClick = {
                            scope.launch {
                                busyAction = BackupBusyAction.WebdavUpload
                                showBackupMessage(uploadToWebdav(context, prefs).message)
                                busyAction = null
                            }
                        }
                    )
                    BackupActionPreference(
                        id = "backup_webdav_download",
                        titleRes = R.string.btn_webdav_download,
                        icon = Icons.Rounded.Download,
                        enabled = busyAction == null,
                        index = 5,
                        count = 7,
                        onClick = {
                            scope.launch {
                                if (webdavUrl.isBlank()) {
                                    showBackupMessage(context.getString(R.string.toast_webdav_url_required))
                                    return@launch
                                }
                                busyAction = BackupBusyAction.WebdavDownload
                                val result = WebDavBackupHelper.downloadSettingsWithStatus(prefs)
                                if (result is WebDavBackupHelper.DownloadResult.Success) {
                                    restore(result.json, encryptionPassword, true)
                                } else {
                                    val reason = when (result) {
                                        is WebDavBackupHelper.DownloadResult.Error ->
                                            buildWebdavErrorReason(result.statusCode, result.responsePhrase)
                                        else -> context.getString(R.string.toast_webdav_backup_not_found)
                                    }
                                    showBackupMessage(context.getString(R.string.toast_webdav_download_failed, reason))
                                    busyAction = null
                                }
                            }
                        }
                    )
                    BackupBodyText(
                        text = stringResource(R.string.tip_backup_contains_secrets),
                        uiMode = uiMode,
                        index = 6,
                        count = 7
                    )
                }
            }
        }
    }
}

private enum class BackupBusyAction {
    FileExport,
    FileImport,
    WebdavUpload,
    WebdavDownload
}

private class ExportOptions(
    val sections: Set<ExportSection>,
    val password: String
)

private data class BackupOperationResult(
    val success: Boolean,
    val message: String
)

private fun buildBackupFileName(): String = "bibi-keyboard_settings_" +
    SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date()) +
    ".json"

private suspend fun exportSettings(
    context: Context,
    prefs: Prefs,
    uri: Uri,
    options: ExportOptions
): BackupOperationResult {
    val exported = withContext(Dispatchers.IO) {
        runCatching {
            val jsonString = BackupCipher.encode(PrefsBackup.exportJsonString(prefs, options.sections), options.password)
            context.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(jsonString.toByteArray(Charsets.UTF_8))
                os.flush()
            } ?: error("Output stream is null")
        }
    }
    return if (exported.isSuccess) {
        val name = uri.lastPathSegment ?: "settings.json"
        BackupOperationResult(
            success = true,
            message = context.getString(R.string.toast_export_success, name)
        )
    } else {
        Log.e(TAG, "Failed to export settings", exported.exceptionOrNull())
        BackupOperationResult(
            success = false,
            message = context.getString(R.string.toast_export_failed)
        )
    }
}

private suspend fun uploadToWebdav(
    context: Context,
    prefs: Prefs
): BackupOperationResult {
    val rawUrl = prefs.webdavUrl.trim()
    if (rawUrl.isEmpty()) {
        return BackupOperationResult(
            success = false,
            message = context.getString(R.string.toast_webdav_url_required)
        )
    }

    val result = WebDavBackupHelper.uploadSettingsWithStatus(context, prefs)
    return if (result is WebDavBackupHelper.UploadResult.Success) {
        BackupOperationResult(
            success = true,
            message = context.getString(R.string.toast_webdav_upload_success)
        )
    } else {
        val error = result as? WebDavBackupHelper.UploadResult.Error
        val reason = buildWebdavErrorReason(error?.statusCode, error?.responsePhrase)
        BackupOperationResult(
            success = false,
            message = context.getString(R.string.toast_webdav_upload_failed, reason)
        )
    }
}

private fun Context.refreshImeUi(prefs: Prefs) {
    applyAppIconStyle(this, prefs.appIconStyle, prefs.appIconColor)
    try {
        ClipboardSyncRuntimeService.notifyConfigChanged(this)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to notify clipboard sync runtime", e)
    }
    try {
        sendBroadcast(Intent(AsrKeyboardService.ACTION_REFRESH_IME_UI))
    } catch (e: Exception) {
        Log.e(TAG, "Failed to send refresh broadcast", e)
    }
    // 备份可能改动摇一摇开关；偏好已写入后按当前值同步加速度计注册。
    AsrAccessibilityService.refreshShakeSensor()
}

private fun buildWebdavErrorReason(
    statusCode: Int?,
    responsePhrase: String?
): String = when {
    statusCode != null && !responsePhrase.isNullOrBlank() -> "$statusCode $responsePhrase"
    statusCode != null -> statusCode.toString()
    !responsePhrase.isNullOrBlank() -> responsePhrase
    else -> "HTTP"
}
