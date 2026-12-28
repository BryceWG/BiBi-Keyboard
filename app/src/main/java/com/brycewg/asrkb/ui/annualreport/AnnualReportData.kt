/**
 * 年度报告数据聚合与构建。
 *
 * 归属模块：ui/annualreport
 */
package com.brycewg.asrkb.ui.annualreport

import android.content.Context
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.isLocalAsrProvider
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.isLocalSherpaProvider
import com.brycewg.asrkb.store.AsrHistoryAnnualSample
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.AsrVendorUi
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

data class AnnualReportVendorSlice(
    val vendorId: String,
    val name: String,
    val chars: Long,
    val sessions: Long,
    val isLocal: Boolean,
    val isOther: Boolean = false
)

data class AnnualReportBarSegment(
    val slot: Int,
    val chars: Long
)

data class AnnualReportMonthBar(
    val month: Int,
    val totalChars: Long,
    val segments: List<AnnualReportBarSegment>
)

data class AnnualReportData(
    val year: Int,
    val totalSessions: Long,
    val totalChars: Long,
    val totalAudioMs: Long,
    val totalProcMs: Long,
    val activeDays: Int,
    val longestStreakDays: Int,
    val peakDayDate: LocalDate?,
    val peakDayChars: Long,
    val dailyCharsByDate: Map<LocalDate, Long>,
    val timeSavedMs: Long,
    val avgSpeedCharsPerMin: Double,
    val coverageStartDate: LocalDate?,
    val vendors: List<AnnualReportVendorSlice>,
    val topVendorName: String?,
    val topVendorChars: Long,
    val topVendorSharePercent: Int,
    val vendorTotalChars: Long,
    val localCharsRatio: Double,
    val activeVendorCount: Int,
    val busiestHour: Int?,
    val hourlyChars: List<Long>,
    val hourlySessions: List<Long>,
    val maxSessionChars: Int,
    val maxSessionAudioMs: Long,
    val monthlyVendorChars: Map<Int, Map<String, Long>>,
    val monthBars: List<AnnualReportMonthBar>,
    val monthRange: IntRange,
    val sourceSessions: Map<String, Long>,
    val detailSamples: Long,
    val aiProcessedRatio: Double,
    val isHistoryTruncated: Boolean,
    val title: AnnualReportTitle,
    val hasMinimumData: Boolean
)

object AnnualReportDataBuilder {
    const val MIN_SESSIONS = 10L
    const val MIN_CHARS = 200L
    const val ASSUMED_TYPING_CHARS_PER_MIN = 50.0
    const val DISTRIBUTION_SAMPLE_MIN = 50L

    private val BASIC_DATE_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE

    fun hasMinimumDataForYear(prefs: Prefs, year: Int): Boolean {
        val stats = prefs.getUsageStats()
        val prefix = year.toString()
        var dailySessions = 0L
        var dailyChars = 0L
        stats.daily.forEach { (key, agg) ->
            if (key.startsWith(prefix)) {
                dailySessions += agg.sessions.coerceAtLeast(0L)
                dailyChars += agg.chars.coerceAtLeast(0L)
            }
        }
        val yearAgg = stats.yearly[year]
        val sessions = maxOf(dailySessions, yearAgg?.sessions ?: 0L)
        val chars = maxOf(dailyChars, yearAgg?.chars ?: 0L)
        return sessions >= MIN_SESSIONS && chars >= MIN_CHARS
    }

