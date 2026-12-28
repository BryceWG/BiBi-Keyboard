/** Translation module: user-started foreground model downloads, independent of settings lifetime. */
package com.brycewg.asrkb.translation

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class TranslationDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!pendingCancel && job?.isActive != true) startDownload()
            ACTION_CANCEL -> job?.cancel()
        }
        if (job?.isActive != true) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun startDownload() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.translation_packages), NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION_ID, notification(getString(R.string.translation_downloading), 0).build())
        val launched = scope.launch {
            try {
                check(supportsFoxletTranslation())
                val prefs = Prefs(this@TranslationDownloadService)
                val route = TranslationModelCatalog(this@TranslationDownloadService).route(prefs.translationSourceLanguage, prefs.translationTargetLanguage)
                check(route.isNotEmpty())
                val installed = FoxletTranslationService.installed(this@TranslationDownloadService)
                val missing = route.filter { it.id !in installed }
                val total = missing.sumOf { it.bytes }
                var completed = 0L
                DebugLogManager.logBase("app", "translation_download_start", mapOf("packages" to missing.size))
                missing.forEach { model ->
                    FoxletTranslationService.download(this@TranslationDownloadService, model) { progress ->
                        val percent = if (total > 0) ((completed + progress.downloadedBytes) * 100 / total).toInt().coerceIn(0, 100) else 0
                        val old = mutableState.value
                        if (!old.running || old.percent != percent) {
                            mutableState.value = State(true, percent)
                            manager.notify(NOTIFICATION_ID, notification(getString(R.string.translation_downloading), percent).build())
                        }
                    }
                    completed += model.bytes
                }
                mutableState.value = State()
                DebugLogManager.logBase("app", "translation_download_ready")
            } catch (e: CancellationException) {
                mutableState.value = State()
                DebugLogManager.logBase("app", "translation_download_cancel")
                throw e
            } catch (e: Exception) {
                mutableState.value = State(error = getString(R.string.translation_download_failed))
                DebugLogManager.logError("app", "translation_download_error", data = mapOf("errorType" to e.javaClass.simpleName))
            } finally {
                if (activeJob === job) activeJob = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        job = launched
        activeJob = launched
    }

    private fun notification(text: String, percent: Int) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(getString(R.string.translation_packages))
        .setContentText(text)
        .setProgress(100, percent, false)
        .setOngoing(true)

    override fun onDestroy() {
        if (activeJob === job) activeJob = null
        scope.cancel()
        super.onDestroy()
    }

    data class State(val running: Boolean = false, val percent: Int = 0, val error: String? = null)

    companion object {
        private const val CHANNEL = "translation_models"
        private const val NOTIFICATION_ID = 417
        private const val ACTION_START = "com.brycewg.asrkb.translation.action.START_DOWNLOAD"
        private const val ACTION_CANCEL = "cancel"

        @Volatile
        private var activeJob: Job? = null

        @Volatile
        private var pendingCancel: Boolean = false

        private val mutableState = MutableStateFlow(State())
        val state = mutableState.asStateFlow()

        // Android 15 禁止开机广播启动 dataSync，下载只允许由前台 Activity 以普通 startService 发起。
        fun start(activity: Activity) {
            pendingCancel = false
            val intent = Intent(activity, TranslationDownloadService::class.java).setAction(ACTION_START)
            activity.startService(intent)
            mutableState.value = State(running = true)
        }

        fun cancel() {
            pendingCancel = true
            activeJob?.cancel()
            mutableState.value = State()
        }
    }
}
