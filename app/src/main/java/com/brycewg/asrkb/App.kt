/**
 * 应用入口：初始化主题、多语言、统计与部分后台能力。
 *
 * 归属模块：根目录与通用
 */
package com.brycewg.asrkb

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.brycewg.asrkb.analytics.AnalyticsManager
import com.brycewg.asrkb.asr.VadDetector
import com.brycewg.asrkb.asr.VoxLock
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.store.ApiLogStore
import com.brycewg.asrkb.store.LegacyProviderConfigMigrator
import com.brycewg.asrkb.store.LocalPluginPrefsMigrator
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.PredictiveBackCompat
import com.brycewg.asrkb.ui.floating.KeepAliveCoordinator
import com.google.android.material.color.DynamicColors
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    private val startupIoScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            Log.e("App", "Unhandled startup background coroutine failure", throwable)
            try {
                DebugLogManager.logError("app", "startup_io_unhandled_failure", throwable)
            } catch (_: Throwable) {
                // Diagnostics must never turn a startup IO error into a process crash.
            }
        }
    )

    override fun onCreate() {
        super.onCreate()
        DebugLogManager.initialize(this)
        ApiLogStore.initialize(this)
        DebugLogManager.installUncaughtExceptionHandler(this)
        DebugLogManager.inspectHistoricalProcessExit(this)
        DebugLogManager.updateProcessStateSummary("phase=app_create")
        DebugLogManager.logBase(
            this,
            "app",
            "on_create",
            data = mapOf("buildType" to BuildConfig.BUILD_TYPE)
        )
        // 在可用时为所有Activity启用Material You动态颜色 (Android 12+)
        DynamicColors.applyToActivitiesIfAvailable(this)
        // 应用应用内语言设置（空表示跟随系统）
        try {
            val prefs = Prefs(this)
            val tag = prefs.appLanguageTag
            // 兼容旧版本存储的 zh-CN，统一归一化为 zh
            val normalized = when (tag.lowercase()) {
                "zh", "zh-cn", "zh-hans" -> "zh-CN"
                else -> tag
            }
            if (normalized != tag) prefs.appLanguageTag = normalized
            val locales = if (normalized.isBlank()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(
                    normalized
                )
            }
            AppCompatDelegate.setApplicationLocales(locales)
        } catch (t: Throwable) {
            Log.w("App", "Failed to apply app locales", t)
            DebugLogManager.logWarning(this, "app", "locale_apply_failed", t)
        }

        // 按用户设置同步系统预测性返回手势开关（Android 14+）
        PredictiveBackCompat.apply(this, Prefs(this).settingsPredictiveBackEnabled)

        // 初始化匿名统计（不影响正常识别流程）
        try {
            AnalyticsManager.init(this)
        } catch (t: Throwable) {
            Log.w("App", "Analytics init failed", t)
            DebugLogManager.logWarning(this, "analytics", "init_failed", t)
        }

        KeepAliveCoordinator.init(this)

        // 预加载 VAD：仅当已开启“静音自动停止”时，避免首次录音时的模型加载延迟
        try {
            val prefs = Prefs(this)
            if (prefs.autoStopOnSilenceEnabled) {
                VadDetector.preload(this, 16000, prefs.autoStopSilenceSensitivity)
                DebugLogManager.logBase(this, "asr", "vad_preload_started")
            }
        } catch (t: Throwable) {
            Log.w("App", "Failed to preload VAD", t)
            DebugLogManager.logWarning(this, "asr", "vad_preload_failed", t)
        }

        try {
            VoxLock.preload(this, Prefs(this))
        } catch (t: Throwable) {
            Log.w("App", "Failed to request VoxLock preload", t)
            DebugLogManager.logWarning(this, "audio", "voxlock_preload_request_failed", t)
        }

        // 应用启动后台 IO：一次性清理；配置迁移作为插件目录初始化的前置步骤在下方串行执行
        try {
            val prefs = Prefs(this)
            if (!prefs.zipformerCleanupDone) {
                startupIoScope.launch { cleanupLegacyZipformerFiles(prefs) }
            }
        } catch (t: Throwable) {
            Log.w("App", "Startup background IO init failed", t)
            DebugLogManager.logWarning(this, "storage", "startup_io_init_failed", t)
        }

        // 后台加载已验证的 JS 插件元数据到统一注册表；先完成旧配置迁移再注册 provider，
        // 期间目录保持 INITIALIZING，避免用未迁移的空配置创建会话。
        try {
            JsPluginProviderRegistrar.startStartupRegistration(this, startupIoScope) {
                migrateLegacyProviderConfigs(Prefs(this@App))
            }
        } catch (t: Throwable) {
            Log.w("App", "Failed to start JS plugin registry initialization", t)
            DebugLogManager.logWarning(this, "asr", "js_plugin_registry_init_failed", t)
        }

        // 根据设置将任务从最近任务中排除/恢复
        try {
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    applyExcludeFromRecents(activity)
                }
                override fun onActivityResumed(activity: Activity) {
                    applyExcludeFromRecents(activity)
                    DebugLogManager.updateProcessStateSummary(
                        "phase=activity_resumed;activity=${activity.javaClass.simpleName.take(24)}"
                    )
                }
                override fun onActivityStarted(activity: Activity) {}
                override fun onActivityPaused(activity: Activity) {}
                override fun onActivityStopped(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
                override fun onActivityDestroyed(activity: Activity) {}
            })
        } catch (t: Throwable) {
            Log.w("App", "Failed to register lifecycle callbacks", t)
            DebugLogManager.logWarning(this, "app", "lifecycle_callbacks_register_failed", t)
        }
    }

    private fun migrateLegacyProviderConfigs(prefs: Prefs) {
        val legacyPending = LegacyProviderConfigMigrator.hasPendingMigrations(prefs)
        val localPluginPending = LocalPluginPrefsMigrator.hasPendingMigrations(prefs)
        if (!legacyPending && !localPluginPending) return
        try {
            val legacyResult = if (legacyPending) {
                LegacyProviderConfigMigrator.migrateIfNeeded(prefs)
            } else {
                null
            }
            val localResult = if (localPluginPending) {
                LocalPluginPrefsMigrator.migrateIfNeeded(prefs)
            } else {
                null
            }
            DebugLogManager.logBase(
                this,
                "storage",
                "provider_config_migration_done",
                data = mapOf(
                    "writtenCount" to (
                        (legacyResult?.writtenProviderIds?.size ?: 0) +
                            (localResult?.writtenProviderIds?.size ?: 0)
                        ),
                    "localWrittenCount" to (localResult?.writtenProviderIds?.size ?: 0),
                    "primaryProviderId" to (
                        localResult?.primaryProviderId?.value
                            ?: legacyResult?.selection?.primaryProviderId?.value
                        ),
                    "backupProviderId" to (
                        localResult?.backupProviderId?.value
                            ?: legacyResult?.selection?.backupProviderId?.value
                        )
                )
            )
        } catch (t: Throwable) {
            Log.w("App", "Failed to migrate legacy provider configs", t)
            DebugLogManager.logWarning(this, "storage", "provider_config_migration_failed", t)
            throw IllegalStateException("Legacy provider config migration failed", t)
        }
    }

    private fun cleanupLegacyZipformerFiles(prefs: Prefs) {
        try {
            val externalBase = getExternalFilesDir(null)
            val bases = mutableListOf<File>()
            if (externalBase != null) bases.add(externalBase)
            if (externalBase == null || externalBase != filesDir) bases.add(filesDir)
            bases.forEach { base ->
                val zipformerDir = File(base, "zipformer")
                if (zipformerDir.exists()) {
                    val deleted = zipformerDir.deleteRecursively()
                    if (!deleted) {
                        Log.w("App", "Failed to delete zipformer dir: ${zipformerDir.path}")
                        DebugLogManager.logWarning(
                            this@App,
                            "storage",
                            "zipformer_cleanup_partial",
                            data = mapOf("path" to zipformerDir.path.takeLast(48))
                        )
                    }
                }
            }
            prefs.zipformerCleanupDone = true
            DebugLogManager.logBase(this@App, "storage", "zipformer_cleanup_done")
        } catch (t: Throwable) {
            Log.w("App", "Zipformer cleanup failed", t)
            DebugLogManager.logWarning(this@App, "storage", "zipformer_cleanup_failed", t)
        }
    }

    private fun applyExcludeFromRecents(activity: Activity) {
        try {
            val enabled = Prefs(activity).hideRecentTaskCard
            val am = activity.getSystemService(ACTIVITY_SERVICE) as ActivityManager
            am.appTasks?.forEach { it.setExcludeFromRecents(enabled) }
        } catch (t: Throwable) {
            Log.w("App", "Failed to apply exclude from recents", t)
            DebugLogManager.logWarning(activity, "app", "exclude_from_recents_apply_failed", t)
        }
    }
}
