/**
 * 悬浮球设置的兼容写入白名单子页面。
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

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
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.floatingWritePackageNames
import com.brycewg.asrkb.ui.floating.FloatingWriteCompatibilityApp
import com.brycewg.asrkb.ui.floating.listFloatingWriteCompatibilityApps
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButtonRow
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDetailScaffold
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsSearchField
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
internal fun FloatingWriteCompatibilityScreen(uiMode: BibiUiMode, onBack: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val prefs = remember(appContext) { Prefs(appContext) }
    val initialValue = rememberSaveable { prefs.floatingWriteCompatibilityPackages }
    val initialPackages = remember(initialValue) { floatingWritePackageNames(initialValue) }
    var selectionValue by rememberSaveable { mutableStateOf(initialValue) }
    var query by rememberSaveable { mutableStateOf("") }
    val selectedPackages = remember(selectionValue) { floatingWritePackageNames(selectionValue) }
    val apps by produceState<List<FloatingWriteCompatibilityApp>?>(null, appContext, initialPackages) {
        value = withContext(Dispatchers.IO) { listFloatingWriteCompatibilityApps(appContext, initialPackages) }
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
        titleRes = R.string.label_floating_write_compatibility_apps,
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
                    enabled = selectedPackages != initialPackages,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val current = floatingWritePackageNames(prefs.floatingWriteCompatibilityPackages)
                        val removed = initialPackages - selectedPackages
                        val added = selectedPackages - initialPackages
                        prefs.floatingWriteCompatibilityPackages = (current - removed + added).joinToString("\n")
                        onBack()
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
                item("compatibility_description") {
                    CompatibilitySupportingText(
                        uiMode = uiMode,
                        text = stringResource(R.string.desc_floating_write_compatibility_apps),
                        modifier = Modifier.padding(horizontal = SettingsLayoutMetrics.SettingsPreferenceHorizontalPadding)
                    )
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
                        CompatibilitySupportingText(
                            uiMode = uiMode,
                            text = stringResource(
                                if (searchTerm.isEmpty()) {
                                    R.string.floating_write_compatibility_no_apps
                                } else {
                                    R.string.floating_write_compatibility_no_matches
                                }
                            ),
                            modifier = Modifier.padding(horizontal = SettingsLayoutMetrics.SettingsPreferenceHorizontalPadding)
                        )
                    }
                } else {
                    items(visibleApps, key = { it.packageName }) { app ->
                        CompatibilityAppCard(
                            uiMode = uiMode,
                            app = app,
                            checked = app.packageName in selectedPackages,
                            onCheckedChange = { checked ->
                                val updated = if (checked) {
                                    selectedPackages + app.packageName
                                } else {
                                    selectedPackages - app.packageName
                                }
                                selectionValue = updated.joinToString("\n")
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompatibilityAppCard(
    uiMode: BibiUiMode,
    app: FloatingWriteCompatibilityApp,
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
            CompatibilityAppIcon(uiMode, app)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppTextSpacing)
            ) {
                when (uiMode) {
                    BibiUiMode.Material -> Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    BibiUiMode.Miuix -> MiuixText(app.label, style = MiuixTheme.textStyles.body1)
                }
                if (app.label != app.packageName) {
                    CompatibilitySupportingText(uiMode = uiMode, text = app.packageName)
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
private fun CompatibilityAppIcon(uiMode: BibiUiMode, app: FloatingWriteCompatibilityApp) {
    val packageManager = LocalContext.current.packageManager
    val sizePx = with(LocalDensity.current) { AppIconSize.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, app, packageManager, sizePx) {
        value = withContext(Dispatchers.IO) {
            app.applicationInfo?.loadIcon(packageManager)?.toBitmap(sizePx, sizePx)?.asImageBitmap()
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
private fun CompatibilitySupportingText(uiMode: BibiUiMode, text: String, modifier: Modifier = Modifier) {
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
