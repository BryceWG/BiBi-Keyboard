package com.brycewg.asrkb.store

import android.util.Log
import com.brycewg.asrkb.asr.AsrVendor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 使用统计聚合逻辑（从 [Prefs] 中拆出）。
 *
 * 存储：
 * - `usage_stats`：聚合 JSON（kotlinx.serialization）
 * - `first_use_date`：yyyyMMdd
 */
internal object UsageStatsStore {
    private const val TAG = "Prefs"
    private const val KEY_USAGE_STATS_CORRUPT_BACKUP = "usage_stats_corrupt_backup"
    private val USAGE_STATS_LOCK = Any()

    fun getUsageStats(prefs: Prefs, json: Json): UsageStats = synchronized(USAGE_STATS_LOCK) {
        loadUsageStats(prefs, json, backupCorruptOnFailure = false)
    }

    private fun loadUsageStats(
        prefs: Prefs,
        json: Json,
        backupCorruptOnFailure: Boolean
    ): UsageStats {
        val usageStatsJson = prefs.getPrefString(KEY_USAGE_STATS_JSON, "")
        if (usageStatsJson.isBlank()) {
            val today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            if (prefs.firstUseDate.isBlank()) prefs.firstUseDate = today
            return UsageStats(firstUseDate = prefs.firstUseDate)
        }
        return try {
            val stats = json.decodeFromString<UsageStats>(usageStatsJson)
            // 兼容老数据：填充 firstUseDate
            if (stats.firstUseDate.isBlank()) {
                val fud = prefs.firstUseDate.ifBlank {
                    LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                }
                stats.firstUseDate = fud
                setUsageStats(prefs, json, stats)
            }
            stats
        } catch (e: Exception) {
            if (backupCorruptOnFailure) {
                try {
                    prefs.setPrefString(KEY_USAGE_STATS_CORRUPT_BACKUP, usageStatsJson)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to preserve corrupt UsageStats JSON", t)
                }
                Log.e(
                    TAG,
                    "Failed to parse UsageStats JSON; preserved corrupt payload before rewrite",
                    e
                )
            } else {
                Log.e(TAG, "Failed to parse UsageStats JSON", e)
            }
            val today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            if (prefs.firstUseDate.isBlank()) prefs.firstUseDate = today
            UsageStats(firstUseDate = prefs.firstUseDate)
        }
    }

    fun exportRawJson(prefs: Prefs): String = synchronized(USAGE_STATS_LOCK) {
        prefs.getPrefString(KEY_USAGE_STATS_JSON, "")
    }

    fun importRawJson(prefs: Prefs, raw: String) {
        synchronized(USAGE_STATS_LOCK) {
            prefs.setPrefString(KEY_USAGE_STATS_JSON, raw)
        }
    }

    private fun setUsageStats(prefs: Prefs, json: Json, stats: UsageStats) {
        try {
            prefs.setPrefString(KEY_USAGE_STATS_JSON, json.encodeToString(stats))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize UsageStats", e)
        }
    }

    /**
     * 清空使用统计聚合与总字数。
     * 注：firstUseDate 不清空，以保持“陪伴天数”展示的连续性。
     */
    fun resetUsageStats(prefs: Prefs) {
        synchronized(USAGE_STATS_LOCK) {
            try {
                prefs.setPrefString(KEY_USAGE_STATS_JSON, "")
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to reset usage stats", t)
            }
            try {
                prefs.totalAsrChars = 0
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to reset totalAsrChars", t)
            }
        }
    }

    /**
     * 记录一次“最终提交”的使用统计（仅在有最终文本提交时调用）。
     * @param source 用途来源："ime" / "floating" / "aiEdit"（当前仅 ime 与 floating 计入平均值）
     * @param vendor 供应商（用于 perVendor 聚合）
     * @param audioMs 本次会话的录音时长（毫秒）
     * @param chars 提交的字符数
     */
    fun recordUsageCommit(
        prefs: Prefs,
        json: Json,
        source: String,
        vendor: AsrVendor,
        audioMs: Long,
        chars: Int,
        procMs: Long = 0L,
        timestamp: Long = System.currentTimeMillis(),
        aiProcessed: Boolean = false
    ) = recordUsageCommit(
        prefs = prefs,
        json = json,
        source = source,
        vendorId = vendor.id,
        audioMs = audioMs,
        chars = chars,
        procMs = procMs,
        timestamp = timestamp,
        aiProcessed = aiProcessed
    )

