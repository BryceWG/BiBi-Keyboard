/**
 * 年度报告开放窗口与年份解析。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import java.time.LocalDate

object AnnualReportWindow {
    /** 每年 12 月 25 日至次年 1 月 31 日为开放窗口。 */
    fun resolveReportYear(today: LocalDate = LocalDate.now()): Int? = when {
        today.monthValue == 12 && today.dayOfMonth >= 25 -> today.year
        today.monthValue == 1 && today.dayOfMonth <= 31 -> today.year - 1
        else -> null
    }

    fun isInOpenWindow(today: LocalDate = LocalDate.now()): Boolean = resolveReportYear(today) != null

    fun resolvePreviewYear(today: LocalDate = LocalDate.now()): Int = resolveReportYear(today) ?: if (today.monthValue <= 3) today.year - 1 else today.year
}
