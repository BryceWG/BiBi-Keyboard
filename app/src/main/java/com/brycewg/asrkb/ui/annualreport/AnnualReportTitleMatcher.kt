/**
 * 年度报告称号匹配。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import androidx.annotation.StringRes
import com.brycewg.asrkb.R

enum class AnnualReportTitle(
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int
) {
    WORD_MASTER(
        R.string.annual_report_title_word_master,
        R.string.annual_report_title_word_master_desc
    ),
    NOVELIST(
        R.string.annual_report_title_novelist,
        R.string.annual_report_title_novelist_desc
    ),
    ALL_ATTENDANCE(
        R.string.annual_report_title_all_attendance,
        R.string.annual_report_title_all_attendance_desc
    ),
    LONG_FORM(
        R.string.annual_report_title_long_form,
        R.string.annual_report_title_long_form_desc
    ),
    LOCAL_OFFLINE(
        R.string.annual_report_title_local_offline,
        R.string.annual_report_title_local_offline_desc
    ),
    FAST_TALKER(
        R.string.annual_report_title_fast_talker,
        R.string.annual_report_title_fast_talker_desc
    ),
    AI_POLISHER(
        R.string.annual_report_title_ai_polisher,
        R.string.annual_report_title_ai_polisher_desc
    ),
    NIGHT_OWL(
        R.string.annual_report_title_night_owl,
        R.string.annual_report_title_night_owl_desc
    ),
    EARLY_BIRD(
        R.string.annual_report_title_early_bird,
        R.string.annual_report_title_early_bird_desc
    ),
    AFTERNOON_PRO(
        R.string.annual_report_title_afternoon_pro,
        R.string.annual_report_title_afternoon_pro_desc
    ),
    MODEL_EXPLORER(
        R.string.annual_report_title_model_explorer,
        R.string.annual_report_title_model_explorer_desc
    ),
    FLOATING_AGENT(
        R.string.annual_report_title_floating_agent,
        R.string.annual_report_title_floating_agent_desc
    ),
    LOYAL_PARTNER(
        R.string.annual_report_title_loyal_partner,
        R.string.annual_report_title_loyal_partner_desc
    ),
    COMBO_MASTER(
        R.string.annual_report_title_combo_master,
        R.string.annual_report_title_combo_master_desc
    ),
    EFFICIENT_SPEAKER(
        R.string.annual_report_title_efficient_speaker,
        R.string.annual_report_title_efficient_speaker_desc
    ),
    STEADY_SPEAKER(
        R.string.annual_report_title_steady_speaker,
        R.string.annual_report_title_steady_speaker_desc
    )
}

data class AnnualReportTitleInput(
    val totalChars: Long,
    val totalSessions: Long,
    val longestStreakDays: Int,
    val activeDays: Int,
    val maxSessionChars: Int,
    val maxSessionAudioMs: Long,
    val vendorTotalChars: Long,
    val localCharsRatio: Double,
    val avgSpeedCharsPerMin: Double,
    val detailSamples: Long,
    val aiProcessedRatio: Double,
    val hourlySessions: List<Long>,
    val sourceSessions: Map<String, Long>,
    val activeVendorCount: Int,
    val topVendorRatio: Double,
    val peakDayChars: Long,
    val timeSavedMs: Long
)

object AnnualReportTitleMatcher {
    fun match(input: AnnualReportTitleInput): AnnualReportTitle {
        if (input.totalChars >= 500_000L) return AnnualReportTitle.WORD_MASTER
        if (input.totalChars >= 100_000L) return AnnualReportTitle.NOVELIST
        if (input.longestStreakDays >= 60 || input.activeDays >= 260) {
            return AnnualReportTitle.ALL_ATTENDANCE
        }
        if (input.maxSessionChars >= 800 || input.maxSessionAudioMs >= 180_000L) {
            return AnnualReportTitle.LONG_FORM
        }
        if (input.vendorTotalChars > 0 && input.localCharsRatio >= 0.80) {
            return AnnualReportTitle.LOCAL_OFFLINE
        }
        if (input.totalSessions >= 50 && input.avgSpeedCharsPerMin >= 220.0) {
            return AnnualReportTitle.FAST_TALKER
        }
        if (input.detailSamples >= 50 && input.aiProcessedRatio >= 0.60) {
            return AnnualReportTitle.AI_POLISHER
        }
        val hourlyTotal = input.hourlySessions.sum()
        if (hourlyTotal >= 50) {
            val night = input.hourlySessions.sumRange(22..23) + input.hourlySessions.sumRange(0..4)
            if (night.toDouble() / hourlyTotal.toDouble() >= 0.35) {
                return AnnualReportTitle.NIGHT_OWL
            }
            val morning = input.hourlySessions.sumRange(5..8)
            if (morning.toDouble() / hourlyTotal.toDouble() >= 0.30) {
                return AnnualReportTitle.EARLY_BIRD
            }
            val afternoon = input.hourlySessions.sumRange(13..17)
            if (afternoon.toDouble() / hourlyTotal.toDouble() >= 0.40) {
                return AnnualReportTitle.AFTERNOON_PRO
            }
        }
        if (input.activeVendorCount >= 4) return AnnualReportTitle.MODEL_EXPLORER
        val sourceTotal = input.sourceSessions.values.sum()
        if (sourceTotal >= 50) {
            val floating = input.sourceSessions["floating"] ?: 0L
            if (floating.toDouble() / sourceTotal.toDouble() >= 0.70) {
                return AnnualReportTitle.FLOATING_AGENT
            }
        }
        if (input.totalSessions >= 30 &&
            input.vendorTotalChars > 0 &&
            input.topVendorRatio >= 0.90
        ) {
            return AnnualReportTitle.LOYAL_PARTNER
        }
        if (input.peakDayChars >= 5_000L) return AnnualReportTitle.COMBO_MASTER
        if (input.timeSavedMs >= 10 * 3_600_000L) return AnnualReportTitle.EFFICIENT_SPEAKER
        return AnnualReportTitle.STEADY_SPEAKER
    }

    private fun List<Long>.sumRange(range: IntRange): Long {
        var total = 0L
        for (i in range) {
            if (i in indices) total += this[i]
        }
        return total
    }
}