    /** 记录一次“最终提交”的使用统计，按稳定供应商 ID 聚合（兼容 JS/插件供应商）。 */
    fun recordUsageCommit(
        prefs: Prefs,
        json: Json,
        source: String,
        vendorId: String,
        audioMs: Long,
        chars: Int,
        procMs: Long = 0L,
        timestamp: Long = System.currentTimeMillis(),
        aiProcessed: Boolean = false
    ) {
        if (chars <= 0 && audioMs <= 0) return
        synchronized(USAGE_STATS_LOCK) {
            val zoned = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
            val today = zoned.toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)
            val year = zoned.year
            val month = zoned.monthValue
            val hour = zoned.hour.coerceIn(0, 23)
            val safeChars = chars.coerceAtLeast(0)
            val safeAudioMs = audioMs.coerceAtLeast(0L)
            val safeProcMs = procMs.coerceAtLeast(0L)
            val stats = loadUsageStats(prefs, json, backupCorruptOnFailure = true)

            stats.totalSessions += 1
            stats.totalChars += safeChars
            stats.totalAudioMs += safeAudioMs
            stats.totalProcMs += safeProcMs

            val key = vendorId
            val va = stats.perVendor[key] ?: VendorAgg()
            va.sessions += 1
            va.chars += safeChars
            va.audioMs += safeAudioMs
            va.procMs += safeProcMs
            stats.perVendor[key] = va

            val da = stats.daily[today] ?: DayAgg()
            da.sessions += 1
            da.chars += safeChars
            da.audioMs += safeAudioMs
            da.procMs += safeProcMs
            stats.daily[today] = da

            val ya = stats.yearly[year] ?: YearAgg()
            ya.sessions += 1
            ya.chars += safeChars
            ya.audioMs += safeAudioMs
            ya.procMs += safeProcMs
            while (ya.hourlySessions.size < 24) ya.hourlySessions.add(0L)
            while (ya.hourlyChars.size < 24) ya.hourlyChars.add(0L)
            ya.hourlySessions[hour] += 1
            ya.hourlyChars[hour] += safeChars
            if (safeChars > ya.maxSessionChars) ya.maxSessionChars = safeChars
            if (safeAudioMs > ya.maxSessionAudioMs) ya.maxSessionAudioMs = safeAudioMs
            if (safeChars > 0 && vendorId.isNotBlank()) {
                val monthMap = ya.monthlyVendorChars.getOrPut(month) { mutableMapOf() }
                monthMap[vendorId] = (monthMap[vendorId] ?: 0L) + safeChars
            }
            if (source.isNotBlank()) {
                ya.sourceSessions[source] = (ya.sourceSessions[source] ?: 0L) + 1
            }
            if (vendorId.isNotBlank()) {
                ya.vendorSessions[vendorId] = (ya.vendorSessions[vendorId] ?: 0L) + 1L
            }
            if (aiProcessed) {
                ya.aiProcessedSessions += 1
            }
            stats.yearly[year] = ya

            setUsageStats(prefs, json, stats)
            val syncedTotalChars = stats.totalChars.coerceAtLeast(0)
            if (syncedTotalChars > prefs.totalAsrChars) {
                prefs.totalAsrChars = syncedTotalChars
            }
        }
    }

    /**
     * 计算“陪伴天数”。若缺少 firstUseDate，以今天为首次使用（=1天）。
     */
    fun getDaysSinceFirstUse(prefs: Prefs): Long {
        val fud = prefs.firstUseDate.ifBlank {
            val today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            prefs.firstUseDate = today
            today
        }
        return try {
            val start = LocalDate.parse(fud, DateTimeFormatter.BASIC_ISO_DATE)
            val now = LocalDate.now()
            ChronoUnit.DAYS.between(start, now) + 1 // 含当天
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse firstUseDate '$fud'", e)
            1
        }
    }
}

@Serializable
data class VendorAgg(
    var sessions: Long = 0,
    var chars: Long = 0,
    var audioMs: Long = 0,
    // 非流式请求的供应商处理耗时聚合（毫秒）
    var procMs: Long = 0
)

@Serializable
data class DayAgg(
    var sessions: Long = 0,
    var chars: Long = 0,
    var audioMs: Long = 0,
    var procMs: Long = 0
)

@Serializable
data class YearAgg(
    var sessions: Long = 0,
    var chars: Long = 0,
    var audioMs: Long = 0,
    var procMs: Long = 0,
    var hourlySessions: MutableList<Long> = MutableList(24) { 0L },
    var hourlyChars: MutableList<Long> = MutableList(24) { 0L },
    var maxSessionChars: Int = 0,
    var maxSessionAudioMs: Long = 0,
    var monthlyVendorChars: MutableMap<Int, MutableMap<String, Long>> = mutableMapOf(),
    var sourceSessions: MutableMap<String, Long> = mutableMapOf(),
    var vendorSessions: MutableMap<String, Long> = mutableMapOf(),
    var aiProcessedSessions: Long = 0
)

@Serializable
data class UsageStats(
    var totalSessions: Long = 0,
    var totalChars: Long = 0,
    var totalAudioMs: Long = 0,
    var totalProcMs: Long = 0,
    var perVendor: MutableMap<String, VendorAgg> = mutableMapOf(),
    var daily: MutableMap<String, DayAgg> = mutableMapOf(),
    var firstUseDate: String = "",
    var yearly: MutableMap<Int, YearAgg> = mutableMapOf()
)
