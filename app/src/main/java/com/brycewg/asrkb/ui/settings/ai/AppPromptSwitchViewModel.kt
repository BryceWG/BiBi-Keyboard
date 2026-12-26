package com.brycewg.asrkb.ui.settings.ai

import android.content.Context
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import com.brycewg.asrkb.store.AppPromptMapping
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.PromptPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 应用专属 Prompt 设置页面的 ViewModel
 */
class AppPromptSwitchViewModel : ViewModel() {

    companion object {
        private const val TAG = "AppPromptSwitchVM"
    }

    // UI 状态
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _mappings = MutableStateFlow<List<AppPromptMapping>>(emptyList())
    val mappings: StateFlow<List<AppPromptMapping>> = _mappings.asStateFlow()

    private val _promptPresets = MutableStateFlow<List<PromptPreset>>(emptyList())
    val promptPresets: StateFlow<List<PromptPreset>> = _promptPresets.asStateFlow()

    private var prefsRef: Prefs? = null

    private fun prefs(context: Context): Prefs = Prefs(context.applicationContext).also {
        prefsRef = it
    }

    /**
     * 初始化状态，从 Prefs 加载
     */
    fun initialize(context: Context) {
        try {
            val prefs = prefs(context)
            _enabled.value = prefs.appPromptSwitchEnabled
            _mappings.value = prefs.getAppPromptMappings()
            _promptPresets.value = prefs.getPromptPresets()
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to initialize state", e)
        }
    }

    /**
     * 刷新 Prompt 预设列表（当从其他页面返回时调用）
     */
    fun refreshPromptPresets(context: Context) {
        try {
            val prefs = prefs(context)
            _promptPresets.value = prefs.getPromptPresets()
            // 清理无效的映射（promptId 不存在的）
            cleanupInvalidMappings(context)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to refresh prompt presets", e)
        }
    }

    /**
     * 清理无效的映射（promptId 对应的预设已被删除）
     */
    private fun cleanupInvalidMappings(context: Context) {
        try {
            val prefs = prefs(context)
            val presets = _promptPresets.value
            val validIds = presets.map { it.id }.toSet()
            val currentMappings = _mappings.value
            val validMappings = currentMappings.filter { it.promptId in validIds }
            if (validMappings.size != currentMappings.size) {
                _mappings.value = validMappings
                prefs.setAppPromptMappings(validMappings)
                Log.d(TAG, "Cleaned up ${currentMappings.size - validMappings.size} invalid mappings")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to cleanup invalid mappings", e)
        }
    }

    /**
     * 切换功能开关。
     *
     * 开启时若缺少无障碍权限仅返回提示请求，但开关仍会保存为开启：
     * 本机前台应用识别需要无障碍服务，远程语音服务传入的 context.app 不需要。
     *
     * @return 若开启时未授予无障碍服务则返回 [PermissionRequest.ACCESSIBILITY]
     */
    fun toggleEnabled(context: Context, enabled: Boolean): PermissionRequest? {
        try {
            val prefs = prefs(context)
            _enabled.value = enabled
            prefs.appPromptSwitchEnabled = enabled
            Log.d(TAG, "App prompt switch toggled: $enabled")
            if (enabled && !isAccessibilityServiceEnabled(context)) {
                Log.w(TAG, "Toggle: missing accessibility permission")
                return PermissionRequest.ACCESSIBILITY
            }
            return null
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to toggle enabled", e)
            return null
        }
    }

    /**
     * 手动添加或更新自定义应用标识映射。
     *
     * @param appId 应用标识/包名，去除首尾空白后存入 packageName
     * @param appLabel 可选的显示名称，去除首尾空白后存入 appLabel
     * @param promptId 关联的 Prompt 预设 ID
     * @return 参数无效或写入失败时返回 false
     */
    fun addCustomAppMapping(appId: String, appLabel: String, promptId: String): Boolean {
        return try {
            val id = appId.trim()
            val label = appLabel.trim()
            val targetPromptId = promptId.trim()
            if (id.isEmpty() || targetPromptId.isEmpty()) return false
            val prefs = prefsRef ?: return false
            val current = _mappings.value.ifEmpty { prefs.getAppPromptMappings() }.toMutableList()
            val existingIndex = current.indexOfFirst { it.packageName.equals(id, ignoreCase = true) }
            if (existingIndex >= 0) {
                val existing = current[existingIndex]
                current[existingIndex] = existing.copy(
                    promptId = targetPromptId,
                    appLabel = label
                )
            } else {
                current.add(AppPromptMapping(id, targetPromptId, label))
            }
            prefs.setAppPromptMappings(current)
            _mappings.value = current
            Log.d(TAG, "Saved custom app prompt mapping")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save custom app prompt mapping", e)
            false
        }
    }

    /**
     * 检查无障碍服务是否已启用
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedComponentName = "${context.packageName}/com.brycewg.asrkb.ui.AsrAccessibilityService"
        val enabledServicesSetting = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to check accessibility service", e)
            return false
        }
        return enabledServicesSetting?.contains(expectedComponentName) == true
    }

    internal fun updateSelectedApps(
        context: Context,
        addedApps: Map<String, String>,
        removedPackages: Set<String>
    ): Boolean {
        val current = _mappings.value.filterNot { it.packageName in removedPackages }
        val existingPackages = current.mapTo(mutableSetOf()) { it.packageName }
        val newApps = addedApps.filterKeys { it !in existingPackages }
        val updated = if (newApps.isEmpty()) {
            current
        } else {
            val promptId = _promptPresets.value.firstOrNull()?.id
            if (promptId.isNullOrBlank()) return false
            current + newApps.map { (packageName, label) -> AppPromptMapping(packageName, promptId, label) }
        }
        prefs(context).setAppPromptMappings(updated)
        _mappings.value = updated
        return true
    }

    /**
     * 删除应用映射
     */
    fun removeMapping(context: Context, packageName: String) {
        try {
            val prefs = prefs(context)
            val current = _mappings.value.toMutableList()
            val removed = current.removeAll { it.packageName == packageName }
            if (removed) {
                _mappings.value = current
                prefs.setAppPromptMappings(current)
                Log.d(TAG, "Removed mapping: $packageName")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to remove mapping", e)
        }
    }

    /**
     * 更新应用映射的 Prompt
     */
    fun updateMappingPrompt(context: Context, packageName: String, newPromptId: String) {
        try {
            val prefs = prefs(context)
            val current = _mappings.value.toMutableList()
            val idx = current.indexOfFirst { it.packageName == packageName }
            if (idx >= 0) {
                val old = current[idx]
                current[idx] = old.copy(promptId = newPromptId)
                _mappings.value = current
                prefs.setAppPromptMappings(current)
                Log.d(TAG, "Updated mapping: $packageName -> $newPromptId")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to update mapping prompt", e)
        }
    }

    /**
     * 权限请求类型
     */
    enum class PermissionRequest {
        ACCESSIBILITY
    }
}
