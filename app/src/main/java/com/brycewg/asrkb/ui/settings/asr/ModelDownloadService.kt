package com.brycewg.asrkb.ui.settings.asr

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.LocalModelCheck
import com.brycewg.asrkb.asr.VoxLock
import com.brycewg.asrkb.asr.VoxLockModel
import com.brycewg.asrkb.asr.plugin.LocalModelVariantSpec
import com.brycewg.asrkb.asr.plugin.LocalSherpaSpec
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.localSherpaSpec
import com.brycewg.asrkb.asr.provider.resolveText
import com.brycewg.asrkb.plugin.local.GenericLocalModelResolver
import com.brycewg.asrkb.plugin.local.LocalSherpaConfig
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.parseProviderIdOrNull
import com.brycewg.asrkb.ui.SettingsHostActivity
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * 本地模型下载/解压 前台服务：
 * - 采用通知栏通知进度
 * - 支持同时下载不同版本
 * - 解压采用严格校验，临时目录原子替换
 */
class ModelDownloadService : Service() {

    override fun attachBaseContext(newBase: Context?) {
        val wrapped = newBase?.let { LocaleHelper.wrap(it) }
        super.attachBaseContext(wrapped ?: newBase)
    }

    companion object {
        internal const val MODEL_TYPE_VOXLOCK = "voxlock"
        private const val TAG = "ModelDownloadService"
        private const val CHANNEL_ID = "model_download"
        private const val GROUP_ID = "model_download_group"
        private const val SUMMARY_ID = 1000

        private const val ACTION_START = "com.brycewg.asrkb.action.MODEL_DOWNLOAD_START"
        private const val ACTION_IMPORT = "com.brycewg.asrkb.action.MODEL_IMPORT"
        private const val ACTION_CANCEL = "com.brycewg.asrkb.action.MODEL_DOWNLOAD_CANCEL"

        private const val EXTRA_URL = "url"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_VARIANT = "variant"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_MODEL_TYPE = "modelType" // voxlock | local_plugin
        internal const val EXTRA_PROVIDER_ID = "providerId"
        internal const val EXTRA_VARIANT_ID = "variantId"
        internal const val MODEL_TYPE_LOCAL_PLUGIN = "local_plugin"

        private val mutableVoxLockDownloads = MutableStateFlow<Map<String, VoxLockDownloadStatus>>(emptyMap())
        internal val voxLockDownloads = mutableVoxLockDownloads.asStateFlow()
        private val activeLocalTasks = ConcurrentHashMap<DownloadKey, Pair<String, String>>()

        internal fun isLocalPluginTaskActive(providerId: ProviderId, variantId: String): Boolean = activeLocalTasks.values.any { it.first == providerId.value && it.second == variantId }

        private fun registerLocalPluginTask(key: DownloadKey, providerIdRaw: String?, variantId: String) {
            if (providerIdRaw != null) {
                activeLocalTasks[key] = providerIdRaw to variantId
            }
        }

        private fun unregisterLocalPluginTask(key: DownloadKey) {
            activeLocalTasks.remove(key)
        }

        internal fun startVoxLockDownload(context: Context, url: String, model: VoxLockModel) {
            startDownload(context, url, model.id, MODEL_TYPE_VOXLOCK)
            updateVoxLockDownload(model.id, VoxLockDownloadStatus(0, context.getString(R.string.voxlock_download_progress, 0)))
        }

        internal fun updateVoxLockDownload(variant: String, status: VoxLockDownloadStatus?) {
            mutableVoxLockDownloads.update { downloads ->
                if (status == null) downloads - variant else downloads + (variant to status)
            }
        }

        private fun buildDownloadKey(variant: String, modelType: String): DownloadKey = DownloadKey(variant, "download_$modelType")

        private fun startDownload(context: Context, url: String, variant: String, modelType: String) {
            val key = buildDownloadKey(variant, modelType)
            val i = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_VARIANT, variant)
                putExtra(EXTRA_KEY, key.toSerializedKey())
                putExtra(EXTRA_MODEL_TYPE, modelType)
            }
            context.startService(i)
        }

        internal fun startLocalPluginDownload(
            context: Context,
            url: String,
            providerId: ProviderId,
            variantId: String
        ) {
            val key = buildProviderDownloadKey(providerId, variantId)
            val i = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_VARIANT, variantId)
                putExtra(EXTRA_VARIANT_ID, variantId)
                putExtra(EXTRA_PROVIDER_ID, providerId.value)
                putExtra(EXTRA_KEY, key.toSerializedKey())
                putExtra(EXTRA_MODEL_TYPE, MODEL_TYPE_LOCAL_PLUGIN)
            }
            context.startService(i)
        }

        private fun buildProviderDownloadKey(providerId: ProviderId, variantId: String): DownloadKey = DownloadKey(variantId, "download_provider_${providerId.value}")

        internal fun startLocalPluginImport(
            context: Context,
            uri: android.net.Uri,
            providerId: ProviderId,
            variantId: String
        ) {
            val key = DownloadKey(
                variantId,
                "import_provider_${providerId.value}_${uri.lastPathSegment ?: "unknown"}"
            )
            val i = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_IMPORT
                putExtra(EXTRA_URI, uri.toString())
                putExtra(EXTRA_VARIANT, variantId)
                putExtra(EXTRA_VARIANT_ID, variantId)
                putExtra(EXTRA_PROVIDER_ID, providerId.value)
                putExtra(EXTRA_KEY, key.toSerializedKey())
                putExtra(EXTRA_MODEL_TYPE, MODEL_TYPE_LOCAL_PLUGIN)
            }
            context.startService(i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tasks = ConcurrentHashMap<DownloadKey, kotlinx.coroutines.Job>()
    private val notificationHandlers = ConcurrentHashMap<DownloadKey, NotificationHandler>()
    private val activeCalls = ConcurrentHashMap<DownloadKey, Call>()

    /** 用户点取消的 key：catch 里无论何种异常都不得再覆盖为「失败」 */
    private val userCancelledKeys = ConcurrentHashMap.newKeySet<DownloadKey>()
    private lateinit var nm: NotificationManager

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val providerIdRaw = intent.getStringExtra(EXTRA_PROVIDER_ID)
                val variant = intent.getStringExtra(EXTRA_VARIANT_ID)
                    ?: intent.getStringExtra(EXTRA_VARIANT)
                    ?: ""
                val modelType = if (providerIdRaw != null) {
                    MODEL_TYPE_LOCAL_PLUGIN
                } else {
                    intent.getStringExtra(EXTRA_MODEL_TYPE) ?: MODEL_TYPE_VOXLOCK
                }
                val serializedKey = intent.getStringExtra(EXTRA_KEY)
                    ?: run {
                        val parsedProvider = parseProviderIdOrNull(providerIdRaw)
                        if (parsedProvider != null) {
                            buildProviderDownloadKey(parsedProvider, variant).toSerializedKey()
                        } else {
                            buildDownloadKey(variant, modelType).toSerializedKey()
                        }
                    }
                val key = DownloadKey.fromSerializedKey(serializedKey)

                if (!tasks.containsKey(key)) {
                    userCancelledKeys.remove(key)
                    if (tasks.isEmpty()) startAsForegroundSummary()
                    registerLocalPluginTask(key, providerIdRaw, variant)

                    val notificationHandler = NotificationHandler(
                        context = this,
                        notificationManager = nm,
                        key = key,
                        variant = variant,
                        modelType = modelType,
                        providerId = providerIdRaw
                    )
                    notificationHandlers[key] = notificationHandler

                    val job = scope.launch {
                        doDownloadTask(key, url, variant, modelType, notificationHandler, providerIdRaw)
                    }
                    tasks[key] = job
                }
            }
            ACTION_IMPORT -> {
                val uriString = intent.getStringExtra(EXTRA_URI) ?: return START_NOT_STICKY
                val uri = android.net.Uri.parse(uriString)
                val providerIdRaw = intent.getStringExtra(EXTRA_PROVIDER_ID) ?: return START_NOT_STICKY
                val variant = intent.getStringExtra(EXTRA_VARIANT_ID)
                    ?: intent.getStringExtra(EXTRA_VARIANT)
                    ?: ""
                val serializedKey =
                    intent.getStringExtra(EXTRA_KEY)
                        ?: DownloadKey(
                            variant,
                            "import_provider_${providerIdRaw}_${uri.lastPathSegment ?: "unknown"}"
                        ).toSerializedKey()
                val key = DownloadKey.fromSerializedKey(serializedKey)

                if (!tasks.containsKey(key)) {
                    if (tasks.isEmpty()) startAsForegroundSummary()
                    registerLocalPluginTask(key, providerIdRaw, variant)

                    val notificationHandler = NotificationHandler(
                        context = this,
                        notificationManager = nm,
                        key = key,
                        variant = variant,
                        modelType = MODEL_TYPE_LOCAL_PLUGIN,
                        providerId = providerIdRaw
                    )
                    notificationHandlers[key] = notificationHandler

                    val job = scope.launch {
                        doImportTask(key, uri, variant, notificationHandler, providerIdRaw)
                    }
                    tasks[key] = job
                }
            }
            ACTION_CANCEL -> {
                val serializedKey = intent.getStringExtra(EXTRA_KEY) ?: return START_NOT_STICKY
                val key = DownloadKey.fromSerializedKey(serializedKey)
                val cancelledText = getString(R.string.error_model_download_cancelled)

                if (key == buildDownloadKey(key.variant, MODEL_TYPE_VOXLOCK)) {
                    val task = tasks[key] ?: return START_NOT_STICKY
                    userCancelledKeys.add(key)
                    task.cancel()
                    activeCalls[key]?.cancel()
                    return START_NOT_STICKY
                }
                userCancelledKeys.add(key)
                // 先移除 handler，避免 doDownloadTask catch 再次弹出「失败」通知
                val handler = notificationHandlers.remove(key)
                // 立即掐断 OkHttp，避免卡在 read 导致 finally/stopForeground 迟迟不跑
                try {
                    activeCalls.remove(key)?.cancel()
                } catch (t: Throwable) {
                    Log.w(TAG, "Error cancelling active download call", t)
                }
                tasks.remove(key)?.cancel()
                unregisterLocalPluginTask(key)
                handler?.notifyFailed(cancelledText)
                // 任务已从 map 移除：立刻收起固定的「模型下载」前台 summary
                stopIfNoTasks("ACTION_CANCEL")
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        activeLocalTasks.clear()
        try {
            scope.cancel()
        } catch (e: Throwable) {
            Log.w(TAG, "Error cancelling scope in onDestroy", e)
        }
    }

    private fun startAsForegroundSummary() {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_model_summary_title))
            .setContentText(getString(R.string.notif_model_summary_text))
            .setSmallIcon(R.drawable.cloud_arrow_down)
            .setGroup(GROUP_ID)
            .setOngoing(true)
            .build()
        startForeground(SUMMARY_ID, notif)
    }

    private suspend fun doDownloadTask(
        key: DownloadKey,
        url: String,
        variant: String,
        modelType: String,
        notificationHandler: NotificationHandler,
        providerIdRaw: String?
    ) {
        // 仅支持 .zip 下载源；非 .zip 直接报错（提示更新下载链接）
        val cacheFile = File(cacheDir, key.toSafeFileName() + ".zip")
        // 仅在下载未完成（失败/取消）时保留部分 zip，供断点续传
        var keepPartialCache = true
        var downloadCompleted = false
        val isVoxLock = modelType == MODEL_TYPE_VOXLOCK
        var voxLockFailure: String? = null

        try {
            val pluginTarget = providerIdRaw?.let { resolvePluginDownloadTarget(it, variant) }
            pruneDownloadCaches("doDownloadTask", cacheFile, url)
            if (!url.lowercase().substringBefore('#').substringBefore('?').endsWith(".zip")) {
                throw IllegalArgumentException(getString(R.string.error_only_zip_supported))
            }

            // 下载文件
            downloadFile(url, cacheFile, notificationHandler)
            downloadCompleted = true
            // zip 已完整；解压/校验失败时不应再当作可续传部分文件
            keepPartialCache = false

            if (isVoxLock) {
                val model = VoxLockModel.entries.first { it.id == variant }
                val cancelIntent = notificationHandler.createCancelIntent()
                notificationHandler.notifyExtractProgressImmediate(0, cancelIntent)
                model.installArchive(this, cacheFile) { progress ->
                    notificationHandler.notifyExtractProgress(progress, cancelIntent)
                }
                VoxLock.preload(this, Prefs(this))
            } else if (pluginTarget != null) {
                val modelDir = extractArchive(
                    cacheFile = cacheFile,
                    key = key,
                    notificationHandler = notificationHandler,
                    pluginTarget = pluginTarget
                )
                verifyAndInstallPluginModel(modelDir, pluginTarget)
            } else {
                throw IllegalStateException("Unsupported local model download target: $modelType")
            }

            notificationHandler.notifySuccess(getString(R.string.local_plugin_download_status_done))
        } catch (t: Throwable) {
            Log.e(TAG, "Download task failed for key=$key, url=$url", t)
            val onlyZipMsg = getString(R.string.error_only_zip_supported)
            val userCancelled = userCancelledKeys.contains(key)
            val failText = when {
                userCancelled || t is CancellationException ->
                    getString(R.string.error_model_download_cancelled)
                t is IncompleteDownloadException ->
                    getString(R.string.error_model_download_incomplete)
                t is ModelIntegrityException ->
                    t.message ?: getString(R.string.error_local_model_integrity_failed, "")
                t.message == onlyZipMsg -> onlyZipMsg
                downloadCompleted ->
                    getString(R.string.error_model_package_verify_failed)
                isVoxLock -> getString(R.string.voxlock_download_failed)
                else -> getString(R.string.local_plugin_download_status_failed)
            }
            // 用户取消：ACTION_CANCEL 已展示「已取消下载」，禁止被 OkHttp IOException 等覆盖成失败
            if (isVoxLock) voxLockFailure = failText
            if (!userCancelled || isVoxLock) {
                notificationHandler.notifyFailed(failText)
            }
            if (userCancelled && keepPartialCache && cacheFile.exists()) {
                ModelDownloadCache.touch(cacheFile)
            }
        } finally {
            activeCalls.remove(key)
            unregisterLocalPluginTask(key)
            tasks.remove(key)
            notificationHandlers.remove(key)
            userCancelledKeys.remove(key)
            stopIfNoTasks("doDownloadTask.finally")
            if (!keepPartialCache) {
                try {
                    cacheFile.delete()
                } catch (e: Throwable) {
                    Log.w(TAG, "Error deleting cache file: ${cacheFile.path}", e)
                }
            }
            if (isVoxLock) {
                updateVoxLockDownload(variant, voxLockFailure?.let { VoxLockDownloadStatus(progress = null, text = it) })
            }
        }
    }

    /**
     * 从本地文件导入模型
     */
    private suspend fun doImportTask(
        key: DownloadKey,
        uri: android.net.Uri,
        variant: String,
        notificationHandler: NotificationHandler,
        providerIdRaw: String
    ) {
        // 仅支持 .zip 导入：先根据显示名或路径判断并在服务侧再次校验
        val cacheFile = File(cacheDir, key.toSafeFileName() + ".zip")

        try {
            val displayName = getDisplayNameFromUri(uri) ?: uri.lastPathSegment ?: ""
            if (!displayName.lowercase().endsWith(".zip")) {
                throw IllegalArgumentException(getString(R.string.error_only_zip_supported))
            }

            // 从 Uri 复制文件到缓存目录
            copyFileFromUri(uri, cacheFile, notificationHandler)

            val target = resolvePluginDownloadTarget(providerIdRaw, variant)
            if (!target.spec.supportsZipImport) {
                throw IllegalArgumentException("ZIP import is not supported for this plugin")
            }
            val modelDir = extractArchive(
                cacheFile = cacheFile,
                key = key,
                notificationHandler = notificationHandler,
                pluginTarget = target
            )
            verifyAndInstallPluginModel(modelDir, target)
            val variantLabel = target.variant.label.resolveText(this)
                .takeIf { it.isNotBlank() }
                ?: target.variant.id
            notificationHandler.notifySuccess(
                getString(R.string.local_plugin_import_success, variantLabel)
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Import task failed for key=$key, uri=$uri", t)
            val userCancelled = userCancelledKeys.contains(key)
            val cancelled = userCancelled || t is CancellationException
            val errorMessage = t.message ?: "Unknown error"
            val failMessage = if (cancelled) {
                getString(R.string.error_model_download_cancelled)
            } else {
                getString(R.string.local_plugin_import_failed, errorMessage)
            }
            if (!userCancelled) {
                notificationHandler.notifyFailed(failMessage)
            }
        } finally {
            unregisterLocalPluginTask(key)
            tasks.remove(key)
            notificationHandlers.remove(key)
            userCancelledKeys.remove(key)
            stopIfNoTasks("doImportTask.finally")
            try {
                cacheFile.delete()
            } catch (e: Throwable) {
                Log.w(TAG, "Error deleting cache file: ${cacheFile.path}", e)
            }
        }
    }

    /**
     * 从 Uri 复制文件到缓存目录
     */
    private suspend fun copyFileFromUri(
        uri: android.net.Uri,
        destFile: File,
        notificationHandler: NotificationHandler
    ) = withContext(Dispatchers.IO) {
        Log.d(TAG, "Copying file from URI: $uri")

        contentResolver.openInputStream(uri)?.use { input ->
            val total = try {
                contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            } catch (e: Exception) {
                0L
            }

            FileOutputStream(destFile).use { output ->
                val buf = ByteArray(128 * 1024)
                var readSum = 0L
                var lastProgress = -1

                while (true) {
                    if (!coroutineContext.isActive) {
                        throw CancellationException("Import cancelled")
                    }
                    val n = input.read(buf)
                    if (n <= 0) break

                    output.write(buf, 0, n)
                    readSum += n

                    if (total > 0) {
                        val progress = ((readSum * 100) / total).toInt()
                        if (progress != lastProgress) {
                            val cancelIntent = notificationHandler.createCancelIntent()
                            notificationHandler.notifyExtractProgress(progress, cancelIntent)
                            lastProgress = progress
                        }
                    }
                }
            }
        } ?: throw IllegalStateException("无法打开文件")

        Log.d(TAG, "File copied successfully: ${destFile.length()} bytes")
    }

    /**
     * 下载文件到本地缓存（服务器支持 Range 时断点续传）
     */
    private suspend fun downloadFile(
        url: String,
        cacheFile: File,
        notificationHandler: NotificationHandler
    ) = withContext(Dispatchers.IO) {
        Log.d(TAG, "Starting download from: $url")
        val key = notificationHandler.key

        val cancelIntent = notificationHandler.createCancelIntent()
        notificationHandler.notifyDownloadProgress(0, cancelIntent)

        try {
            ResumableHttpDownloader.download(
                client = ResumableHttpDownloader.defaultClient(),
                url = url,
                destFile = cacheFile,
                isActive = { coroutineContext.isActive },
                onProgress = { progress ->
                    notificationHandler.notifyDownloadProgress(progress, cancelIntent)
                },
                onCallCreated = { call -> activeCalls[key] = call }
            )
        } finally {
            activeCalls.remove(key)
        }

        Log.d(TAG, "Download completed: ${cacheFile.path}")
    }

    /** 清理过期/超量的未完成下载 zip，保留当前任务与活跃任务缓存 */
    private suspend fun pruneDownloadCaches(
        reason: String,
        sourceFile: File,
        sourceUrl: String
    ) = withContext(Dispatchers.IO) {
        try {
            ResumableHttpDownloader.discardIfSourceChanged(sourceFile, sourceUrl)
            val protect = buildSet {
                add(sourceFile.name)
                tasks.keys.forEach { add(it.toSafeFileName() + ".zip") }
                notificationHandlers.keys.forEach { add(it.toSafeFileName() + ".zip") }
            }
            val result = ModelDownloadCache.prune(
                cacheDir = cacheDir,
                protectFileNames = protect
            )
            if (result.deletedCount > 0) {
                Log.i(
                    TAG,
                    "Pruned ${result.deletedCount} stale download cache file(s), freed=${result.freedBytes} ($reason)"
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to prune download caches ($reason)", t)
        }
    }

    /** 无进行中任务时收起固定 summary 前台通知并 stopSelf */
    private fun stopIfNoTasks(reason: String) {
        if (!tasks.isEmpty()) {
            return
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Throwable) {
            Log.w(TAG, "Error stopping foreground ($reason)", e)
        }
        try {
            nm.cancel(SUMMARY_ID)
        } catch (e: Throwable) {
            Log.w(TAG, "Error cancelling summary notification ($reason)", e)
        }
        stopSelf()
    }

    /**
     * 解压归档文件到临时目录
     * @return 模型所在的目录
     */
    private suspend fun extractArchive(
        cacheFile: File,
        key: DownloadKey,
        notificationHandler: NotificationHandler,
        pluginTarget: PluginDownloadTarget
    ): File {
        Log.d(TAG, "Starting extraction for local plugin: ${pluginTarget.providerId}")
        val base = getExternalFilesDir(null) ?: filesDir
        val tmpDir = File(base, ".tmp_extract_${key.toSafeFileName()}_${System.currentTimeMillis()}")

        if (tmpDir.exists()) {
            tmpDir.deleteRecursively()
        }
        tmpDir.mkdirs()

        val cancelIntent = notificationHandler.createCancelIntent()
        val compressedTotal = cacheFile.length()
        notificationHandler.notifyExtractProgressImmediate(0, cancelIntent)
        try {
            if (detectArchiveType(cacheFile) != ArchiveType.ZIP) {
                throw IllegalStateException(getString(R.string.error_only_zip_supported))
            }
            extractZipWithCompressedProgress(cacheFile, tmpDir, compressedTotal) { percent ->
                notificationHandler.notifyExtractProgress(percent, cancelIntent)
            }
        } catch (t: Throwable) {
            tmpDir.deleteRecursively()
            throw t
        }

        Log.d(TAG, "Extraction completed to: ${tmpDir.path}")
        return tmpDir
    }

    private data class PluginDownloadTarget(
        val providerId: ProviderId,
        val spec: LocalSherpaSpec,
        val variant: LocalModelVariantSpec
    )

    private fun resolvePluginDownloadTarget(
        providerIdRaw: String,
        variantRaw: String?
    ): PluginDownloadTarget {
        val providerId = parseProviderIdOrNull(providerIdRaw)
            ?: throw IllegalArgumentException("Invalid local plugin id: $providerIdRaw")
        val spec = AsrProviderRegistry.descriptorFor(providerId)?.localSherpaSpec
            ?: throw IllegalStateException("Local plugin not found: ${providerId.value}")
        val requested = variantRaw?.trim().orEmpty()
        val variant = LocalSherpaConfig.resolveVariant(
            spec,
            mapOf(spec.variantConfigKey to ConfigValue.StringValue(requested))
        )
        if (requested.isNotEmpty()) {
            val matched = variant.id.equals(requested, ignoreCase = true) ||
                spec.variantAliases.entries.any { (alias, target) ->
                    alias.equals(requested, ignoreCase = true) &&
                        target.equals(variant.id, ignoreCase = true)
                }
            if (!matched) {
                throw IllegalArgumentException("Unknown model variant: $requested")
            }
        }
        return PluginDownloadTarget(providerId, spec, variant)
    }

    private suspend fun verifyAndInstallPluginModel(
        tmpDir: File,
        target: PluginDownloadTarget
    ) = withContext(Dispatchers.IO) {
        val appContext = this@ModelDownloadService
        try {
            when (
                val check = GenericLocalModelResolver.verifyVariantInDir(
                    appContext,
                    target.spec,
                    target.variant,
                    tmpDir
                )
            ) {
                is LocalModelCheck.IntegrityError -> {
                    throw ModelIntegrityException(
                        getString(R.string.error_local_model_integrity_failed, check.fileName)
                    )
                }

                LocalModelCheck.Missing -> {
                    throw IllegalStateException("model files missing after extract")
                }

                is LocalModelCheck.Ready -> {
                    val outFinal = GenericLocalModelResolver.targetDir(appContext, target.spec, target.variant)
                    try {
                        AsrLocalVendorLifecycles.unload(target.providerId)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Failed to unload local plugin before install", t)
                    }
                    if (outFinal.exists()) {
                        outFinal.deleteRecursively()
                    }
                    outFinal.parentFile?.mkdirs()
                    try {
                        val renamed = tmpDir.renameTo(outFinal)
                        if (!renamed) {
                            Log.w(
                                TAG,
                                "Direct rename failed for local plugin model, falling back to recursive copy"
                            )
                            copyDirRecursively(tmpDir, outFinal)
                        }
                        val installed = GenericLocalModelResolver.resolve(appContext, target.spec, target.variant)
                        if (installed !is LocalModelCheck.Ready) {
                            if (installed is LocalModelCheck.IntegrityError) {
                                throw ModelIntegrityException(
                                    getString(R.string.error_local_model_integrity_failed, installed.fileName)
                                )
                            }
                            throw IllegalStateException("model files missing after install")
                        }
                    } catch (t: Throwable) {
                        if (outFinal.exists()) outFinal.deleteRecursively()
                        throw t
                    }
                }
            }
        } finally {
            if (tmpDir.exists()) tmpDir.deleteRecursively()
        }
    }

    private fun ensureChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_model_download),
            NotificationManager.IMPORTANCE_LOW
        )
        ch.description = getString(R.string.notif_channel_model_download_desc)
        nm.createNotificationChannel(ch)
    }

    // --- 解压与文件工具 ---

    private class CountingInputStream(private val input: java.io.InputStream) : java.io.InputStream() {
        @Volatile var bytesRead: Long = 0
            private set
        override fun read(): Int {
            val r = input.read()
            if (r >= 0) bytesRead++
            return r
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = input.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
        override fun close() = input.close()
        override fun available(): Int = input.available()
        override fun markSupported(): Boolean = input.markSupported()
        override fun mark(readlimit: Int) = input.mark(readlimit)
        override fun reset() = input.reset()
    }

    private enum class ArchiveType { ZIP, UNKNOWN }

    private fun detectArchiveType(file: File): ArchiveType = try {
        file.inputStream().use { ins ->
            val header = ByteArray(4)
            val n = ins.read(header)
            if (n >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) { // PK
                ArchiveType.ZIP
            } else {
                ArchiveType.UNKNOWN
            }
        }
    } catch (e: Throwable) {
        Log.w(TAG, "detectArchiveType failed", e)
        ArchiveType.UNKNOWN
    }

    private suspend fun extractZipWithCompressedProgress(
        file: File,
        outDir: File,
        compressedTotal: Long,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val ctx = coroutineContext
        val counting = CountingInputStream(file.inputStream().buffered(64 * 1024))
        val rootPath = outDir.canonicalPath
        val rootPrefix = rootPath.trimEnd(File.separatorChar) + File.separator
        ZipInputStream(counting).use { zis ->
            val buf = ByteArray(64 * 1024)
            var entry: ZipEntry? = zis.nextEntry
            var lastPercent = -1
            while (entry != null) {
                if (!ctx.isActive) {
                    throw CancellationException("Extraction cancelled")
                }
                val outFile = File(outDir, entry.name)
                val canonicalPath = try {
                    outFile.canonicalPath
                } catch (t: Throwable) {
                    throw IllegalStateException("Unsafe zip entry path: ${entry.name}", t)
                }
                if (canonicalPath != rootPath && !canonicalPath.startsWith(rootPrefix)) {
                    throw IllegalStateException("Unsafe zip entry path: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    java.io.BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                        var written = 0L
                        while (true) {
                            if (!ctx.isActive) {
                                throw CancellationException("Extraction cancelled")
                            }
                            val n = zis.read(buf)
                            if (n <= 0) break
                            bos.write(buf, 0, n)
                            written += n
                            if (compressedTotal > 0L) {
                                val percent = ((counting.bytesRead * 100) / compressedTotal).toInt().coerceIn(
                                    0,
                                    100
                                )
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    onProgress(percent)
                                }
                            }
                        }
                        bos.flush()
                    }
                }
                // CRC 校验在 closeEntry 时由 ZipInputStream 执行；若失败会抛异常
                zis.closeEntry()
                entry = zis.nextEntry
            }
            // 结束时确保进度到 100%
            if (ctx.isActive) {
                onProgress(100)
            }
        }
    }

    private suspend fun copyDirRecursively(src: File, dst: File) {
        withContext(Dispatchers.IO) { copyDirRecursivelyInternal(src, dst) }
    }

    private fun copyDirRecursivelyInternal(src: File, dst: File) {
        if (!src.exists()) return
        if (src.isDirectory) {
            if (!dst.exists()) dst.mkdirs()
            src.listFiles()?.forEach { child ->
                val target = File(dst, child.name)
                if (child.isDirectory) {
                    copyDirRecursivelyInternal(child, target)
                } else {
                    target.parentFile?.mkdirs()
                    child.inputStream().use { ins ->
                        java.io.BufferedOutputStream(
                            FileOutputStream(target),
                            64 * 1024
                        ).use { bos ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                bos.write(buf, 0, n)
                            }
                            bos.flush()
                        }
                    }
                }
            }
        } else {
            dst.parentFile?.mkdirs()
            src.inputStream().use { ins ->
                java.io.BufferedOutputStream(FileOutputStream(dst), 64 * 1024).use { bos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        bos.write(buf, 0, n)
                    }
                    bos.flush()
                }
            }
        }
    }

    private fun getDisplayNameFromUri(uri: android.net.Uri): String? = try {
        val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    } catch (e: Throwable) {
        Log.w(TAG, "Failed to get display name from uri: $uri", e)
        null
    }
}

