/**
 * 远程 ASR 服务端前台服务：管理 Ktor 服务生命周期、常驻通知与会话清理。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

class RemoteAsrServerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverControlMutex = Mutex()
    private lateinit var notificationManager: NotificationManager
    private lateinit var prefs: Prefs
    private lateinit var coordinator: RemoteSessionCoordinator
    private lateinit var authGuard: RemoteAuthGuard
    private lateinit var audioDecoder: RemoteAudioDecoder
    private var server: RemoteAsrHttpServer? = null
    private var runtimeObserverJob: Job? = null

    @Volatile private var foregroundStarted = false

    @Volatile private var serviceStopRequested = false

    @Volatile private var destroyed = false

    companion object {
        private const val TAG = "RemoteAsrServerSvc"
        private const val CHANNEL_ID = "remote_asr_server"
        private const val NOTIFICATION_ID = 4102
        private const val REQUEST_CODE_STOP = 4102
        private const val DIAG_CATEGORY = "remote"

        const val ACTION_START = "com.brycewg.asrkb.action.REMOTE_ASR_SERVER_START"
        const val ACTION_STOP = "com.brycewg.asrkb.action.REMOTE_ASR_SERVER_STOP"
        const val ACTION_RESTART = "com.brycewg.asrkb.action.REMOTE_ASR_SERVER_RESTART"
        const val ACTION_SYNC_NOTIFICATION =
            "com.brycewg.asrkb.action.REMOTE_ASR_SERVER_SYNC_NOTIFICATION"
        private const val EXTRA_STARTED_AS_FOREGROUND =
            "com.brycewg.asrkb.extra.REMOTE_ASR_STARTED_AS_FOREGROUND"

        @Volatile private var serviceRunning: Boolean = false

        fun start(context: Context) {
            val appContext = context.applicationContext
            val notificationEnabled = isNotificationEnabled(appContext)
            val intent = Intent(appContext, RemoteAsrServerService::class.java).apply {
                action = ACTION_START
                if (notificationEnabled) {
                    putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
                }
            }
            try {
                if (notificationEnabled) {
                    ContextCompat.startForegroundService(appContext, intent)
                } else {
                    appContext.startService(intent)
                }
            } catch (t: IllegalStateException) {
                Log.w(TAG, "Failed to start remote ASR server service", t)
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, RemoteAsrServerService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                appContext.startService(intent)
            } catch (t: IllegalStateException) {
                Log.w(TAG, "Failed to deliver stop action, stopping service directly", t)
                try {
                    Prefs(appContext).remoteAsrEnabled = false
                } catch (prefError: Throwable) {
                    Log.w(TAG, "Failed to persist remote ASR disabled state", prefError)
                }
                appContext.stopService(Intent(appContext, RemoteAsrServerService::class.java))
            }
        }

        fun restartIfRunning(context: Context) {
            val appContext = context.applicationContext
            val status = RemoteAsrServerRuntime.state.value.status
            if (!serviceRunning && status == RemoteAsrServerStatus.STOPPED) return
            val notificationEnabled = isNotificationEnabled(appContext)
            val intent = Intent(appContext, RemoteAsrServerService::class.java).apply {
                action = ACTION_RESTART
                if (notificationEnabled) {
                    putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
                }
            }
            try {
                if (notificationEnabled) {
                    ContextCompat.startForegroundService(appContext, intent)
                } else {
                    appContext.startService(intent)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to request remote ASR server restart", t)
            }
        }

        fun syncNotificationMode(context: Context) {
            val appContext = context.applicationContext
            if (!serviceRunning) return
            val intent = Intent(appContext, RemoteAsrServerService::class.java).apply {
                action = ACTION_SYNC_NOTIFICATION
            }
            try {
                appContext.startService(intent)
            } catch (t: IllegalStateException) {
                Log.w(TAG, "Failed to sync remote ASR notification mode", t)
            }
        }

        fun startIfEnabled(context: Context) {
            val appContext = context.applicationContext
            if (!isRemoteAsrEnabled(appContext)) return
            val status = RemoteAsrServerRuntime.state.value.status
            if (serviceRunning ||
                status == RemoteAsrServerStatus.RUNNING ||
                status == RemoteAsrServerStatus.STARTING
            ) {
                return
            }
            try {
                start(appContext)
            } catch (t: IllegalStateException) {
                Log.w(TAG, "Failed to restore remote ASR server service", t)
            }
        }

        private fun isNotificationEnabled(context: Context): Boolean = try {
            Prefs(context).remoteAsrNotificationEnabled
        } catch (_: Throwable) {
            true
        }

        private fun isRemoteAsrEnabled(context: Context): Boolean = try {
            Prefs(context).remoteAsrEnabled
        } catch (_: Throwable) {
            false
        }
    }

    override fun attachBaseContext(newBase: Context?) {
        val wrapped = newBase?.let { LocaleHelper.wrap(it) }
        super.attachBaseContext(wrapped ?: newBase)
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel(localizedContext())
        prefs = Prefs(this)
        coordinator = RemoteSessionCoordinator(applicationContext, prefs)
        authGuard = RemoteAuthGuard(prefs)
        audioDecoder = RemoteAudioDecoder(applicationContext)
        serviceRunning = true
        serviceStopRequested = false
        runtimeObserverJob = serviceScope.launch {
            RemoteAsrServerRuntime.state.collect {
                updateNotificationNow()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedAsForeground =
            intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        when (intent?.action) {
            ACTION_STOP -> {
                handleStopRequest()
                return START_NOT_STICKY
            }
            ACTION_SYNC_NOTIFICATION -> handleSyncNotificationRequest()
            ACTION_START -> handleStartRequest(
                forceRestart = false,
                startedAsForeground = startedAsForeground
            )
            ACTION_RESTART -> handleStartRequest(
                forceRestart = true,
                startedAsForeground = startedAsForeground
            )
            else -> {
                if (!readRemoteAsrEnabled()) {
                    serviceStopRequested = true
                    clearForegroundAndNotification()
                    RemoteAsrTileService.requestTileUpdate(this)
                    stopSelf()
                    return START_NOT_STICKY
                }
                handleStartRequest(
                    forceRestart = RemoteAsrServerRuntime.state.value.status !=
                        RemoteAsrServerStatus.STOPPED,
                    startedAsForeground = startedAsForeground
                )
            }
        }
        return if (readRemoteAsrEnabled()) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        serviceStopRequested = true
        runtimeObserverJob?.cancel()
        runtimeObserverJob = null
        serviceScope.cancel()
        val activeServer = server
        server = null
        RemoteAsrServerRuntime.markStopped()
        RemoteAsrTileService.requestTileUpdate(this)
        clearForegroundAndNotification()
        logDiag("service_destroyed")
        serviceRunning = false
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        cleanupScope.launch {
            cancelActiveSessionSafely()
            if (activeServer != null) {
                withContext(Dispatchers.IO) {
                    stopServerInstanceSafely(activeServer)
                }
            }
        }
        super.onDestroy()
    }

    private fun handleStartRequest(forceRestart: Boolean, startedAsForeground: Boolean) {
        serviceStopRequested = false
        val currentSnapshot = RemoteAsrServerRuntime.state.value
        if (!forceRestart &&
            (
                currentSnapshot.status == RemoteAsrServerStatus.RUNNING ||
                    currentSnapshot.status == RemoteAsrServerStatus.STARTING
                )
        ) {
            applyNotificationMode(startedAsForeground, buildNotification(currentSnapshot))
            return
        }
        val port = readPort()
        val startingSnapshot = RemoteAsrServerSnapshot(
            status = RemoteAsrServerStatus.STARTING,
            port = port,
            addresses = RemoteNetworkAddresses.scan()
        )
        applyNotificationMode(startedAsForeground, buildNotification(startingSnapshot))
        RemoteAsrServerRuntime.markStarting(port, startingSnapshot.addresses)
        RemoteAsrTileService.requestTileUpdate(this)
        logDiag("service_start", mapOf("port" to port, "restart" to forceRestart))
        serviceScope.launch {
            serverControlMutex.lock()
            try {
                if (serviceStopRequested || destroyed) return@launch
                val currentStatus = RemoteAsrServerRuntime.state.value.status
                if (!forceRestart && currentStatus == RemoteAsrServerStatus.RUNNING && server != null) {
                    updateNotificationNow()
                    return@launch
                }
                cancelActiveSessionSafely()
                stopServerSafely()
                if (serviceStopRequested || destroyed) return@launch
                startServerLocked()
            } finally {
                serverControlMutex.unlock()
            }
        }
    }

    private fun handleSyncNotificationRequest() {
        if (serviceStopRequested || destroyed) return
        if (readNotificationEnabled()) {
            enterForeground(buildNotification(RemoteAsrServerRuntime.state.value))
        } else {
            clearForegroundAndNotification()
        }
    }

    private fun applyNotificationMode(startedAsForeground: Boolean, notification: Notification) {
        val notificationEnabled = readNotificationEnabled()
        if (startedAsForeground || notificationEnabled) {
            enterForeground(notification)
        }
        if (!notificationEnabled) {
            clearForegroundAndNotification()
        }
    }

    private fun readNotificationEnabled(): Boolean = try {
        prefs.remoteAsrNotificationEnabled
    } catch (_: Throwable) {
        true
    }

    private fun readRemoteAsrEnabled(): Boolean = try {
        prefs.remoteAsrEnabled
    } catch (_: Throwable) {
        false
    }

    private fun handleStopRequest() {
        serviceStopRequested = true
        try {
            prefs.remoteAsrEnabled = false
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to persist remote ASR disabled state", t)
        }
        logDiag("service_stop", mapOf("reason" to "action_stop"))
        serviceScope.launch {
            serverControlMutex.lock()
            try {
                cancelActiveSessionSafely()
                stopServerSafely()
            } finally {
                serverControlMutex.unlock()
            }
            withContext(Dispatchers.Main) {
                RemoteAsrServerRuntime.markStopped()
                RemoteAsrTileService.requestTileUpdate(this@RemoteAsrServerService)
                clearForegroundAndNotification()
                stopSelf()
            }
        }
    }

    private suspend fun startServerLocked() {
        val port = readPort()
        val addresses = RemoteNetworkAddresses.scan()
        RemoteAsrServerRuntime.markStarting(port, addresses)
        RemoteAsrTileService.requestTileUpdate(this)
        updateNotificationNow()
        logDiag("server_starting", mapOf("port" to port))
        val newServer = RemoteAsrHttpServer(
            context = applicationContext,
            port = port,
            authGuard = authGuard,
            coordinator = coordinator,
            audioDecoder = audioDecoder
        )
        try {
            newServer.start()
            if (serviceStopRequested || destroyed) {
                stopServerInstanceSafely(newServer)
                return
            }
            server = newServer
            RemoteAsrServerRuntime.markRunning(port, addresses)
            RemoteAsrTileService.requestTileUpdate(this)
            logDiag("server_started", mapOf("port" to port))
            updateNotificationNow()
        } catch (e: CancellationException) {
            stopServerInstanceSafely(newServer)
            throw e
        } catch (t: Throwable) {
            stopServerInstanceSafely(newServer)
            val message = t.message ?: t.javaClass.simpleName
            RemoteAsrServerRuntime.markError(port, message, addresses)
            RemoteAsrTileService.requestTileUpdate(this)
            logDiag(
                "server_start_failed",
                mapOf("port" to port, "errorType" to t.javaClass.simpleName)
            )
            updateNotificationNow()
        }
    }

    private suspend fun cancelActiveSessionSafely() {
        try {
            coordinator.cancelActiveSession()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to cancel active remote ASR session", t)
        }
    }

    private suspend fun stopServerSafely() {
        val current = server
        server = null
        if (current != null) {
            stopServerInstanceSafely(current)
            logDiag("server_stopped")
        }
    }

    private suspend fun stopServerInstanceSafely(instance: RemoteAsrHttpServer) {
        try {
            withContext(NonCancellable) { instance.stop() }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to stop remote ASR HTTP server", t)
        }
    }

    private fun readPort(): Int = try {
        prefs.remoteAsrPort
    } catch (_: Throwable) {
        Prefs.DEFAULT_REMOTE_ASR_PORT
    }

    private fun enterForeground(notification: Notification) {
        try {
            startForeground(NOTIFICATION_ID, notification)
            foregroundStarted = true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to enter foreground for remote ASR server", t)
            foregroundStarted = false
        }
    }

    private fun updateNotificationNow() {
        if (!foregroundStarted || destroyed) return
        try {
            val notification = buildNotification(RemoteAsrServerRuntime.state.value)
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to update remote ASR server notification", t)
        }
    }

    private fun buildNotification(snapshot: RemoteAsrServerSnapshot): Notification {
        val localized = localizedContext()
        ensureChannel(localized)
        val statusText = when (snapshot.status) {
            RemoteAsrServerStatus.STARTING ->
                localized.getString(R.string.notif_remote_asr_server_starting)
            RemoteAsrServerStatus.RUNNING -> {
                val host = snapshot.addresses.firstOrNull()?.host ?: "127.0.0.1"
                localized.getString(
                    R.string.notif_remote_asr_server_running,
                    host,
                    snapshot.port
                )
            }
            RemoteAsrServerStatus.ERROR ->
                localized.getString(
                    R.string.notif_remote_asr_server_error,
                    snapshot.errorMessage.orEmpty()
                )
            RemoteAsrServerStatus.STOPPED ->
                localized.getString(R.string.notif_remote_asr_server_stopped)
        }
        val stopIntent = Intent(this, RemoteAsrServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setContentTitle(localized.getString(R.string.notif_remote_asr_server_title))
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusText))
            .setSmallIcon(R.drawable.microphone)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                0,
                localized.getString(R.string.notif_remote_asr_server_stop),
                stopPendingIntent
            )
            .build()
    }

    private fun ensureChannel(localized: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notif_channel_remote_asr_server),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = localized.getString(R.string.notif_channel_remote_asr_server_desc)
        try {
            notificationManager.createNotificationChannel(channel)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to create remote ASR server channel", t)
        }
    }

    private fun clearForegroundAndNotification() {
        foregroundStarted = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to stop remote ASR server foreground", t)
        }
        try {
            notificationManager.cancel(NOTIFICATION_ID)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to cancel remote ASR server notification", t)
        }
    }

    private fun localizedContext(): Context = LocaleHelper.wrap(this)

    private fun logDiag(event: String, data: Map<String, Any?> = emptyMap()) {
        try {
            DebugLogManager.logBase(
                context = applicationContext,
                category = DIAG_CATEGORY,
                event = event,
                data = data
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to write remote ASR server diagnostic log", t)
        }
    }
}
