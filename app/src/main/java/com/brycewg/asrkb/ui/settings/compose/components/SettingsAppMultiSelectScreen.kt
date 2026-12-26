/**
 * 设置中的应用多选页面，提供应用搜索、卡片和保存操作。
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.components

import android.content.pm.ApplicationInfo
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.InstalledApp
import com.brycewg.asrkb.ui.findInstalledAppInfo
import com.brycewg.asrkb.ui.listSelectableApps
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Checkbox as MiuixCheckbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator as MiuixCircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val AppIconSize = 40.dp
private val AppTextSpacing = 4.dp

@Composable
internal fun SettingsAppMultiSelectScreen(
    uiMode: BibiUiMode,
    @StringRes titleRes: Int,
    selectedOnOpen: Set<String>,
    onBack: () -> Unit,
    onSave: (addedApps: Map<String, String>, removedPackages: Set<String>) -> Unit,
    @StringRes descriptionRes: Int? = null
) {
    val appContext = LocalContext.current.applicationContext
    val initialSelection = rememberSaveable { ArrayList(selectedOnOpen) }
    val initialPackages = remember(initialSelection) { initialSelection.toSet() }
    var selection by rememberSaveable { mutableStateOf(initialSelection) }
    val selectedPackages = remember(selection) { selection.toSet() }
    var query by rememberSaveable { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null, appContext, initialPackages) {
        value = withContext(Dispatchers.IO) { listSelectableApps(appContext, initialPackages) }
    }
    val searchTerm = query.trim()
    val visibleApps = remember(apps, searchTerm) {
        if (searchTerm.isEmpty()) {
            apps
        } else {
            apps?.filter { app ->
                app.label.contains(searchTerm, ignoreCase = true) ||
                    app.packageName.contains(searchTerm, ignoreCase = true)
            }
        }
    }

    SettingsDetailScaffold(
        uiMode = uiMode,
        titleRes = titleRes,
        onBack = onBack,
        bottomBar = {
            val background = when (uiMode) {
                BibiUiMode.Material -> MaterialTheme.colorScheme.background
                BibiUiMode.Miuix -> MiuixTheme.colorScheme.background
            }
            SettingsActionButtonRow(
                uiMode = uiMode,
                modifier = Modifier
                    .background(background)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(top = SettingsLayoutMetrics.ComponentSpacing),
                bottomPadding = SettingsLayoutMetrics.ComponentSpacing
            ) {
                SettingsActionButton(
                    uiMode = uiMode,
                    text = stringResource(R.string.btn_save),
                    enabled = apps != null && selectedPackages != initialPackages,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val addedPackages = selectedPackages - initialPackages
                        val addedApps = apps.orEmpty()
                            .filter { it.packageName in addedPackages }
                            .associate { it.packageName to it.label }
                        onSave(addedApps, initialPackages - selectedPackages)
                    }
                )
            }
        }
    ) { innerPadding, scrollModifier ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            SettingsSearchField(
                value = query,
                onValueChange = { query = it },
                label = stringResource(R.string.hint_floating_write_compatibility_search),
                uiMode = uiMode,
                modifier = Modifier.padding(
                    start = SettingsLayoutMetrics.PageHorizontalPadding,
                    top = SettingsLayoutMetrics.SearchTopPadding,
                    end = SettingsLayoutMetrics.PageHorizontalPadding
                )
            )
            SettingsLazyColumn(
                uiMode = uiMode,
                modifier = Modifier.fillMaxSize(),
                miuixScrollModifier = scrollModifier,
                contentPadding = SettingsLayoutMetrics.PageContentPadding,
                verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
            ) {
                if (descriptionRes != null) {
                    item("description") {
                        AppPickerSupportingText(
                            uiMode = uiMode,
                            text = stringResource(descriptionRes)
                        )
                    }
                }
                if (visibleApps == null) {
                    item("loading") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(SettingsLayoutMetrics.SectionSpacing),
                            contentAlignment = Alignment.Center
                        ) {
                            when (uiMode) {
                                BibiUiMode.Material -> CircularProgressIndicator()
                                BibiUiMode.Miuix -> MiuixCircularProgressIndicator()
                            }
                        }
                    }
                } else if (visibleApps.isEmpty()) {
                    item("empty") {
                        AppPickerSupportingText(
                            uiMode = uiMode,
                            text = stringResource(
                                if (searchTerm.isEmpty()) {
                                    R.string.floating_write_compatibility_no_apps
                                } else {
                                    R.string.floating_write_compatibility_no_matches
                                }
                            )
                        )
                    }
                } else {
                    items(visibleApps, key = { it.packageName }) { app ->
                        AppPickerCard(
                            uiMode = uiMode,
                            app = app,
                            checked = app.packageName in selectedPackages,
                            onCheckedChange = { checked ->
                                val updated = if (checked) {
                                    selectedPackages + app.packageName
                                } else {
                                    selectedPackages - app.packageName
                                }
                                selection = ArrayList(updated)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPickerCard(
    uiMode: BibiUiMode,
    app: InstalledApp,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val hapticTap = LocalSettingsHapticTap.current
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Checkbox) {
                    hapticTap()
                    onCheckedChange(it)
                }
                .padding(
                    horizontal = SettingsLayoutMetrics.SettingsPreferenceHorizontalPadding,
                    vertical = SettingsLayoutMetrics.ComponentSpacing
                ),
            horizontalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SettingsPreferenceIconSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsAppIcon(uiMode, app.packageName, app.applicationInfo)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppTextSpacing)
            ) {
                when (uiMode) {
                    BibiUiMode.Material -> Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    BibiUiMode.Miuix -> MiuixText(app.label, style = MiuixTheme.textStyles.body1)
                }
                if (app.label != app.packageName) {
                    AppPickerSupportingText(uiMode = uiMode, text = app.packageName)
                }
            }
            when (uiMode) {
                BibiUiMode.Material -> Checkbox(checked = checked, onCheckedChange = null)
                BibiUiMode.Miuix -> MiuixCheckbox(
                    state = if (checked) ToggleableState.On else ToggleableState.Off,
                    onClick = null,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
        }
    }

    when (uiMode) {
        BibiUiMode.Material -> Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SettingsLayoutMetrics.ActionButtonCorner),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) { content() }

        BibiUiMode.Miuix -> MiuixCard(modifier = Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
internal fun SettingsAppIcon(
    uiMode: BibiUiMode,
    packageName: String,
    applicationInfo: ApplicationInfo? = null
) {
    val packageManager = LocalContext.current.packageManager
    val sizePx = with(LocalDensity.current) { AppIconSize.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, packageName, applicationInfo, sizePx) {
        value = withContext(Dispatchers.IO) {
            val info = applicationInfo ?: packageManager.findInstalledAppInfo(packageName)
            info?.loadIcon(packageManager)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
        }
    }
    Box(modifier = Modifier.size(AppIconSize), contentAlignment = Alignment.Center) {
        val bitmap = icon
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
        } else {
            when (uiMode) {
                BibiUiMode.Material -> Icon(
                    Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )

                BibiUiMode.Miuix -> MiuixIcon(
                    Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
}

@Composable
private fun AppPickerSupportingText(uiMode: BibiUiMode, text: String, modifier: Modifier = Modifier) {
    when (uiMode) {
        BibiUiMode.Material -> Text(
            text = text,
            modifier = modifier,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        BibiUiMode.Miuix -> MiuixText(
            text = text,
            modifier = modifier,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}
