// ASR settings state and primary provider lifecycle orchestration.
package com.brycewg.asrkb.ui.settings.asr

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.AsrLocalVendorPreloadRequest
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.SherpaPunctuationManager
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.isJsPluginProvider
import com.brycewg.asrkb.store.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for ASR Settings screen, managing recording/VAD state and provider lifecycle.
 */
class AsrSettingsViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(AsrSettingsUiState())
    val uiState: StateFlow<AsrSettingsUiState> = _uiState.asStateFlow()

    private lateinit var prefs: Prefs
    private lateinit var appContext: Context
    private var initialized = false
    private var refreshJob: Job? = null

    fun initialize(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        prefs = Prefs(appContext)
        initialized = true
        refreshFromPrefs()
    }

    fun refreshFromPrefs() {
        if (initialized) {
            refreshJob?.cancel()
            val job = viewModelScope.launch(Dispatchers.IO) {
                loadInitialState()
            }
            refreshJob = job
            job.invokeOnCompletion {
                if (refreshJob === job) {
                    refreshJob = null
                }
            }
        }
    }

    private fun loadInitialState() {
        _uiState.value = AsrSettingsUiState(
            recordingAutoStopMode = prefs.recordingAutoStopMode,
            autoStopSilenceEnabled = prefs.autoStopOnSilenceEnabled,
            silenceWindowMs = prefs.autoStopSilenceWindowMs,
            silenceSensitivity = prefs.autoStopSilenceSensitivity,
            recordingMaxDurationMs = prefs.recordingMaxDurationMs,
            sfUseOmni = prefs.sfUseOmni
        )
    }

    internal fun updatePrimaryProvider(providerId: ProviderId) {
        val descriptor = AsrProviderRegistry.descriptorFor(providerId)
        val legacyVendor = if (descriptor?.isJsPluginProvider == true) {
            null
        } else {
            LegacyVendorIdMapper.legacyVendorFor(providerId)
        }
        applyPrimaryVendorChange(
            newVendor = legacyVendor,
            explicitProviderId = providerId
        )
    }

    private fun applyPrimaryVendorChange(
        newVendor: AsrVendor?,
        explicitProviderId: ProviderId?
    ) {
        val oldProviderId = prefs.primaryProviderId
        val newProviderId = explicitProviderId
            ?: newVendor?.let(LegacyVendorIdMapper::providerIdFor)
            ?: return
        if (explicitProviderId != null) {
            prefs.primaryProviderId = explicitProviderId
        } else if (newVendor != null) {
            prefs.asrVendor = newVendor
        }

        // 本地模型生命周期以 ProviderId 统一路由，覆盖 local_sherpa 插件与 Native 本地模型。
        if (oldProviderId != newProviderId) {
            try {
                AsrLocalVendorLifecycles.unload(oldProviderId)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to unload local ASR provider $oldProviderId", e)
            }
        }

        // FireRedASR 仍依赖通用标点模型，切换时如未安装则提示一次。
        val effectiveVendor = newVendor ?: LegacyVendorIdMapper.legacyVendorFor(newProviderId)
        if (effectiveVendor == AsrVendor.FireRedAsr) {
            try {
                SherpaPunctuationManager.maybeWarnModelMissing(appContext)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to warn punctuation model missing on provider change", t)
            }
        }

        if (!AsrLocalVendorLifecycles.isLocalProvider(newProviderId)) return
        if (!AsrLocalVendorLifecycles.isPreloadEnabled(appContext, prefs, newProviderId)) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                AsrLocalVendorLifecycles.preload(
                    newProviderId,
                    AsrLocalVendorPreloadRequest.create(
                        context = appContext,
                        prefs = prefs
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to preload local ASR provider $newProviderId", e)
            }
        }
    }

    fun updateAutoStopSilence(enabled: Boolean) {
        prefs.autoStopOnSilenceEnabled = enabled
        _uiState.value = _uiState.value.copy(
            recordingAutoStopMode = prefs.recordingAutoStopMode,
            autoStopSilenceEnabled = prefs.autoStopOnSilenceEnabled
        )
    }

    fun updateRecordingAutoStopMode(mode: Prefs.RecordingAutoStopMode) {
        prefs.recordingAutoStopMode = mode
        _uiState.value = _uiState.value.copy(
            recordingAutoStopMode = mode,
            autoStopSilenceEnabled = mode == Prefs.RecordingAutoStopMode.SILENCE
        )
    }

    fun updateSilenceWindow(windowMs: Int) {
        prefs.autoStopSilenceWindowMs = windowMs
        _uiState.value = _uiState.value.copy(silenceWindowMs = prefs.autoStopSilenceWindowMs)
    }

    fun updateSilenceSensitivity(sensitivity: Int) {
        prefs.autoStopSilenceSensitivity = sensitivity
        _uiState.value = _uiState.value.copy(silenceSensitivity = prefs.autoStopSilenceSensitivity)
    }

    fun updateRecordingMaxDuration(durationMs: Int) {
        prefs.recordingMaxDurationMs = durationMs
        _uiState.value = _uiState.value.copy(recordingMaxDurationMs = prefs.recordingMaxDurationMs)
    }

    fun updateSfUseOmni(enabled: Boolean) {
        prefs.sfUseOmni = enabled
        _uiState.value = _uiState.value.copy(sfUseOmni = enabled)
    }

    companion object {
        private const val TAG = "AsrSettingsViewModel"
    }
}

/**
 * UI State for ASR Settings screen.
 */
data class AsrSettingsUiState(
    val recordingAutoStopMode: Prefs.RecordingAutoStopMode = Prefs.RecordingAutoStopMode.MANUAL,
    val autoStopSilenceEnabled: Boolean = false,
    val silenceWindowMs: Int = 1200,
    val silenceSensitivity: Int = Prefs.DEFAULT_SILENCE_SENSITIVITY,
    val recordingMaxDurationMs: Int = Prefs.DEFAULT_RECORDING_MAX_DURATION_MS,
    val sfUseOmni: Boolean = false
)
