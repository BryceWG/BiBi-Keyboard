/**
 * 年度报告页面：6 页 Stories 动效幻灯片与末页海报导出。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.BuildConfig
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.SettingsActionButton
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalSettingsHapticTap
import com.brycewg.asrkb.ui.settings.compose.screens.UsageStatsShareActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AnnualReportScreen(
    uiMode: BibiUiMode,
    yearOverride: Int?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val prefs = remember(appContext) { Prefs(appContext) }
    val historyStore = remember(appContext) { AsrHistoryStore(appContext) }
    val reportYear = yearOverride ?: AnnualReportWindow.resolvePreviewYear()
    val graphicsLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    var reportData by remember(reportYear) { mutableStateOf<AnnualReportData?>(null) }
    var loading by remember(reportYear) { mutableStateOf(true) }
    var exportBusy by remember { mutableStateOf(false) }

    LaunchedEffect(reportYear) {
        loading = true
        try {
            reportData = withContext(Dispatchers.IO) {
                AnnualReportDataBuilder.build(
                    context = context,
                    prefs = prefs,
                    historyStore = historyStore,
                    year = reportYear
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.e("AnnualReport", "Failed to build annual report data", t)
            reportData = null
        } finally {
            loading = false
        }
    }

    fun exportPoster(share: Boolean) {
        if (exportBusy) return
        exportBusy = true
        scope.launch {
            try {
                val bitmap = graphicsLayer.toImageBitmap().asAndroidBitmap()
                if (bitmap.width <= 0 || bitmap.height <= 0) {
                    Toast.makeText(
                        context,
                        R.string.annual_report_export_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                val filePrefix = "bibi_annual_report_$reportYear"
                val ok = withContext(Dispatchers.IO) {
                    if (share) {
                        UsageStatsShareActions.shareBitmap(
                            context = context,
                            bitmap = bitmap,
                            format = UsageStatsShareActions.ShareImageFormat.PNG,
                            filePrefix = filePrefix,
                            chooserTitleRes = R.string.annual_report_share_chooser_title
                        )
                    } else {
                        UsageStatsShareActions.saveBitmapToGallery(
                            context = context,
                            bitmap = bitmap,
                            format = UsageStatsShareActions.ShareImageFormat.PNG,
                            filePrefix = filePrefix
                        )
                    }
                }
                if (!ok) {
                    Toast.makeText(
                        context,
                        R.string.annual_report_export_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (!share) {
                    Toast.makeText(
                        context,
                        R.string.annual_report_saved_to_gallery,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (t: Throwable) {
                Log.e("AnnualReport", "Failed to export annual report poster", t)
                Toast.makeText(
                    context,
                    R.string.annual_report_export_failed,
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                exportBusy = false
            }
        }
    }

    val writeStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            exportPoster(share = false)
        } else {
            Toast.makeText(
                context,
                R.string.annual_report_export_failed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val title = stringResource(R.string.annual_report_screen_title, reportYear)
    val data = reportData
    if (loading || data == null || isAnnualReportEmpty(data)) {
        AnnualReportScaffold(
            uiMode = uiMode,
            title = title,
            onBack = onBack
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    AnnualReportEmptyCard(
                        uiMode = uiMode,
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .fillMaxWidth()
                    )
                }
            }
        }
    } else {
        AnnualReportStories(
            data = data,
            reportYear = reportYear,
            uiMode = uiMode,
            onBack = onBack,
            graphicsLayer = graphicsLayer,
            exportBusy = exportBusy,
            onSave = {
                if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    writeStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    exportPoster(share = false)
                }
            },
            onShare = { exportPoster(share = true) }
        )
    }
}

@Composable
private fun AnnualReportStories(
    data: AnnualReportData,
    reportYear: Int,
    uiMode: BibiUiMode,
    onBack: () -> Unit,
    graphicsLayer: GraphicsLayer,
    exportBusy: Boolean,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    val theme = remember(data.year) { AnnualReportThemes.forYear(data.year) }
    val pageCount = 6
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val scope = rememberCoroutineScope()
    val hapticTap = LocalSettingsHapticTap.current
    val currentPage = pagerState.currentPage
    val targetForeground = when (currentPage) {
        0 -> theme.coverText
        4 -> theme.bottomText
        5 -> theme.headerText
        else -> Color.White
    }
    val targetProgressActive = when (currentPage) {
        0 -> theme.coverAccent
        4, 5 -> targetForeground
        else -> Color.White
    }
    val foreground by animateColorAsState(
        targetValue = targetForeground,
        animationSpec = tween(durationMillis = 320),
        label = "AnnualReportStoriesForeground"
    )
    val progressActive by animateColorAsState(
        targetValue = targetProgressActive,
        animationSpec = tween(durationMillis = 320),
        label = "AnnualReportProgressActive"
    )
    val progressInactive by animateColorAsState(
        targetValue = if (currentPage <= 3) {
            targetForeground.copy(alpha = 0.30f)
        } else {
            targetForeground.copy(alpha = 0.22f)
        },
        animationSpec = tween(durationMillis = 320),
        label = "AnnualReportProgressInactive"
    )
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val insetsPadding = insets.asPaddingValues()
    val topInset = insetsPadding.calculateTopPadding()
    val bottomInset = insetsPadding.calculateBottomPadding()
    val slidePadding = PaddingValues(
        top = topInset + 76.dp,
        bottom = bottomInset + 16.dp
    )
    val backLabel = stringResource(R.string.cd_clipboard_back)
    val skipLabel = stringResource(R.string.annual_report_skip)
    val headerTitle = stringResource(R.string.annual_report_header_title, reportYear)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.canvas)
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val tapModifier = if (page <= 4) {
                Modifier.pointerInput(pageCount) {
                    detectTapGestures { offset ->
                        val current = pagerState.currentPage
                        if (offset.x < size.width * 0.30f) {
                            if (current > 0) {
                                scope.launch {
                                    pagerState.animateScrollToPage(current - 1)
                                }
                            }
                        } else if (current < pageCount - 1) {
                            scope.launch {
                                pagerState.animateScrollToPage(current + 1)
                            }
                        }
                    }
                }
            } else {
                Modifier
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(tapModifier)
            ) {
                when (page) {
                    0 -> AnnualReportCoverSlide(
                        data = data,
                        theme = theme,
                        isActive = currentPage == 0,
                        contentPadding = slidePadding
                    )

                    1 -> AnnualReportVolumeSlide(
                        data = data,
                        theme = theme,
                        isActive = currentPage == 1,
                        contentPadding = slidePadding
                    )

                    2 -> AnnualReportEngineSlide(
                        data = data,
                        theme = theme,
                        isActive = currentPage == 2,
                        contentPadding = slidePadding
                    )

                    3 -> AnnualReportPeakSlide(
                        data = data,
                        theme = theme,
                        isActive = currentPage == 3,
                        contentPadding = slidePadding
                    )

                    4 -> AnnualReportTitleSlide(
                        data = data,
                        theme = theme,
                        isActive = currentPage == 4,
                        contentPadding = slidePadding
                    )

                    else -> AnnualReportPosterPage(
                        data = data,
                        theme = theme,
                        uiMode = uiMode,
                        graphicsLayer = graphicsLayer,
                        topInset = topInset,
                        exportBusy = exportBusy,
                        onSave = onSave,
                        onShare = onShare
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { })
                }
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(pageCount) { index ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (index <= currentPage) progressActive else progressInactive
                            )
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.width(56.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    IconButton(
                        onClick = {
                            hapticTap()
                            onBack()
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = backLabel,
                            tint = foreground
                        )
                    }
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = headerTitle,
                        color = foreground,
                        maxLines = 1,
                        style = TextStyle(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        )
                    )
                }
                Box(
                    modifier = Modifier.width(56.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    if (currentPage < pageCount - 1) {
                        Text(
                            text = skipLabel,
                            color = foreground,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    hapticTap()
                                    scope.launch {
                                        pagerState.animateScrollToPage(pageCount - 1)
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            style = TextStyle(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnualReportPosterPage(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    uiMode: BibiUiMode,
    graphicsLayer: GraphicsLayer,
    topInset: Dp,
    exportBusy: Boolean,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    val saveLabel = stringResource(R.string.annual_report_save_image)
    val shareLabel = stringResource(R.string.annual_report_share_image)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.canvas)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = topInset + 76.dp,
                        bottom = 16.dp
                    ),
                contentAlignment = Alignment.TopCenter
            ) {
                AnnualReportCard(
                    data = data,
                    theme = theme,
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .drawWithContent {
                            graphicsLayer.record { this@drawWithContent.drawContent() }
                            drawLayer(graphicsLayer)
                        }
                )
            }
        }
        Surface(
            color = theme.canvas,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = theme.headerSubText.copy(alpha = 0.16f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SettingsActionButton(
                        uiMode = uiMode,
                        text = saveLabel,
                        onClick = onSave,
                        enabled = !exportBusy,
                        modifier = Modifier.weight(1f)
                    )
                    SettingsActionButton(
                        uiMode = uiMode,
                        text = shareLabel,
                        onClick = onShare,
                        enabled = !exportBusy,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun isAnnualReportEmpty(data: AnnualReportData): Boolean = if (BuildConfig.DEBUG) {
    data.totalSessions == 0L
} else {
    !data.hasMinimumData
}

@Composable
private fun AnnualReportEmptyCard(
    uiMode: BibiUiMode,
    modifier: Modifier = Modifier
) {
    when (uiMode) {
        BibiUiMode.Material -> Card(
            modifier = modifier,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.annual_report_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.annual_report_empty_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        BibiUiMode.Miuix -> MiuixCard(modifier = modifier) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MiuixText(
                    text = stringResource(R.string.annual_report_empty_title),
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold
                )
                MiuixText(
                    text = stringResource(R.string.annual_report_empty_summary),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AnnualReportScaffold(
    uiMode: BibiUiMode,
    title: String,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    val backLabel = stringResource(R.string.cd_clipboard_back)
    val hapticTap = LocalSettingsHapticTap.current
    val backWithHaptic = {
        hapticTap()
        onBack()
    }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    when (uiMode) {
        BibiUiMode.Material -> Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = backWithHaptic) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = backLabel
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            contentWindowInsets = insets,
            content = { innerPadding -> content(innerPadding) }
        )

        BibiUiMode.Miuix -> {
            val scrollBehavior = MiuixScrollBehavior()
            val containerColor = MiuixTheme.colorScheme.surface
            MiuixScaffold(
                containerColor = containerColor,
                topBar = {
                    SmallTopAppBar(
                        title = title,
                        color = containerColor,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = {
                            MiuixIconButton(onClick = backWithHaptic) {
                                MiuixIcon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = backLabel
                                )
                            }
                        }
                    )
                },
                popupHost = { },
                contentWindowInsets = insets,
                content = { innerPadding -> content(innerPadding) }
            )
        }
    }
}