/**
 * 下载任务的唯一标识符
 * 使用数据类替代字符串拼接，提供类型安全和更好的可读性
 */
data class DownloadKey(val variant: String, val url: String) {
    companion object {
        private const val SEPARATOR = "|"
        private const val MAX_LENGTH = 200

        fun fromSerializedKey(serialized: String): DownloadKey {
            val parts = serialized.split(SEPARATOR, limit = 2)
            return if (parts.size == 2) {
                DownloadKey(parts[0], parts[1])
            } else {
                DownloadKey("", serialized)
            }
        }
    }

    fun toSerializedKey(): String = (variant + SEPARATOR + url).take(MAX_LENGTH)

    fun toSafeFileName(): String = toSerializedKey().replace("[^A-Za-z0-9._-]".toRegex(), "_")

    fun notifIdForKey(): Int = 2000 + (toSerializedKey().hashCode() and 0x7fffffff) % 100000
}

internal data class VoxLockDownloadStatus(val progress: Int?, val text: String)

private class ModelIntegrityException(message: String) : IllegalStateException(message)

/**
 * 封装通知逻辑的处理器
 * 负责管理单个下载任务的通知状态，包括节流、进度更新和完成状态
 */
class NotificationHandler(
    private val context: Context,
    private val notificationManager: NotificationManager,
    val key: DownloadKey,
    private val variant: String,
    private val modelType: String,
    private val providerId: String? = null
) {
    companion object {
        private const val THROTTLE_INTERVAL_MS = 500L
        private const val CHANNEL_ID = "model_download"
        private const val GROUP_ID = "model_download_group"
    }

    private var lastProgress: Int = -1
    private var lastNotifyTime: Long = 0L

    private val notifId: Int = key.notifIdForKey()
    private var title: String = getTitleForVariant()

    /**
     * 创建取消下载的 PendingIntent
     */
    fun createCancelIntent(): PendingIntent = PendingIntent.getService(
        context,
        key.hashCode(),
        Intent(context, ModelDownloadService::class.java).apply {
            action = "com.brycewg.asrkb.action.MODEL_DOWNLOAD_CANCEL"
            putExtra("key", key.toSerializedKey())
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /**
     * 通知下载进度（带节流）
     */
    fun notifyDownloadProgress(progress: Int, cancelIntent: PendingIntent) {
        val text = when (modelType) {
            ModelDownloadService.MODEL_TYPE_VOXLOCK ->
                context.getString(R.string.voxlock_download_progress, progress)
            else -> context.getString(R.string.local_plugin_download_status_downloading, progress)
        }
        notifyProgress(
            progress = progress,
            text = text,
            indeterminate = false,
            ongoing = true,
            done = false,
            action = cancelIntent,
            throttle = true
        )
    }

    /**
     * 通知解压进度（带百分比与节流）
     */
    fun notifyExtractProgress(progress: Int, cancelIntent: PendingIntent) {
        val text = context.getString(
            R.string.local_plugin_download_status_extracting_progress,
            progress
        )
        notifyProgress(
            progress = progress,
            text = text,
            indeterminate = false,
            ongoing = true,
            done = false,
            action = cancelIntent,
            throttle = true
        )
    }

    /**
     * 立即切换为确定型解压进度（不节流），用于首次从转圈切换为0%
     */
    fun notifyExtractProgressImmediate(progress: Int, cancelIntent: PendingIntent) {
        val text = context.getString(
            R.string.local_plugin_download_status_extracting_progress,
            progress
        )
        notifyProgress(
            progress = progress,
            text = text,
            indeterminate = false,
            ongoing = true,
            done = false,
            action = cancelIntent,
            throttle = false,
            force = true
        )
    }

    /**
     * 通知下载成功
     */
    fun notifySuccess(text: String) {
        notifyProgress(
            progress = 100,
            text = text,
            indeterminate = false,
            ongoing = false,
            done = true,
            throttle = false,
            force = true
        )
    }

    /**
     * 通知下载失败
     */
    fun notifyFailed(text: String) {
        notifyProgress(
            progress = 0,
            text = text,
            indeterminate = false,
            ongoing = false,
            done = true,
            throttle = false,
            force = true
        )
    }

    private fun notifyProgress(
        progress: Int,
        text: String,
        indeterminate: Boolean = false,
        ongoing: Boolean = false,
        done: Boolean = false,
        action: PendingIntent? = null,
        throttle: Boolean = false,
        force: Boolean = false
    ) {
        // 节流：避免高频刷新被系统丢弃
        if (!force && throttle) {
            if (shouldThrottle(progress, indeterminate)) {
                return
            }
        }

        updateThrottleState(progress)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.cloud_arrow_down)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_ID)
            .setOngoing(ongoing && !done)

        if (!done) {
            builder.setProgress(100, if (indeterminate) 0 else progress, indeterminate)
            action?.let {
                builder.addAction(0, context.getString(R.string.btn_cancel), it)
            }
        } else {
            builder.setProgress(0, 0, false)
        }

        // 点击跳转设置页
        val pi = PendingIntent.getActivity(
            context,
            key.hashCode() + 1,
            Intent(context, SettingsHostActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.setContentIntent(pi)

        notificationManager.notify(notifId, builder.build())
        if (modelType == ModelDownloadService.MODEL_TYPE_VOXLOCK && ongoing && !done) {
            ModelDownloadService.updateVoxLockDownload(variant, VoxLockDownloadStatus(progress, text))
        }
    }

    private fun shouldThrottle(progress: Int, indeterminate: Boolean): Boolean {
        val now = System.currentTimeMillis()

        // 进度未变化且非不定进度，直接丢弃
        if (progress == lastProgress && !indeterminate) {
            return true
        }

        // 距离上次通知小于阈值，丢弃
        if (now - lastNotifyTime < THROTTLE_INTERVAL_MS) {
            return true
        }

        return false
    }

    private fun updateThrottleState(progress: Int) {
        lastProgress = progress
        lastNotifyTime = System.currentTimeMillis()
    }

    private fun getTitleForVariant(): String = when (modelType) {
        ModelDownloadService.MODEL_TYPE_VOXLOCK -> {
            val label = if (VoxLockModel.fromId(variant) == VoxLockModel.Official) R.string.voxlock_official else R.string.voxlock_distilled
            "VoxLock · ${context.getString(label).substringBefore('\n')}"
        }
        else -> localPluginTitle()
    }

    private fun localPluginTitle(): String {
        val rawId = providerId.orEmpty()
        val descriptor = parseProviderIdOrNull(rawId)?.let(AsrProviderRegistry::descriptorFor)
        val name = descriptor?.displayName?.resolveText(context)?.takeIf { it.isNotBlank() }
            ?: rawId
        return context.getString(R.string.notif_local_plugin_title, name)
    }
}
