package com.brycewg.asrkb.ui

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.floating.FloatingAsrService
import com.brycewg.asrkb.ui.floating.FloatingImeHints

/**
 * 无障碍服务,用于悬浮球语音识别后将文本插入到当前焦点的输入框中
 */
class AsrAccessibilityService :
    AccessibilityService(),
    SensorEventListener {

    override fun attachBaseContext(newBase: Context?) {
        val wrapped = newBase?.let { LocaleHelper.wrap(it) }
        super.attachBaseContext(wrapped ?: newBase)
    }

    /**
     * 焦点输入框上下文：用于在悬浮球语音识别期间进行"前缀 + 预览 + 后缀"的拼接写入。
     * - prefix：选区前文本
     * - suffix：选区后文本
     */
    internal data class FocusContext(val prefix: String, val suffix: String)

    internal class EditTarget(
        private val service: AsrAccessibilityService,
        private val node: AccessibilityNodeInfo,
        val text: String,
        val start: Int,
        val end: Int
    ) {
        val packageName: String? = node.packageName?.toString()
        val original: String get() = if (start == end) text else text.substring(start, end)

        fun isSameEditor(service: AsrAccessibilityService, node: AccessibilityNodeInfo): Boolean = this.service === service &&
            this.node == node &&
            packageName == node.packageName?.toString()

        @Suppress("DEPRECATION")
        fun release() = node.recycle()
    }

    internal enum class InsertPath(val id: String) {
        IME("ime"),
        SET_TEXT("set_text"),
        PASTE("paste"),
        CLIPBOARD("clipboard");

        val ok: Boolean get() = this != CLIPBOARD
    }

    companion object {
        private const val TAG = "AsrAccessibilityService"
        private const val CLIPBOARD_RESTORE_DELAY_MS = 5_000L

        private var instance: AsrAccessibilityService? = null

        fun refreshShakeSensor() {
            instance?.updateShakeSensorRegistration()
        }

        fun isEnabled(): Boolean = instance != null

        internal fun getCurrentFocusContext(): FocusContext? = try {
            instance?.withDeliveryTarget { node ->
                if (node.isEditable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) {
                    readFocusContext(node)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read focused text for preview", e)
            null
        }

        internal fun readCurrentEditorText(maxChars: Int = 1500): AccessibilityEditorText? {
            val service = instance ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    val inputMethod = service.getInputMethod()
                    val editorInfo = inputMethod?.currentInputEditorInfo
                    if (editorInfo != null &&
                        !ExternalEditorPrivacy.isEligible(editorInfo.inputType, editorInfo.imeOptions)
                    ) {
                        return null
                    }
                    val conn = inputMethod?.currentInputConnection
                    if (editorInfo == null || conn == null) {
                        Log.w(TAG, "Accessibility input method unavailable for editor context; falling back to node")
                    } else {
                        val surrounding = conn.getSurroundingText(maxChars, maxChars, 0)
                        if (surrounding != null) {
                            val text = surrounding.text.toString()
                            val start = minOf(surrounding.selectionStart, surrounding.selectionEnd)
                                .coerceIn(0, text.length)
                            val end = maxOf(surrounding.selectionStart, surrounding.selectionEnd)
                                .coerceIn(start, text.length)
                            return AccessibilityEditorText(text, start..end)
                        }
                        Log.w(TAG, "Surrounding text unavailable; falling back to node")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to read editor text via accessibility input method", e)
                }
            }
            return try {
                readCurrentEditorTextFromNode(service)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read accessibility editor context", e)
                null
            }
        }

        private fun readCurrentEditorTextFromNode(
            service: AsrAccessibilityService
        ): AccessibilityEditorText? {
            service.withDeliveryTarget { node ->
                if (service.isEditableLike(node)) AccessibilityEditorText.read(node) else null
            }?.let { return it }

            val windows = service.windows ?: return null
            for (window in windows) {
                if (window == null ||
                    window.type != AccessibilityWindowInfo.TYPE_APPLICATION ||
                    (!window.isFocused && !window.isActive)
                ) {
                    continue
                }
                val root = window.root ?: continue
                try {
                    val node = service.findFocusedEditableNode(root) ?: continue
                    try {
                        AccessibilityEditorText.read(node)?.let { return it }
                    } finally {
                        if (node !== root) {
                            @Suppress("DEPRECATION")
                            node.recycle()
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to read editor text from application window", t)
                } finally {
                    @Suppress("DEPRECATION")
                    root.recycle()
                }
            }
            return null
        }

        internal fun getCurrentEditTarget(): EditTarget? = try {
            instance?.let { service ->
                service.withDeliveryTarget { node ->
                    if (!node.refresh() || !service.isSafeEditTarget(node)) return@withDeliveryTarget null
                    val text = readFocusedText(node)
                    val start = minOf(node.textSelectionStart, node.textSelectionEnd)
                    val end = maxOf(node.textSelectionStart, node.textSelectionEnd)
                    if (start !in 0..text.length || end !in start..text.length) return@withDeliveryTarget null
                    val original = if (start == end) text else text.substring(start, end)
                    if (original.isBlank()) return@withDeliveryTarget null
                    @Suppress("DEPRECATION")
                    EditTarget(service, AccessibilityNodeInfo.obtain(node), text, start, end)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read accessibility edit target", e)
            null
        }

        internal fun replaceEditedText(
            context: Context,
            target: EditTarget,
            text: String,
            compatibilityWrite: Boolean
        ): InsertPath {
            val service = instance
            try {
                service?.writeEditedText(target, text, compatibilityWrite)?.let { return logWrite(it) }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to replace accessibility edit target", e)
            }
            service?.cancelClipboardRestore()
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(sensitiveTextClip("AI Edit", text))
            Toast.makeText(context, R.string.floating_ai_edit_manual_replace, Toast.LENGTH_SHORT).show()
            return logWrite(InsertPath.CLIPBOARD, "edit_target_or_write_unavailable")
        }

        /**
         * 获取当前活动窗口的包名（尽力而为）。
         */
        internal fun getActiveWindowPackage(): String? {
            val service = instance ?: return null
            return try {
                val ws = service.windows
                if (ws != null) {
                    var candidate: String? = null
                    for (w in ws) {
                        try {
                            if (w == null) continue
                            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                                (w.isActive || w.isFocused)
                            ) {
                                val r = w.root
                                val p = r?.packageName?.toString()
                                if (!p.isNullOrEmpty()) return p
                            }
                            // 记录一个非 IME 的候选（用于兜底）
                            if (candidate == null &&
                                w.type == AccessibilityWindowInfo.TYPE_APPLICATION
                            ) {
                                val r2 = w.root
                                val p2 = r2?.packageName?.toString()
                                if (!p2.isNullOrEmpty()) candidate = p2
                            }
                        } catch (e: Throwable) {
                            Log.e(TAG, "Error getting package from window", e)
                        }
                    }
                    if (!candidate.isNullOrEmpty()) return candidate
                }

                // 再回退：rootInActiveWindow（可能是 IME，但总比空好）
                val root = service.rootInActiveWindow
                val pkg = root?.packageName?.toString()
                if (!pkg.isNullOrEmpty()) return pkg
                null
            } catch (e: Throwable) {
                Log.e(TAG, "Error getting active window package", e)
                null
            }
        }

        internal fun getForegroundAppPackage(): String? = instance?.refreshForegroundAppPackage()

        internal fun getRecentForegroundAppPackage(): String? = instance?.let { service ->
            service.refreshForegroundAppPackage()
            service.recentForegroundAppPackage
        }

        internal fun writePreview(text: String, focus: FocusContext): Boolean = try {
            instance?.writeSetText(text, focus) == true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write accessibility preview", e)
            false
        }

        internal fun rollbackPreview(text: String, focus: FocusContext) {
            try {
                instance?.withDeliveryTarget { node ->
                    if (readFocusedText(node) == focus.prefix + text + focus.suffix) {
                        setTextAndCursor(node, focus.prefix + focus.suffix, focus.prefix.length)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to roll back accessibility preview", e)
            }
        }

        internal fun insertText(
            context: Context,
            text: String,
            focus: FocusContext?,
            compatibilityWrite: Boolean,
            hasWrittenPreview: Boolean
        ): InsertPath {
            val service = instance
            var reason = "a11y_disabled"
            if (service != null) {
                try {
                    if (!compatibilityWrite) {
                        if (service.writeSetText(text, focus)) return logWrite(InsertPath.SET_TEXT)
                        reason = "set_text_failed_after_preview"
                    }
                    if (compatibilityWrite || !hasWrittenPreview) {
                        if (service.tryCommitViaA11yIme(text)) return logWrite(InsertPath.IME)
                        if (service.pasteText(text)) return logWrite(InsertPath.PASTE)
                        reason = "paste_failed"
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to deliver accessibility text", e)
                    reason = e.javaClass.simpleName
                }
                service.cancelClipboardRestore()
            }

            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("ASR Result", text))
            Toast.makeText(context, R.string.floating_asr_paste_manually, Toast.LENGTH_SHORT).show()
            return logWrite(InsertPath.CLIPBOARD, reason)
        }

        private fun logWrite(path: InsertPath, reason: String? = null): InsertPath {
            DebugLogManager.log(
                "insert",
                "write",
                mapOf("ok" to path.ok, "path" to path.id, "reason" to reason)
            )
            return path
        }

        private fun readFocusedText(node: AccessibilityNodeInfo): String = if (node.isShowingHintText) {
            ""
        } else {
            node.text?.toString().orEmpty()
        }

        private fun readFocusContext(node: AccessibilityNodeInfo): FocusContext {
            val text = readFocusedText(node)
            val start = node.textSelectionStart.takeIf { it >= 0 }?.coerceAtMost(text.length) ?: text.length
            val end = node.textSelectionEnd.takeIf { it >= 0 }?.coerceAtMost(text.length) ?: text.length
            return FocusContext(text.substring(0, minOf(start, end)), text.substring(maxOf(start, end)))
        }

        private fun setTextAndCursor(node: AccessibilityNodeInfo, text: String, cursor: Int): Boolean {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false

            try {
                setSelection(node, cursor, cursor)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to move cursor after writing accessibility text", e)
            }
            return true
        }

        private fun setSelection(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean {
            val selection = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
            }
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
        }

        private fun sensitiveTextClip(label: String, text: String): ClipData {
            val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                "android.content.extra.IS_SENSITIVE"
            }
            return ClipData.newPlainText(label, text).apply {
                description.extras = PersistableBundle().apply { putBoolean(sensitiveKey, true) }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "Accessibility service connected")
        DebugLogManager.log("a11y", "service_connected")
        updateShakeSensorRegistration()
        // 刚连接时推送一次当前输入场景状态
        try {
            handler.post {
                refreshForegroundAppPackage()
                tryDispatchImeVisibilityHint()
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error posting initial IME visibility hint", e)
        }
    }

    override fun onDestroy() {
        unregisterShakeSensor()
        cancelClipboardRestore()
        super.onDestroy()
        instance = null
        Log.d(TAG, "Accessibility service destroyed")
        DebugLogManager.log("a11y", "service_destroyed")
        com.brycewg.asrkb.ui.floating.PrivilegedAccessibilityRecovery.requestCheck(this)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val sensorManager: SensorManager by lazy(LazyThreadSafetyMode.NONE) {
        getSystemService(SENSOR_SERVICE) as SensorManager
    }
    private val accelerometer: Sensor? by lazy(LazyThreadSafetyMode.NONE) {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }
    private var shakeSensorRegistered = false
    private val shakeDetector = ShakeRecordingDetector()
    private var pendingClipboardRestore: Runnable? = null
    private var recentForegroundAppPackage: String? = null
    private val prefsOrNull: Prefs? by lazy(LazyThreadSafetyMode.NONE) {
        try {
            Prefs(this)
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting preferences", e)
            null
        }
    }
    private var pendingCheck = false
    private var lastImeSceneActive: Boolean? = null
    private var lastImeWindowVisible: Boolean? = null
    private var lastEditableFocusAt: Long = 0L
    private val holdAfterFocusMs: Long = 600L
    private var lastA11yAggEmitAt: Long = 0L
    private var aggWinStateChanged: Int = 0
    private var aggWinContentChanged: Int = 0
    private var aggViewFocused: Int = 0
    private var aggTextSelChanged: Int = 0
    private var aggTextChanged: Int = 0
    private var aggWindowsChanged: Int = 0

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 现用于辅助判断"仅在输入法面板显示时显示悬浮球"的场景
        // 为避免频繁遍历树，做轻量节流
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
        ) {
            refreshForegroundAppPackage()
        }

        if (DebugLogManager.isRecording()) {
            // 事件计数（1s 聚合输出一次）
            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> aggWinStateChanged++
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> aggWinContentChanged++
                AccessibilityEvent.TYPE_VIEW_FOCUSED -> aggViewFocused++
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> aggTextSelChanged++
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> aggTextChanged++
                AccessibilityEvent.TYPE_WINDOWS_CHANGED -> aggWindowsChanged++
            }
            maybeEmitA11yAgg()
        }

        if (!isRelevantEventType(event.eventType)) {
            return
        }
        if (isOwnPackageContentChange(event)) {
            return
        }

        if (!pendingCheck) {
            pendingCheck = true
            handler.postDelayed({
                pendingCheck = false
                tryDispatchImeVisibilityHint()
            }, 70)
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            return false
        }

        val prefs = prefsOrNull ?: return false
        if (!prefs.volumeKeyRecordingEnabled) return false
        val action = volumeKeyActionFor(prefs.volumeKeyRecordingMode, event.keyCode) ?: return false
        if (!isImeSceneActiveForRecordingTrigger()) return false

        dispatchRecordingAction(action)
        return true
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val prefs = prefsOrNull ?: return
        if (!prefs.shakeRecordingEnabled) return

        val values = event.values
        if (values.size < 3) return
        val sensitivity = Prefs.ShakeRecordingSensitivity.fromId(prefs.shakeRecordingSensitivity)
        val trigger = shakeDetector.onAccelerometerSample(
            ax = values[0],
            ay = values[1],
            az = values[2],
            sensitivity = sensitivity
        ) ?: return
        if (!isImeSceneActiveForRecordingTrigger()) return

        shakeDetector.markTriggered()
        if (DebugLogManager.isRecording()) {
            DebugLogManager.log(
                category = "a11y",
                event = "shake_trigger",
                data = mapOf(
                    "sensitivity" to trigger.sensitivityId,
                    "peakG" to trigger.peakG,
                    "reversals" to trigger.reversals,
                    "windowMs" to trigger.windowMs,
                    "peakThresholdG" to sensitivity.peakThresholdG,
                    "minReversals" to sensitivity.minReversals
                )
            )
        }
        dispatchRecordingAction(FloatingAsrService.ACTION_SHAKE_RECORDING_TOGGLE)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateShakeSensorRegistration() {
        val shouldRegister = prefsOrNull?.shakeRecordingEnabled == true
        if (shouldRegister && !shakeSensorRegistered) {
            val sensor = accelerometer ?: run {
                Log.w(TAG, "Accelerometer unavailable; shake recording disabled at runtime")
                return
            }
            shakeSensorRegistered = sensorManager.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_UI
            )
            if (shakeSensorRegistered) {
                shakeDetector.reset()
            }
        } else if (!shouldRegister) {
            unregisterShakeSensor()
        }
    }

    private fun unregisterShakeSensor() {
        if (!shakeSensorRegistered) return
        sensorManager.unregisterListener(this)
        shakeSensorRegistered = false
        shakeDetector.reset()
    }

    /**
     * 判断事件类型是否与输入法可见性检测相关。
     */
    private fun isRelevantEventType(eventType: Int): Boolean = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
        eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
        eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
        eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED ||
        eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
        eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED

    private fun isOwnPackageContentChange(event: AccessibilityEvent): Boolean {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return false
        return event.packageName?.toString() == packageName
    }

    private fun tryDispatchImeVisibilityHint() {
        val prefs = prefsOrNull ?: return
        if (!shouldCheckImeVisibility(prefs)) return

        val now = System.currentTimeMillis()
        val hasFocus = hasEditableFocusNow()
        if (hasFocus) lastEditableFocusAt = now

        val winVisible = isImeWindowVisible()
        maybeDispatchImeWindowHiddenStop(winVisible)

        val active = determineImeSceneActive(now)
        updateImeVisibilityState(active)
    }

    /**
     * 键盘窗口可见性边沿（与 holdByFocus 解耦）。
     * 场景活跃会因焦点 hold 在窗口消失后仍保持 true；
     * 更多输入方式共享的「键盘消失停录」以 TYPE_INPUT_METHOD 窗口消失为边沿。
     */
    private fun maybeDispatchImeWindowHiddenStop(winVisible: Boolean) {
        val prev = lastImeWindowVisible
        lastImeWindowVisible = winVisible
        if (prev != true || winVisible) return
        DebugLogManager.logBase(
            category = "a11y",
            event = "ime_window_hidden",
            data = mapOf(
                "prevWinVisible" to true,
                "winVisible" to false
            )
        )
        dispatchRecordingAction(FloatingAsrService.ACTION_IME_WINDOW_HIDDEN_STOP_RECORDING)
    }

    private fun maybeEmitA11yAgg() {
        val now = System.currentTimeMillis()
        if (now - lastA11yAggEmitAt >= 1000L) {
            lastA11yAggEmitAt = now
            val pkg = try {
                getActiveWindowPackage()
            } catch (_: Throwable) {
                null
            } ?: ""
            val d = mapOf(
                "pkgTop" to pkg,
                "winStateChanged" to aggWinStateChanged,
                "winContentChanged" to aggWinContentChanged,
                "viewFocused" to aggViewFocused,
                "textSelChanged" to aggTextSelChanged,
                "textChanged" to aggTextChanged,
                "windowsChanged" to aggWindowsChanged
            )
            DebugLogManager.log("a11y", "events", d)
            aggWinStateChanged = 0
            aggWinContentChanged = 0
            aggViewFocused = 0
            aggTextSelChanged = 0
            aggTextChanged = 0
            aggWindowsChanged = 0
        }
    }

    /**
     * 判断是否需要检测输入法可见性。
     */
    private fun shouldCheckImeVisibility(prefs: Prefs): Boolean {
        // 启用悬浮球、音量键或摇一摇录音时均进行检测：
        // - 开启“仅在键盘显示时显示悬浮球”用于显隐控制（已有逻辑）
        // - 关闭该开关时用于半隐联动（键盘/焦点出现浮现，收起回半隐）
        // - 音量键和摇一摇录音严格依赖同一份 IME 场景状态
        return prefs.floatingAsrEnabled || prefs.volumeKeyRecordingEnabled || prefs.shakeRecordingEnabled
    }

    /**
     * 根据当前状态判断输入法场景是否活跃。
     */
    private fun determineImeSceneActive(now: Long): Boolean {
        val mWindow = isImeWindowVisible()
        val hold = (now - lastEditableFocusAt <= holdAfterFocusMs)
        return mWindow || hold
    }

    /**
     * 更新输入法可见性状态，并在状态变化时通知相关服务。
     */
    private fun updateImeVisibilityState(active: Boolean) {
        val prev = lastImeSceneActive
        if (prev == null || prev != active) {
            lastImeSceneActive = active
            if (DebugLogManager.isRecording()) {
                DebugLogManager.log(
                    category = "ime",
                    event = if (active) "scene_active" else "scene_inactive",
                    data = mapOf(
                        "by" to "a11y",
                        "pkg" to (getActiveWindowPackage() ?: "")
                    )
                )
                // 附带一次决策解释
                try {
                    val snapshot = buildImeDecisionSnapshot()
                    DebugLogManager.log("ime", "check", snapshot)
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to log IME decision snapshot", e)
                }
            }
            notifyFloatingServices(active)
        }
    }

    private fun buildImeDecisionSnapshot(): Map<String, Any> {
        val now = System.currentTimeMillis()
        val winVisible = isImeWindowVisible()
        val imePkgDetected = isImePackageDetected()
        val holdByFocus = (now - lastEditableFocusAt <= holdAfterFocusMs)
        val activePkg = getActiveWindowPackage()
        val strategyUsed = if (winVisible) {
            "ime_window"
        } else if (holdByFocus) {
            "hold_focus"
        } else {
            "none"
        }
        val resultActive = (winVisible || holdByFocus)
        return mapOf(
            "winVisible" to winVisible,
            "imePkgDetected" to imePkgDetected,
            "holdByFocus" to holdByFocus,
            "strategyUsed" to strategyUsed,
            "activePkg" to (activePkg ?: ""),
            "resultActive" to resultActive
        )
    }

    /**
     * 通知悬浮服务输入法可见性变化。
     */
    private fun notifyFloatingServices(visible: Boolean) {
        try {
            val action = if (visible) FloatingImeHints.ACTION_HINT_IME_VISIBLE else FloatingImeHints.ACTION_HINT_IME_HIDDEN
            try {
                val i = Intent(this, FloatingAsrService::class.java).apply { this.action = action }
                startService(i)
            } catch (e: Throwable) {
                Log.e(TAG, "Error notifying FloatingAsrService", e)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error notifying floating services", e)
        }
    }

    private fun isImeSceneActiveForRecordingTrigger(): Boolean {
        val now = System.currentTimeMillis()
        // 同步窗口边沿状态，避免摇一摇/音量键触发时尚未记下「窗口曾可见」。
        maybeDispatchImeWindowHiddenStop(isImeWindowVisible())
        val active = determineImeSceneActive(now)
        updateImeVisibilityState(active)
        return active
    }

    private fun volumeKeyActionFor(mode: String, keyCode: Int): String? = when (mode) {
        Prefs.VOLUME_KEY_MODE_UP_TOGGLE ->
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) FloatingAsrService.ACTION_VOLUME_KEY_TOGGLE else null
        Prefs.VOLUME_KEY_MODE_DOWN_TOGGLE ->
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) FloatingAsrService.ACTION_VOLUME_KEY_TOGGLE else null
        Prefs.VOLUME_KEY_MODE_UP_START_DOWN_STOP -> when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> FloatingAsrService.ACTION_VOLUME_KEY_START
            KeyEvent.KEYCODE_VOLUME_DOWN -> FloatingAsrService.ACTION_VOLUME_KEY_STOP
            else -> null
        }
        Prefs.VOLUME_KEY_MODE_DOWN_START_UP_STOP -> when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> FloatingAsrService.ACTION_VOLUME_KEY_START
            KeyEvent.KEYCODE_VOLUME_UP -> FloatingAsrService.ACTION_VOLUME_KEY_STOP
            else -> null
        }
        else -> null
    }

    private fun dispatchRecordingAction(action: String) {
        try {
            val i = Intent(this, FloatingAsrService::class.java).apply { this.action = action }
            startService(i)
        } catch (e: Throwable) {
            Log.e(TAG, "Error dispatching recording action", e)
        }
    }

    override fun onInterrupt() {
        // 服务被中断
    }

    private fun refreshForegroundAppPackage(): String? {
        val applicationWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val window = applicationWindows.firstOrNull { it.isFocused }
            ?: applicationWindows.firstOrNull { it.isActive }
            ?: return null
        val root = window.root ?: return null
        val foreground = try {
            root.packageName?.toString()
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        } ?: return null

        if (foreground == packageName || foreground == "com.android.systemui" || foreground == "android") return null
        if (foreground == recentForegroundAppPackage) return foreground

        val imeManager = getSystemService(InputMethodManager::class.java)
        if (imeManager.inputMethodList.any { it.packageName == foreground }) return null
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(foreground)
        if (packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) return null

        recentForegroundAppPackage = foreground
        return foreground
    }

    private inline fun <T> withDeliveryTarget(action: (AccessibilityNodeInfo) -> T): T? {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        try {
            return action(node)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun writeSetText(text: String, focus: FocusContext?): Boolean = withDeliveryTarget { node ->
        val parts = focus ?: readFocusContext(node)
        setTextAndCursor(node, parts.prefix + text + parts.suffix, parts.prefix.length + text.length)
    } == true

    private fun isSafeEditTarget(node: AccessibilityNodeInfo): Boolean {
        if (!node.isFocused || !node.isEditable || node.isPassword) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && node.isAccessibilityDataSensitive) {
            return false
        }
        val type = node.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
                    variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
                    variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> true
        }
    }

    private fun writeEditedText(target: EditTarget, text: String, compatibilityWrite: Boolean): InsertPath? = withDeliveryTarget { node ->
        if (!matchesEditTarget(node, target, target.start, target.end)) return@withDeliveryTarget null
        if (target.start != target.end) {
            replaceSelection(node, text)?.let { return@withDeliveryTarget it }
            if (text.isEmpty()) {
                val updated = target.text.substring(0, target.start) + target.text.substring(target.end)
                if (setTextAndCursor(node, updated, target.start)) {
                    return@withDeliveryTarget InsertPath.SET_TEXT
                }
            }
            return@withDeliveryTarget null
        }
        if (!compatibilityWrite && setTextAndCursor(node, text, text.length)) {
            return@withDeliveryTarget InsertPath.SET_TEXT
        }

        // commitText 和 ACTION_PASTE 替换当前选区，全文写回前必须确认全选成功。
        if (!setSelection(node, 0, target.text.length)) return@withDeliveryTarget null
        withDeliveryTarget { selectedNode ->
            if (matchesEditTarget(selectedNode, target, 0, target.text.length)) {
                replaceSelection(selectedNode, text)
            } else {
                null
            }
        }
    }

    private fun matchesEditTarget(
        node: AccessibilityNodeInfo,
        target: EditTarget,
        start: Int,
        end: Int
    ): Boolean = target.isSameEditor(this, node) &&
        node.refresh() &&
        isSafeEditTarget(node) &&
        readFocusedText(node) == target.text &&
        minOf(node.textSelectionStart, node.textSelectionEnd) == start &&
        maxOf(node.textSelectionStart, node.textSelectionEnd) == end

    private fun replaceSelection(node: AccessibilityNodeInfo, text: String): InsertPath? = when {
        tryCommitViaA11yIme(text, node.packageName?.toString()) -> InsertPath.IME
        pasteText(node, text) -> InsertPath.PASTE
        else -> null
    }

    private fun pasteText(text: String): Boolean {
        cancelClipboardRestore()
        return withDeliveryTarget { node -> pasteText(node, text) } == true
    }

    private fun pasteText(node: AccessibilityNodeInfo, text: String): Boolean {
        cancelClipboardRestore()
        val clipboard = getSystemService(ClipboardManager::class.java)
        val previous = try {
            clipboard.primaryClip
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read clipboard before accessibility paste", e)
            null
        }
        clipboard.setPrimaryClip(sensitiveTextClip("ASR Paste", text))
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasted && previous != null) {
            scheduleClipboardRestore(clipboard, previous, text)
        }
        return pasted
    }

    private fun cancelClipboardRestore() {
        pendingClipboardRestore?.let { handler.removeCallbacks(it) }
        pendingClipboardRestore = null
    }

    private fun scheduleClipboardRestore(clipboard: ClipboardManager, previous: ClipData, text: String) {
        val task = Runnable {
            pendingClipboardRestore = null
            try {
                val current = clipboard.primaryClip
                if (current?.itemCount == 1 && current.getItemAt(0).text?.toString() == text) {
                    clipboard.setPrimaryClip(previous)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to restore clipboard after accessibility paste", e)
            }
        }
        pendingClipboardRestore = task
        handler.postDelayed(task, CLIPBOARD_RESTORE_DELAY_MS)
    }

    private fun findFocusedEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { f ->
            if (isEditableLike(f)) return f
            @Suppress("DEPRECATION")
            f.recycle()
        }
        return findEditableNodeRecursive(root)
    }

    private fun findEditableNodeRecursive(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused && isEditableLike(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findEditableNodeRecursive(child)
            if (result != null) {
                @Suppress("DEPRECATION")
                child.recycle()
                return result
            }
            @Suppress("DEPRECATION")
            child.recycle()
        }
        return null
    }

    private fun isEditableLike(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString() ?: ""
        if (cls.contains("EditText", ignoreCase = true)) return true
        if (nodeHasAction(node, AccessibilityNodeInfo.ACTION_SET_TEXT)) return true
        if (nodeHasAction(node, AccessibilityNodeInfo.ACTION_PASTE)) return true
        return false
    }

    private fun nodeHasAction(node: AccessibilityNodeInfo, action: Int): Boolean = try {
        val list = node.actionList
        list?.any { it.id == action } == true
    } catch (e: Throwable) {
        Log.e(TAG, "Error checking node actions", e)
        false
    }

    private fun tryCommitViaA11yIme(text: String, expectedPackage: String? = null): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val inputMethod = getInputMethod() ?: return false
            if (expectedPackage != null && inputMethod.currentInputEditorInfo?.packageName != expectedPackage) {
                return false
            }
            val connection = inputMethod.currentInputConnection ?: return false
            connection.commitText(text, 1, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to commit text via accessibility input connection", e)
            false
        }
    }

    private fun hasEditableFocusNow(): Boolean {
        return try {
            // 严格判断：仅当存在“已聚焦且可编辑”的节点时返回 true
            // 优先在应用窗口中寻找（避免 IME 窗口干扰）
            val ws = windows
            if (ws != null) {
                for (w in ws) {
                    try {
                        if (w?.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                        val root = w.root ?: continue
                        val node = findFocusedEditableNode(root)
                        if (node != null) {
                            @Suppress("DEPRECATION")
                            node.recycle()
                            return true
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "Error checking editable focus in app window", t)
                    }
                }
            }

            // 回退：rootInActiveWindow
            val root = rootInActiveWindow ?: return false
            val node = findFocusedEditableNode(root)
            val ok = node != null
            if (node != null) {
                @Suppress("DEPRECATION")
                node.recycle()
            }
            ok
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking editable focus", e)
            false
        }
    }

    private fun isImeWindowVisible(): Boolean {
        return try {
            val ws = windows ?: return false
            for (w in ws) {
                try {
                    if (w?.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        // 更稳健的可见性判断：
                        // 1) root 存在；或 2) bounds 面积 > 0；或 3) active/focused 任一为真
                        val root = w.root
                        if (root != null) return true
                        val r = Rect()
                        try {
                            w.getBoundsInScreen(r)
                        } catch (_: Throwable) {}
                        if (r.width() > 0 && r.height() > 0) return true
                        if (w.isActive || w.isFocused) return true
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error checking window visibility", e)
                }
            }
            false
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking IME window visibility", e)
            false
        }
    }

    private fun isImePackageDetected(): Boolean {
        return try {
            val ws = windows ?: return false
            for (w in ws) {
                try {
                    if (w?.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        val pkg = w.root?.packageName?.toString()
                        if (!pkg.isNullOrEmpty()) return true
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error checking IME package", e)
                }
            }
            false
        } catch (e: Throwable) {
            Log.e(TAG, "Error detecting IME package", e)
            false
        }
    }
}
