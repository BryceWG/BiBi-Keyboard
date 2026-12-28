/**
 * 年度报告海报主题定义（仅用于海报渲染）。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

data class AnnualReportTheme(
    val canvas: Color,
    val headerText: Color,
    val headerSubText: Color,
    val heroBackground: Color,
    val heroTitle: Color,
    val heroTagText: Color,
    val heroSubText: Color,
    val heroLegendColors: List<Color>,
    val heroOtherLegendColor: Color,
    val heroChartTrack: Color,
    val kpiLeftBackground: Color,
    val kpiLeftText: Color,
    val kpiRightBackground: Color,
    val kpiRightText: Color,
    val busiestBackground: Color,
    val busiestText: Color,
    val busiestHighlight: Color,
    val charsBackground: Color,
    val charsText: Color,
    val sessionsBackground: Color,
    val sessionsText: Color,
    val bottomBackground: Color,
    val bottomText: Color,
    val bottomSubText: Color,
    val badgeBackground: Color,
    val badgeText: Color,
    val badgeSubText: Color,
    val heatmapColors: List<Color>,
    val coverBackground: Color,
    val coverAccent: Color,
    val coverText: Color,
    val coverSubText: Color,
    val coverCardBackground: Color,
    val heroCardSurface: Color,
    val bottomCardSurface: Color,
    val cardCorner: Dp,
    val smallCorner: Dp,
    val canvasPadding: Dp,
    val cardSpacing: Dp
)
