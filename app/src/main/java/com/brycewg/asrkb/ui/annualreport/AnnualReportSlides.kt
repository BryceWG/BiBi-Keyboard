/**
 * 年度报告 5 页沉浸式动效幻灯片。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.delay

@Composable
internal fun AnnualReportCoverSlide(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    isActive: Boolean,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val locale = LocaleHelper.locale(context)
    val integerFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val countProgress = rememberSlideProgress(isActive = isActive, durationMillis = 800)
    val subtitleProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 480,
        delayMillis = 240
    )
    val card1Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 160
    )
    val card2Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 280
    )
    val breathTransition = rememberInfiniteTransition(label = "CoverHintBreath")
    val breathAlpha by breathTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "CoverHintAlpha"
    )
    val animatedDays = (data.activeDays * countProgress.value.toDouble())
        .toInt()
        .coerceAtLeast(0)
    val headerLine = "${stringResource(R.string.app_name)} · " +
        stringResource(R.string.annual_report_header_title, data.year)
    val coverageText = data.coverageStartDate
        ?.format(DateTimeFormatter.ISO_LOCAL_DATE)
        ?.let { stringResource(R.string.annual_report_coverage_since, it) }
    val totalAudioText = formatAudioDuration(data.totalAudioMs)
    val longestStreakText = stringResource(
        R.string.annual_report_slide_days_value,
        data.longestStreakDays
    )
    val hintAlpha = if (isActive) breathAlpha else 0.65f

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.coverBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ringColor = theme.coverAccent.copy(alpha = 0.08f)
            val stroke = 2.dp.toPx()
            drawCircle(
                color = ringColor,
                radius = size.minDimension * 0.42f,
                center = Offset(size.width * 0.88f, size.height * 0.16f),
                style = Stroke(width = stroke)
            )
            drawCircle(
                color = ringColor,
                radius = size.minDimension * 0.30f,
                center = Offset(size.width * 0.12f, size.height * 0.82f),
                style = Stroke(width = stroke)
            )
            val waveColor = theme.coverAccent.copy(alpha = 0.08f)
            val waveStroke = 2.dp.toPx()
            val segments = 48
            val baseY = size.height * 0.60f
            val amplitude = size.height * 0.045f
            for (wave in 0..1) {
                val path = Path()
                val waveBaseY = baseY + wave * amplitude * 1.8f
                for (i in 0..segments) {
                    val x = size.width * i / segments
                    val envelope = 0.35f + 0.65f * (i.toFloat() / segments)
                    val y = waveBaseY + sin(i * 0.55f + wave * 1.2f) * amplitude * envelope
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = waveColor,
                    style = Stroke(width = waveStroke, cap = StrokeCap.Round)
                )
            }
        }
        SlideText(
            text = data.year.toString(),
            color = theme.coverText.copy(alpha = 0.05f),
            fontSize = 120.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            numeric = true,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 120.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding)
                .padding(horizontal = 22.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(theme.coverAccent.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    SlideText(
                        text = headerLine,
                        color = theme.coverText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
                if (coverageText != null) {
                    SlideText(
                        text = coverageText,
                        color = theme.coverSubText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        numeric = true,
                        modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SlideText(
                    text = integerFormat.format(animatedDays),
                    color = theme.coverAccent,
                    fontSize = 84.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 90.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    numeric = true
                )
                SlideText(
                    text = stringResource(R.string.annual_report_slide_cover_days),
                    color = theme.coverText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    textAlign = TextAlign.Center
                )
                SlideText(
                    text = stringResource(R.string.annual_report_slide_cover_subtitle),
                    color = theme.coverSubText,
                    fontSize = 14.sp,
                    maxLines = 3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.graphicsLayer {
                        val progress = subtitleProgress.value.coerceIn(0f, 1f)
                        alpha = progress
                        translationY = (1f - progress) * 18.dp.toPx()
                    }
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { card1Progress.value })
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.coverCardBackground)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = stringResource(R.string.annual_report_slide_total_audio_label),
                        color = theme.coverSubText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SlideText(
                        text = totalAudioText,
                        color = theme.coverText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { card2Progress.value })
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.coverCardBackground)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = stringResource(R.string.annual_report_slide_longest_streak_label),
                        color = theme.coverSubText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SlideText(
                        text = longestStreakText,
                        color = theme.coverAccent,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
            }
            SlideText(
                text = stringResource(R.string.annual_report_tap_to_continue),
                color = theme.coverSubText.copy(alpha = 0.75f * hintAlpha),
                fontSize = 12.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp)
            )
        }
    }
}

@Composable
internal fun AnnualReportVolumeSlide(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    isActive: Boolean,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val locale = LocaleHelper.locale(context)
    val integerFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val charsProgress = rememberSlideProgress(isActive = isActive, durationMillis = 800)
    val sessionsProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 620,
        delayMillis = 180
    )
    val card1Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 120
    )
    val card2Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 220
    )
    val card3Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 320
    )
    val animatedChars = (data.totalChars * charsProgress.value.toDouble())
        .toLong()
        .coerceAtLeast(0L)
    val animatedSessions = (data.totalSessions * sessionsProgress.value.toDouble())
        .toLong()
        .coerceAtLeast(0L)
    val formattedChars = integerFormat.format(animatedChars)
    val charsFontSize = when {
        formattedChars.length > 10 -> 42.sp
        formattedChars.length > 8 -> 50.sp
        else -> 60.sp
    }
    val charsLineHeight = when {
        formattedChars.length > 10 -> 46.sp
        formattedChars.length > 8 -> 54.sp
        else -> 66.sp
    }
    val dailyAvgChars = if (data.activeDays > 0) {
        data.totalChars / data.activeDays
    } else {
        0L
    }
    val dailyAvgPillText = stringResource(R.string.annual_report_slide_daily_avg_label) +
        " · " +
        stringResource(
            R.string.annual_report_slide_chars_value,
            integerFormat.format(dailyAvgChars)
        )
    val maxSessionPrimary = if (data.maxSessionChars > 0) {
        stringResource(
            R.string.annual_report_slide_chars_value,
            integerFormat.format(data.maxSessionChars.toLong())
        )
    } else {
        formatAudioDuration(data.maxSessionAudioMs)
    }
    val maxSessionFontSize = if (maxSessionPrimary.length > 8) 18.sp else 22.sp
    val maxSessionSub = if (data.maxSessionChars > 0 && data.maxSessionAudioMs > 0) {
        formatAudioDuration(data.maxSessionAudioMs)
    } else {
        null
    }
    val avgSpeedText = formatSpeedValue(data.avgSpeedCharsPerMin, locale)
    val timeSavedText = formatTimeSavedValue(data.timeSavedMs, locale)
    val totalAudioText = formatAudioDuration(data.totalAudioMs)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.charsBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val arcColor = theme.charsText.copy(alpha = 0.06f)
            val stroke = 2.dp.toPx()
            drawArc(
                color = arcColor,
                startAngle = 90f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(size.width * 0.42f, -size.minDimension * 0.38f),
                size = Size(size.minDimension * 0.92f, size.minDimension * 0.92f),
                style = Stroke(width = stroke)
            )
            drawArc(
                color = arcColor,
                startAngle = 90f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(size.width * 0.28f, -size.minDimension * 0.62f),
                size = Size(size.minDimension * 1.40f, size.minDimension * 1.40f),
                style = Stroke(width = stroke)
            )
        }
        SlideText(
            text = data.year.toString(),
            color = theme.charsText.copy(alpha = 0.05f),
            fontSize = 120.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.End,
            numeric = true,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 4.dp, bottom = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding)
                .padding(horizontal = 22.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SlideText(
                text = stringResource(R.string.annual_report_slide_volume_headline),
                color = theme.charsText.copy(alpha = 0.9f),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2
            )
            SlideText(
                text = formattedChars,
                color = theme.charsText,
                fontSize = charsFontSize,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = charsLineHeight,
                maxLines = 1,
                numeric = true
            )
            SlideText(
                text = stringResource(R.string.annual_report_total_chars_label),
                color = theme.charsText.copy(alpha = 0.78f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                maxLines = 1
            )
            if (data.activeDays > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(theme.charsText.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    SlideText(
                        text = dailyAvgPillText,
                        color = theme.charsText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        numeric = true
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { card1Progress.value })
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.sessionsBackground)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = stringResource(R.string.annual_report_total_sessions_label),
                        color = theme.sessionsText.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SlideText(
                        text = integerFormat.format(animatedSessions),
                        color = theme.sessionsText,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    SlideText(
                        text = stringResource(R.string.annual_report_avg_speed_inline, avgSpeedText),
                        color = theme.sessionsText.copy(alpha = 0.75f),
                        fontSize = 12.sp,
                        maxLines = 2,
                        numeric = true
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { card2Progress.value })
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.bottomBackground)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = stringResource(R.string.annual_report_slide_max_session_label),
                        color = theme.bottomSubText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SlideText(
                        text = maxSessionPrimary,
                        color = theme.bottomText,
                        fontSize = maxSessionFontSize,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                    if (maxSessionSub != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        SlideText(
                            text = maxSessionSub,
                            color = theme.bottomSubText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            numeric = true
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .slideInCard(progress = { card3Progress.value })
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.kpiRightBackground)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SlideText(
                        text = stringResource(R.string.annual_report_kpi_time_saved_label),
                        color = theme.kpiRightText.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SlideText(
                        text = timeSavedText,
                        color = theme.kpiRightText,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    SlideText(
                        text = stringResource(R.string.annual_report_slide_total_audio_label),
                        color = theme.kpiRightText.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        textAlign = TextAlign.End
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SlideText(
                        text = totalAudioText,
                        color = theme.kpiRightText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        textAlign = TextAlign.End,
                        numeric = true
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
internal fun AnnualReportEngineSlide(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    isActive: Boolean,
    contentPadding: PaddingValues
) {
    val rankProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 700,
        delayMillis = 120
    )
    val chartProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 850,
        delayMillis = 160
    )
    val rankCardProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 480,
        delayMillis = 80
    )
    val chartCardProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 480,
        delayMillis = 160
    )
    val starProgress = remember { Animatable(0f) }
    LaunchedEffect(isActive) {
        if (isActive) {
            starProgress.snapTo(0f)
            delay(240)
            starProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }
    val rankRows = data.vendors.take(4)
    val vendorTotal = rankRows.sumOf { it.chars }.coerceAtLeast(1L)
    val rankCount = rankRows.size
    val rankStagger = if (rankCount > 1) 0.30f else 0f
    val rankStep = if (rankCount > 1) rankStagger / (rankCount - 1) else 0f
    val rankSpan = 1f - rankStagger
    val chartColors = listOf(
        theme.heroLegendColors.getOrElse(0) { theme.heroOtherLegendColor },
        theme.heroLegendColors.getOrElse(1) { theme.heroOtherLegendColor },
        theme.heroLegendColors.getOrElse(2) { theme.heroOtherLegendColor },
        theme.heroOtherLegendColor
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.heroBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = theme.heroTitle.copy(alpha = 0.06f),
                radius = size.minDimension * 0.48f,
                center = Offset(size.width * 0.92f, size.height * 0.10f),
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = theme.heroTitle.copy(alpha = 0.05f),
                radius = size.minDimension * 0.34f,
                center = Offset(size.width * 0.06f, size.height * 0.90f),
                style = Stroke(width = 2.dp.toPx())
            )
        }
        SlideText(
            text = data.year.toString(),
            color = theme.heroTitle.copy(alpha = 0.05f),
            fontSize = 110.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.End,
            numeric = true,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 90.dp, end = 6.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding)
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SlideText(
                    text = stringResource(R.string.annual_report_slide_engine_headline),
                    color = theme.heroTagText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    maxLines = 2
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SlideText(
                        text = data.topVendorName
                            ?: stringResource(R.string.annual_report_hero_no_vendor),
                        color = theme.heroTitle,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 40.sp,
                        maxLines = 2,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = theme.heroTitle,
                        modifier = Modifier
                            .size(26.dp)
                            .graphicsLayer {
                                val scale = starProgress.value
                                scaleX = scale
                                scaleY = scale
                                alpha = scale.coerceIn(0f, 1f)
                            }
                    )
                }
                SlideText(
                    text = stringResource(
                        R.string.annual_report_slide_engine_share,
                        data.topVendorSharePercent
                    ),
                    color = theme.heroSubText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    numeric = true
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .slideInCard(progress = { rankCardProgress.value }, offsetY = 28.dp)
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.heroCardSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SlideText(
                    text = stringResource(R.string.annual_report_slide_engine_ranking_label),
                    color = theme.heroTagText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                    maxLines = 2
                )
                if (rankRows.isEmpty()) {
                    SlideText(
                        text = "--",
                        color = theme.heroSubText,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                } else {
                    rankRows.forEachIndexed { index, slice ->
                        val dotColor = if (slice.isOther) {
                            theme.heroOtherLegendColor
                        } else {
                            theme.heroLegendColors.getOrElse(index) {
                                theme.heroOtherLegendColor
                            }
                        }
                        val sharePercentValue = ((slice.chars * 100L) / vendorTotal)
                            .toInt()
                            .coerceIn(0, 100)
                        val shareFraction = slice.chars.toFloat() / vendorTotal.toFloat()
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                SlideText(
                                    text = slice.name,
                                    color = theme.heroSubText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f)
                                )
                                SlideText(
                                    text = "$sharePercentValue%",
                                    color = theme.heroSubText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    numeric = true
                                )
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                            ) {
                                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                                drawRoundRect(
                                    color = theme.heroChartTrack,
                                    size = size,
                                    cornerRadius = radius
                                )
                                val raw = ((rankProgress.value - index * rankStep) / rankSpan)
                                    .coerceIn(0f, 1f)
                                val eased = 1f - (1f - raw) * (1f - raw) * (1f - raw)
                                val fraction = shareFraction * eased
                                if (fraction > 0f) {
                                    drawRoundRect(
                                        color = dotColor,
                                        size = Size(size.width * fraction, size.height),
                                        cornerRadius = radius
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .slideInCard(progress = { chartCardProgress.value }, offsetY = 28.dp)
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.heroCardSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SlideText(
                    text = stringResource(R.string.annual_report_slide_monthly_trend_label),
                    color = theme.heroTagText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                    maxLines = 2
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(165.dp)
                ) {
                    val bars = data.monthBars
                    if (bars.isEmpty()) return@Canvas
                    val maxTotal = max(1L, bars.maxOfOrNull { it.totalChars } ?: 0L).toFloat()
                    val slotWidth = size.width / bars.size.toFloat()
                    val barWidth = slotWidth * 0.52f
                    val radius = CornerRadius(barWidth * 0.24f, barWidth * 0.24f)
                    val progress = chartProgress.value
                    val count = bars.size
                    val totalStagger = if (count > 1) 0.30f else 0f
                    val step = if (count > 1) totalStagger / (count - 1) else 0f
                    val span = 1f - totalStagger
                    bars.forEachIndexed { index, bar ->
                        val left = index * slotWidth + (slotWidth - barWidth) / 2f
                        drawRoundRect(
                            color = theme.heroChartTrack,
                            topLeft = Offset(left, 0f),
                            size = Size(barWidth, size.height),
                            cornerRadius = radius
                        )
                        if (bar.totalChars <= 0L) return@forEachIndexed
                        val raw = ((progress - index * step) / span).coerceIn(0f, 1f)
                        val eased = 1f - (1f - raw) * (1f - raw) * (1f - raw)
                        if (eased <= 0f) return@forEachIndexed
                        val targetHeight = (bar.totalChars / maxTotal) * size.height
                        val barHeight = targetHeight * eased
                        val clip = Path().apply {
                            addRoundRect(
                                RoundRect(
                                    rect = Rect(
                                        left = left,
                                        top = size.height - barHeight,
                                        right = left + barWidth,
                                        bottom = size.height
                                    ),
                                    cornerRadius = radius
                                )
                            )
                        }
                        clipPath(clip) {
                            var bottom = size.height
                            for (slot in 0..3) {
                                val chars = bar.segments
                                    .firstOrNull { it.slot == slot }
                                    ?.chars ?: 0L
                                if (chars <= 0L) continue
                                val segHeight = (chars / maxTotal) * size.height * eased
                                if (segHeight <= 0f) continue
                                bottom -= segHeight
                                drawRect(
                                    color = chartColors[slot],
                                    topLeft = Offset(left, bottom),
                                    size = Size(barWidth, segHeight)
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    data.monthBars.forEach { bar ->
                        SlideText(
                            text = bar.month.toString(),
                            color = theme.heroTagText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            numeric = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AnnualReportPeakSlide(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    isActive: Boolean,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val locale = LocaleHelper.locale(context)
    val integerFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val countProgress = rememberSlideProgress(isActive = isActive, durationMillis = 800)
    val mini1Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 480,
        delayMillis = 140
    )
    val mini2Progress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 480,
        delayMillis = 220
    )
    val bigCardProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 520,
        delayMillis = 280
    )
    val spectrumProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 780,
        delayMillis = 180
    )
    val animatedPeakChars = (data.peakDayChars * countProgress.value.toDouble())
        .toLong()
        .coerceAtLeast(0L)
    val peakDateText = data.peakDayDate
        ?.format(DateTimeFormatter.ofPattern("MM.dd", locale))
        ?: "--"
    val busiestHourText = data.busiestHour?.let {
        stringResource(R.string.annual_report_busiest_hour_value, it)
    } ?: "--"
    val dailyAvgChars = if (data.activeDays > 0) {
        data.totalChars / data.activeDays
    } else {
        0L
    }
    val dailyAvgText = stringResource(
        R.string.annual_report_slide_chars_value,
        integerFormat.format(dailyAvgChars)
    )
    val dailyAvgFontSize = if (dailyAvgText.length > 8) 18.sp else 22.sp
    val useAiRate = data.detailSamples > 0 && data.aiProcessedRatio > 0.0
    val rateLabel = if (useAiRate) {
        stringResource(R.string.annual_report_slide_ai_rate_label)
    } else {
        stringResource(R.string.annual_report_slide_local_rate_label)
    }
    val rateValue = if (useAiRate) {
        "${(data.aiProcessedRatio * 100).toInt()}%"
    } else {
        "${(data.localCharsRatio * 100).toInt()}%"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.kpiLeftBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ringColor = theme.kpiLeftText.copy(alpha = 0.08f)
            val stroke = 2.dp.toPx()
            val center = Offset(size.width * 0.96f, size.height * 0.10f)
            for (factor in listOf(0.28f, 0.42f, 0.56f)) {
                drawCircle(
                    color = ringColor,
                    radius = size.minDimension * factor,
                    center = center,
                    style = Stroke(width = stroke)
                )
            }
        }
        SlideText(
            text = data.year.toString(),
            color = theme.kpiLeftText.copy(alpha = 0.05f),
            fontSize = 110.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.End,
            numeric = true,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 96.dp, end = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding)
                .padding(horizontal = 22.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(theme.kpiLeftText.copy(alpha = 0.18f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    SlideText(
                        text = stringResource(R.string.annual_report_kpi_peak_badge),
                        color = theme.kpiLeftText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                SlideText(
                    text = stringResource(R.string.annual_report_slide_peak_headline),
                    color = theme.kpiLeftText.copy(alpha = 0.9f),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2
                )
                SlideText(
                    text = peakDateText,
                    color = theme.kpiLeftText.copy(alpha = 0.78f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    numeric = true
                )
                SlideText(
                    text = integerFormat.format(animatedPeakChars),
                    color = theme.kpiLeftText,
                    fontSize = 58.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 64.sp,
                    maxLines = 1,
                    numeric = true
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { mini1Progress.value }, offsetY = 26.dp)
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.kpiLeftText.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = stringResource(
                            R.string.annual_report_slide_daily_avg_label
                        ),
                        color = theme.kpiLeftText.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SlideText(
                        text = dailyAvgText,
                        color = theme.kpiLeftText,
                        fontSize = dailyAvgFontSize,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .slideInCard(progress = { mini2Progress.value }, offsetY = 26.dp)
                        .clip(RoundedCornerShape(theme.cardCorner))
                        .background(theme.kpiLeftText.copy(alpha = 0.14f))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    SlideText(
                        text = rateLabel,
                        color = theme.kpiLeftText.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SlideText(
                        text = rateValue,
                        color = theme.kpiLeftText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        numeric = true
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .slideInCard(progress = { bigCardProgress.value }, offsetY = 28.dp)
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.busiestBackground)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        SlideText(
                            text = stringResource(R.string.annual_report_busiest_hour_label),
                            color = theme.busiestText.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        SlideText(
                            text = busiestHourText,
                            color = theme.busiestText,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            numeric = true
                        )
                    }
                    if (data.isHistoryTruncated) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(theme.busiestText.copy(alpha = 0.10f))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            SlideText(
                                text = stringResource(R.string.annual_report_sampled_hint),
                                color = theme.busiestText.copy(alpha = 0.75f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                textAlign = TextAlign.End
                            )
                        }
                    }
                }
                HourSpectrumAnimated(
                    data = data,
                    theme = theme,
                    progress = { spectrumProgress.value },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("00", "06", "12", "18", "23").forEach { label ->
                        SlideText(
                            text = label,
                            color = theme.busiestText.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            numeric = true
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
internal fun AnnualReportTitleSlide(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    isActive: Boolean,
    contentPadding: PaddingValues
) {
    val badgeProgress = remember { Animatable(0f) }
    LaunchedEffect(isActive) {
        if (isActive) {
            badgeProgress.snapTo(0f)
            delay(100)
            badgeProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }
    val heatmapCardProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 500,
        delayMillis = 260
    )
    val revealProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 780,
        delayMillis = 140
    )
    val hintProgress = rememberSlideProgress(
        isActive = isActive,
        durationMillis = 450,
        delayMillis = 560
    )
    val cells = remember(data.year, data.dailyCharsByDate) {
        buildSlideHeatCells(data.year, data.dailyCharsByDate)
    }
    val titleText = stringResource(data.title.titleRes)
    val titleDescText = stringResource(data.title.descRes)
    val streakSummary = stringResource(
        R.string.annual_report_slide_streak_summary,
        data.activeDays,
        data.longestStreakDays
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.bottomBackground)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val ringColor = theme.bottomText.copy(alpha = 0.05f)
            val stroke = 2.dp.toPx()
            drawCircle(
                color = ringColor,
                radius = size.minDimension * 0.44f,
                center = Offset(size.width * 0.94f, size.height * 0.86f),
                style = Stroke(width = stroke)
            )
            drawCircle(
                color = ringColor,
                radius = size.minDimension * 0.30f,
                center = Offset(size.width * 0.04f, size.height * 0.10f),
                style = Stroke(width = stroke)
            )
        }
        SlideText(
            text = data.year.toString(),
            color = theme.bottomText.copy(alpha = 0.05f),
            fontSize = 110.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.End,
            numeric = true,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 92.dp, end = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding)
                .padding(horizontal = 22.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SlideText(
                text = stringResource(R.string.annual_report_slide_title_headline, data.year),
                color = theme.bottomText,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                numeric = true,
                modifier = Modifier.fillMaxWidth()
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val progress = badgeProgress.value
                        val clamped = progress.coerceIn(0f, 1f)
                        alpha = clamped
                        val scale = 0.88f + 0.12f * progress
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.badgeBackground)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = theme.badgeText,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(theme.badgeText.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        SlideText(
                            text = data.year.toString(),
                            color = theme.badgeText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            numeric = true
                        )
                    }
                }
                SlideText(
                    text = titleText,
                    color = theme.badgeText,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 40.sp,
                    maxLines = 2
                )
                SlideText(
                    text = titleDescText,
                    color = theme.badgeSubText,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    maxLines = 3
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .background(theme.badgeText.copy(alpha = 0.10f))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    SlideText(
                        text = streakSummary,
                        color = theme.badgeText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        numeric = true
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .slideInCard(progress = { heatmapCardProgress.value }, offsetY = 28.dp)
                    .clip(RoundedCornerShape(theme.cardCorner))
                    .background(theme.bottomCardSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SlideText(
                            text = stringResource(R.string.annual_report_active_days_unit),
                            color = theme.bottomSubText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        SlideText(
                            text = data.activeDays.toString(),
                            color = theme.bottomText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            numeric = true
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SlideText(
                            text = stringResource(R.string.annual_report_slide_heatmap_less_more),
                            color = theme.bottomSubText,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                        theme.heatmapColors.forEach { color ->
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(color)
                            )
                        }
                    }
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                ) {
                    if (cells.isEmpty()) return@Canvas
                    val totalCols = cells.maxOf { it.col } + 1
                    val gap = 1.4.dp.toPx()
                    val cellWidth = (size.width - gap * (totalCols - 1)) / totalCols
                    val cellHeight = (size.height - gap * 6f) / 7f
                    val cell = min(cellWidth, cellHeight).coerceAtLeast(1f)
                    val gridWidth = cell * totalCols + gap * (totalCols - 1)
                    val gridHeight = cell * 7f + gap * 6f
                    val originX = (size.width - gridWidth) / 2f
                    val originY = (size.height - gridHeight) / 2f
                    val radius = CornerRadius(cell * 0.22f, cell * 0.22f)
                    val revealedCols = revealProgress.value * totalCols
                    cells.forEach { item ->
                        val alpha = ((revealedCols - item.col) / 2.2f).coerceIn(0f, 1f)
                        if (alpha <= 0f) return@forEach
                        val baseColor = theme.heatmapColors.getOrElse(item.level) {
                            theme.heatmapColors.last()
                        }
                        val x = originX + item.col * (cell + gap)
                        val y = originY + item.row * (cell + gap)
                        drawRoundRect(
                            color = baseColor.copy(alpha = baseColor.alpha * alpha),
                            topLeft = Offset(x, y),
                            size = Size(cell, cell),
                            cornerRadius = radius
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            SlideText(
                text = stringResource(R.string.annual_report_slide_to_poster_hint),
                color = theme.bottomSubText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val progress = hintProgress.value.coerceIn(0f, 1f)
                        alpha = progress
                        translationY = (1f - progress) * 10.dp.toPx()
                    }
            )
        }
    }
}

@Composable
private fun HourSpectrumAnimated(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    progress: () -> Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val weights = if (data.hourlyChars.sum() > 0L) {
            data.hourlyChars
        } else {
            data.hourlySessions
        }
        val maxValue = max(1L, weights.maxOrNull() ?: 0L).toFloat()
        val count = 24
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val minHeight = (size.height * 0.08f).coerceAtLeast(1f)
        val current = progress()
        val totalStagger = 0.35f
        val step = totalStagger / (count - 1)
        val span = 1f - totalStagger
        weights.forEachIndexed { index, value ->
            val targetHeight = if (value <= 0L) {
                minHeight
            } else {
                max(minHeight, (value / maxValue) * size.height)
            }
            val raw = ((current - index * step) / span).coerceIn(0f, 1f)
            val eased = 1f - (1f - raw) * (1f - raw) * (1f - raw)
            val height = targetHeight * eased
            if (height <= 0f) return@forEachIndexed
            val x = index * (barWidth + gap)
            val color = if (index == data.busiestHour) {
                theme.busiestHighlight
            } else {
                theme.busiestText.copy(alpha = 0.28f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, size.height - height),
                size = Size(barWidth, height),
                cornerRadius = radius
            )
        }
    }
}

private data class SlideHeatCell(
    val col: Int,
    val row: Int,
    val level: Int
)

private fun buildSlideHeatCells(
    year: Int,
    dailyChars: Map<LocalDate, Long>
): List<SlideHeatCell> {
    val start = LocalDate.of(year, 1, 1)
    val end = LocalDate.of(year, 12, 31)
    val days = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val firstDayOffset = start.dayOfWeek.value % 7
    val values = List(days) { index ->
        dailyChars[start.plusDays(index.toLong())] ?: 0L
    }
    val maxValue = values.maxOrNull() ?: 0L
    fun levelOf(value: Long): Int {
        if (value <= 0L || maxValue <= 0L) return 0
        val ratio = value.toDouble() / maxValue.toDouble()
        return when {
            ratio <= 0.25 -> 1
            ratio <= 0.50 -> 2
            ratio <= 0.75 -> 3
            else -> 4
        }
    }
    return List(days) { index ->
        val gridIndex = firstDayOffset + index
        SlideHeatCell(
            col = gridIndex / 7,
            row = gridIndex % 7,
            level = levelOf(values[index])
        )
    }
}

@Composable
private fun rememberSlideProgress(
    isActive: Boolean,
    durationMillis: Int = 780,
    delayMillis: Int = 0
): Animatable<Float, AnimationVector1D> {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(isActive) {
        if (isActive) {
            progress.snapTo(0f)
            if (delayMillis > 0) delay(delayMillis.toLong())
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = durationMillis,
                    easing = FastOutSlowInEasing
                )
            )
        }
    }
    return progress
}

private fun Modifier.slideInCard(
    progress: () -> Float,
    offsetY: Dp = 36.dp
): Modifier = graphicsLayer {
    val p = progress().coerceIn(0f, 1f)
    alpha = p
    translationY = (1f - p) * offsetY.toPx()
    val scale = 0.94f + 0.06f * p
    scaleX = scale
    scaleY = scale
}

@Composable
private fun SlideText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 16.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    numeric: Boolean = false
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        style = TextStyle(
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            fontFeatureSettings = if (numeric) "tnum" else null
        )
    )
}

private fun formatAudioDuration(ms: Long): String {
    if (ms <= 0L) return "0m"
    val totalSeconds = (ms / 1000L).coerceAtLeast(1L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L && seconds > 0L -> "${minutes}m ${seconds}s"
        minutes > 0L -> "${minutes}m"
        else -> "${seconds}s"
    }
}

private fun formatTimeSavedValue(ms: Long, locale: Locale): String {
    if (ms <= 0L) return "0m"
    if (ms >= 3_600_000L) {
        return String.format(locale, "%.1fh", ms / 3_600_000.0)
    }
    val minutes = ms / 60_000L
    if (minutes > 0L) return "${minutes}m"
    return "${ms / 1000L}s"
}

private fun formatSpeedValue(charsPerMin: Double, locale: Locale): String {
    if (charsPerMin <= 0.0) return "0"
    return if (charsPerMin >= 100.0) {
        String.format(locale, "%.0f", charsPerMin)
    } else {
        String.format(locale, "%.1f", charsPerMin)
    }
}
