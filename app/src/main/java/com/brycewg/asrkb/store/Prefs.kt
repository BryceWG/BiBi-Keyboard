/**
 * 偏好设置存取入口（SharedPreferences facade）。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.LocaleList
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AudioQualityMode
import com.brycewg.asrkb.asr.BackupAsrLocalResidency
import com.brycewg.asrkb.asr.GeminiAsrMode
import com.brycewg.asrkb.asr.GeminiTranscribeModelCatalog
import com.brycewg.asrkb.asr.LlmReasoningThreshold
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.clipboard.ClipboardSyncReceiveMode
import com.brycewg.asrkb.imebridge.ImeBridgeRuntimeShutdown
import java.security.SecureRandom
import kotlin.reflect.KProperty
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONObject

internal fun resolveRecordingAutoStopMode(
    storedModeId: String?,
    legacySilenceEnabled: Boolean
): Prefs.RecordingAutoStopMode {
    if (storedModeId == null) {
        return if (legacySilenceEnabled) {
            Prefs.RecordingAutoStopMode.SILENCE
        } else {
            Prefs.RecordingAutoStopMode.MANUAL
        }
    }
    return Prefs.RecordingAutoStopMode.fromId(storedModeId)
}

internal enum class ProviderHideResult {
    HIDDEN,
    BLOCKED_PRIMARY,
    CONFIRM_DISABLE_BACKUP
}

// 统一的新旧 ProviderId 解析口径：合法未安装 ID 保留，格式损坏的 ID 视同缺失。
internal fun parseProviderIdOrNull(raw: String?): ProviderId? {
    val normalized = raw?.trim().orEmpty()
    if (normalized.isEmpty()) return null
    return try {
        ProviderId(normalized)
    } catch (_: IllegalArgumentException) {
        null
    }
}

class Prefs(context: Context) {
    /**
     * 摇一摇灵敏度：检测器读取本枚举全部字段（峰值阈值 / 时间窗 / 所需反转次数 / 冷却）。
     * 从灵敏到迟钝单调变难；勿只改文案不改参数。
     *
     * @param peakThresholdG 单轴线性加速度峰值（单位 g）达到才计为一次半程
     * @param windowMs 反转计数滑动窗口
     * @param minReversals 窗口内所需方向反转次数（来回摇，非单次冲击）
     * @param cooldownMs 触发后冷却，避免一次摇动连开连关
     */
    enum class ShakeRecordingSensitivity(
        val id: String,
        val peakThresholdG: Float,
        val windowMs: Long,
        val minReversals: Int,
        val cooldownMs: Long
    ) {
        VERY_SENSITIVE("very_sensitive", 0.55f, 1000L, 2, 900L),
        SENSITIVE("sensitive", 0.85f, 900L, 2, 1000L),
        DEFAULT("default", 1.20f, 850L, 2, 1100L),
        CONSERVATIVE("conservative", 1.70f, 800L, 3, 1200L),
        VERY_CONSERVATIVE("very_conservative", 2.30f, 750L, 3, 1300L);

        companion object {
            fun fromId(id: String?): ShakeRecordingSensitivity = entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }

    enum class RecordingAutoStopMode(val id: String) {
        MANUAL("manual"),
        SILENCE("silence"),
        MAX_DURATION("max_duration");

        companion object {
            fun fromId(id: String?): RecordingAutoStopMode = entries.firstOrNull { it.id == id } ?: MANUAL
        }
    }

    enum class RecordingFeedbackMode(
        val id: String,
        val soundEnabled: Boolean,
        val vibrationEnabled: Boolean
    ) {
        OFF("off", false, false),
        SOUND("sound", true, false),
        VIBRATION("vibration", false, true),
        SOUND_AND_VIBRATION("sound_and_vibration", true, true);

        companion object {
            fun fromId(id: String): RecordingFeedbackMode = entries.first { it.id == id }

            fun fromLegacyEnabled(enabled: Boolean): RecordingFeedbackMode = if (enabled) SOUND_AND_VIBRATION else OFF
        }
    }

    internal val appContext = context.applicationContext
    private val sp = appContext.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)
    init {
        PrefsInitTasks.run(appContext, sp)
    }

    // --- JSON 配置：宽松模式（容忍未知键，优雅处理格式错误）---
    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    // --- 小工具：统一的偏好项委托，减少重复 getter/setter 代码 ---
    private fun stringPref(key: String, default: String = "") = object {
        @Suppress("unused")
        operator fun getValue(thisRef: Prefs, property: KProperty<*>): String = sp.getString(key, default) ?: default

        @Suppress("unused")
        operator fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) {
            sp.edit { putString(key, value.trim()) }
        }
    }

    // 直接从 SP 读取字符串，供通用导入/导出和校验使用
    internal fun getPrefString(key: String, default: String = ""): String = sp.getString(key, default) ?: default

    internal fun containsPref(key: String): Boolean = sp.contains(key)

    internal fun setPrefString(key: String, value: String) {
        sp.edit { putString(key, value.trim()) }
    }

    internal fun getPrefBoolean(key: String, default: Boolean): Boolean = sp.getBoolean(key, default)

    internal fun setPrefBoolean(key: String, value: Boolean) {
        sp.edit { putBoolean(key, value) }
    }

    internal fun getPrefInt(key: String, default: Int): Int = sp.getInt(key, default)

    internal fun setPrefInt(key: String, value: Int) {
        sp.edit { putInt(key, value) }
    }

    internal fun getPrefFloat(key: String, default: Float): Float = sp.getFloat(key, default)

    internal fun setPrefFloat(key: String, value: Float) {
        sp.edit { putFloat(key, value) }
    }

    /** Internal runtime cache; deliberately excluded from backup/import/export. */
    internal fun getAudioSourceCache(deviceId: String): Int? = synchronized(sp) {
        val value = try {
            JSONObject(sp.getString(KEY_AUDIO_SOURCE_CACHE_JSON, "{}") ?: "{}").optInt(deviceId, -1)
        } catch (_: Throwable) {
            -1
        }
        value.takeIf {
            it == android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION ||
                it == android.media.MediaRecorder.AudioSource.MIC
        }
    }

    internal fun setAudioSourceCache(deviceId: String, source: Int) {
        if (source != android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION &&
            source != android.media.MediaRecorder.AudioSource.MIC
        ) {
            return
        }
        synchronized(sp) {
            val json = try {
                JSONObject(sp.getString(KEY_AUDIO_SOURCE_CACHE_JSON, "{}") ?: "{}")
            } catch (_: Throwable) {
                JSONObject()
            }
            json.put(deviceId, source)
            sp.edit { putString(KEY_AUDIO_SOURCE_CACHE_JSON, json.toString()) }
        }
    }

    internal fun clearAudioSourceCache(deviceId: String) {
        synchronized(sp) {
            val json = try {
                JSONObject(sp.getString(KEY_AUDIO_SOURCE_CACHE_JSON, "{}") ?: "{}")
            } catch (_: Throwable) {
                JSONObject()
            }
            json.remove(deviceId)
            sp.edit { putString(KEY_AUDIO_SOURCE_CACHE_JSON, json.toString()) }
        }
    }

    private fun normalizeAppLanguageTag(tag: String): String = when (tag.trim().lowercase()) {
        "zh", "zh-cn", "zh-hans" -> "zh-CN"
        "zh-tw", "zh-hant" -> "zh-TW"
        else -> tag.trim()
    }

    private fun createContextForLanguageTag(languageTag: String): Context {
        val normalizedTag = normalizeAppLanguageTag(languageTag)
        if (normalizedTag.isBlank()) return appContext
        val locales = LocaleListCompat.forLanguageTags(normalizedTag)
        if (locales.isEmpty) return appContext
        val tags = locales.toLanguageTags()
        if (tags.isBlank()) return appContext
        val localeList = LocaleList.forLanguageTags(tags)
        if (localeList.isEmpty) return appContext
        val config = Configuration(appContext.resources.configuration)
        config.setLocales(localeList)
        return appContext.createConfigurationContext(config)
    }

    private fun createContextForAppLanguage(): Context = createContextForLanguageTag(appLanguageTag)

    internal fun getLocalizedString(@StringRes resId: Int): String = createContextForAppLanguage().getString(resId)

    internal fun getLocalizedString(@StringRes resId: Int, vararg formatArgs: Any): String = createContextForAppLanguage().getString(resId, *formatArgs)

    private fun buildKnownDefaultPromptPresetVariants(): List<List<PromptPreset>> {
        val tags = listOf("en", "zh-CN", "zh-TW", "ja", "ar")
        return tags
            .map { buildDefaultPromptPresets(createContextForLanguageTag(it)) }
            .distinctBy { list -> list.map { Triple(it.title, it.content, it.skill) } }
    }

    var trimFinalTrailingPunct: Boolean
        get() = sp.getBoolean(KEY_TRIM_FINAL_TRAILING_PUNCT, true)
        set(value) = sp.edit { putBoolean(KEY_TRIM_FINAL_TRAILING_PUNCT, value) }

    var trimFinalTrailingPunctThreshold: Int
        get() = sp.getInt(
            KEY_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD,
            DEFAULT_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD
        ).coerceIn(
            TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_MIN,
            TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_UNLIMITED
        )
        set(value) = sp.edit {
            putInt(
                KEY_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD,
                value.coerceIn(
                    TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_MIN,
                    TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_UNLIMITED
                )
            )
        }

    // 移除：键盘内“切换输入法”按钮显示开关（按钮始终显示）

    // 输入/点击触觉反馈强度
    var hapticFeedbackLevel: Int
        get() {
            val stored = if (sp.contains(KEY_HAPTIC_FEEDBACK_LEVEL)) {
                sp.getInt(KEY_HAPTIC_FEEDBACK_LEVEL, DEFAULT_HAPTIC_FEEDBACK_LEVEL)
            } else {
                if (sp.getBoolean(KEY_MIC_HAPTIC_ENABLED, true)) {
                    HAPTIC_FEEDBACK_LEVEL_SYSTEM
                } else {
                    HAPTIC_FEEDBACK_LEVEL_OFF
                }
            }
            return stored.coerceIn(HAPTIC_FEEDBACK_LEVEL_OFF, HAPTIC_FEEDBACK_LEVEL_HEAVY)
        }
        set(value) = sp.edit {
            putInt(
                KEY_HAPTIC_FEEDBACK_LEVEL,
                value.coerceIn(HAPTIC_FEEDBACK_LEVEL_OFF, HAPTIC_FEEDBACK_LEVEL_HEAVY)
            )
        }

    // 麦克风按钮触觉反馈（兼容旧开关）
    var micHapticEnabled: Boolean
        get() = hapticFeedbackLevel != HAPTIC_FEEDBACK_LEVEL_OFF
        set(value) {
            hapticFeedbackLevel = if (value) {
                HAPTIC_FEEDBACK_LEVEL_SYSTEM
            } else {
                HAPTIC_FEEDBACK_LEVEL_OFF
            }
        }

    // 麦克风点按控制（点按开始/停止），默认关闭：使用长按说话
    var micTapToggleEnabled: Boolean
        get() = sp.getBoolean(KEY_MIC_TAP_TOGGLE_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_MIC_TAP_TOGGLE_ENABLED, value) }

    // 启动键盘面板时自动开始录音（默认关闭）
    var autoStartRecordingOnShow: Boolean
        get() = sp.getBoolean(KEY_AUTO_START_RECORDING_ON_SHOW, false)
        set(value) = sp.edit { putBoolean(KEY_AUTO_START_RECORDING_ON_SHOW, value) }

    // 语音识别（含 AI 后处理）完成后自动回车发送，默认关闭
    var autoEnterAfterAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_ENTER_AFTER_ASR, false)
        set(value) = sp.edit { putBoolean(KEY_AUTO_ENTER_AFTER_ASR, value) }

    // 输入完成（后处理结束且 composing 预览已固化）后自动切换到指定输入法，默认关闭
    var autoSwitchImeAfterAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_SWITCH_IME_AFTER_ASR, false)
        set(value) = sp.edit { putBoolean(KEY_AUTO_SWITCH_IME_AFTER_ASR, value) }

    // 键盘/悬浮球可见期间预先热启动麦克风采集，默认关闭
    var continuousCaptureEnabled: Boolean
        get() = sp.getBoolean(KEY_CONTINUOUS_CAPTURE_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_CONTINUOUS_CAPTURE_ENABLED, value) }

    // 录音时保持屏幕常亮，默认关闭
    var keepScreenOnWhileRecording: Boolean
        get() = sp.getBoolean(KEY_KEEP_SCREEN_ON_WHILE_RECORDING, false)
        set(value) = sp.edit { putBoolean(KEY_KEEP_SCREEN_ON_WHILE_RECORDING, value) }

    // 录音时音频避让（请求短时独占音频焦点以暂停/静音媒体），默认开启
    var duckMediaOnRecordEnabled: Boolean
        get() = sp.getBoolean(KEY_DUCK_MEDIA_ON_RECORD, true)
        set(value) = sp.edit { putBoolean(KEY_DUCK_MEDIA_ON_RECORD, value) }

    // 非流式识别前自动取消未检测到人声的空音频，默认关闭
    var autoCancelEmptyAudioInputEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_CANCEL_EMPTY_AUDIO_INPUT, false)
        set(value) = sp.edit { putBoolean(KEY_AUTO_CANCEL_EMPTY_AUDIO_INPUT, value) }

    // 非流式识别前自动过滤静音片段，默认关闭
    var autoFilterSilentAudioSegmentsEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_FILTER_SILENT_AUDIO_SEGMENTS, false)
        set(value) = sp.edit { putBoolean(KEY_AUTO_FILTER_SILENT_AUDIO_SEGMENTS, value) }

    var audioQualityMode: AudioQualityMode
        get() = AudioQualityMode.fromId(sp.getString(KEY_AUDIO_QUALITY_MODE, null)) ?: AudioQualityMode.Off
        set(value) = sp.edit { putString(KEY_AUDIO_QUALITY_MODE, value.id) }

    internal var voxLockModel: com.brycewg.asrkb.asr.VoxLockModel
        get() = com.brycewg.asrkb.asr.VoxLockModel.fromId(sp.getString(KEY_VOXLOCK_MODEL, null))
        set(value) = sp.edit { putString(KEY_VOXLOCK_MODEL, value.id) }

    var voxLockKeepAliveMinutes: Int
        get() = sp.getInt(KEY_VOXLOCK_KEEP_ALIVE_MINUTES, -1)
        set(value) = sp.edit { putInt(KEY_VOXLOCK_KEEP_ALIVE_MINUTES, value) }

    // 在线非流式识别上传前压缩，默认开启以节省上传体积
    var uploadAudioCompressionEnabled: Boolean
        get() = sp.getBoolean(KEY_UPLOAD_AUDIO_COMPRESSION_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_UPLOAD_AUDIO_COMPRESSION_ENABLED, value) }

    // AI 编辑默认范围：无选区时优先使用"上次识别结果"
    var aiEditDefaultToLastAsr: Boolean
        get() = sp.getBoolean(KEY_AI_EDIT_DEFAULT_TO_LAST_ASR, false)
        set(value) = sp.edit { putBoolean(KEY_AI_EDIT_DEFAULT_TO_LAST_ASR, value) }

    internal var aiEditNativeEnabled: Boolean
        get() = sp.getBoolean(KEY_AI_EDIT_NATIVE_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_AI_EDIT_NATIVE_ENABLED, value) }

    // AI 编辑是否使用自定义系统提示词，默认关闭以保持内置行为
    var aiEditCustomSystemPromptEnabled: Boolean
        get() = sp.getBoolean(KEY_AI_EDIT_CUSTOM_SYSTEM_PROMPT_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_AI_EDIT_CUSTOM_SYSTEM_PROMPT_ENABLED, value) }

    // AI 编辑系统提示词：为空时回退到内置本地化提示词
    var aiEditSystemPrompt: String
        get() = sp.getString(KEY_AI_EDIT_SYSTEM_PROMPT, "") ?: ""
        set(value) = sp.edit { putString(KEY_AI_EDIT_SYSTEM_PROMPT, value) }

    /** 返回有效的 AI 编辑系统提示词：开启自定义且内容非空时用自定义，否则用本地化内置 */
    fun getEffectiveAiEditSystemPrompt(): String {
        val custom = aiEditSystemPrompt.trim()
        return if (aiEditCustomSystemPromptEnabled && custom.isNotEmpty()) {
            custom
        } else {
            getLocalizedString(R.string.llm_edit_system_prompt)
        }
    }

    // AI 后处理：少于该字数时自动跳过（0 表示不启用）
    var postprocSkipUnderChars: Int
        get() = sp.getInt(KEY_POSTPROC_SKIP_UNDER_CHARS, 0).coerceIn(0, 1000)
        set(value) = sp.edit { putInt(KEY_POSTPROC_SKIP_UNDER_CHARS, value.coerceIn(0, 1000)) }

    // 耳机麦克风优先（自动切换到蓝牙/有线耳机麦克风），默认关闭
    var headsetMicPriorityEnabled: Boolean
        get() = sp.getBoolean(KEY_HEADSET_MIC_PRIORITY_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_HEADSET_MIC_PRIORITY_ENABLED, value) }

    // 允许外部输入法（如小企鹅）通过 AIDL 联动，默认关闭
    var externalAidlEnabled: Boolean
        get() = sp.getBoolean(KEY_EXTERNAL_AIDL_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_EXTERNAL_AIDL_ENABLED, value) }

    // 远程 ASR 服务端：默认关闭
    var remoteAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_REMOTE_ASR_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_REMOTE_ASR_ENABLED, value) }

    // 远程 ASR 服务端常驻通知开关：默认开启
    var remoteAsrNotificationEnabled: Boolean
        get() = sp.getBoolean(KEY_REMOTE_ASR_NOTIFICATION_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_REMOTE_ASR_NOTIFICATION_ENABLED, value) }

    // 远程 ASR 服务端监听端口（1024..65535）
    var remoteAsrPort: Int
        get() = sp.getInt(KEY_REMOTE_ASR_PORT, DEFAULT_REMOTE_ASR_PORT).coerceIn(
            REMOTE_ASR_PORT_MIN,
            REMOTE_ASR_PORT_MAX
        )
        set(value) = sp.edit {
            putInt(
                KEY_REMOTE_ASR_PORT,
                value.coerceIn(REMOTE_ASR_PORT_MIN, REMOTE_ASR_PORT_MAX)
            )
        }

    // 远程 ASR 服务端访问 Token：首次读取为空时自动生成 32 位随机 hex 并持久化
    var remoteAsrToken: String
        get() = ensureRemoteAsrToken()
        set(value) = sp.edit { putString(KEY_REMOTE_ASR_TOKEN, value.trim()) }

    // 允许未携带 Token 的局域网/本机请求，默认关闭
    var remoteAsrAllowNoAuth: Boolean
        get() = sp.getBoolean(KEY_REMOTE_ASR_ALLOW_NO_AUTH, false)
        set(value) = sp.edit { putBoolean(KEY_REMOTE_ASR_ALLOW_NO_AUTH, value) }

    @Synchronized
    private fun ensureRemoteAsrToken(): String {
        val existing = sp.getString(KEY_REMOTE_ASR_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = generateRemoteAsrToken()
        sp.edit { putString(KEY_REMOTE_ASR_TOKEN, generated) }
        return generated
    }

    @Synchronized
    fun regenerateRemoteAsrToken(): String {
        val generated = generateRemoteAsrToken()
        sp.edit { putString(KEY_REMOTE_ASR_TOKEN, generated) }
        return generated
    }

    private fun generateRemoteAsrToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return buildString(bytes.size * 2) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
    }

    var recordingAutoStopMode: RecordingAutoStopMode
        get() = resolveRecordingAutoStopMode(
            storedModeId = sp.getString(KEY_RECORDING_AUTO_STOP_MODE, null),
            legacySilenceEnabled = sp.getBoolean(KEY_AUTO_STOP_ON_SILENCE_ENABLED, false)
        )
        set(value) {
            sp.edit {
                putString(KEY_RECORDING_AUTO_STOP_MODE, value.id)
                putBoolean(KEY_AUTO_STOP_ON_SILENCE_ENABLED, value == RecordingAutoStopMode.SILENCE)
            }
        }

    // 最长录音时长兜底：时间窗口（ms）
    var recordingMaxDurationMs: Int
        get() = sp.getInt(
            KEY_RECORDING_MAX_DURATION_MS,
            DEFAULT_RECORDING_MAX_DURATION_MS
        ).coerceIn(RECORDING_MAX_DURATION_MIN_MS, RECORDING_MAX_DURATION_MAX_MS)
        set(value) = sp.edit {
            putInt(
                KEY_RECORDING_MAX_DURATION_MS,
                value.coerceIn(RECORDING_MAX_DURATION_MIN_MS, RECORDING_MAX_DURATION_MAX_MS)
            )
        }

    // 静音自动判停：兼容开关。新代码优先使用 [recordingAutoStopMode]。
    var autoStopOnSilenceEnabled: Boolean
        get() = recordingAutoStopMode == RecordingAutoStopMode.SILENCE
        set(value) {
            recordingAutoStopMode = if (value) {
                RecordingAutoStopMode.SILENCE
            } else {
                RecordingAutoStopMode.MANUAL
            }
        }

    // 静音自动判停：时间窗口（ms），尾部静音超过该时间则自动停止
    var autoStopSilenceWindowMs: Int
        get() = sp.getInt(
            KEY_AUTO_STOP_SILENCE_WINDOW_MS,
            DEFAULT_SILENCE_WINDOW_MS
        ).coerceIn(300, 5000)
        set(value) = sp.edit { putInt(KEY_AUTO_STOP_SILENCE_WINDOW_MS, value.coerceIn(300, 5000)) }

    // 静音自动判停：判停灵敏度（1 高 / 2 标准 / 3 低），越高越容易停录
    var autoStopSilenceSensitivity: Int
        get() = sp.getInt(
            KEY_AUTO_STOP_SILENCE_SENSITIVITY,
            DEFAULT_SILENCE_SENSITIVITY
        ).coerceIn(1, 3)
        set(value) = sp.edit { putInt(KEY_AUTO_STOP_SILENCE_SENSITIVITY, value.coerceIn(1, 3)) }

    // 键盘高度档位（1/2/3），默认中档
    var keyboardHeightTier: Int
        get() = sp.getInt(KEY_KEYBOARD_HEIGHT_TIER, 2).coerceIn(1, 3)
        set(value) = sp.edit { putInt(KEY_KEYBOARD_HEIGHT_TIER, value.coerceIn(1, 3)) }

    // 键盘底部间距（单位 dp，范围 0-100，默认 0）
    var keyboardBottomPaddingDp: Int
        get() = sp.getInt(KEY_KEYBOARD_BOTTOM_PADDING_DP, 0).coerceIn(0, 100)
        set(value) = sp.edit { putInt(KEY_KEYBOARD_BOTTOM_PADDING_DP, value.coerceIn(0, 100)) }

    // IME 悬浮键盘，默认关闭。
    var imeTabletFloatingKeyboardEnabled: Boolean
        get() = sp.getBoolean(KEY_IME_TABLET_FLOATING_KEYBOARD_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_IME_TABLET_FLOATING_KEYBOARD_ENABLED, value) }

    // 悬浮键盘位置比例（0..1），横向默认居中，纵向默认靠底。
    var imeFloatingKeyboardXFraction: Float
        get() = sp.getFloat(KEY_IME_FLOATING_KEYBOARD_X_FRACTION, 0.5f).coerceIn(0f, 1f)
        set(value) = sp.edit { putFloat(KEY_IME_FLOATING_KEYBOARD_X_FRACTION, value.coerceIn(0f, 1f)) }

    var imeFloatingKeyboardYFraction: Float
        get() = sp.getFloat(KEY_IME_FLOATING_KEYBOARD_Y_FRACTION, 1.0f).coerceIn(0f, 1f)
        set(value) = sp.edit { putFloat(KEY_IME_FLOATING_KEYBOARD_Y_FRACTION, value.coerceIn(0f, 1f)) }

    // 悬浮键盘宽度缩放比例，四角长按拖动调整。
    var imeFloatingKeyboardWidthScale: Float
        get() = normalizeImeFloatingKeyboardWidthScale(sp.getFloat(KEY_IME_FLOATING_KEYBOARD_WIDTH_SCALE, 1.0f))
        set(value) = sp.edit {
            putFloat(KEY_IME_FLOATING_KEYBOARD_WIDTH_SCALE, normalizeImeFloatingKeyboardWidthScale(value))
        }

    // 波形灵敏度（1-10，数值越大响应越明显），默认 5
    var waveformSensitivity: Int
        get() = sp.getInt(KEY_WAVEFORM_SENSITIVITY, 5).coerceIn(1, 10)
        set(value) = sp.edit { putInt(KEY_WAVEFORM_SENSITIVITY, value.coerceIn(1, 10)) }

    // 是否交换 AI 编辑与输入法切换按钮位置
    var swapAiEditWithImeSwitcher: Boolean
        get() = sp.getBoolean(KEY_SWAP_AI_EDIT_IME_SWITCHER, false)
        set(value) = sp.edit { putBoolean(KEY_SWAP_AI_EDIT_IME_SWITCHER, value) }

    // Fcitx5 联动：通过“输入法切换”键返回（隐藏自身）
    var fcitx5ReturnOnImeSwitch: Boolean
        get() = sp.getBoolean(KEY_FCITX5_RETURN_ON_SWITCHER, false)
        set(value) = sp.edit { putBoolean(KEY_FCITX5_RETURN_ON_SWITCHER, value) }

    // 键盘收起后切回上一个输入法（默认关闭）
    var returnPrevImeOnHide: Boolean
        get() = sp.getBoolean(KEY_RETURN_PREV_IME_ON_HIDE, false)
        set(value) = sp.edit { putBoolean(KEY_RETURN_PREV_IME_ON_HIDE, value) }

    // 输入法切换目标（空字符串表示使用上一个输入法）
    var imeSwitchTargetId: String
        get() = sp.getString(KEY_IME_SWITCH_TARGET_ID, "") ?: ""
        set(value) = sp.edit { putString(KEY_IME_SWITCH_TARGET_ID, value.trim()) }

    // 后台隐藏任务卡片（最近任务不显示预览图）
    var hideRecentTaskCard: Boolean
        get() = sp.getBoolean(KEY_HIDE_RECENT_TASK_CARD, false)
        set(value) = sp.edit { putBoolean(KEY_HIDE_RECENT_TASK_CARD, value) }

    // 点击常驻保活通知后打开的设置页（存路由 id；非法值由通知点击逻辑回退到默认）
    var keepAliveNotificationClickRoute: String
        get() = sp.getString(
            KEY_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE,
            DEFAULT_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE
        ) ?: DEFAULT_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE
        set(value) = sp.edit {
            putString(KEY_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE, value.trim())
        }

    // 应用内语言（空字符串表示跟随系统；如："zh-Hans"、"en"）
    var appLanguageTag: String
        get() = sp.getString(KEY_APP_LANGUAGE_TAG, "") ?: ""
        set(value) = sp.edit { putString(KEY_APP_LANGUAGE_TAG, value) }

    // 供应商推荐语言；空字符串跟随系统，不改变界面或识别语言。
    var asrRecommendationLanguageTag: String
        get() = sp.getString(KEY_ASR_RECOMMENDATION_LANGUAGE_TAG, "")!!
        set(value) = sp.edit { putString(KEY_ASR_RECOMMENDATION_LANGUAGE_TAG, value) }

    // 设置页 UI 模式（默认 Miuix）
    var settingsUiMode: String
        get() = if (sp.getString(KEY_SETTINGS_UI_MODE, DEFAULT_SETTINGS_UI_MODE) == SETTINGS_UI_MODE_MATERIAL) {
            SETTINGS_UI_MODE_MATERIAL
        } else {
            DEFAULT_SETTINGS_UI_MODE
        }
        set(value) = sp.edit {
            putString(
                KEY_SETTINGS_UI_MODE,
                if (value == SETTINGS_UI_MODE_MATERIAL) {
                    SETTINGS_UI_MODE_MATERIAL
                } else {
                    DEFAULT_SETTINGS_UI_MODE
                }
            )
        }

    // 设置页主题模式（默认跟随系统）
    var settingsThemeMode: String
        get() = when (sp.getString(KEY_SETTINGS_THEME_MODE, SETTINGS_THEME_MODE_SYSTEM)) {
            SETTINGS_THEME_MODE_LIGHT -> SETTINGS_THEME_MODE_LIGHT
            SETTINGS_THEME_MODE_DARK -> SETTINGS_THEME_MODE_DARK
            else -> SETTINGS_THEME_MODE_SYSTEM
        }
        set(value) = sp.edit {
            putString(
                KEY_SETTINGS_THEME_MODE,
                when (value) {
                    SETTINGS_THEME_MODE_LIGHT,
                    SETTINGS_THEME_MODE_DARK -> value

                    else -> SETTINGS_THEME_MODE_SYSTEM
                }
            )
        }

    internal enum class TopBarBlurMode(val id: String) {
        Off("off"),
        Frosted("frosted"),
        Progressive("progressive");

        companion object {
            fun fromId(id: String?): TopBarBlurMode? = entries.firstOrNull { it.id == id }
        }
    }

    internal var settingsTopBarBlurMode: TopBarBlurMode
        get() = TopBarBlurMode.fromId(sp.getString(KEY_SETTINGS_TOP_BAR_BLUR_MODE, null))
            ?: TopBarBlurMode.Frosted
        set(value) = sp.edit { putString(KEY_SETTINGS_TOP_BAR_BLUR_MODE, value.id) }

    // 设置首页底部导航栏悬浮胶囊样式
    var settingsFloatingBottomBarEnabled: Boolean
        get() = sp.getBoolean(KEY_SETTINGS_FLOATING_BOTTOM_BAR_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_SETTINGS_FLOATING_BOTTOM_BAR_ENABLED, value) }

    internal fun observeSettingsAppearance(onChange: () -> Unit): () -> Unit = observeSettingsPreferences(
        setOf(
            KEY_SETTINGS_TOP_BAR_BLUR_MODE,
            KEY_SETTINGS_FLOATING_BOTTOM_BAR_ENABLED
        ),
        onChange
    )

    internal fun observeSettingsPageScale(onChange: () -> Unit): () -> Unit = observeSettingsPreferences(
        setOf(KEY_SETTINGS_PAGE_SCALE),
        onChange
    )

    internal fun observePrimaryAsrProvider(onChange: () -> Unit): () -> Unit = observeSettingsPreferences(
        setOf(KEY_PRIMARY_PROVIDER_ID, KEY_ASR_VENDOR, KEY_SF_FREE_ASR_ENABLED),
        onChange
    )

    internal fun observeHiddenAsrProviders(onChange: () -> Unit): () -> Unit = observeSettingsPreferences(
        setOf(KEY_HIDDEN_PROVIDER_IDS),
        onChange
    )

    private fun observeSettingsPreferences(keys: Set<String>, onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in keys) onChange()
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        return { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // 设置页子页面横移返回手势
    var settingsSwipeBackEnabled: Boolean
        get() = sp.getBoolean(KEY_SETTINGS_SWIPE_BACK_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_SETTINGS_SWIPE_BACK_ENABLED, value) }

    internal fun observeSettingsBackGestures(onChange: () -> Unit): () -> Unit = observeSettingsPreferences(
        setOf(KEY_SETTINGS_SWIPE_BACK_ENABLED),
        onChange
    )

    // 全局界面缩放比例（0.8f - 1.2f，默认 1.0f）
    var settingsPageScale: Float
        get() = sp.getFloat(KEY_SETTINGS_PAGE_SCALE, DEFAULT_SETTINGS_PAGE_SCALE).coerceIn(
            SETTINGS_PAGE_SCALE_MIN,
            SETTINGS_PAGE_SCALE_MAX
        )
        set(value) = sp.edit {
            putFloat(
                KEY_SETTINGS_PAGE_SCALE,
                value.coerceIn(SETTINGS_PAGE_SCALE_MIN, SETTINGS_PAGE_SCALE_MAX)
            )
        }

    // 应用图标背景色（预设 id，默认跟随系统取色）
    var appIconColor: String
        get() = sp.getString(KEY_APP_ICON_COLOR, APP_ICON_COLOR_SYSTEM) ?: APP_ICON_COLOR_SYSTEM
        set(value) = sp.edit { putString(KEY_APP_ICON_COLOR, value) }

    // 应用图标造型（classic / rat / ox ...，默认常规款）
    var appIconStyle: String
        get() = sp.getString(KEY_APP_ICON_STYLE, APP_ICON_STYLE_CLASSIC) ?: APP_ICON_STYLE_CLASSIC
        set(value) = sp.edit { putString(KEY_APP_ICON_STYLE, value) }

    // 自动检查更新开关（用于“每天首次进入设置页自动检查”）
    var autoUpdateCheckEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_UPDATE_CHECK_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_AUTO_UPDATE_CHECK_ENABLED, value) }

    // 最近一次检查更新的日期（格式：yyyyMMdd，本地时区）；用于“每天首次进入设置页自动检查”
    var lastUpdateCheckDate: String by stringPref(KEY_LAST_UPDATE_CHECK_DATE, "")

    // 输入法切换悬浮球开关
    var floatingSwitcherEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_SWITCHER_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_SWITCHER_ENABLED, value) }

    // 仅在输入法面板显示时显示悬浮球
    var floatingSwitcherOnlyWhenImeVisible: Boolean
        get() = sp.getBoolean(KEY_FLOATING_ONLY_WHEN_IME_VISIBLE, true)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_ONLY_WHEN_IME_VISIBLE, value) }

    // 悬浮球透明度（0.2f - 1.0f）
    var floatingSwitcherAlpha: Float
        get() = sp.getFloat(KEY_FLOATING_SWITCHER_ALPHA, 1.0f).coerceIn(0.2f, 1.0f)
        set(value) = sp.edit { putFloat(KEY_FLOATING_SWITCHER_ALPHA, value.coerceIn(0.2f, 1.0f)) }

    // 悬浮球大小（单位 dp，范围 28 - 96，默认 44）
    var floatingBallSizeDp: Int
        get() = sp.getInt(KEY_FLOATING_BALL_SIZE_DP, DEFAULT_FLOATING_BALL_SIZE_DP).coerceIn(28, 96)
        set(value) = sp.edit { putInt(KEY_FLOATING_BALL_SIZE_DP, value.coerceIn(28, 96)) }

    // 悬浮球位置（px，屏幕坐标，-1 表示未设置）
    var floatingBallPosX: Int
        get() = sp.getInt(KEY_FLOATING_POS_X, -1)
        set(value) = sp.edit { putInt(KEY_FLOATING_POS_X, value) }

    var floatingBallPosY: Int
        get() = sp.getInt(KEY_FLOATING_POS_Y, -1)
        set(value) = sp.edit { putInt(KEY_FLOATING_POS_Y, value) }

    /**
     * 悬浮球贴边锚点：
     * - side: 0=未设置 1=左 2=右 3=底
     * - fraction: 0..1，左右贴边使用 Y 比例，底部贴边使用 X 比例（-1 表示未设置）
     * - hidden: 左右贴边时是否处于半隐
     */
    var floatingBallDockSide: Int
        get() = sp.getInt(KEY_FLOATING_DOCK_SIDE, 0)
        set(value) = sp.edit { putInt(KEY_FLOATING_DOCK_SIDE, value) }

    var floatingBallDockFraction: Float
        get() = sp.getFloat(KEY_FLOATING_DOCK_FRACTION, -1f)
        set(value) = sp.edit {
            putFloat(
                KEY_FLOATING_DOCK_FRACTION,
                if (value < 0f) -1f else value.coerceIn(0f, 1f)
            )
        }

    var floatingBallDockHidden: Boolean
        get() = sp.getBoolean(KEY_FLOATING_DOCK_HIDDEN, false)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_DOCK_HIDDEN, value) }

    internal var floatingBallGestureBindings: FloatingBallGestureBindings
        get() = sp.getString(KEY_FLOATING_BALL_GESTURES, null)
            ?.let(FloatingBallGestureBindings::decode) ?: FloatingBallGestureBindings.Default
        set(value) = sp.edit { putString(KEY_FLOATING_BALL_GESTURES, value.encode()) }

    internal var floatingMenuLayout: FloatingMenuLayout
        get() = FloatingMenuLayout.decode(sp.getString(KEY_FLOATING_MENU_LAYOUT, "").orEmpty())
        set(value) = sp.edit { putString(KEY_FLOATING_MENU_LAYOUT, value.encode()) }

    internal fun saveFloatingMenuLayout(layout: FloatingMenuLayout, bindings: FloatingBallGestureBindings) {
        sp.edit {
            putString(KEY_FLOATING_MENU_LAYOUT, layout.encode())
            putString(KEY_FLOATING_BALL_GESTURES, bindings.encode())
        }
    }

    // 悬浮球、音量键、摇一摇共享的录音设置
    var floatingRecordingScreenAnimEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_RECORDING_SCREEN_ANIM, true)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_RECORDING_SCREEN_ANIM, value) }

    var floatingRecordingStatusToastEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_RECORDING_STATUS_TOAST, true)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_RECORDING_STATUS_TOAST, value) }

    var floatingRecordingStopOnImeHidden: Boolean
        get() = sp.getBoolean(KEY_FLOATING_RECORDING_STOP_ON_IME_HIDDEN, true)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_RECORDING_STOP_ON_IME_HIDDEN, value) }

    var floatingRecordingFeedbackMode: RecordingFeedbackMode
        get() = RecordingFeedbackMode.fromId(
            getPrefString(KEY_FLOATING_RECORDING_FEEDBACK_MODE, RecordingFeedbackMode.OFF.id)
        )
        set(value) = sp.edit { putString(KEY_FLOATING_RECORDING_FEEDBACK_MODE, value.id) }

    // 悬浮球语音识别模式开关
    var floatingAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_ASR_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_ASR_ENABLED, value) }

    // 音量键录音模式：通过无障碍服务在 IME 场景内监听音量键
    var volumeKeyRecordingEnabled: Boolean
        get() = sp.getBoolean(KEY_VOLUME_KEY_RECORDING_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_VOLUME_KEY_RECORDING_ENABLED, value) }

    var volumeKeyRecordingMode: String
        get() = normalizeVolumeKeyRecordingMode(
            sp.getString(
                KEY_VOLUME_KEY_RECORDING_MODE,
                VOLUME_KEY_MODE_UP_TOGGLE
            )
        )
        set(value) = sp.edit { putString(KEY_VOLUME_KEY_RECORDING_MODE, normalizeVolumeKeyRecordingMode(value)) }

    // 无障碍摇一摇录音：仅在输入法场景活跃时响应，并复用悬浮录音 toggle。
    var shakeRecordingEnabled: Boolean
        get() = sp.getBoolean(KEY_SHAKE_RECORDING_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_SHAKE_RECORDING_ENABLED, value) }

    var shakeRecordingSensitivity: String
        get() = ShakeRecordingSensitivity.fromId(
            sp.getString(KEY_SHAKE_RECORDING_SENSITIVITY, ShakeRecordingSensitivity.DEFAULT.id)
        ).id
        set(value) = sp.edit {
            putString(
                KEY_SHAKE_RECORDING_SENSITIVITY,
                ShakeRecordingSensitivity.fromId(value).id
            )
        }

    // 悬浮球：前台保活开关
    var floatingKeepAliveEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_KEEP_ALIVE_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_KEEP_ALIVE_ENABLED, value) }

    // 悬浮球：Porter / Shizuku / root 增强保活（后台限制放行与独立进程守护）
    var floatingKeepAlivePrivilegedEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_KEEP_ALIVE_PRIVILEGED_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_FLOATING_KEEP_ALIVE_PRIVILEGED_ENABLED, value) }

    internal var floatingWriteCompatibilityPackages: String
        get() = sp.getString(KEY_FLOATING_WRITE_COMPATIBILITY_PACKAGES, null) ?: DEFAULT_FLOATING_WRITE_COMPATIBILITY_PACKAGES
        set(value) = sp.edit { putString(KEY_FLOATING_WRITE_COMPATIBILITY_PACKAGES, value) }

    // 输入法 Hook 模块总开关：可见性 / 文字插入 / PCM / 剪贴板 Actor，默认关闭
    var floatingImeBridgeEnabled: Boolean
        get() = sp.getBoolean(KEY_FLOATING_IME_BRIDGE_ENABLED, false)
        set(value) {
            val previous = sp.getBoolean(KEY_FLOATING_IME_BRIDGE_ENABLED, false)
            sp.edit { putBoolean(KEY_FLOATING_IME_BRIDGE_ENABLED, value) }
            if (previous && !value) {
                ImeBridgeRuntimeShutdown.onMasterEnabledChanged(false)
            }
        }

    // 兼容旧备份键：自 v4.1.1 起曾作为独立 PCM 子开关；现由总开关统一门控
    var imeBridgePcmRecordingEnabled: Boolean
        get() = sp.getBoolean(KEY_IME_BRIDGE_PCM_RECORDING_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_IME_BRIDGE_PCM_RECORDING_ENABLED, value) }

    // LLM后处理设置（旧版单一字段；当存在多配置且已选择活动项时仅作回退）
    var translationPreloadEnabled: Boolean
        get() = sp.getBoolean(KEY_TRANSLATION_PRELOAD, false)
        set(value) {
            sp.edit { putBoolean(KEY_TRANSLATION_PRELOAD, value) }
        }

    var translationKeepAliveMinutes: Int
        get() = sp.getInt(KEY_TRANSLATION_KEEP_ALIVE, 5)
        set(value) {
            sp.edit { putInt(KEY_TRANSLATION_KEEP_ALIVE, value) }
        }

    var translationEnabled: Boolean
        get() = sp.getBoolean(KEY_TRANSLATION_ENABLED, false)
        set(value) {
            sp.edit { putBoolean(KEY_TRANSLATION_ENABLED, value) }
        }

    var translationVendor: String by stringPref(KEY_TRANSLATION_VENDOR, "foxlet")
    var translationOnlineSourceLanguage: String by stringPref(KEY_TRANSLATION_ONLINE_SOURCE, "auto")
    var translationSourceLanguage: String by stringPref(KEY_TRANSLATION_SOURCE, "zh-Hans")
    var translationTargetLanguage: String by stringPref(KEY_TRANSLATION_TARGET, "en")

    var postProcessEnabled: Boolean
        get() = sp.getBoolean(KEY_POSTPROC_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_POSTPROC_ENABLED, value) }

    // AI 后处理：将当前输入框光标前后文本作为参考上下文，默认关闭
    var postprocInputContextEnabled: Boolean
        get() = sp.getBoolean(KEY_POSTPROC_INPUT_CONTEXT_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_POSTPROC_INPUT_CONTEXT_ENABLED, value) }

    // 语音识别：将当前输入框光标前后文本作为辅助识别上下文，默认开启
    var asrInputContextEnabled: Boolean
        get() = sp.getBoolean(KEY_ASR_INPUT_CONTEXT_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_ASR_INPUT_CONTEXT_ENABLED, value) }

    // AI 后处理：后处理结果打字机效果（仅影响流式预览展示），默认开启
    var postprocTypewriterEnabled: Boolean
        get() = sp.getBoolean(KEY_POSTPROC_TYPEWRITER_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_POSTPROC_TYPEWRITER_ENABLED, value) }

    var llmEndpoint: String
        get() = sp.getString(KEY_LLM_ENDPOINT, DEFAULT_LLM_ENDPOINT) ?: DEFAULT_LLM_ENDPOINT
        set(value) = sp.edit { putString(KEY_LLM_ENDPOINT, value.trim()) }

    var llmApiKey: String
        get() = sp.getString(KEY_LLM_API_KEY, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_API_KEY, value.trim()) }

    var llmModel: String
        get() = sp.getString(KEY_LLM_MODEL, DEFAULT_LLM_MODEL) ?: DEFAULT_LLM_MODEL
        set(value) = sp.edit { putString(KEY_LLM_MODEL, value.trim()) }

    var llmTemperature: Float
        get() = sp.getFloat(KEY_LLM_TEMPERATURE, DEFAULT_LLM_TEMPERATURE)
        set(value) = sp.edit { putFloat(KEY_LLM_TEMPERATURE, value) }

    // 多 LLM 配置（OpenAI 兼容 API）
    var llmProvidersJson: String
        get() = sp.getString(KEY_LLM_PROVIDERS, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_PROVIDERS, value) }

    var activeLlmId: String
        get() = sp.getString(KEY_LLM_ACTIVE_ID, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_ACTIVE_ID, value) }

    var llmRequestModesJson: String
        get() = sp.getString(KEY_LLM_REQUEST_MODES, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_REQUEST_MODES, value) }

    fun getLlmRequestMode(capabilityKey: String): LlmRequestMode? = PrefsLlmRequestModeStore.get(this, json, capabilityKey)

    fun setLlmRequestMode(capabilityKey: String, mode: LlmRequestMode) = PrefsLlmRequestModeStore.set(this, json, capabilityKey, mode)

    // 数字/符号小键盘：中文标点模式（true=中文形态，false=英文/ASCII 形态）
    var numpadCnPunctEnabled: Boolean
        get() = sp.getBoolean(KEY_NUMPAD_CN_PUNCT, true)
        set(value) = sp.edit { putBoolean(KEY_NUMPAD_CN_PUNCT, value) }

    @Serializable
    data class LlmProvider(
        val id: String,
        val name: String,
        val endpoint: String,
        val apiKey: String,
        val model: String,
        val temperature: Float,
        val models: List<String> = emptyList(),
        val enableReasoning: Boolean = false,
        val reasoningCharThreshold: Int? = null,
        val useCustomReasoningParams: Boolean = false,
        val reasoningParamsOnJson: String = "",
        val reasoningParamsOffJson: String = ""
    ) {
        fun resolvedReasoningCharThreshold(): Int = LlmReasoningThreshold.resolve(reasoningCharThreshold, enableReasoning)

        fun withReasoningCharThreshold(threshold: Int): LlmProvider {
            val coerced = LlmReasoningThreshold.coerce(threshold)
            return copy(
                reasoningCharThreshold = coerced,
                enableReasoning = coerced == LlmReasoningThreshold.ALWAYS
            )
        }
    }

    @Serializable
    enum class LlmRequestMode(val id: String) {
        STREAMING("streaming"),
        NON_STREAMING("non_streaming");

        companion object {
            fun fromId(id: String): LlmRequestMode? = entries.firstOrNull { it.id == id }
        }
    }

    @Serializable
    data class OpenAiAsrProvider(
        val id: String,
        val name: String,
        val endpoint: String,
        val apiKey: String,
        val model: String,
        val streamingEnabled: Boolean = false,
        val useCompletions: Boolean = false,
        val usePrompt: Boolean = false,
        val prompt: String = "",
        val language: String = ""
    )

    fun getLlmProviders(): List<LlmProvider> = PrefsLlmProviderStore.getLlmProviders(this, json)

    fun setLlmProviders(list: List<LlmProvider>) = PrefsLlmProviderStore.setLlmProviders(this, json, list)

    fun getActiveLlmProvider(): LlmProvider? = PrefsLlmProviderStore.getActiveLlmProvider(this, json)

    // 已弃用：单一提示词。保留用于向后兼容/迁移。
    var llmPrompt: String
        get() = sp.getString(KEY_LLM_PROMPT, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_PROMPT, value) }

    // 多个预设提示词，包含标题和活动选择
    var promptPresetsJson: String
        get() = sp.getString(KEY_LLM_PROMPT_PRESETS, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_PROMPT_PRESETS, value) }

    var activePromptId: String
        get() = sp.getString(KEY_LLM_PROMPT_ACTIVE_ID, "") ?: ""
        set(value) = sp.edit { putString(KEY_LLM_PROMPT_ACTIVE_ID, value) }

    fun getPromptPresets(): List<PromptPreset> {
        val legacyPrompt = llmPrompt.trim()
        val defaults = buildDefaultPromptPresets(createContextForAppLanguage())
        val knownDefaultVariants = buildKnownDefaultPromptPresetVariants()
        var initializedFromDefaults = false
        // 如果未设置预设，初始化默认预设
        if (promptPresetsJson.isBlank()) {
            initializedFromDefaults = true
            setPromptPresets(defaults)
            // 将第一个设为活动状态
            if (activePromptId.isBlank()) activePromptId = defaults.firstOrNull()?.id ?: ""
            return PromptPresetMigrations.migrateLegacyPromptIfNeeded(
                prefs = this,
                current = defaults,
                localizedDefaults = defaults,
                knownDefaultVariants = knownDefaultVariants,
                legacyPrompt = legacyPrompt,
                initializedFromDefaults = initializedFromDefaults
            )
        }
        val parsed = try {
            val list = json.decodeFromString<List<PromptPreset>>(promptPresetsJson)
            list.ifEmpty { defaults }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse PromptPresets JSON", e)
            defaults
        }
        val remapped = PromptPresetMigrations.remapLegacyDefaultPresetIdsIfNeeded(
            prefs = this,
            current = parsed,
            localizedDefaults = defaults,
            knownDefaultVariants = knownDefaultVariants
        )
        val migrated = PromptPresetMigrations.migrateLegacyPromptIfNeeded(
            prefs = this,
            current = remapped,
            localizedDefaults = defaults,
            knownDefaultVariants = knownDefaultVariants,
            legacyPrompt = legacyPrompt,
            initializedFromDefaults = initializedFromDefaults
        )
        val synced = PromptPresetMigrations.syncDefaultsForLanguageIfNeeded(
            prefs = this,
            current = migrated,
            localizedDefaults = defaults,
            knownDefaultVariants = knownDefaultVariants
        )
        if (synced != parsed) {
            setPromptPresets(synced)
        }
        return synced
    }

    fun setPromptPresets(list: List<PromptPreset>) {
        try {
            promptPresetsJson = json.encodeToString(list)
            // 确保活动ID有效
            if (list.none { it.id == activePromptId }) {
                activePromptId = list.firstOrNull()?.id ?: ""
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize PromptPresets", e)
        }
    }

    /**
     * 获取当前选中的完整 prompt 预设对象。
     * 回退顺序：选中的预设 -> 第一个预设
     */
    val activePromptPreset: PromptPreset?
        get() {
            val presets = getPromptPresets()
            val id = activePromptId
            return presets.firstOrNull { it.id == id }
                ?: presets.firstOrNull()
        }

    /**
     * 获取当前选中预设的 prompt 内容。
     * 回退顺序：选中的预设 -> 第一个预设（保证始终有值）
     */
    val activePromptContent: String
        get() {
            val presets = getPromptPresets()
            val id = activePromptId
            val legacyPrompt = llmPrompt.trim().takeIf { it.isNotEmpty() }
            return presets.firstOrNull { it.id == id }?.content
                ?: presets.firstOrNull()?.content
                ?: legacyPrompt
                ?: ""
        }

    /**
     * 当前选中预设的标题。回退顺序与 [activePromptContent] 一致：选中预设，否则第一条。
     */
    val activePromptTitle: String
        get() {
            val presets = getPromptPresets()
            val id = activePromptId
            return presets.firstOrNull { it.id == id }?.title
                ?: presets.firstOrNull()?.title
                ?: ""
        }

    // ========== 应用专属 Prompt 配置 ==========

    /** 应用专属 Prompt 功能开关 */
    var appPromptSwitchEnabled: Boolean
        get() = sp.getBoolean(KEY_APP_PROMPT_SWITCH_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_APP_PROMPT_SWITCH_ENABLED, value) }

    /** 应用 Prompt 映射列表 JSON */
    var appPromptMappingsJson: String
        get() = sp.getString(KEY_APP_PROMPT_MAPPINGS, "") ?: ""
        set(value) = sp.edit { putString(KEY_APP_PROMPT_MAPPINGS, value) }

    /** 获取应用 Prompt 映射列表 */
    fun getAppPromptMappings(): List<AppPromptMapping> {
        if (appPromptMappingsJson.isBlank()) return emptyList()
        return try {
            json.decodeFromString<List<AppPromptMapping>>(appPromptMappingsJson)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse AppPromptMappings JSON", e)
            emptyList()
        }
    }

    /** 设置应用 Prompt 映射列表 */
    fun setAppPromptMappings(list: List<AppPromptMapping>) {
        try {
            appPromptMappingsJson = json.encodeToString(list)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize AppPromptMappings", e)
        }
    }

    /**
     * 根据包名获取映射的 Prompt ID。
     * @return 对应的 promptId，若未配置则返回 null
     */
    fun getPromptIdForPackage(packageName: String): String? = getAppPromptMappings().firstOrNull { it.packageName == packageName }?.promptId

    /**
     * 根据包名获取映射的 Prompt 内容。
     * @return 对应的 prompt 内容，若未配置或 promptId 无效则返回 null
     */
    fun getPromptContentForPackage(packageName: String): String? {
        val promptId = getPromptIdForPackage(packageName) ?: return null
        return getPromptPresets().firstOrNull { it.id == promptId }?.content
    }

    /**
     * 根据应用包名或显示名称解析映射的 Prompt ID。
     * 优先使用包名（忽略大小写）匹配；未命中时再用应用名匹配 appLabel 或 packageName（忽略大小写）。
     */
    fun getPromptIdForApp(appId: String?, appName: String? = null): String? {
        val normalizedId = appId?.trim().orEmpty()
        val mappings = getAppPromptMappings()
        if (normalizedId.isNotEmpty()) {
            mappings.firstOrNull { it.packageName.equals(normalizedId, ignoreCase = true) }
                ?.let { return it.promptId }
        }
        val normalizedName = appName?.trim().orEmpty()
        if (normalizedName.isNotEmpty()) {
            mappings.firstOrNull {
                it.appLabel.equals(normalizedName, ignoreCase = true) ||
                    it.packageName.equals(normalizedName, ignoreCase = true)
            }?.let { return it.promptId }
        }
        return null
    }

    // ========== 自动选择提示词（润色模式） ==========

    /** 自动选择开关。默认关闭。 */
    var promptAutoSelectEnabled: Boolean
        get() = sp.getBoolean(KEY_PROMPT_AUTO_SELECT_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_PROMPT_AUTO_SELECT_ENABLED, value) }

    /**
     * 候选 ID 集合。首次读取时初始化为“基础文本润色 + 跳过润色”并落盘。
     */
    fun getPromptSelectionCandidateIds(): List<String> = PromptSelectionStore.candidateIds(this, getPromptPresets())

    fun setPromptSelectionCandidateIds(ids: List<String>) {
        PromptSelectionStore.writeStoredIds(this, ids)
    }

    /** 候选集合在当前预设列表中的解析结果（现存/已删除/缺 skill）。 */
    internal fun getPromptSelectionCandidateState(): PromptSelectionStore.CandidateState = PromptSelectionStore.candidateState(this, getPromptPresets())

    /** 分类模型引用。默认跟随默认润色模型。 */
    var promptSelectorModelRef: LlmFeatureModelRef
        get() = PromptSelectionStore.readModelRef(this)
        set(value) = PromptSelectionStore.writeModelRef(this, value)

    var jevTypesafeApiKey: String
        get() = sp.getString(KEY_JEV_TYPESAFE_API_KEY, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_TYPESAFE_API_KEY, value.trim()) }

    var jevClassifierProvider: JevClassifierProvider
        get() = JevClassifierProvider.fromId(sp.getString(KEY_JEV_PROVIDER, "").orEmpty())
            ?: JevClassifierProvider.TYPESAFE
        set(value) = sp.edit { putString(KEY_JEV_PROVIDER, value.id) }

    var jevConfidenceThreshold: Float
        get() = normalizeJevConfidenceThreshold(
            sp.getFloat(KEY_JEV_CONFIDENCE_THRESHOLD, DEFAULT_JEV_CONFIDENCE_THRESHOLD)
        )
        set(value) = sp.edit {
            putFloat(KEY_JEV_CONFIDENCE_THRESHOLD, normalizeJevConfidenceThreshold(value))
        }

    var jevGeminiApiKey: String by stringPref(KEY_JEV_GEMINI_API_KEY)

    var jevGeminiModel: String by stringPref(KEY_JEV_GEMINI_MODEL)

    var jevLiquidApiKey: String by stringPref(KEY_JEV_LIQUID_API_KEY)

    var jevLiquidModel: String by stringPref(KEY_JEV_LIQUID_MODEL)

    var jevBasetenApiKey: String by stringPref(KEY_JEV_BASETEN_API_KEY)

    var jevBasetenModel: String by stringPref(KEY_JEV_BASETEN_MODEL)

    var jevOpenRouterApiKey: String
        get() = sp.getString(KEY_JEV_OPENROUTER_API_KEY, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_OPENROUTER_API_KEY, value.trim()) }

    var jevOpenRouterModel: String
        get() = sp.getString(KEY_JEV_OPENROUTER_MODEL, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_OPENROUTER_MODEL, value.trim()) }

    var jevCloudflareApiKey: String
        get() = sp.getString(KEY_JEV_CLOUDFLARE_API_KEY, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_CLOUDFLARE_API_KEY, value.trim()) }

    var jevCloudflareModel: String
        get() = sp.getString(KEY_JEV_CLOUDFLARE_MODEL, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_CLOUDFLARE_MODEL, value.trim()) }

    var jevCloudflareAccountId: String
        get() = sp.getString(KEY_JEV_CLOUDFLARE_ACCOUNT_ID, "") ?: ""
        set(value) = sp.edit { putString(KEY_JEV_CLOUDFLARE_ACCOUNT_ID, value.trim()) }

    var jevCustomEndpoint: String by stringPref(KEY_JEV_CUSTOM_ENDPOINT)

    var jevCustomApiKey: String by stringPref(KEY_JEV_CUSTOM_API_KEY)

    var jevCustomModel: String by stringPref(KEY_JEV_CUSTOM_MODEL)

    // 语音预置信息（触发短语 -> 替换内容）
    var speechPresetsJson: String
        get() = sp.getString(KEY_SPEECH_PRESETS, "") ?: ""
        set(value) = sp.edit { putString(KEY_SPEECH_PRESETS, value) }

    var activeSpeechPresetId: String
        get() = sp.getString(KEY_SPEECH_PRESET_ACTIVE_ID, "") ?: ""
        set(value) = sp.edit { putString(KEY_SPEECH_PRESET_ACTIVE_ID, value) }

    fun getSpeechPresets(): List<SpeechPreset> = SpeechPresetStore.getSpeechPresets(this, json)

    fun setSpeechPresets(list: List<SpeechPreset>) = SpeechPresetStore.setSpeechPresets(this, json, list)

    fun findSpeechPresetReplacement(original: String): String? = SpeechPresetStore.findSpeechPresetReplacement(this, json, original)

    // SiliconFlow凭证
    var sfApiKey: String by stringPref(KEY_SF_API_KEY, "")

    var sfModel: String by stringPref(KEY_SF_MODEL, DEFAULT_SF_MODEL)

    // SiliconFlow：是否使用多模态（Qwen3-Omni 系列，通过 chat/completions）
    var sfUseOmni: Boolean
        get() = sp.getBoolean(KEY_SF_USE_OMNI, false)
        set(value) = sp.edit { putBoolean(KEY_SF_USE_OMNI, value) }

    // SiliconFlow：多模态识别提示词（chat/completions 文本部分）
    var sfOmniPrompt: String
        get() {
            val fallback = getLocalizedString(R.string.prompt_default_sf_omni)
            return sp.getString(KEY_SF_OMNI_PROMPT, fallback) ?: fallback
        }
        set(value) = sp.edit { putString(KEY_SF_OMNI_PROMPT, value) }

    // SiliconFlow 免费服务：是否启用免费 ASR 服务（新用户默认启用）
    var sfFreeAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_SF_FREE_ASR_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_SF_FREE_ASR_ENABLED, value) }

    // SiliconFlow 免费服务：ASR 模型选择
    var sfFreeAsrModel: String
        get() = sp.getString(KEY_SF_FREE_ASR_MODEL, DEFAULT_SF_FREE_ASR_MODEL)
            ?: DEFAULT_SF_FREE_ASR_MODEL
        set(value) = sp.edit { putString(KEY_SF_FREE_ASR_MODEL, value) }

    // SiliconFlow 免费服务：是否启用免费 LLM（AI 后处理，新用户默认启用）
    var sfFreeLlmEnabled: Boolean
        get() = sp.getBoolean(KEY_SF_FREE_LLM_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_SF_FREE_LLM_ENABLED, value) }

    // SiliconFlow 免费服务：LLM 模型选择
    var sfFreeLlmModel: String
        get() = sp.getString(KEY_SF_FREE_LLM_MODEL, DEFAULT_SF_FREE_LLM_MODEL)
            ?: DEFAULT_SF_FREE_LLM_MODEL
        set(value) = sp.edit { putString(KEY_SF_FREE_LLM_MODEL, value) }

    // SiliconFlow：是否使用自己的付费 API Key（而非免费服务）
    var sfFreeLlmUsePaidKey: Boolean
        get() = sp.getBoolean(KEY_SF_FREE_LLM_USE_PAID_KEY, false)
        set(value) = sp.edit { putBoolean(KEY_SF_FREE_LLM_USE_PAID_KEY, value) }

    // ========== LLM 供应商选择（新架构） ==========

    // 当前选择的 LLM 供应商（默认使用 SiliconFlow 免费服务）
    var llmVendor: LlmVendor
        get() {
            val stored = sp.getString(KEY_LLM_VENDOR, null)
            // 兼容旧版本：如果未设置供应商，进行智能迁移
            if (stored == null) {
                // 如果启用了 SF 免费 LLM，使用 SF_FREE
                if (sfFreeLlmEnabled) return LlmVendor.SF_FREE
                // 检查是否有配置完整的自定义供应商
                val provider = getActiveLlmProvider()
                if (provider != null &&
                    provider.endpoint.isNotBlank() &&
                    provider.model.isNotBlank()
                ) {
                    return LlmVendor.CUSTOM
                }
                // 兜底：默认使用 SF_FREE（免费服务无需配置即可使用）
                return LlmVendor.SF_FREE
            }
            return LlmVendor.fromId(stored)
        }
        set(value) = sp.edit { putString(KEY_LLM_VENDOR, value.id) }

    // 内置供应商 API Key 存储（按供应商 ID 分别存储）
    fun getLlmVendorApiKey(vendor: LlmVendor): String = PrefsLlmVendorStore.getLlmVendorApiKey(sp, vendor)

    fun setLlmVendorApiKey(vendor: LlmVendor, apiKey: String) = PrefsLlmVendorStore.setLlmVendorApiKey(sp, vendor, apiKey)

    fun getLlmVendorModel(vendor: LlmVendor): String = PrefsLlmVendorStore.getLlmVendorModel(sp, vendor)

    fun setLlmVendorModel(vendor: LlmVendor, model: String) = PrefsLlmVendorStore.setLlmVendorModel(sp, vendor, model)

    fun getLlmVendorTemperature(vendor: LlmVendor): Float = PrefsLlmVendorStore.getLlmVendorTemperature(sp, vendor)

    fun setLlmVendorTemperature(vendor: LlmVendor, temperature: Float) = PrefsLlmVendorStore.setLlmVendorTemperature(sp, vendor, temperature)

    fun getLlmVendorReasoningCharThreshold(vendor: LlmVendor): Int = PrefsLlmVendorStore.getLlmVendorReasoningCharThreshold(sp, vendor)

    fun setLlmVendorReasoningCharThreshold(vendor: LlmVendor, threshold: Int) = PrefsLlmVendorStore.setLlmVendorReasoningCharThreshold(sp, vendor, threshold)

    fun getLlmVendorCustomReasoningParamsEnabled(vendor: LlmVendor): Boolean = PrefsLlmVendorStore.getLlmVendorCustomReasoningParamsEnabled(sp, vendor)

    fun setLlmVendorCustomReasoningParamsEnabled(vendor: LlmVendor, enabled: Boolean) = PrefsLlmVendorStore.setLlmVendorCustomReasoningParamsEnabled(sp, vendor, enabled)

    fun getLlmVendorModels(vendor: LlmVendor): List<String> = PrefsLlmVendorStore.getLlmVendorModels(sp, json, vendor, sfFreeLlmUsePaidKey)

    fun setLlmVendorModels(vendor: LlmVendor, models: List<String>) = PrefsLlmVendorStore.setLlmVendorModels(sp, json, vendor, models)

    fun setLlmVendorModelsJson(vendor: LlmVendor, raw: String) = PrefsLlmVendorStore.setLlmVendorModelsJson(sp, vendor, raw)

    fun getLlmVendorReasoningParamsOnJson(vendor: LlmVendor): String = PrefsLlmVendorStore.getLlmVendorReasoningParamsOnJson(sp, vendor)

    fun setLlmVendorReasoningParamsOnJson(vendor: LlmVendor, json: String) = PrefsLlmVendorStore.setLlmVendorReasoningParamsOnJson(sp, vendor, json)

    fun getLlmVendorReasoningParamsOffJson(vendor: LlmVendor): String = PrefsLlmVendorStore.getLlmVendorReasoningParamsOffJson(sp, vendor)

    fun setLlmVendorReasoningParamsOffJson(vendor: LlmVendor, json: String) = PrefsLlmVendorStore.setLlmVendorReasoningParamsOffJson(sp, vendor, json)

    /**
     * 获取当前有效的 LLM 配置（根据选择的供应商）
     * @return EffectiveLlmConfig 或 null（如果配置无效）
     */
    fun getEffectiveLlmConfig(): EffectiveLlmConfig? = PrefsLlmVendorStore.getEffectiveLlmConfig(this, sp)

    /** 解析任意内置供应商的有效配置（不依赖当前激活供应商）。 */
    internal fun effectiveLlmConfigForVendor(
        vendor: LlmVendor,
        modelOverride: String?
    ): EffectiveLlmConfig? = PrefsLlmVendorStore.getEffectiveLlmConfigForVendor(
        this,
        sp,
        vendor,
        modelOverride
    )

    /** 有效的 LLM 配置数据类 */
    data class EffectiveLlmConfig(
        val endpoint: String,
        val apiKey: String,
        val model: String,
        val temperature: Float,
        val vendor: LlmVendor,
        val reasoningCharThreshold: Int,
        val useCustomReasoningParams: Boolean,
        val reasoningParamsOnJson: String,
        val reasoningParamsOffJson: String
    )

    // --- Pro 热词同步兼容只读入口（旧在线配置已迁入 ProviderConfigStore） ---

    private fun readProviderActiveString(providerId: ProviderId, key: String): String? = ProviderConfigStore(appContext).readActiveString(providerId, key)?.takeIf { it.isNotBlank() }

    val dashApiKey: String
        get() = readProviderActiveString(ProviderId.DASHSCOPE, "apiKey")
            ?: sp.getString(KEY_DASH_API_KEY, "").orEmpty()

    val dashRegion: String
        get() = readProviderActiveString(ProviderId.DASHSCOPE, "region")
            ?: sp.getString(KEY_DASH_REGION, "cn").orEmpty().ifBlank { "cn" }

    val dashAsrModel: String
        get() {
            readProviderActiveString(ProviderId.DASHSCOPE, "model")?.let {
                return DashScopePrefsCompat.normalizeDashAsrModel(it)
            }
            val legacy = sp.getString(KEY_DASH_ASR_MODEL, "").orEmpty().trim()
            if (legacy.isNotBlank()) return DashScopePrefsCompat.normalizeDashAsrModel(legacy)
            return DashScopePrefsCompat.deriveDashAsrModelFromLegacyFlags(sp)
        }

    fun getDashHttpBaseUrl(): String {
        val customEndpoint = readProviderActiveString(ProviderId.DASHSCOPE, "customEndpoint")
            ?: sp.getString(KEY_DASH_CUSTOM_ENDPOINT, "").orEmpty()
        return DashScopePrefsCompat.getDashHttpBaseUrl(dashRegion, customEndpoint)
    }

    // 选中的ASR供应商（默认使用 SiliconFlow 免费服务）
    var asrVendor: AsrVendor
        get() = AsrVendor.fromId(sp.getString(KEY_ASR_VENDOR, AsrVendor.SiliconFlow.id))
        set(value) {
            val providerId = applySiliconFlowProviderMode(
                LegacyVendorIdMapper.providerIdFor(value),
                sfFreeAsrEnabled
            )
            sp.edit {
                putString(KEY_ASR_VENDOR, value.id)
                putString(KEY_PRIMARY_PROVIDER_ID, providerId.value)
            }
        }

    // 主 ASR 供应商 ProviderId：显式新键优先，其次旧 asr_vendor；合法未安装 ID 原样保留，损坏 ID 视同缺失。
    internal var primaryProviderId: ProviderId
        get() = parseProviderIdOrNull(sp.getString(KEY_PRIMARY_PROVIDER_ID, null))
            ?: mapLegacyVendorIdToProviderId(
                raw = sp.getString(KEY_ASR_VENDOR, null),
                freeEnabled = sfFreeAsrEnabled
            )
            ?: defaultPrimaryProviderId(sfFreeAsrEnabled)
        set(value) {
            sp.edit {
                putString(KEY_PRIMARY_PROVIDER_ID, value.value)
                syncLegacySelectionForProviderId(value, isPrimary = true)
            }
        }

    // 备用 ASR 引擎：开关（默认关闭）
    var backupAsrEnabled: Boolean
        get() = sp.getBoolean(KEY_BACKUP_ASR_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_BACKUP_ASR_ENABLED, value) }

    // 备用 ASR 引擎：供应商（默认跟随主引擎）
    var backupAsrVendor: AsrVendor
        get() {
            val stored = sp.getString(KEY_BACKUP_ASR_VENDOR, null)
            return if (stored.isNullOrBlank()) asrVendor else AsrVendor.fromId(stored)
        }
        set(value) {
            val providerId = applySiliconFlowProviderMode(
                LegacyVendorIdMapper.providerIdFor(value),
                sfFreeAsrEnabled
            )
            sp.edit {
                putString(KEY_BACKUP_ASR_VENDOR, value.id)
                putString(KEY_BACKUP_PROVIDER_ID, providerId.value)
            }
        }

    // 备用 ASR 供应商 ProviderId：显式新键优先，其次旧 backup_asr_vendor；均缺失时才动态跟随主选择。
    internal var backupProviderId: ProviderId
        get() = parseProviderIdOrNull(sp.getString(KEY_BACKUP_PROVIDER_ID, null))
            ?: mapLegacyVendorIdToProviderId(
                raw = sp.getString(KEY_BACKUP_ASR_VENDOR, null),
                freeEnabled = sfFreeAsrEnabled
            )
            ?: primaryProviderId
        set(value) {
            sp.edit {
                putString(KEY_BACKUP_PROVIDER_ID, value.value)
                syncLegacySelectionForProviderId(value, isPrimary = false)
            }
        }

    private fun mapLegacyVendorIdToProviderId(raw: String?, freeEnabled: Boolean): ProviderId? {
        val normalized = LegacyVendorIdMapper.normalize(raw) ?: return null
        LegacyVendorIdMapper.findProviderId(normalized)?.let { mapped ->
            return applySiliconFlowProviderMode(mapped, freeEnabled)
        }
        return parseProviderIdOrNull(normalized)
    }

    private fun defaultPrimaryProviderId(freeEnabled: Boolean): ProviderId = applySiliconFlowProviderMode(ProviderId.SILICONFLOW, freeEnabled)

    private fun applySiliconFlowProviderMode(providerId: ProviderId, freeEnabled: Boolean): ProviderId = if (providerId == ProviderId.SILICONFLOW) {
        if (freeEnabled) ProviderId.SILICONFLOW_FREE else ProviderId.SILICONFLOW
    } else {
        providerId
    }

    private fun SharedPreferences.Editor.syncLegacySelectionForProviderId(
        providerId: ProviderId,
        isPrimary: Boolean
    ) {
        val legacyKey = if (isPrimary) KEY_ASR_VENDOR else KEY_BACKUP_ASR_VENDOR
        when (providerId) {
            ProviderId.SILICONFLOW_FREE -> {
                putString(legacyKey, AsrVendor.SiliconFlow.id)
                if (isPrimary) putBoolean(KEY_SF_FREE_ASR_ENABLED, true)
            }
            ProviderId.SILICONFLOW -> {
                putString(legacyKey, AsrVendor.SiliconFlow.id)
                if (isPrimary) putBoolean(KEY_SF_FREE_ASR_ENABLED, false)
            }
            else -> LegacyVendorIdMapper.legacyVendorFor(providerId)?.let { putString(legacyKey, it.id) }
        }
    }

    internal fun hasExplicitPrimaryProviderId(): Boolean = parseProviderIdOrNull(sp.getString(KEY_PRIMARY_PROVIDER_ID, null)) != null

    internal fun hasExplicitBackupProviderId(): Boolean = parseProviderIdOrNull(sp.getString(KEY_BACKUP_PROVIDER_ID, null)) != null

    internal fun hasConfiguredLegacyBackupProvider(): Boolean = mapLegacyVendorIdToProviderId(
        raw = sp.getString(KEY_BACKUP_ASR_VENDOR, null),
        freeEnabled = sp.getBoolean(KEY_SF_FREE_ASR_ENABLED, true)
    ) != null

    internal fun hasConfiguredBackupProviderSelection(): Boolean = hasExplicitBackupProviderId() || hasConfiguredLegacyBackupProvider()

    internal fun clearBackupProviderSelection() {
        sp.edit {
            remove(KEY_BACKUP_PROVIDER_ID)
            remove(KEY_BACKUP_ASR_VENDOR)
        }
    }

    internal fun legacyVendorProviderId(vendor: AsrVendor): ProviderId = applySiliconFlowProviderMode(
        LegacyVendorIdMapper.providerIdFor(vendor),
        sfFreeAsrEnabled
    )

    internal fun providerPickerOrder(): List<ProviderId> = sp.getString(KEY_PROVIDER_PICKER_ORDER, null)
        .orEmpty()
        .split(',')
        .mapNotNull(::parseProviderIdOrNull)

    internal fun setProviderPickerOrder(providerIds: List<ProviderId>) {
        sp.edit { putString(KEY_PROVIDER_PICKER_ORDER, providerIds.distinct().joinToString(",") { it.value }) }
    }

    internal fun hiddenProviderIds(): Set<ProviderId> = readHiddenProviderIdValues().mapTo(linkedSetOf()) {
        ProviderId(it)
    }

    internal fun isProviderHidden(providerId: ProviderId): Boolean = providerId.value in readHiddenProviderIdValues()

    internal fun hideProvider(providerId: ProviderId): ProviderHideResult {
        if (primaryProviderId == providerId) return ProviderHideResult.BLOCKED_PRIMARY
        if (backupAsrEnabled && backupProviderId == providerId) {
            return ProviderHideResult.CONFIRM_DISABLE_BACKUP
        }
        val hidden = readHiddenProviderIdValues() + providerId.value
        sp.edit { putHiddenProviderIdValues(this, hidden) }
        return ProviderHideResult.HIDDEN
    }

    internal fun hideProviderAfterBackupConfirmation(providerId: ProviderId): Boolean {
        if (primaryProviderId == providerId) return false
        val disableBackup = backupAsrEnabled && backupProviderId == providerId
        val hidden = readHiddenProviderIdValues() + providerId.value
        sp.edit {
            putHiddenProviderIdValues(this, hidden)
            if (disableBackup) putBoolean(KEY_BACKUP_ASR_ENABLED, false)
        }
        return true
    }

    internal fun showProvider(providerId: ProviderId) {
        val hidden = readHiddenProviderIdValues()
        if (providerId.value !in hidden) return
        sp.edit { putHiddenProviderIdValues(this, hidden - providerId.value) }
    }

    internal fun replaceHiddenProviderIds(providerIds: Collection<String>) {
        val sanitized = providerIds.mapNotNullTo(linkedSetOf()) { parseProviderIdOrNull(it)?.value }
        sanitized.remove(primaryProviderId.value)
        if (backupAsrEnabled) sanitized.remove(backupProviderId.value)
        sp.edit { putHiddenProviderIdValues(this, sanitized) }
    }

    private fun readHiddenProviderIdValues(): Set<String> = sp.getStringSet(KEY_HIDDEN_PROVIDER_IDS, emptySet())
        .orEmpty()
        .mapNotNullTo(linkedSetOf()) { parseProviderIdOrNull(it)?.value }

    private fun putHiddenProviderIdValues(
        editor: SharedPreferences.Editor,
        providerIds: Set<String>
    ) {
        if (providerIds.isEmpty()) {
            editor.remove(KEY_HIDDEN_PROVIDER_IDS)
        } else {
            editor.putStringSet(KEY_HIDDEN_PROVIDER_IDS, providerIds)
        }
    }

    internal fun commitProviderConfigMigration(
        primaryProviderId: ProviderId?,
        backupProviderId: ProviderId?,
        markDone: Boolean,
        migratedSteps: Set<String>? = null
    ): Boolean {
        val editor = sp.edit()
        primaryProviderId?.let { editor.putString(KEY_PRIMARY_PROVIDER_ID, it.value) }
        backupProviderId?.let { editor.putString(KEY_BACKUP_PROVIDER_ID, it.value) }
        if (markDone) editor.putBoolean(KEY_PROVIDER_CONFIG_MIGRATION_DONE, true)
        migratedSteps?.let { editor.putStringSet(KEY_PROVIDER_CONFIG_MIGRATED_STEPS, it) }
        return editor.commit()
    }

    internal fun providerConfigMigratedSteps(): Set<String> = sp.getStringSet(KEY_PROVIDER_CONFIG_MIGRATED_STEPS, emptySet()).orEmpty().toSet()

    internal fun commitProviderConfigMigrationStep(step: String, completedSteps: Set<String>): Boolean = commitProviderConfigMigration(
        primaryProviderId = null,
        backupProviderId = null,
        markDone = false,
        migratedSteps = completedSteps + step
    )

    // 备用 ASR 引擎：主引擎超时阈值敏感度（0/1/2，默认 1=均衡）
    var backupAsrTimeoutSensitivity: Int
        get() {
            try {
                return sp.getInt(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY, 1).coerceIn(0, 2)
            } catch (t: ClassCastException) {
                val parsed = try {
                    sp.getString(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY, null)?.toIntOrNull()
                } catch (_: Throwable) {
                    null
                }
                val normalized = (parsed ?: 1).coerceIn(0, 2)
                try {
                    sp.edit {
                        if (parsed == null) remove(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY)
                        putInt(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY, normalized)
                    }
                } catch (_: Throwable) {
                    // ignore: best-effort normalization
                }
                return normalized
            }
        }
        set(value) = sp.edit { putInt(KEY_BACKUP_ASR_TIMEOUT_SENSITIVITY, value.coerceIn(0, 2)) }

    // 本地备用 ASR：按需加载（默认）或保持常驻
    var backupAsrLocalResidency: BackupAsrLocalResidency
        get() = BackupAsrLocalResidency.fromId(
            sp.getString(KEY_BACKUP_ASR_LOCAL_RESIDENCY, BackupAsrLocalResidency.OnDemand.id)
        )
        set(value) = sp.edit { putString(KEY_BACKUP_ASR_LOCAL_RESIDENCY, value.id) }

    // --- Pro 连续对话/热词同步兼容只读入口（旧本地/腾讯配置已迁入 ProviderConfigStore） ---

    val svPseudoStreamEnabled: Boolean
        get() = ProviderConfigStore(appContext).readActiveBoolean(ProviderId.SENSEVOICE, "pseudoStream")
            ?: sp.getBoolean(KEY_SV_PSEUDO_STREAM_ENABLED, false)

    val frPseudoStreamEnabled: Boolean
        get() = ProviderConfigStore(appContext).readActiveBoolean(ProviderId.FIRERED_ASR, "pseudoStream")
            ?: sp.getBoolean(KEY_FR_PSEUDO_STREAM_ENABLED, false)

    val tencentAppId: String
        get() = readProviderActiveString(ProviderId.TENCENT, "appId")
            ?: sp.getString(KEY_TENCENT_APP_ID, "").orEmpty()

    val tencentSecretId: String
        get() = readProviderActiveString(ProviderId.TENCENT, "secretId")
            ?: sp.getString(KEY_TENCENT_SECRET_ID, "").orEmpty()

    val tencentSecretKey: String
        get() = readProviderActiveString(ProviderId.TENCENT, "secretKey")
            ?: sp.getString(KEY_TENCENT_SECRET_KEY, "").orEmpty()

    // Zipformer 模型清理标记（移除 Zipformer 支持后仅执行一次）
    var zipformerCleanupDone: Boolean
        get() = sp.getBoolean(KEY_ZIPFORMER_CLEANUP_DONE, false)
        set(value) = sp.edit { putBoolean(KEY_ZIPFORMER_CLEANUP_DONE, value) }

    // 旧 ASR 配置迁移到 ProviderConfigStore 的完成标记（仅在配置文件和主备 ID 写入成功后设置）
    var providerConfigMigrationDone: Boolean
        get() = sp.getBoolean(KEY_PROVIDER_CONFIG_MIGRATION_DONE, false)
        set(value) = sp.edit { putBoolean(KEY_PROVIDER_CONFIG_MIGRATION_DONE, value) }

    // --- 供应商配置通用化（旧配置读取兼容） ---
    fun hasVendorKeys(v: AsrVendor): Boolean {
        if (v == AsrVendor.SiliconFlow) {
            return hasSfKeys()
        }
        if (v == AsrVendor.OpenAI) {
            return hasOpenAiAsrConfigured()
        }
        if (v == AsrVendor.OpenRouter) {
            val endpoint = getPrefString(KEY_OPENROUTER_ASR_ENDPOINT, DEFAULT_OPENROUTER_ASR_ENDPOINT)
                .ifBlank { DEFAULT_OPENROUTER_ASR_ENDPOINT }
                .trim()
            val model = getPrefString(KEY_OPENROUTER_ASR_MODEL, DEFAULT_OPENROUTER_ASR_MODEL)
                .ifBlank { DEFAULT_OPENROUTER_ASR_MODEL }
                .trim()
            return endpoint.isNotBlank() &&
                model.isNotBlank() &&
                getPrefString(KEY_OPENROUTER_ASR_API_KEY, "").isNotBlank()
        }
        if (v == AsrVendor.MiMo) {
            return legacyMimoApiKey().isNotBlank() && legacyEffectiveMimoEndpoint().isNotBlank()
        }
        if (v == AsrVendor.StepAudio) {
            return legacyStepAudioApiKey().isNotBlank() && legacyEffectiveStepAudioEndpoint().isNotBlank()
        }
        if (v == AsrVendor.Gemini) {
            return when (GeminiAsrMode.fromId(sp.getString(KEY_GEMINI_ASR_MODE, null))) {
                GeminiAsrMode.Gemini -> {
                    val hasApiKey = getPrefString(KEY_GEM_API_KEY, "")
                        .split("\n")
                        .map { it.trim() }
                        .any { it.isNotBlank() }
                    hasApiKey &&
                        getPrefString(KEY_GEM_ENDPOINT, DEFAULT_GEM_ENDPOINT).trim().isNotBlank() &&
                        getPrefString(KEY_GEM_MODEL, DEFAULT_GEM_MODEL).trim().isNotBlank()
                }

                GeminiAsrMode.Transcribe -> {
                    val storedModel = getPrefString(KEY_GEM_TRANSCRIBE_MODEL, DEFAULT_GEM_TRANSCRIBE_MODEL).trim()
                    val customModel = if (sp.contains(KEY_GEM_TRANSCRIBE_CUSTOM_MODEL)) {
                        sp.getBoolean(KEY_GEM_TRANSCRIBE_CUSTOM_MODEL, false)
                    } else {
                        GeminiTranscribeModelCatalog.isLegacyCustomModel(storedModel)
                    }
                    val effectiveModel = if (customModel) storedModel else storedModel.ifBlank { DEFAULT_GEM_TRANSCRIBE_MODEL }
                    getPrefString(KEY_GEM_TRANSCRIBE_API_KEY, "").trim().isNotBlank() &&
                        getPrefString(KEY_GEM_TRANSCRIBE_ENDPOINT, DEFAULT_GEM_ENDPOINT).trim().isNotBlank() &&
                        effectiveModel.isNotBlank()
                }
            }
        }
        if (v == AsrVendor.Volc) {
            return if (getPrefBoolean(KEY_VOLC_USE_NEW_AUTH, false)) {
                getPrefString(KEY_VOLC_API_KEY, "").isNotBlank()
            } else {
                getPrefString(KEY_APP_KEY, "").isNotBlank() && getPrefString(KEY_ACCESS_KEY, "").isNotBlank()
            }
        }
        if (v == AsrVendor.Tencent) {
            return tencentAppId.isNotBlank() && tencentSecretId.isNotBlank() && tencentSecretKey.isNotBlank()
        }
        val fields = PrefsAsrVendorFields.requiredStringFieldsForValidation(v)
        if (fields.isEmpty() && !PrefsAsrVendorFields.vendorFields.containsKey(v)) return false
        return fields.all { f ->
            getPrefString(f.key, f.default).isNotBlank()
        }
    }

    /**
     * OpenAI ASR 配置判定：
     * - 默认官方 endpoint 需要 API Key
     * - 自定义（OpenAI 兼容）endpoint 允许空 API Key
     */
    private fun hasOpenAiAsrConfigured(): Boolean {
        val endpoint = getPrefString(KEY_OA_ASR_ENDPOINT, DEFAULT_OA_ASR_ENDPOINT).trim()
        val model = getPrefString(KEY_OA_ASR_MODEL, DEFAULT_OA_ASR_MODEL).trim()
        if (endpoint.isBlank() || model.isBlank()) return false
        return if (isOpenAiOfficialTranscriptionsEndpoint(endpoint)) {
            getPrefString(KEY_OA_ASR_API_KEY, "").isNotBlank()
        } else {
            true
        }
    }

    private fun legacyMimoApiKey(): String {
        val preset = getPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, MIMO_ENDPOINT_PRESET_PAYGO)
        return PrefsEndpointPresetApiKeyStore.getApiKey(
            keysJson = getPrefString(KEY_MIMO_ASR_API_KEYS_JSON, ""),
            legacyApiKey = getPrefString(KEY_MIMO_ASR_API_KEY, ""),
            preset = preset
        ).apiKey
    }

    private fun legacyEffectiveMimoEndpoint(): String {
        val preset = getPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, MIMO_ENDPOINT_PRESET_PAYGO)
        val endpoint = getPrefString(KEY_MIMO_ASR_ENDPOINT, DEFAULT_MIMO_ASR_ENDPOINT)
        return if (preset == MIMO_ENDPOINT_PRESET_CUSTOM) {
            endpoint.trim()
        } else {
            MIMO_ENDPOINT_PRESETS[preset] ?: endpoint.trim()
        }
    }

    private fun legacyStepAudioApiKey(): String {
        val preset = getPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, STEPAUDIO_ENDPOINT_PRESET_PAYGO)
        return PrefsEndpointPresetApiKeyStore.getApiKey(
            keysJson = getPrefString(KEY_STEPAUDIO_API_KEYS_JSON, ""),
            legacyApiKey = getPrefString(KEY_STEPAUDIO_API_KEY, ""),
            preset = preset
        ).apiKey
    }

    private fun legacyEffectiveStepAudioEndpoint(): String {
        val preset = getPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, STEPAUDIO_ENDPOINT_PRESET_PAYGO)
        val customModel = getPrefBoolean(KEY_STEPAUDIO_CUSTOM_MODEL, false)
        val model = getPrefString(KEY_STEPAUDIO_MODEL, DEFAULT_STEPAUDIO_ASR_MODEL)
        val streaming = !customModel && model == STEPAUDIO_ASR_MODEL_STREAM
        if (streaming) {
            return when (preset) {
                STEPAUDIO_ENDPOINT_PRESET_CUSTOM ->
                    getPrefString(KEY_STEPAUDIO_STREAM_ENDPOINT, "").trim()
                STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN -> "wss://api.stepfun.com/step_plan/v1/realtime/asr/stream"
                else -> "wss://api.stepfun.com/v1/realtime/asr/stream"
            }
        }
        val endpoint = getPrefString(KEY_STEPAUDIO_ENDPOINT, DEFAULT_STEPAUDIO_ASR_ENDPOINT)
        return if (preset == STEPAUDIO_ENDPOINT_PRESET_CUSTOM) {
            endpoint.trim()
        } else {
            STEPAUDIO_ENDPOINT_PRESETS[preset] ?: endpoint.trim()
        }
    }

    fun hasSfKeys(): Boolean = sfFreeAsrEnabled || sfApiKey.isNotBlank() // 免费服务启用或有 API Key
    fun hasAsrKeys(): Boolean = hasVendorKeys(asrVendor)
    fun hasLlmKeys(): Boolean {
        // 使用新的 getEffectiveLlmConfig 检查配置有效性
        return getEffectiveLlmConfig() != null
    }

    internal var customDownloadMirrors: List<String>
        get() = json.decodeFromString(getPrefString(KEY_CUSTOM_DOWNLOAD_MIRRORS, "[]"))
        set(value) = sp.edit {
            putString(KEY_CUSTOM_DOWNLOAD_MIRRORS, json.encodeToString(value))
        }

    // 自定义标点按钮（4个位置）
    var punct1: String
        get() = (sp.getString(KEY_PUNCT_1, DEFAULT_PUNCT_1) ?: DEFAULT_PUNCT_1).trim()
        set(value) = sp.edit { putString(KEY_PUNCT_1, value.trim()) }

    var punct2: String
        get() = (sp.getString(KEY_PUNCT_2, DEFAULT_PUNCT_2) ?: DEFAULT_PUNCT_2).trim()
        set(value) = sp.edit { putString(KEY_PUNCT_2, value.trim()) }

    var punct3: String
        get() = (sp.getString(KEY_PUNCT_3, DEFAULT_PUNCT_3) ?: DEFAULT_PUNCT_3).trim()
        set(value) = sp.edit { putString(KEY_PUNCT_3, value.trim()) }

    var punct4: String
        get() = (sp.getString(KEY_PUNCT_4, DEFAULT_PUNCT_4) ?: DEFAULT_PUNCT_4).trim()
        set(value) = sp.edit { putString(KEY_PUNCT_4, value.trim()) }

    // 自定义扩展按钮（4个位置，存储动作类型ID）
    // 默认值（从左到右）：撤销、全选、复制、收起键盘
    var extBtn1: com.brycewg.asrkb.ime.ExtensionButtonAction
        get() {
            val stored = sp.getString(KEY_EXT_BTN_1, null)
            return if (stored == null) {
                com.brycewg.asrkb.ime.ExtensionButtonAction.getDefaults()[0]
            } else {
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(stored)
            }
        }
        set(value) = sp.edit { putString(KEY_EXT_BTN_1, value.id) }

    var extBtn2: com.brycewg.asrkb.ime.ExtensionButtonAction
        get() {
            val stored = sp.getString(KEY_EXT_BTN_2, null)
            return if (stored == null) {
                com.brycewg.asrkb.ime.ExtensionButtonAction.getDefaults()[1]
            } else {
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(stored)
            }
        }
        set(value) = sp.edit { putString(KEY_EXT_BTN_2, value.id) }

    var extBtn3: com.brycewg.asrkb.ime.ExtensionButtonAction
        get() {
            val stored = sp.getString(KEY_EXT_BTN_3, null)
            return if (stored == null) {
                com.brycewg.asrkb.ime.ExtensionButtonAction.getDefaults()[2]
            } else {
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(stored)
            }
        }
        set(value) = sp.edit { putString(KEY_EXT_BTN_3, value.id) }

    var extBtn4: com.brycewg.asrkb.ime.ExtensionButtonAction
        get() {
            val stored = sp.getString(KEY_EXT_BTN_4, null)
            return if (stored == null) {
                com.brycewg.asrkb.ime.ExtensionButtonAction.getDefaults()[3]
            } else {
                com.brycewg.asrkb.ime.ExtensionButtonAction.fromId(stored)
            }
        }
        set(value) = sp.edit { putString(KEY_EXT_BTN_4, value.id) }

    var customKeyboardLayoutsJson: String
        get() = sp.getString(KEY_CUSTOM_KEYBOARD_LAYOUTS_JSON, "") ?: ""
        set(value) = sp.edit { putString(KEY_CUSTOM_KEYBOARD_LAYOUTS_JSON, value) }

    // 历史语音识别总字数（仅统计最终提交到编辑器的识别结果；AI编辑不计入）
    var totalAsrChars: Long
        get() = sp.getLong(KEY_TOTAL_ASR_CHARS, 0L).coerceAtLeast(0L)
        set(value) = sp.edit { putLong(KEY_TOTAL_ASR_CHARS, value.coerceAtLeast(0L)) }

    // 首次启动引导是否已展示
    var hasShownQuickGuideOnce: Boolean
        get() = sp.getBoolean(KEY_SHOWN_QUICK_GUIDE_ONCE, false)
        set(value) = sp.edit { putBoolean(KEY_SHOWN_QUICK_GUIDE_ONCE, value) }

    // 模型选择引导是否已展示
    var hasShownModelGuideOnce: Boolean
        get() = sp.getBoolean(KEY_SHOWN_MODEL_GUIDE_ONCE, false)
        set(value) = sp.edit { putBoolean(KEY_SHOWN_MODEL_GUIDE_ONCE, value) }

    // 新手引导页（V2）是否已展示
    var hasShownOnboardingGuideV2Once: Boolean
        get() = sp.getBoolean(KEY_SHOWN_ONBOARDING_GUIDE_V2_ONCE, false)
        set(value) = sp.edit { putBoolean(KEY_SHOWN_ONBOARDING_GUIDE_V2_ONCE, value) }

    // Pro 版首页提示是否已处理
    var proPromoShown: Boolean
        get() = sp.getBoolean(KEY_PRO_PROMO_SHOWN, false)
        set(value) = sp.edit { putBoolean(KEY_PRO_PROMO_SHOWN, value) }

    // 隐私：关闭识别历史记录
    var disableAsrHistory: Boolean
        get() = sp.getBoolean(KEY_DISABLE_ASR_HISTORY, false)
        set(value) = sp.edit { putBoolean(KEY_DISABLE_ASR_HISTORY, value) }

    var audioHistoryRetentionCount: Int
        get() = sp.getInt(KEY_AUDIO_HISTORY_RETENTION_COUNT, 10).coerceIn(0, 100)
        set(value) = sp.edit { putInt(KEY_AUDIO_HISTORY_RETENTION_COUNT, value.coerceIn(0, 100)) }

    // 隐私：关闭数据统计记录
    var disableUsageStats: Boolean
        get() = sp.getBoolean(KEY_DISABLE_USAGE_STATS, false)
        set(value) = sp.edit { putBoolean(KEY_DISABLE_USAGE_STATS, value) }

    // 隐私：匿名数据采集（PocketBase）开关
    var dataCollectionEnabled: Boolean
        get() = sp.getBoolean(KEY_DATA_COLLECTION_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_DATA_COLLECTION_ENABLED, value) }

    // 匿名数据采集首次同意弹窗是否已展示
    var dataCollectionConsentShown: Boolean
        get() = sp.getBoolean(KEY_DATA_COLLECTION_CONSENT_SHOWN, false)
        set(value) = sp.edit { putBoolean(KEY_DATA_COLLECTION_CONSENT_SHOWN, value) }

    // 匿名统计用户标识（随机生成）
    var analyticsUserId: String
        get() = sp.getString(KEY_ANALYTICS_USER_ID, "").orEmpty()
        set(value) = sp.edit { putString(KEY_ANALYTICS_USER_ID, value) }

    // 每日随机上报时间（分钟，0..1439）
    var analyticsReportMinuteOfDay: Int
        get() = sp.getInt(KEY_ANALYTICS_REPORT_MINUTE, -1)
        set(value) = sp.edit { putInt(KEY_ANALYTICS_REPORT_MINUTE, value.coerceIn(0, 1439)) }

    // 上次成功上报的本地日期（epochDay）
    var analyticsLastUploadEpochDay: Long
        get() = sp.getLong(KEY_ANALYTICS_LAST_UPLOAD_EPOCH_DAY, -1L)
        set(value) = sp.edit { putLong(KEY_ANALYTICS_LAST_UPLOAD_EPOCH_DAY, value) }

    // 上次尝试上报的本地日期（epochDay，用于失败后当天不再重复触发）
    var analyticsLastAttemptEpochDay: Long
        get() = sp.getLong(KEY_ANALYTICS_LAST_ATTEMPT_EPOCH_DAY, -1L)
        set(value) = sp.edit { putLong(KEY_ANALYTICS_LAST_ATTEMPT_EPOCH_DAY, value) }

    // 上次尝试上报的时间戳（ms，用于冷却重试）
    var analyticsLastAttemptEpochMs: Long
        get() = sp.getLong(KEY_ANALYTICS_LAST_ATTEMPT_EPOCH_MS, -1L)
        set(value) = sp.edit { putLong(KEY_ANALYTICS_LAST_ATTEMPT_EPOCH_MS, value) }

    // 当天是否已用过一次冷却重试（epochDay）
    var analyticsRetryUsedEpochDay: Long
        get() = sp.getLong(KEY_ANALYTICS_RETRY_USED_EPOCH_DAY, -1L)
        set(value) = sp.edit { putLong(KEY_ANALYTICS_RETRY_USED_EPOCH_DAY, value) }

    // 一次性迁移标志：重置同意弹窗以重新采集设备信息（v1 修复打包问题后）
    var analyticsConsentResetV1Done: Boolean
        get() = sp.getBoolean(KEY_ANALYTICS_CONSENT_RESET_V1_DONE, false)
        set(value) = sp.edit { putBoolean(KEY_ANALYTICS_CONSENT_RESET_V1_DONE, value) }

    fun addAsrChars(delta: Int) {
        if (delta <= 0) return
        val cur = totalAsrChars
        val next = (cur + delta).coerceAtLeast(0L)
        totalAsrChars = next
    }

    // ===== 使用统计（聚合） =====

    // 首次使用日期（yyyyMMdd）。若为空将在首次读取 UsageStats 时写入今天。
    var firstUseDate: String by stringPref(KEY_FIRST_USE_DATE, "")

    var dismissedAnnualReportYear: Int
        get() = sp.getInt(KEY_DISMISSED_ANNUAL_REPORT_YEAR, 0)
        set(value) = sp.edit().putInt(KEY_DISMISSED_ANNUAL_REPORT_YEAR, value).apply()

    fun getUsageStats(): UsageStats = UsageStatsStore.getUsageStats(this, json)

    fun resetUsageStats() = UsageStatsStore.resetUsageStats(this)

    fun recordUsageCommit(
        source: String,
        vendor: AsrVendor,
        audioMs: Long,
        chars: Int,
        procMs: Long = 0L,
        timestamp: Long = System.currentTimeMillis(),
        aiProcessed: Boolean = false
    ) = UsageStatsStore.recordUsageCommit(
        this,
        json,
        source,
        vendor,
        audioMs,
        chars,
        procMs,
        timestamp,
        aiProcessed
    )

    internal fun recordUsageCommit(
        source: String,
        vendorId: String,
        audioMs: Long,
        chars: Int,
        procMs: Long = 0L,
        timestamp: Long = System.currentTimeMillis(),
        aiProcessed: Boolean = false
    ) = UsageStatsStore.recordUsageCommit(
        this,
        json,
        source,
        vendorId,
        audioMs,
        chars,
        procMs,
        timestamp,
        aiProcessed
    )

    fun getDaysSinceFirstUse(): Long = UsageStatsStore.getDaysSinceFirstUse(this)

    // ===== ASR 运行耗时统计（设备本地，不参与备份/上传） =====

    internal fun recordAsrRuntimeRequest(
        vendor: AsrVendor,
        audioMs: Long,
        requestMs: Long,
        timestampMs: Long = System.currentTimeMillis()
    ) = AsrRuntimeStatsStore.recordRequest(this, json, vendor, audioMs, requestMs, timestampMs)

    internal fun recordAsrRuntimeRequest(
        vendorId: String,
        audioMs: Long,
        requestMs: Long,
        timestampMs: Long = System.currentTimeMillis()
    ) = AsrRuntimeStatsStore.recordRequest(this, json, vendorId, audioMs, requestMs, timestampMs)

    internal fun recordAsrRuntimeLoad(
        vendor: AsrVendor,
        loadMs: Long,
        timestampMs: Long = System.currentTimeMillis()
    ) = AsrRuntimeStatsStore.recordLoad(this, json, vendor, loadMs, timestampMs)

    internal fun recordAsrRuntimeLoad(
        vendorId: String,
        loadMs: Long,
        timestampMs: Long = System.currentTimeMillis()
    ) = AsrRuntimeStatsStore.recordLoad(this, json, vendorId, loadMs, timestampMs)

    internal fun getAsrRuntimeStatsSnapshot(
        vendor: AsrVendor,
        targetAudioMs: Long
    ): AsrRuntimeVendorSnapshot = AsrRuntimeStatsStore.snapshot(this, json, vendor, targetAudioMs)

    internal fun getAsrRuntimeStatsSnapshot(
        vendorId: String,
        targetAudioMs: Long
    ): AsrRuntimeVendorSnapshot = AsrRuntimeStatsStore.snapshot(this, json, vendorId, targetAudioMs)

    internal fun resetAsrRuntimeStats() = AsrRuntimeStatsStore.clear(this)

    // ---- SyncClipboard 偏好项 ----
    var syncClipboardEnabled: Boolean
        get() = sp.getBoolean(KEY_SC_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_SC_ENABLED, value) }

    var syncClipboardServerBase: String
        get() = sp.getString(KEY_SC_SERVER_BASE, "") ?: ""
        set(value) = sp.edit {
            putString(KEY_SC_SERVER_BASE, value.trim())
            remove(KEY_SC_REALTIME_SUPPORTED)
        }

    var syncClipboardUsername: String
        get() = sp.getString(KEY_SC_USERNAME, "") ?: ""
        set(value) = sp.edit {
            putString(KEY_SC_USERNAME, value.trim())
            remove(KEY_SC_REALTIME_SUPPORTED)
        }

    var syncClipboardPassword: String
        get() = sp.getString(KEY_SC_PASSWORD, "") ?: ""
        set(value) = sp.edit {
            putString(KEY_SC_PASSWORD, value.trim())
            remove(KEY_SC_REALTIME_SUPPORTED)
        }

    var syncClipboardReceiveMode: ClipboardSyncReceiveMode
        get() = ClipboardSyncReceiveMode.fromId(
            sp.getString(KEY_SC_RECEIVE_MODE, null)
        )
        set(value) {
            sp.edit {
                putString(KEY_SC_RECEIVE_MODE, value.id)
                // 保持旧字段可读，供尚未升级的备份/调试工具对齐 POLLING。
                putBoolean(KEY_SC_AUTO_PULL, value == ClipboardSyncReceiveMode.POLLING)
                putBoolean(KEY_SC_REALTIME, value == ClipboardSyncReceiveMode.REALTIME)
            }
        }

    var syncClipboardKeepBackgroundRealtimeEnabled: Boolean
        get() = sp.getBoolean(KEY_SC_KEEP_BACKGROUND_REALTIME, false)
        set(value) = sp.edit { putBoolean(KEY_SC_KEEP_BACKGROUND_REALTIME, value) }

    var syncClipboardRealtimeSupported: Boolean?
        get() = if (sp.contains(KEY_SC_REALTIME_SUPPORTED)) {
            sp.getBoolean(KEY_SC_REALTIME_SUPPORTED, false)
        } else {
            null
        }
        set(value) = sp.edit {
            if (value == null) {
                remove(KEY_SC_REALTIME_SUPPORTED)
            } else {
                putBoolean(KEY_SC_REALTIME_SUPPORTED, value)
            }
        }

    /**
     * 兼容旧设置页「自动拉取」开关：映射到 [syncClipboardReceiveMode] 的 POLLING/OFF。
     * REALTIME 视为自动接收已开启。
     */
    var syncClipboardAutoPullEnabled: Boolean
        get() = when (syncClipboardReceiveMode) {
            ClipboardSyncReceiveMode.POLLING -> true
            ClipboardSyncReceiveMode.REALTIME -> true
            ClipboardSyncReceiveMode.OFF -> false
        }
        set(value) {
            when (syncClipboardReceiveMode) {
                ClipboardSyncReceiveMode.REALTIME -> if (!value) {
                    syncClipboardReceiveMode = ClipboardSyncReceiveMode.OFF
                }
                else -> {
                    syncClipboardReceiveMode =
                        if (value) ClipboardSyncReceiveMode.POLLING else ClipboardSyncReceiveMode.OFF
                }
            }
        }

    var syncClipboardPullIntervalSec: Int
        get() = sp.getInt(KEY_SC_PULL_INTERVAL_SEC, 15).coerceIn(1, 600)
        set(value) = sp.edit { putInt(KEY_SC_PULL_INTERVAL_SEC, value.coerceIn(1, 600)) }

    // 仅用于变更检测（不上报/不导出）
    var syncClipboardLastUploadedHash: String
        get() = sp.getString(KEY_SC_LAST_UP_HASH, "") ?: ""
        set(value) = sp.edit { putString(KEY_SC_LAST_UP_HASH, value) }

    // 记录最近一次处理的云端剪贴板文件名（用于避免重复文件预览）
    var syncClipboardLastFileName: String
        get() = sp.getString(KEY_SC_LAST_FILE_NAME, "") ?: ""
        set(value) = sp.edit { putString(KEY_SC_LAST_FILE_NAME, value) }

    var syncClipboardImagesEnabled: Boolean
        get() = sp.getBoolean(KEY_SC_SYNC_IMAGES, false)
        set(value) = sp.edit { putBoolean(KEY_SC_SYNC_IMAGES, value) }

    var syncClipboardFilesEnabled: Boolean
        get() = sp.getBoolean(KEY_SC_SYNC_FILES, false)
        set(value) = sp.edit { putBoolean(KEY_SC_SYNC_FILES, value) }

    var syncClipboardAttachmentMaxSizeMb: Int
        get() = sp.getInt(KEY_SC_ATTACHMENT_MAX_SIZE_MB, 50).coerceIn(1, 1024)
        set(value) = sp.edit { putInt(KEY_SC_ATTACHMENT_MAX_SIZE_MB, value.coerceIn(1, 1024)) }

    var syncClipboardWatchTreeUri: String
        get() = sp.getString(KEY_SC_WATCH_TREE_URI, "") ?: ""
        set(value) = sp.edit { putString(KEY_SC_WATCH_TREE_URI, value) }

    // ---- 备份/同步（WebDAV）偏好项 ----
    var webdavUrl: String
        get() = sp.getString(KEY_WD_URL, "") ?: ""
        set(value) = sp.edit { putString(KEY_WD_URL, value.trim()) }

    var webdavUsername: String
        get() = sp.getString(KEY_WD_USERNAME, "") ?: ""
        set(value) = sp.edit { putString(KEY_WD_USERNAME, value.trim()) }

    // 仅限本机使用，不随服务账号导出。
    var webdavEncryptionPassword: String
        get() = sp.getString(KEY_WD_ENCRYPTION_PASSWORD, "") ?: ""
        set(value) = sp.edit { putString(KEY_WD_ENCRYPTION_PASSWORD, value) }

    var webdavPassword: String
        get() = sp.getString(KEY_WD_PASSWORD, "") ?: ""
        set(value) = sp.edit { putString(KEY_WD_PASSWORD, value.trim()) }

    // ---- APK 更新：待安装文件路径（授权后自动继续安装使用；不参与导出） ----
    var pendingApkPath: String
        get() = sp.getString(KEY_PENDING_APK_PATH, "") ?: ""
        set(value) = sp.edit { putString(KEY_PENDING_APK_PATH, value.trim()) }

    companion object {
        private const val TAG = "Prefs"
        const val SETTINGS_UI_MODE_MATERIAL = "material"
        const val DEFAULT_SETTINGS_UI_MODE = "miuix"
        const val SETTINGS_THEME_MODE_SYSTEM = "system"
        const val APP_ICON_COLOR_SYSTEM = "system"
        const val APP_ICON_STYLE_CLASSIC = "classic"
        const val SETTINGS_THEME_MODE_LIGHT = "light"
        const val SETTINGS_THEME_MODE_DARK = "dark"
        const val SETTINGS_PAGE_SCALE_MIN = 0.8f
        const val SETTINGS_PAGE_SCALE_MAX = 1.2f
        const val DEFAULT_SETTINGS_PAGE_SCALE = 1.0f
        const val DEFAULT_KEEP_ALIVE_NOTIFICATION_CLICK_ROUTE = "history"
        const val DEFAULT_REMOTE_ASR_PORT = 16482
        const val REMOTE_ASR_PORT_MIN = 1024
        const val REMOTE_ASR_PORT_MAX = 65535

        const val JEV_CONFIDENCE_THRESHOLD_MIN = 0.0f
        const val JEV_CONFIDENCE_THRESHOLD_MAX = 1.0f
        const val JEV_CONFIDENCE_THRESHOLD_STEP = 0.05f
        const val DEFAULT_JEV_CONFIDENCE_THRESHOLD = 0.5f

        fun normalizeJevConfidenceThreshold(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_JEV_CONFIDENCE_THRESHOLD
            val clamped = value.coerceIn(JEV_CONFIDENCE_THRESHOLD_MIN, JEV_CONFIDENCE_THRESHOLD_MAX)
            return (kotlin.math.round(clamped * 20f) / 20f)
                .coerceIn(JEV_CONFIDENCE_THRESHOLD_MIN, JEV_CONFIDENCE_THRESHOLD_MAX)
        }

        // 输入/点击触觉反馈等级（兼容旧开关）
        const val HAPTIC_FEEDBACK_LEVEL_OFF = 0
        const val HAPTIC_FEEDBACK_LEVEL_SYSTEM = 1
        const val HAPTIC_FEEDBACK_LEVEL_WEAK = 2
        const val HAPTIC_FEEDBACK_LEVEL_LIGHT = 3
        const val HAPTIC_FEEDBACK_LEVEL_MEDIUM = 4
        const val HAPTIC_FEEDBACK_LEVEL_STRONG = 5
        const val HAPTIC_FEEDBACK_LEVEL_HEAVY = 6
        const val DEFAULT_HAPTIC_FEEDBACK_LEVEL = HAPTIC_FEEDBACK_LEVEL_SYSTEM
        private const val IME_FLOATING_KEYBOARD_WIDTH_SCALE_MIN = 0.6f
        // SharedPreferences keys 见 PrefsKeys.kt

        const val TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_MIN = 0
        const val TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_MAX_FINITE = 99
        const val TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_UNLIMITED = 100
        const val DEFAULT_TRIM_FINAL_TRAILING_PUNCT_THRESHOLD = TRIM_FINAL_TRAILING_PUNCT_THRESHOLD_UNLIMITED

        const val DEFAULT_ENDPOINT = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash"
        const val SF_ENDPOINT = "https://api.siliconflow.cn/v1/audio/transcriptions"
        const val SF_CHAT_COMPLETIONS_ENDPOINT = "https://api.siliconflow.cn/v1/chat/completions"
        const val DEFAULT_SF_MODEL = PrefsOptionLists.SF_MODEL_SENSEVOICE
        const val DEFAULT_SF_OMNI_MODEL = PrefsOptionLists.SF_MODEL_OMNI_INSTRUCT

        // SiliconFlow 免费服务模型配置
        const val DEFAULT_SF_FREE_ASR_MODEL = PrefsOptionLists.SF_MODEL_SENSEVOICE // 免费 ASR 默认模型
        const val DEFAULT_SF_FREE_LLM_MODEL = "Qwen/Qwen3-8B" // 免费 LLM 默认模型

        // 免费 ASR 可选模型列表
        val SF_FREE_ASR_MODELS: List<String> = PrefsOptionLists.SF_FREE_ASR_MODELS

        // 付费 ASR 可选模型列表（含 Omni 多模态）
        val SF_PAID_ASR_MODELS: List<String> = PrefsOptionLists.SF_PAID_ASR_MODELS

        // 免费 LLM 可选模型列表
        val SF_FREE_LLM_MODELS: List<String> = PrefsOptionLists.SF_FREE_LLM_MODELS

        // OpenAI Audio Transcriptions 默认值
        const val DEFAULT_OA_ASR_ENDPOINT = "https://api.openai.com/v1/audio/transcriptions"
        const val DEFAULT_OA_ASR_MODEL = "gpt-4o-mini-transcribe"

        // OpenRouter Audio Transcriptions 默认值
        const val DEFAULT_OPENROUTER_ASR_ENDPOINT = "https://openrouter.ai/api/v1/audio/transcriptions"
        const val DEFAULT_OPENROUTER_ASR_MODEL = "qwen/qwen3-asr-flash-2026-02-10"

        // MiMo ASR 默认值
        const val DEFAULT_MIMO_ASR_ENDPOINT = "https://api.xiaomimimo.com/v1/chat/completions"
        const val DEFAULT_MIMO_ASR_LANGUAGE = "auto"

        // MiMo 端点预设
        const val MIMO_ENDPOINT_PRESET_CN = "cn"
        const val MIMO_ENDPOINT_PRESET_SGP = "sgp"
        const val MIMO_ENDPOINT_PRESET_AMS = "ams"
        const val MIMO_ENDPOINT_PRESET_PAYGO = "paygo"
        const val MIMO_ENDPOINT_PRESET_CUSTOM = "custom"

        val MIMO_ENDPOINT_PRESETS: Map<String, String> = mapOf(
            MIMO_ENDPOINT_PRESET_CN to "https://token-plan-cn.xiaomimimo.com/v1/chat/completions",
            MIMO_ENDPOINT_PRESET_SGP to "https://token-plan-sgp.xiaomimimo.com/v1/chat/completions",
            MIMO_ENDPOINT_PRESET_AMS to "https://token-plan-ams.xiaomimimo.com/v1/chat/completions",
            MIMO_ENDPOINT_PRESET_PAYGO to "https://api.xiaomimimo.com/v1/chat/completions",
            MIMO_ENDPOINT_PRESET_CUSTOM to ""
        )

        // DashScope 默认
        const val DEFAULT_DASH_MODEL = "qwen-audio-3.0-asr-flash"
        const val DASH_MODEL_QWEN35_OMNI_FLASH = "qwen3.5-omni-flash"
        const val DASH_MODEL_QWEN38_OMNI_FLASH = "qwen3.8-omni-flash"
        const val DASH_MODEL_QWEN35_OMNI_PLUS = "qwen3.5-omni-plus"
        const val DASH_MODEL_FUN_ASR_FLASH = "fun-asr-flash-2026-06-15"
        const val DASH_MODEL_QWEN_AUDIO_4_FLASH = "qwen-audio-4-asr"
        const val DASH_MODEL_QWEN_AUDIO_31_FLASH = "qwen-audio-3.1-asr-flash"
        const val DASH_MODEL_QWEN_AUDIO_FLASH = "qwen-audio-3.0-asr-flash"
        const val DASH_MODEL_QWEN3_FLASH = "qwen3-asr-flash"
        const val DASH_MODEL_FUN_ASR_REALTIME = "fun-asr-realtime"
        const val DASH_MODEL_QWEN_AUDIO_4_REALTIME = "qwen-audio-4-asr-streaming"
        const val DASH_MODEL_QWEN_AUDIO_31_MESSAGE = "qwen-audio-3.1-asr-flash-message"
        const val DASH_MODEL_QWEN_AUDIO_31_REALTIME = "qwen-audio-3.1-asr-flash-streaming"
        const val DASH_MODEL_QWEN_AUDIO_REALTIME = "qwen-audio-3.0-asr-flash-streaming"
        const val DASH_MODEL_QWEN3_REALTIME = "qwen3-asr-flash-realtime"

        // Gemini 默认
        const val DEFAULT_GEM_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta"
        const val DEFAULT_GEM_MODEL = "gemini-2.5-flash"
        const val DEFAULT_GEM_TRANSCRIBE_MODEL = "gemini-3.5-transcribe"

        // Zhipu GLM ASR 默认
        const val DEFAULT_ZHIPU_TEMPERATURE = 0.95f

        // StepAudio ASR 默认
        const val STEPAUDIO_ENDPOINT_PRESET_PAYGO = "paygo"
        const val STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN = "coding_plan"
        const val STEPAUDIO_ENDPOINT_PRESET_CUSTOM = "custom"

        const val DEFAULT_STEPAUDIO_ASR_ENDPOINT = "https://api.stepfun.com/v1/audio/asr/sse"
        const val STEPAUDIO_ASR_ENDPOINT = DEFAULT_STEPAUDIO_ASR_ENDPOINT

        val STEPAUDIO_ENDPOINT_PRESETS: Map<String, String> = mapOf(
            STEPAUDIO_ENDPOINT_PRESET_PAYGO to DEFAULT_STEPAUDIO_ASR_ENDPOINT,
            STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN to
                "https://api.stepfun.com/step_plan/v1/audio/asr/sse",
            STEPAUDIO_ENDPOINT_PRESET_CUSTOM to ""
        )

        const val DEFAULT_STEPAUDIO_ASR_MODEL = "stepaudio-2.5-asr"
        const val STEPAUDIO_ASR_MODEL_MAX = "stepaudio-3-asr-max"
        const val STEPAUDIO_ASR_MODEL_STREAM = "stepaudio-2.5-asr-stream"
        val STEPAUDIO_ASR_MODELS: List<String> = listOf(
            DEFAULT_STEPAUDIO_ASR_MODEL,
            STEPAUDIO_ASR_MODEL_MAX,
            STEPAUDIO_ASR_MODEL_STREAM
        )
        const val DEFAULT_COHERE_ASR_MODEL = "cohere-transcribe-03-2026"
        const val COHERE_ARABIC_ASR_MODEL = "cohere-transcribe-arabic-07-2026"
        const val DEFAULT_COHERE_ASR_LANGUAGE = "zh"

        val COHERE_ASR_MODELS: List<String> = listOf(
            DEFAULT_COHERE_ASR_MODEL,
            COHERE_ARABIC_ASR_MODEL
        )

        // 合理的OpenAI格式默认值
        const val DEFAULT_LLM_ENDPOINT = "https://api.openai.com/v1"
        const val DEFAULT_LLM_MODEL = "gpt-4o-mini"
        const val DEFAULT_LLM_TEMPERATURE = 1.0f
        const val DEFAULT_CUSTOM_REASONING_PARAMS_ON_JSON = "{}"
        const val DEFAULT_CUSTOM_REASONING_PARAMS_OFF_JSON = "{}"

        // 静音自动判停默认值
        const val DEFAULT_SILENCE_WINDOW_MS = 1200
        const val DEFAULT_SILENCE_SENSITIVITY = 2 // 高 / 标准 / 低
        const val DEFAULT_RECORDING_MAX_DURATION_MS = 120_000
        const val RECORDING_MAX_DURATION_MIN_MS = 30_000
        const val RECORDING_MAX_DURATION_MAX_MS = 600_000
        const val RECORDING_MAX_DURATION_STEP_MS = 30_000

        // 标点按钮默认值
        const val DEFAULT_PUNCT_1 = "，"
        const val DEFAULT_PUNCT_2 = "。"
        const val DEFAULT_PUNCT_3 = "！"
        const val DEFAULT_PUNCT_4 = "？"

        // 悬浮球默认大小（dp）
        const val DEFAULT_FLOATING_BALL_SIZE_DP = 44

        const val VOLUME_KEY_MODE_UP_TOGGLE = "volume_up_toggle"
        const val VOLUME_KEY_MODE_DOWN_TOGGLE = "volume_down_toggle"
        const val VOLUME_KEY_MODE_UP_START_DOWN_STOP = "volume_up_start_down_stop"
        const val VOLUME_KEY_MODE_DOWN_START_UP_STOP = "volume_down_start_up_stop"

        const val SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MIN = 0
        const val DEFAULT_SONIOX_ENDPOINT_SENSITIVITY_LEVEL = 10
        const val SONIOX_ENDPOINT_SENSITIVITY_LEVEL_MAX = 20

        val VOLUME_KEY_RECORDING_MODES: Set<String> = setOf(
            VOLUME_KEY_MODE_UP_TOGGLE,
            VOLUME_KEY_MODE_DOWN_TOGGLE,
            VOLUME_KEY_MODE_UP_START_DOWN_STOP,
            VOLUME_KEY_MODE_DOWN_START_UP_STOP
        )

        // Soniox 默认端点
        const val SONIOX_API_BASE_URL = "https://api.soniox.com"
        const val SONIOX_FILES_ENDPOINT = "$SONIOX_API_BASE_URL/v1/files"
        const val SONIOX_TRANSCRIPTIONS_ENDPOINT = "$SONIOX_API_BASE_URL/v1/transcriptions"
        const val SONIOX_WS_URL = "wss://stt-rt.soniox.com/transcribe-websocket"
    }

    private fun normalizeVolumeKeyRecordingMode(value: String?): String {
        val mode = value?.trim().orEmpty()
        return if (mode in VOLUME_KEY_RECORDING_MODES) mode else VOLUME_KEY_MODE_UP_TOGGLE
    }

    // 上限由 IME 窗口按当前屏幕计算，避免超宽屏拖拽宽度被持久化层回缩。
    private fun normalizeImeFloatingKeyboardWidthScale(value: Float): Float = if (value.isFinite()) value.coerceAtLeast(IME_FLOATING_KEYBOARD_WIDTH_SCALE_MIN) else 1.0f

    // 导出全部设置为 JSON 字符串（包含密钥，仅用于本地备份/迁移）
    fun exportJsonString(): String = PrefsBackup.exportJsonString(this)

    // 从 JSON 字符串导入。仅覆盖提供的键；解析失败返回 false。
    fun importJsonString(json: String): Boolean {
        val ok = PrefsBackup.importJsonString(this, json)
        if (!ok) return false
        PrefsInitTasks.migrateFunAsrFromSenseVoiceIfNeeded(sp)
        PrefsInitTasks.migrateSiliconFlowAsrModelsIfNeeded(sp)
        Log.i(TAG, "Successfully imported settings from JSON")
        return true
    }
}
