/**
 * 年度报告 Bento 海报卡片。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.drawscope.clipPath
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

private fun Number.sd(scale: Float): Dp = (toFloat() * scale).dp
private fun Number.ss(scale: Float): TextUnit = (toFloat() * scale).sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnnualReportCard(
    data: AnnualReportData,
    modifier: Modifier = Modifier,
    theme: AnnualReportTheme = AnnualReportThemes.forYear(data.year)
) {
    val context = LocalContext.current
    val locale = LocaleHelper.locale(context)
    val integerFormat = remember(locale) {
        NumberFormat.getIntegerInstance(locale)
    }
    val heroSubtitle = stringResource(
        R.string.annual_report_hero_subtitle,
        data.activeDays,
        data.topVendorSharePercent
    )
    val busiestHourText = data.busiestHour?.let {
        stringResource(R.string.annual_report_busiest_hour_value, it)
    } ?: "--"
    val timeSavedText = formatTimeSaved(data.timeSavedMs, locale)
    val avgSpeedText = formatSpeed(data.avgSpeedCharsPerMin, locale)
    val titleText = stringResource(data.title.titleRes)
    val titleDescText = stringResource(data.title.descRes)
    val coverageSinceText = data.coverageStartDate?.format(DateTimeFormatter.ISO_LOCAL_DATE)?.let {
        stringResource(R.string.annual_report_coverage_since, it)
    }
    val peakDateText = data.peakDayDate?.format(DateTimeFormatter.ofPattern("MM.dd", locale))
    val sampledHintText = stringResource(R.string.annual_report_sampled_hint)
    val footerSiteText = stringResource(R.string.about_stats_share_footer_site)

    fun compact(value: Long): String = integerFormat.format(value.coerceAtLeast(0L))

    BoxWithConstraints(
        modifier = modifier.background(theme.canvas)
    ) {
        val s = maxWidth.value / 360f
        val cardShape = RoundedCornerShape(theme.cardCorner.value.sd(s))
        val smallShape = RoundedCornerShape(theme.smallCorner.value.sd(s))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.sd(s)),
            verticalArrangement = Arrangement.spacedBy(12.sd(s))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PosterText(
                    text = stringResource(R.string.app_name),
                    color = theme.headerText,
                    fontSize = 15f,
                    scale = s,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Column(horizontalAlignment = Alignment.End) {
                    PosterText(
                        text = stringResource(R.string.annual_report_header_title, data.year),
                        color = theme.headerText,
                        fontSize = 15f,
                        scale = s,
                        fontWeight = FontWeight.SemiBold,
                        numeric = true
                    )
                    if (coverageSinceText != null) {
                        PosterText(
                            text = coverageSinceText,
                            color = theme.headerSubText,
                            fontSize = 10.5f,
                            scale = s,
                            numeric = true
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(theme.heroBackground)
                    .padding(horizontal = 16.sd(s), vertical = 16.sd(s))
            ) {
                PosterText(
                    text = stringResource(R.string.annual_report_hero_tag),
                    color = theme.heroTagText,
                    fontSize = 11.5f,
                    scale = s,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1f
                )
                Row(
                    modifier = Modifier.padding(top = 3.sd(s)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosterText(
                        text = data.topVendorName ?: stringResource(R.string.annual_report_hero_no_vendor),
                        color = theme.heroTitle,
                        fontSize = 29f,
                        scale = s,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.sd(s)))
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = theme.heroTitle,
                        modifier = Modifier.size(22.sd(s))
                    )
                }
                PosterText(
                    text = heroSubtitle,
                    color = theme.heroSubText,
                    fontSize = 12.5f,
                    scale = s,
                    numeric = true,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 4.sd(s))
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.sd(s)),
                    horizontalArrangement = Arrangement.spacedBy(10.sd(s)),
                    verticalArrangement = Arrangement.spacedBy(4.sd(s))
                ) {
                    data.vendors.take(4).forEachIndexed { index, slice ->
                        if (slice.isOther || index < 3) {
                            val dotColor = if (slice.isOther) {
                                theme.heroOtherLegendColor
                            } else {
                                theme.heroLegendColors.getOrElse(index) { theme.heroOtherLegendColor }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.sd(s))
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Spacer(Modifier.width(4.sd(s)))
                                PosterText(
                                    text = slice.name,
                                    color = theme.heroSubText,
                                    fontSize = 11f,
                                    scale = s,
                                    maxLines = 1,
                                    modifier = Modifier.widthIn(max = 84.sd(s))
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.sd(s)))
                HeroBarChart(
                    data = data,
                    theme = theme,
                    scale = s,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.sd(s))
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.sd(s))
                ) {
                    data.monthBars.forEach { bar ->
                        PosterText(
                            text = bar.month.toString(),
                            color = theme.heroTagText,
                            fontSize = 10.5f,
                            scale = s,
                            numeric = true,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.sd(s))
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 114.sd(s))
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(theme.kpiLeftBackground)
                        .padding(horizontal = 15.sd(s), vertical = 15.sd(s)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        PosterText(
                            text = stringResource(R.string.annual_report_kpi_peak_day_label),
                            color = theme.kpiLeftText,
                            fontSize = 12f,
                            scale = s,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4f,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(theme.kpiLeftText.copy(alpha = 0.18f))
                                .padding(horizontal = 7.sd(s), vertical = 3.sd(s))
                        ) {
                            PosterText(
                                text = stringResource(R.string.annual_report_kpi_peak_badge),
                                color = theme.kpiLeftText,
                                fontSize = 10f,
                                scale = s,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.sd(s))) {
                        PosterText(
                            text = compact(data.peakDayChars),
                            color = theme.kpiLeftText,
                            fontSize = 32f,
                            scale = s,
                            fontWeight = FontWeight.ExtraBold,
                            numeric = true
                        )
                        if (peakDateText != null) {
                            PosterText(
                                text = peakDateText,
                                color = theme.kpiLeftText.copy(alpha = 0.78f),
                                fontSize = 11f,
                                scale = s,
                                numeric = true
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 114.sd(s))
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(theme.kpiRightBackground)
                        .padding(horizontal = 15.sd(s), vertical = 15.sd(s)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    PosterText(
                        text = stringResource(R.string.annual_report_kpi_time_saved_label),
                        color = theme.kpiRightText,
                        fontSize = 12f,
                        scale = s,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4f
                    )
                    PosterText(
                        text = timeSavedText,
                        color = theme.kpiRightText,
                        fontSize = 32f,
                        scale = s,
                        fontWeight = FontWeight.ExtraBold,
                        numeric = true
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(theme.busiestBackground)
                    .padding(horizontal = 16.sd(s), vertical = 15.sd(s)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    PosterText(
                        text = stringResource(R.string.annual_report_busiest_hour_label),
                        color = theme.busiestText,
                        fontSize = 12f,
                        scale = s,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4f
                    )
                    PosterText(
                        text = busiestHourText,
                        color = theme.busiestText,
                        fontSize = 28f,
                        scale = s,
                        fontWeight = FontWeight.ExtraBold,
                        numeric = true,
                        modifier = Modifier.padding(top = 2.sd(s))
                    )
                    if (data.isHistoryTruncated) {
                        PosterText(
                            text = sampledHintText,
                            color = theme.busiestText.copy(alpha = 0.65f),
                            fontSize = 10.5f,
                            scale = s,
                            modifier = Modifier.padding(top = 2.sd(s))
                        )
                    }
                }
                HourSpectrumChart(
                    data = data,
                    theme = theme,
                    scale = s,
                    modifier = Modifier
                        .width(156.sd(s))
                        .height(58.sd(s))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.sd(s))
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 114.sd(s))
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(theme.charsBackground)
                        .padding(horizontal = 15.sd(s), vertical = 15.sd(s)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    PosterText(
                        text = stringResource(R.string.annual_report_total_chars_label),
                        color = theme.charsText,
                        fontSize = 12f,
                        scale = s,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4f
                    )
                    PosterText(
                        text = compact(data.totalChars),
                        color = theme.charsText,
                        fontSize = 30f,
                        scale = s,
                        fontWeight = FontWeight.ExtraBold,
                        numeric = true
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 114.sd(s))
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(theme.sessionsBackground)
                        .padding(horizontal = 15.sd(s), vertical = 15.sd(s)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    PosterText(
                        text = stringResource(R.string.annual_report_total_sessions_label),
                        color = theme.sessionsText,
                        fontSize = 12f,
                        scale = s,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4f
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.sd(s))) {
                        PosterText(
                            text = compact(data.totalSessions),
                            color = theme.sessionsText,
                            fontSize = 30f,
                            scale = s,
                            fontWeight = FontWeight.ExtraBold,
                            numeric = true
                        )
                        PosterText(
                            text = stringResource(R.string.annual_report_avg_speed_inline, avgSpeedText),
                            color = theme.sessionsText.copy(alpha = 0.75f),
                            fontSize = 11f,
                            scale = s,
                            numeric = true
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(theme.bottomBackground)
                    .padding(horizontal = 16.sd(s), vertical = 16.sd(s))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.sd(s))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.sd(s))) {
                        PosterText(
                            text = compact(data.activeDays.toLong()),
                            color = theme.bottomText,
                            fontSize = 34f,
                            scale = s,
                            fontWeight = FontWeight.ExtraBold,
                            numeric = true
                        )
                        PosterText(
                            text = stringResource(R.string.annual_report_active_days_unit),
                            color = theme.bottomSubText,
                            fontSize = 12f,
                            scale = s,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(smallShape)
                            .background(theme.badgeBackground)
                            .padding(horizontal = 12.sd(s), vertical = 10.sd(s)),
                        verticalArrangement = Arrangement.spacedBy(2.sd(s))
                    ) {
                        PosterText(
                            text = titleText,
                            color = theme.badgeText,
                            fontSize = 15f,
                            scale = s,
                            fontWeight = FontWeight.Bold
                        )
                        PosterText(
                            text = titleDescText,
                            color = theme.badgeSubText,
                            fontSize = 10.5f,
                            scale = s,
                            maxLines = 2,
                            lineHeight = 13.5f
                        )
                    }
                }
                Spacer(Modifier.height(14.sd(s)))
                HeatmapCanvas(
                    data = data,
                    theme = theme,
                    scale = s,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.sd(s))
                )
                Spacer(Modifier.height(14.sd(s)))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosterText(
                        text = footerSiteText,
                        color = theme.bottomSubText,
                        fontSize = 11f,
                        scale = s,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterText(
    text: String,
    color: Color,
    fontSize: Float,
    scale: Float,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    lineHeight: Float? = null,
    letterSpacing: Float? = null,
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
            fontSize = fontSize.ss(scale),
            lineHeight = (lineHeight ?: (fontSize * 1.15f)).ss(scale),
            fontWeight = fontWeight,
            fontFeatureSettings = if (numeric) "tnum" else null,
            letterSpacing = if (letterSpacing != null) {
                letterSpacing.ss(scale)
            } else {
                TextUnit.Unspecified
            }
        )
    )
}

@Composable
private fun HeroBarChart(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    scale: Float,
    modifier: Modifier
) {
    Canvas(modifier = modifier) {
        val bars = data.monthBars
        if (bars.isEmpty()) return@Canvas
        val maxTotal = max(1L, bars.maxOfOrNull { it.totalChars } ?: 0L).toFloat()
        val slotWidth = size.width / bars.size.toFloat()
        val barWidth = slotWidth * 0.52f
        val radius = CornerRadius(barWidth * 0.22f, barWidth * 0.22f)
        val colors = listOf(
            theme.heroLegendColors.getOrElse(0) { theme.heroOtherLegendColor },
            theme.heroLegendColors.getOrElse(1) { theme.heroOtherLegendColor },
            theme.heroLegendColors.getOrElse(2) { theme.heroOtherLegendColor },
            theme.heroOtherLegendColor
        )
        bars.forEachIndexed { index, bar ->
            val left = index * slotWidth + (slotWidth - barWidth) / 2f
            drawRoundRect(
                color = theme.heroChartTrack,
                topLeft = Offset(left, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = radius
            )
            if (bar.totalChars <= 0L) return@forEachIndexed
            val clip = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(left, 0f, left + barWidth, size.height),
                        cornerRadius = radius
                    )
                )
            }
            clipPath(clip) {
                var bottom = size.height
                for (slot in 0..3) {
                    val chars = bar.segments.firstOrNull { it.slot == slot }?.chars ?: 0L
                    if (chars <= 0L) continue
                    val segHeight = max(
                        2f * scale,
                        (chars.toFloat() / maxTotal) * size.height
                    )
                    bottom -= segHeight
                    drawRect(
                        color = colors[slot],
                        topLeft = Offset(left, bottom),
                        size = Size(barWidth, segHeight)
                    )
                }
            }
        }
    }
}

@Composable
private fun HourSpectrumChart(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    scale: Float,
    modifier: Modifier
) {
    Canvas(modifier = modifier) {
        val weights = if (data.hourlyChars.sum() > 0L) {
            data.hourlyChars
        } else {
            data.hourlySessions
        }
        val maxValue = max(1L, weights.maxOrNull() ?: 0L).toFloat()
        val count = 24
        val gap = (1.8f * scale).dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val minHeight = (size.height * 0.08f).coerceAtLeast(1f)
        weights.forEachIndexed { index, value ->
            val height = if (value <= 0L) {
                minHeight
            } else {
                max(minHeight, (value / maxValue) * size.height)
            }
            val x = index * (barWidth + gap)
            val color = if (index == data.busiestHour) {
                theme.busiestHighlight
            } else {
                theme.busiestText.copy(alpha = 0.32f)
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

private data class HeatCell(
    val col: Int,
    val row: Int,
    val level: Int
)

@Composable
private fun HeatmapCanvas(
    data: AnnualReportData,
    theme: AnnualReportTheme,
    scale: Float,
    modifier: Modifier
) {
    val cells = remember(data.year, data.dailyCharsByDate) {
        buildHeatCells(data.year, data.dailyCharsByDate)
    }
    Canvas(modifier = modifier) {
        if (cells.isEmpty()) return@Canvas
        val totalCols = cells.maxOf { it.col } + 1
        val gap = (1.4f * scale).dp.toPx()
        val cellWidth = (size.width - gap * (totalCols - 1)) / totalCols
        val cellHeight = (size.height - gap * 6f) / 7f
        val cell = min(cellWidth, cellHeight).coerceAtLeast(1f)
        val gridWidth = cell * totalCols + gap * (totalCols - 1)
        val gridHeight = cell * 7f + gap * 6f
        val originX = (size.width - gridWidth) / 2f
        val originY = (size.height - gridHeight) / 2f
        val radius = CornerRadius(cell * 0.22f, cell * 0.22f)
        cells.forEach { item ->
            val x = originX + item.col * (cell + gap)
            val y = originY + item.row * (cell + gap)
            drawRoundRect(
                color = theme.heatmapColors.getOrElse(item.level) { theme.heatmapColors.last() },
                topLeft = Offset(x, y),
                size = Size(cell, cell),
                cornerRadius = radius
            )
        }
    }
}

private fun buildHeatCells(
    year: Int,
    dailyChars: Map<LocalDate, Long>
): List<HeatCell> {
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
        HeatCell(
            col = gridIndex / 7,
            row = gridIndex % 7,
            level = levelOf(values[index])
        )
    }
}

private fun formatTimeSaved(ms: Long, locale: Locale): String {
    if (ms <= 0L) return "0m"
    if (ms >= 3_600_000L) {
        return String.format(locale, "%.1fh", ms / 3_600_000.0)
    }
    val minutes = ms / 60_000L
    if (minutes > 0L) return "${minutes}m"
    return "${ms / 1000L}s"
}

private fun formatSpeed(charsPerMin: Double, locale: Locale): String {
    if (charsPerMin <= 0.0) return "0"
    return if (charsPerMin >= 100.0) {
        String.format(locale, "%.0f", charsPerMin)
    } else {
        String.format(locale, "%.1f", charsPerMin)
    }
}
