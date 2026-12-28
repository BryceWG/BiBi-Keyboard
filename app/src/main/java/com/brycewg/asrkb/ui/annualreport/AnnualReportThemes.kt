/**
 * 年度报告主题注册表。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import com.brycewg.asrkb.ui.annualreport.themes.AnnualReportTheme2026

object AnnualReportThemes {
    private val registry: Map<Int, AnnualReportTheme> = mapOf(
        2026 to AnnualReportTheme2026
    )

    fun forYear(year: Int): AnnualReportTheme = registry[year] ?: AnnualReportTheme2026
}