    fun build(
        context: Context,
        prefs: Prefs,
        historyStore: AsrHistoryStore,
        year: Int,
        today: LocalDate = LocalDate.now()
    ): AnnualReportData {
        val stats = prefs.getUsageStats()
        val zone = ZoneId.systemDefault()

        var dailySessions = 0L
        var dailyChars = 0L
        var dailyAudioMs = 0L
        var dailyProcMs = 0L
        val dailyCharsByDate = LinkedHashMap<LocalDate, Long>()
        val activeDates = sortedSetOf<LocalDate>()
        stats.daily.forEach { (key, agg) ->
            val date = try {
                LocalDate.parse(key, BASIC_DATE_FORMATTER)
            } catch (_: Exception) {
                null
            } ?: return@forEach
            if (date.year != year) return@forEach
            val sessions = agg.sessions.coerceAtLeast(0L)
            val chars = agg.chars.coerceAtLeast(0L)
            dailySessions += sessions
            dailyChars += chars
            dailyAudioMs += agg.audioMs.coerceAtLeast(0L)
            dailyProcMs += agg.procMs.coerceAtLeast(0L)
            dailyCharsByDate[date] = (dailyCharsByDate[date] ?: 0L) + chars
            if (chars > 0L || sessions > 0L) activeDates.add(date)
        }

        val peakEntry = dailyCharsByDate.maxByOrNull { it.value }
        val peakDayDate = peakEntry?.key
        val peakDayChars = peakEntry?.value ?: 0L
        val activeDays = activeDates.size
        val longestStreakDays = computeLongestStreak(activeDates)
        val earliestDailyDate = dailyCharsByDate.keys.minOrNull()

        val yearStartDate = LocalDate.of(year, 1, 1)
        val yearStartMs = yearStartDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val yearEndMs = LocalDate.of(year + 1, 1, 1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val samples = historyStore.listSuccessfulSamplesInRange(yearStartMs, yearEndMs)

        val sampleDetail = aggregateSamples(samples, zone)
        val yearAgg = stats.yearly[year]
        val useYearAggPrimary = yearAgg != null &&
            yearAgg.sessions > 0L &&
            (dailySessions == 0L || yearAgg.sessions * 100L >= dailySessions * 95L)

        val detailSessions: Long
        val detailChars: Long
        val detailAudioMs: Long
        val detailProcMs: Long
        val hourlySessions: List<Long>
        val hourlyChars: List<Long>
        val maxSessionChars: Int
        val maxSessionAudioMs: Long
        val monthlyVendorChars: Map<Int, Map<String, Long>>
        val vendorSessions: Map<String, Long>
        val sourceSessions: Map<String, Long>
        val aiProcessedSessions: Long
        val detailSamples: Long
        val isHistoryTruncated: Boolean

        if (useYearAggPrimary) {
            val agg = yearAgg!!
            detailSessions = agg.sessions
            detailChars = agg.chars
            detailAudioMs = agg.audioMs
            detailProcMs = agg.procMs
            hourlySessions = normalizeHours(agg.hourlySessions)
            hourlyChars = normalizeHours(agg.hourlyChars)
            maxSessionChars = agg.maxSessionChars
            maxSessionAudioMs = agg.maxSessionAudioMs
            monthlyVendorChars = agg.monthlyVendorChars.mapValues { it.value.toMap() }
            vendorSessions = agg.vendorSessions.toMap()
            sourceSessions = agg.sourceSessions.toMap()
            aiProcessedSessions = agg.aiProcessedSessions
            detailSamples = agg.sessions
            isHistoryTruncated = dailySessions > 0L && agg.sessions < dailySessions
        } else {
            val fallbackToAgg = yearAgg != null && samples.size.toLong() < yearAgg.sessions
            if (fallbackToAgg) {
                val agg = yearAgg!!
                detailSessions = agg.sessions
                detailChars = agg.chars
                detailAudioMs = agg.audioMs
                detailProcMs = agg.procMs
                hourlySessions = normalizeHours(agg.hourlySessions)
                hourlyChars = normalizeHours(agg.hourlyChars)
                maxSessionChars = agg.maxSessionChars
                maxSessionAudioMs = agg.maxSessionAudioMs
                monthlyVendorChars = agg.monthlyVendorChars.mapValues { it.value.toMap() }
                vendorSessions = agg.vendorSessions.toMap()
                sourceSessions = agg.sourceSessions.toMap()
                aiProcessedSessions = agg.aiProcessedSessions
                detailSamples = agg.sessions
                isHistoryTruncated = dailySessions > 0L && agg.sessions < dailySessions
            } else {
                detailSessions = sampleDetail.sessions
                detailChars = sampleDetail.chars
                detailAudioMs = sampleDetail.audioMs
                detailProcMs = 0L
                hourlySessions = sampleDetail.hourlySessions
                hourlyChars = sampleDetail.hourlyChars
                maxSessionChars = sampleDetail.maxSessionChars
                maxSessionAudioMs = sampleDetail.maxSessionAudioMs
                monthlyVendorChars = sampleDetail.monthlyVendorChars
                vendorSessions = sampleDetail.vendorSessions
                sourceSessions = sampleDetail.sourceSessions
                aiProcessedSessions = sampleDetail.aiProcessedSessions
                detailSamples = sampleDetail.sessions
                val oldestTimestamp = historyStore.oldestRecordTimestamp()
                val earliestSampleDate = samples.firstOrNull()?.let {
                    Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate()
                }
                val dailyEarlierThanHistory = earliestDailyDate != null &&
                    earliestSampleDate != null &&
                    earliestSampleDate.isAfter(earliestDailyDate)
                isHistoryTruncated = oldestTimestamp == null ||
                    oldestTimestamp > yearStartMs ||
                    samples.size.toLong() < dailySessions ||
                    dailyEarlierThanHistory
            }
        }

        val totalSessions = maxOf(dailySessions, detailSessions)
        val totalChars = maxOf(dailyChars, detailChars)
        val totalAudioMs = maxOf(dailyAudioMs, detailAudioMs)
        val totalProcMs = maxOf(dailyProcMs, detailProcMs)

        val timeSavedMs = ((totalChars / ASSUMED_TYPING_CHARS_PER_MIN) * 60_000.0)
            .roundToLong() - totalAudioMs
        val safeTimeSavedMs = timeSavedMs.coerceAtLeast(0L)
        val avgSpeedCharsPerMin = if (totalAudioMs > 0L) {
            totalChars * 60_000.0 / totalAudioMs.toDouble()
        } else {
            0.0
        }

        val firstUseDate = prefs.firstUseDate.trim()
            .takeIf { it.isNotBlank() }
            ?.let { raw ->
                try {
                    LocalDate.parse(raw, BASIC_DATE_FORMATTER)
                } catch (_: Exception) {
                    null
                }
            }
        val coverageStartDate = when {
            firstUseDate != null && firstUseDate.isBefore(yearStartDate) -> null
            else -> listOfNotNull(
                firstUseDate?.takeIf { it.year == year },
                earliestDailyDate?.takeIf { it.year == year }
            ).minOrNull()?.takeIf { it.isAfter(yearStartDate) }
        }

        val effectiveMonthlyVendor = monthlyVendorChars
        val vendorChars = LinkedHashMap<String, Long>()
        effectiveMonthlyVendor.values.forEach { monthMap ->
            monthMap.forEach { (vendorId, chars) ->
                if (vendorId.isNotBlank() && chars > 0L) {
                    vendorChars[vendorId] = (vendorChars[vendorId] ?: 0L) + chars
                }
            }
        }
        val rawVendors = vendorChars.map { (vendorId, chars) ->
            val providerId = resolveProviderId(vendorId)
            val isLocal = providerId != null &&
                (
                    AsrProviderRegistry.findById(providerId)?.descriptor?.isLocalSherpaProvider == true ||
                        isLocalAsrProvider(providerId)
                    )
            val name = try {
                AsrVendorUi.providerName(context, vendorId)
            } catch (_: Exception) {
                vendorId
            }.takeIf { it.isNotBlank() } ?: vendorId
            AnnualReportVendorSlice(
                vendorId = vendorId,
                name = name,
                chars = chars,
                sessions = vendorSessions[vendorId] ?: 0L,
                isLocal = isLocal
            )
        }.sortedWith(
            compareByDescending<AnnualReportVendorSlice> { it.chars }
                .thenByDescending { it.sessions }
                .thenBy { it.vendorId }
        )

        val topVendors = rawVendors.take(3)
        val restVendors = rawVendors.drop(3)
        val vendors = if (restVendors.isNotEmpty()) {
            topVendors + AnnualReportVendorSlice(
                vendorId = OTHER_VENDOR_ID,
                name = context.getString(R.string.annual_report_vendor_other),
                chars = restVendors.sumOf { it.chars },
                sessions = restVendors.sumOf { it.sessions },
                isLocal = false,
                isOther = true
            )
        } else {
            topVendors
        }

        val vendorTotalChars = rawVendors.sumOf { it.chars }
        val localChars = rawVendors.filter { it.isLocal }.sumOf { it.chars }
        val localCharsRatio = if (vendorTotalChars > 0L) {
            localChars.toDouble() / vendorTotalChars.toDouble()
        } else {
            0.0
        }
        val topVendor = rawVendors.firstOrNull()
        val topVendorChars = topVendor?.chars ?: 0L
        val topVendorSharePercent = if (vendorTotalChars > 0L) {
            ((topVendorChars * 100L) / vendorTotalChars).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val topVendorRatio = if (vendorTotalChars > 0L) {
            topVendorChars.toDouble() / vendorTotalChars.toDouble()
        } else {
            0.0
        }
        val activeVendorCount = rawVendors.count { it.sessions >= 5L || it.chars >= 200L }

        val slotByVendor = topVendors.mapIndexed { index, slice -> slice.vendorId to index }.toMap()
        val monthTotals = LongArray(13)
        val monthSegments = Array(13) { List(4) { slot -> AnnualReportBarSegment(slot, 0L) } }
        for (month in 1..12) {
            val slotTotals = LongArray(4)
            effectiveMonthlyVendor[month]?.forEach { (vendorId, chars) ->
                if (vendorId.isBlank() || chars <= 0L) return@forEach
                val slot = slotByVendor[vendorId] ?: 3
                slotTotals[slot] += chars
            }
            monthTotals[month] = slotTotals.sum()
            monthSegments[month] = List(4) { slot ->
                AnnualReportBarSegment(slot, slotTotals[slot])
            }
        }
        val firstHalfEmpty = (1..6).all { monthTotals[it] == 0L }
        val secondHalfHasData = (7..12).any { monthTotals[it] > 0L }
        val monthRange = if (firstHalfEmpty && secondHalfHasData) 7..12 else 1..12
        val monthBars = monthRange.map { month ->
            val segments = monthSegments[month]
            AnnualReportMonthBar(
                month = month,
                totalChars = segments.sumOf { it.chars },
                segments = segments
            )
        }

        val normalizedHourlyChars = normalizeHours(hourlyChars)
        val normalizedHourlySessions = normalizeHours(hourlySessions)
        val hourWeights = if (normalizedHourlyChars.sum() > 0L) {
            normalizedHourlyChars
        } else {
            normalizedHourlySessions
        }
        val busiestHour = if (hourWeights.sum() > 0L) {
            val maxValue = hourWeights.maxOrNull() ?: 0L
            hourWeights.indexOf(maxValue).takeIf { it >= 0 }
        } else {
            null
        }

        val aiProcessedRatio = if (detailSessions > 0L) {
            aiProcessedSessions.toDouble() / detailSessions.toDouble()
        } else {
            0.0
        }
        val title = AnnualReportTitleMatcher.match(
            AnnualReportTitleInput(
                totalChars = totalChars,
                totalSessions = totalSessions,
                longestStreakDays = longestStreakDays,
                activeDays = activeDays,
                maxSessionChars = maxSessionChars,
                maxSessionAudioMs = maxSessionAudioMs,
                vendorTotalChars = vendorTotalChars,
                localCharsRatio = localCharsRatio,
                avgSpeedCharsPerMin = avgSpeedCharsPerMin,
                detailSamples = detailSamples,
                aiProcessedRatio = aiProcessedRatio,
                hourlySessions = normalizedHourlySessions,
                sourceSessions = sourceSessions,
                activeVendorCount = activeVendorCount,
                topVendorRatio = topVendorRatio,
                peakDayChars = peakDayChars,
                timeSavedMs = safeTimeSavedMs
            )
        )

        return AnnualReportData(
            year = year,
            totalSessions = totalSessions,
            totalChars = totalChars,
            totalAudioMs = totalAudioMs,
            totalProcMs = totalProcMs,
            activeDays = activeDays,
            longestStreakDays = longestStreakDays,
            peakDayDate = peakDayDate,
            peakDayChars = peakDayChars,
            dailyCharsByDate = dailyCharsByDate,
            timeSavedMs = safeTimeSavedMs,
            avgSpeedCharsPerMin = avgSpeedCharsPerMin,
            coverageStartDate = coverageStartDate,
            vendors = vendors,
            topVendorName = topVendor?.name,
            topVendorChars = topVendorChars,
            topVendorSharePercent = topVendorSharePercent,
            vendorTotalChars = vendorTotalChars,
            localCharsRatio = localCharsRatio,
            activeVendorCount = activeVendorCount,
            busiestHour = busiestHour,
            hourlyChars = normalizedHourlyChars,
            hourlySessions = normalizedHourlySessions,
            maxSessionChars = maxSessionChars,
            maxSessionAudioMs = maxSessionAudioMs,
            monthlyVendorChars = effectiveMonthlyVendor,
            monthBars = monthBars,
            monthRange = monthRange,
            sourceSessions = sourceSessions,
            detailSamples = detailSamples,
            aiProcessedRatio = aiProcessedRatio,
            isHistoryTruncated = isHistoryTruncated,
            title = title,
            hasMinimumData = totalSessions >= MIN_SESSIONS && totalChars >= MIN_CHARS
        )
    }

    private const val OTHER_VENDOR_ID = "__other__"

    private data class SampleDetail(
        val sessions: Long,
        val chars: Long,
        val audioMs: Long,
        val hourlySessions: List<Long>,
        val hourlyChars: List<Long>,
        val maxSessionChars: Int,
        val maxSessionAudioMs: Long,
        val monthlyVendorChars: Map<Int, Map<String, Long>>,
        val sourceSessions: Map<String, Long>,
        val aiProcessedSessions: Long,
        val vendorSessions: Map<String, Long>
    )

    private fun aggregateSamples(
        samples: List<AsrHistoryAnnualSample>,
        zone: ZoneId
    ): SampleDetail {
        var sessions = 0L
        var chars = 0L
        var audioMs = 0L
        val hourlySessions = MutableList(24) { 0L }
        val hourlyChars = MutableList(24) { 0L }
        var maxSessionChars = 0
        var maxSessionAudioMs = 0L
        val monthlyVendorChars = mutableMapOf<Int, MutableMap<String, Long>>()
        val sourceSessions = mutableMapOf<String, Long>()
        val vendorSessions = mutableMapOf<String, Long>()
        var aiProcessedSessions = 0L
        samples.forEach { sample ->
            val zoned = Instant.ofEpochMilli(sample.timestamp).atZone(zone)
            val hour = zoned.hour.coerceIn(0, 23)
            val sampleChars = sample.charCount.coerceAtLeast(0)
            val sampleAudio = sample.audioMs.coerceAtLeast(0L)
            sessions += 1L
            chars += sampleChars.toLong()
            audioMs += sampleAudio
            hourlySessions[hour] += 1L
            hourlyChars[hour] += sampleChars.toLong()
            if (sampleChars > maxSessionChars) maxSessionChars = sampleChars
            if (sampleAudio > maxSessionAudioMs) maxSessionAudioMs = sampleAudio
            if (sampleChars > 0 && sample.vendorId.isNotBlank()) {
                val monthMap = monthlyVendorChars.getOrPut(zoned.monthValue) { mutableMapOf() }
                monthMap[sample.vendorId] = (monthMap[sample.vendorId] ?: 0L) + sampleChars.toLong()
            }
            if (sample.vendorId.isNotBlank()) {
                vendorSessions[sample.vendorId] = (vendorSessions[sample.vendorId] ?: 0L) + 1L
            }
            if (sample.source.isNotBlank()) {
                sourceSessions[sample.source] = (sourceSessions[sample.source] ?: 0L) + 1L
            }
            if (sample.aiProcessed) aiProcessedSessions += 1L
        }
        return SampleDetail(
            sessions = sessions,
            chars = chars,
            audioMs = audioMs,
            hourlySessions = hourlySessions,
            hourlyChars = hourlyChars,
            maxSessionChars = maxSessionChars,
            maxSessionAudioMs = maxSessionAudioMs,
            monthlyVendorChars = monthlyVendorChars.mapValues { it.value.toMap() },
            sourceSessions = sourceSessions.toMap(),
            aiProcessedSessions = aiProcessedSessions,
            vendorSessions = vendorSessions.toMap()
        )
    }

    private fun normalizeHours(values: List<Long>): List<Long> = List(24) { index ->
        values.getOrElse(index) { 0L }.coerceAtLeast(0L)
    }

    private fun computeLongestStreak(activeDates: java.util.SortedSet<LocalDate>): Int {
        if (activeDates.isEmpty()) return 0
        var longest = 0
        var current = 0
        var previous: LocalDate? = null
        activeDates.forEach { date ->
            current = if (previous != null && ChronoUnit.DAYS.between(previous, date) == 1L) {
                current + 1
            } else {
                1
            }
            if (current > longest) longest = current
            previous = date
        }
        return longest
    }

    private fun resolveProviderId(rawId: String): ProviderId? {
        val trimmed = rawId.trim()
        if (trimmed.isEmpty()) return null
        AsrProviderRegistry.providerIdForLegacyId(trimmed)?.let { return it }
        return try {
            ProviderId(trimmed.lowercase())
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
