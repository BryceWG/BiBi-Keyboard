// Background source loading, validation, confirmed save, and isolated trial state for the ASR plugin editor.
package com.brycewg.asrkb.ui.settings.compose.screens

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AudioCaptureManager
import com.brycewg.asrkb.asr.PcmCaptureEnd
import com.brycewg.asrkb.asr.plugin.ASR_PLUGIN_SOURCE_MAX_BYTES
import com.brycewg.asrkb.asr.plugin.AsrPluginManifestException
import com.brycewg.asrkb.asr.plugin.AsrPluginRuntime
import com.brycewg.asrkb.asr.plugin.AsrPluginTrialDebugEvent
import com.brycewg.asrkb.asr.plugin.AsrPluginTrialResult
import com.brycewg.asrkb.asr.plugin.AsrPluginTrialRunner
import com.brycewg.asrkb.asr.plugin.PluginInstallCandidate
import com.brycewg.asrkb.asr.plugin.PluginInstallOrigin
import com.brycewg.asrkb.asr.plugin.PluginScriptEntry
import com.brycewg.asrkb.asr.plugin.PluginScriptRepository
import com.brycewg.asrkb.asr.plugin.PluginScriptRepositoryException
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.plugin.provider.toJsProviderDescriptor
import com.brycewg.asrkb.asr.plugin.resolveAsrPluginTrialConfigGuard
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.LegacyVendorIdMapper
import com.brycewg.asrkb.asr.provider.LocalizedText
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.asr.provider.ProviderSource
import com.brycewg.asrkb.asr.provider.supportsBatchOnlyJsExecution
import com.brycewg.asrkb.ui.settings.compose.core.AsrPluginEditorMode
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AsrPluginEditorBusy(
    @param:StringRes val messageRes: Int
) {
    VALIDATING(R.string.asr_provider_manager_validating),
    SAVING(R.string.asr_plugin_editor_saving)
}

internal sealed interface AsrPluginEditorCheck {
    data class Passed(val message: String) : AsrPluginEditorCheck

    data class Failed(
        val message: String,
        val line: Int? = null,
        val column: Int? = null
    ) : AsrPluginEditorCheck
}

internal data class AsrPluginEditorSavedNotice(
    val id: Long,
    @param:StringRes val titleRes: Int,
    @param:StringRes val messageRes: Int,
    val formatArgs: List<String> = emptyList()
)

internal enum class AsrPluginEditorTrialInput {
    SAMPLE,
    RECORDED
}

internal data class AsrPluginEditorCandidateInfo(
    val providerId: ProviderId,
    val displayName: LocalizedText,
    val version: String,
    val allowedDomains: Set<String>,
    val allowUserConfiguredEndpointHost: Boolean,
    val trialSupported: Boolean,
    val trialCarriesSavedConfig: Boolean = false,
    val trialStripsSavedCredentials: Boolean = false
)

internal data class AsrPluginEditorTrialResultUi(
    val success: Boolean,
    val text: String? = null,
    val message: String? = null,
    val code: String? = null,
    val elapsedMs: Long
)

internal data class AsrPluginEditorTrialState(
    val running: Boolean = false,
    val recording: Boolean = false,
    val input: AsrPluginEditorTrialInput? = null,
    val events: List<AsrPluginTrialDebugEvent> = emptyList(),
    val result: AsrPluginEditorTrialResultUi? = null,
    val cancelled: Boolean = false
)

internal data class AsrPluginEditorUiState(
    val loading: Boolean = true,
    @param:StringRes val loadFailureRes: Int? = null,
    val loadRevision: Long = 0L,
    val source: String = "",
    val loadedProviderId: String? = null,
    val check: AsrPluginEditorCheck? = null,
    val candidateInfo: AsrPluginEditorCandidateInfo? = null,
    val pendingInstall: AsrProviderManagerPendingInstall? = null,
    val busy: AsrPluginEditorBusy? = null,
    val savedNotice: AsrPluginEditorSavedNotice? = null,
    val trial: AsrPluginEditorTrialState = AsrPluginEditorTrialState()
)

internal class AsrPluginEditorViewModel(
    application: Application
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AsrPluginEditorUiState())
    val uiState: StateFlow<AsrPluginEditorUiState> = _uiState.asStateFlow()

    private val repository: PluginScriptRepository by lazy {
        PluginScriptRepository(getApplication())
    }

    private var loadedRequestKey: Long? = null
    private var loadJob: Job? = null
    private var pendingCandidate: PluginInstallCandidate? = null
    private var noticeSequence = 0L

    @Volatile
    private var trialGeneration = 0L
    private var trialJob: Job? = null
    private var recordingJob: Job? = null
    private var recordingCaptureEnd: PcmCaptureEnd? = null
    private var recordingOutput: ByteArrayOutputStream? = null

    fun load(
        mode: AsrPluginEditorMode,
        sourceProviderId: String?,
        requestKey: Long,
        force: Boolean = false
    ) {
        if (!force && loadedRequestKey == requestKey) return
        loadedRequestKey = requestKey
        loadJob?.cancel()
        cancelActiveTrialAndRecording()
        pendingCandidate = null
        _uiState.value = AsrPluginEditorUiState(loading = true)
        val app = getApplication<Application>()
        val job = viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    buildInitialSource(mode, sourceProviderId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: CloneSourceRewriteException) {
                LoadResult.Failure(R.string.asr_plugin_editor_clone_failed)
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load plugin editor source", error)
                LoadResult.Failure(R.string.asr_plugin_editor_load_failed)
            }
            _uiState.update { state ->
                when (result) {
                    is LoadResult.Success -> state.copy(
                        loading = false,
                        loadFailureRes = null,
                        loadRevision = state.loadRevision + 1,
                        source = result.source,
                        loadedProviderId = result.providerId,
                        check = null,
                        candidateInfo = null,
                        pendingInstall = null,
                        busy = null,
                        trial = AsrPluginEditorTrialState()
                    )

                    is LoadResult.Failure -> state.copy(
                        loading = false,
                        loadFailureRes = result.messageRes,
                        source = "",
                        loadedProviderId = null,
                        check = null,
                        candidateInfo = null,
                        pendingInstall = null,
                        busy = null,
                        trial = AsrPluginEditorTrialState()
                    )
                }
            }
        }
        loadJob = job
        job.invokeOnCompletion {
            if (loadJob === job) loadJob = null
        }
    }

    fun markSourceDirty() {
        val state = _uiState.value
        if (state.loading || state.busy != null || state.pendingInstall != null) return
        val hasStaleState = state.check != null ||
            state.candidateInfo != null ||
            pendingCandidate != null ||
            state.trial.running ||
            state.trial.recording ||
            state.trial.result != null ||
            state.trial.events.isNotEmpty() ||
            state.trial.cancelled
        if (!hasStaleState) return
        cancelActiveTrialAndRecording()
        pendingCandidate = null
        _uiState.update {
            it.copy(
                check = null,
                candidateInfo = null,
                pendingInstall = null,
                trial = AsrPluginEditorTrialState()
            )
        }
    }

    fun syncDraft(source: String) {
        val state = _uiState.value
        if (state.loading || state.source == source) return
        _uiState.update { it.copy(source = source) }
    }

    fun validateSource(currentSource: String = _uiState.value.source) {
        val state = _uiState.value
        if (
            state.loading ||
            state.busy != null ||
            state.pendingInstall != null ||
            state.trial.running ||
            state.trial.recording
        ) {
            return
        }
        if (!startBusy(AsrPluginEditorBusy.VALIDATING, currentSource)) return
        viewModelScope.launch {
            val outcome = validateSourceInternal(currentSource)
            when (outcome) {
                is ValidationOutcome.Valid -> {
                    pendingCandidate = outcome.candidate
                    _uiState.update {
                        it.copy(
                            busy = null,
                            check = outcome.check,
                            candidateInfo = outcome.candidate.toCandidateInfo(
                                trialCarriesSavedConfig = outcome.trialCarriesSavedConfig,
                                trialStripsSavedCredentials = outcome.trialStripsSavedCredentials
                            ),
                            pendingInstall = null
                        )
                    }
                }

                is ValidationOutcome.Invalid -> {
                    pendingCandidate = null
                    _uiState.update {
                        it.copy(
                            busy = null,
                            check = outcome.check,
                            candidateInfo = null,
                            pendingInstall = null
                        )
                    }
                }
            }
        }
    }

    fun requestSave(currentSource: String = _uiState.value.source) {
        val state = _uiState.value
        if (
            state.loading ||
            state.busy != null ||
            state.pendingInstall != null ||
            state.trial.running ||
            state.trial.recording
        ) {
            return
        }
        if (!startBusy(AsrPluginEditorBusy.VALIDATING, currentSource)) return
        viewModelScope.launch {
            val outcome = validateSourceInternal(currentSource)
            when (outcome) {
                is ValidationOutcome.Valid -> {
                    pendingCandidate = outcome.candidate
                    _uiState.update {
                        it.copy(
                            busy = null,
                            check = outcome.check,
                            candidateInfo = outcome.candidate.toCandidateInfo(
                                trialCarriesSavedConfig = outcome.trialCarriesSavedConfig,
                                trialStripsSavedCredentials = outcome.trialStripsSavedCredentials
                            ),
                            pendingInstall = outcome.candidate.toPendingInstall(
                                outcome.installedPlugin
                            )
                        )
                    }
                }

                is ValidationOutcome.Invalid -> {
                    pendingCandidate = null
                    _uiState.update {
                        it.copy(
                            busy = null,
                            check = outcome.check,
                            candidateInfo = null,
                            pendingInstall = null
                        )
                    }
                }
            }
        }
    }

    fun cancelPendingInstall() {
        if (_uiState.value.busy != null) return
        pendingCandidate = null
        _uiState.update { it.copy(pendingInstall = null) }
    }

    fun confirmPendingInstall() {
        val state = _uiState.value
        val candidate = pendingCandidate ?: return
        if (state.loading || state.busy != null || state.trial.running || state.trial.recording) return
        val allowUpdateUrlChange = state.pendingInstall?.hasUpdateUrlChange == true
        pendingCandidate = null
        _uiState.update {
            it.copy(
                busy = AsrPluginEditorBusy.SAVING,
                pendingInstall = null,
                savedNotice = null
            )
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            val installed = try {
                withContext(Dispatchers.IO) {
                    repository.confirmInstall(
                        candidate = candidate,
                        allowUpdateUrlChange = allowUpdateUrlChange,
                        installOrigin = PluginInstallOrigin.USER_CUSTOM
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Failed to save plugin (${error.code})")
                val messageRes = PluginInstallErrorUiMapper.confirmMessageRes(error.code)
                finishSaveFailure(messageRes, line = findManifestIdLineNumber(_uiState.value.source))
                return@launch
            } catch (error: Exception) {
                Log.w(TAG, "Failed to save plugin", error)
                finishSaveFailure(R.string.asr_provider_manager_install_save_failed)
                return@launch
            }
            try {
                JsPluginProviderRegistrar.refreshFromRepository(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Plugin saved but registry refresh failed", error)
            }
            noticeSequence += 1
            _uiState.update {
                it.copy(
                    busy = null,
                    pendingInstall = null,
                    savedNotice = AsrPluginEditorSavedNotice(
                        id = noticeSequence,
                        titleRes = R.string.asr_plugin_editor_saved_title,
                        messageRes = R.string.asr_plugin_editor_saved_message,
                        formatArgs = listOf(installed.providerId.value, installed.version)
                    )
                )
            }
        }
    }

    fun consumeSavedNotice() {
        _uiState.update { it.copy(savedNotice = null) }
    }

    fun startSampleTrial() {
        val state = _uiState.value
        if (!canStartTrial(state)) return
        val candidate = pendingCandidate ?: return
        val app = getApplication<Application>()
        val generation = beginTrialState(
            input = AsrPluginEditorTrialInput.SAMPLE,
            running = true,
            recording = false
        )
        val job = viewModelScope.launch {
            try {
                val pcm = withContext(Dispatchers.IO) {
                    app.assets.open(TRIAL_SAMPLE_ASSET).use { it.readBytes() }
                }
                runTrialAndUpdate(app, candidate, pcm, generation)
            } catch (cancelled: CancellationException) {
                if (generation == trialGeneration) {
                    _uiState.update { it.copy(trial = it.trial.copy(running = false)) }
                }
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load trial sample audio", error)
                if (generation == trialGeneration) {
                    _uiState.update {
                        it.copy(
                            trial = it.trial.copy(
                                running = false,
                                result = AsrPluginEditorTrialResultUi(
                                    success = false,
                                    message = app.getString(R.string.asr_plugin_editor_trial_failed),
                                    code = "SAMPLE_AUDIO_ERROR",
                                    elapsedMs = 0
                                )
                            )
                        )
                    }
                }
            }
        }
        trialJob = job
        job.invokeOnCompletion { if (trialJob === job) trialJob = null }
    }

    fun startTrialRecording() {
        val state = _uiState.value
        if (!canStartTrial(state)) return
        val app = getApplication<Application>()
        val audioManager = AudioCaptureManager(app)
        if (!audioManager.hasPermission()) return
        val output = ByteArrayOutputStream()
        val end = PcmCaptureEnd()
        val generation = beginTrialState(
            input = AsrPluginEditorTrialInput.RECORDED,
            running = false,
            recording = true
        )
        recordingOutput = output
        recordingCaptureEnd = end
        val job = viewModelScope.launch {
            try {
                audioManager.startCapture(end).flowOn(Dispatchers.IO).collect { chunk ->
                    if (generation == trialGeneration) output.write(chunk)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Trial recording failed", error)
                if (generation == trialGeneration) {
                    recordingCaptureEnd = null
                    recordingOutput = null
                    _uiState.update {
                        it.copy(
                            trial = it.trial.copy(
                                recording = false,
                                running = false,
                                input = null,
                                result = AsrPluginEditorTrialResultUi(
                                    success = false,
                                    message = app.getString(R.string.asr_plugin_editor_trial_record_failed),
                                    code = "RECORD_FAILED",
                                    elapsedMs = 0
                                )
                            )
                        )
                    }
                }
            }
        }
        recordingJob = job
        job.invokeOnCompletion { if (recordingJob === job) recordingJob = null }
    }

    fun finishTrialRecordingAndRun() {
        val state = _uiState.value
        if (!state.trial.recording) return
        val candidate = pendingCandidate
        val output = recordingOutput
        val captureJob = recordingJob
        val end = recordingCaptureEnd
        recordingCaptureEnd = null
        recordingOutput = null
        if (end?.requestStop {} == false) captureJob?.cancel()
        if (candidate == null || output == null) {
            captureJob?.cancel()
            cancelActiveTrialAndRecording()
            _uiState.update { it.copy(trial = AsrPluginEditorTrialState()) }
            return
        }
        val generation = trialGeneration
        _uiState.update {
            it.copy(
                trial = it.trial.copy(
                    recording = false,
                    running = true,
                    input = AsrPluginEditorTrialInput.RECORDED,
                    events = emptyList(),
                    result = null,
                    cancelled = false
                )
            )
        }
        val app = getApplication<Application>()
        val job = viewModelScope.launch {
            try {
                captureJob?.join()
                val pcm = output.toByteArray()
                runTrialAndUpdate(app, candidate, pcm, generation)
            } catch (cancelled: CancellationException) {
                if (generation == trialGeneration) {
                    _uiState.update { it.copy(trial = it.trial.copy(running = false)) }
                }
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to finish trial recording", error)
                if (generation == trialGeneration) {
                    _uiState.update {
                        it.copy(
                            trial = it.trial.copy(
                                running = false,
                                result = AsrPluginEditorTrialResultUi(
                                    success = false,
                                    message = app.getString(R.string.asr_plugin_editor_trial_record_failed),
                                    code = "RECORD_FAILED",
                                    elapsedMs = 0
                                )
                            )
                        )
                    }
                }
            }
        }
        trialJob = job
        job.invokeOnCompletion { if (trialJob === job) trialJob = null }
    }

    fun cancelTrialRecording() {
        if (!_uiState.value.trial.recording) return
        trialGeneration += 1
        cancelRecordingResources()
        _uiState.update {
            it.copy(trial = it.trial.copy(recording = false, input = null))
        }
    }

    fun stopTrial() {
        if (!_uiState.value.trial.running) return
        trialGeneration += 1
        trialJob?.cancel()
        trialJob = null
        cancelRecordingResources()
        _uiState.update {
            it.copy(trial = it.trial.copy(running = false, recording = false, cancelled = true))
        }
    }

    fun clearTrial() {
        cancelActiveTrialAndRecording()
        _uiState.update { it.copy(trial = AsrPluginEditorTrialState()) }
    }

    fun onLeaveEditor(currentSource: String? = null) {
        if (currentSource != null) {
            syncDraft(currentSource)
        }
        cancelActiveTrialAndRecording()
        _uiState.update { it.copy(trial = AsrPluginEditorTrialState()) }
    }

    private fun canStartTrial(state: AsrPluginEditorUiState): Boolean = !state.loading &&
        state.busy == null &&
        state.pendingInstall == null &&
        !state.trial.running &&
        !state.trial.recording &&
        state.check is AsrPluginEditorCheck.Passed &&
        state.candidateInfo?.trialSupported == true &&
        pendingCandidate != null

    private fun beginTrialState(
        input: AsrPluginEditorTrialInput,
        running: Boolean,
        recording: Boolean
    ): Long {
        trialJob?.cancel()
        trialJob = null
        cancelRecordingResources()
        trialGeneration += 1
        val generation = trialGeneration
        _uiState.update {
            it.copy(
                trial = AsrPluginEditorTrialState(
                    running = running,
                    recording = recording,
                    input = input
                )
            )
        }
        return generation
    }

    private fun cancelActiveTrialAndRecording() {
        trialGeneration += 1
        trialJob?.cancel()
        trialJob = null
        cancelRecordingResources()
    }

    private fun cancelRecordingResources() {
        val captureJob = recordingJob
        recordingJob = null
        recordingCaptureEnd?.requestStop {}
        recordingCaptureEnd = null
        recordingOutput = null
        captureJob?.cancel()
    }

    private suspend fun runTrialAndUpdate(
        app: Application,
        candidate: PluginInstallCandidate,
        pcm: ByteArray,
        generation: Long
    ) {
        val (configValues, installedManifest) = withContext(Dispatchers.IO) {
            val values = ProviderConfigStore(app).readActiveValues(candidate.providerId).orEmpty()
            values to repository.findPlugin(candidate.providerId)?.manifest
        }
        val result = AsrPluginTrialRunner.run(
            context = app,
            candidate = candidate,
            configValues = configValues,
            pcm16kMono = pcm,
            installedManifest = installedManifest,
            onDebugEvent = { event -> appendTrialEvent(generation, event) }
        ).toTrialUiResult()
        if (generation == trialGeneration) {
            _uiState.update { state ->
                if (generation != trialGeneration) {
                    state
                } else {
                    state.copy(
                        trial = state.trial.copy(
                            running = false,
                            recording = false,
                            result = result
                        )
                    )
                }
            }
        }
    }

    private fun appendTrialEvent(generation: Long, event: AsrPluginTrialDebugEvent) {
        if (generation != trialGeneration) return
        _uiState.update { state ->
            if (generation != trialGeneration) {
                state
            } else {
                val events = (state.trial.events + event).takeLast(TRIAL_EVENT_LIMIT)
                state.copy(trial = state.trial.copy(events = events))
            }
        }
    }

    private fun AsrPluginTrialResult.toTrialUiResult(): AsrPluginEditorTrialResultUi = when (this) {
        is AsrPluginTrialResult.Success -> AsrPluginEditorTrialResultUi(
            success = true,
            text = text,
            elapsedMs = elapsedMs
        )

        is AsrPluginTrialResult.Error -> AsrPluginEditorTrialResultUi(
            success = false,
            message = message,
            code = code,
            elapsedMs = elapsedMs
        )
    }

    private fun startBusy(operation: AsrPluginEditorBusy, currentSource: String): Boolean {
        if (_uiState.value.busy != null || _uiState.value.loading) return false
        _uiState.update {
            it.copy(
                source = currentSource,
                busy = operation,
                pendingInstall = null,
                savedNotice = null
            )
        }
        return true
    }

    private fun finishSaveFailure(@StringRes detailRes: Int, line: Int? = null) {
        val detail = getApplication<Application>().getString(detailRes)
        cancelActiveTrialAndRecording()
        _uiState.update {
            it.copy(
                busy = null,
                pendingInstall = null,
                candidateInfo = null,
                check = AsrPluginEditorCheck.Failed(message = detail, line = line),
                trial = AsrPluginEditorTrialState()
            )
        }
    }

    private suspend fun validateSourceInternal(source: String): ValidationOutcome {
        val app = getApplication<Application>()
        return withContext(Dispatchers.IO) {
            if (source.toByteArray(Charsets.UTF_8).size > ASR_PLUGIN_SOURCE_MAX_BYTES) {
                return@withContext ValidationOutcome.Invalid(
                    AsrPluginEditorCheck.Failed(
                        message = app.getString(R.string.asr_provider_manager_source_too_large)
                    )
                )
            }
            try {
                val candidate = repository.prepareInstallCandidate(source)
                val manifest = candidate.manifest
                val installedPlugin = repository.findPlugin(candidate.providerId)
                val activeValues = ProviderConfigStore(app)
                    .readActiveValues(candidate.providerId)
                    .orEmpty()
                val guard = resolveAsrPluginTrialConfigGuard(manifest, installedPlugin?.manifest)
                val sanitizedValues = guard.sanitize(activeValues)
                val name = manifest.name.default.ifBlank { manifest.id.value }
                ValidationOutcome.Valid(
                    candidate = candidate,
                    check = AsrPluginEditorCheck.Passed(
                        message = app.getString(
                            R.string.asr_plugin_editor_validation_passed,
                            name,
                            manifest.id.value,
                            manifest.version
                        )
                    ),
                    installedPlugin = installedPlugin,
                    trialCarriesSavedConfig = activeValues.isNotEmpty(),
                    trialStripsSavedCredentials = guard.stripsSavedCredentials &&
                        sanitizedValues != activeValues
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AsrPluginManifestException) {
                Log.w(TAG, "Editor manifest validation failed (${error.code})")
                val line = error.line ?: findManifestFieldLineNumber(source, error.fieldPath)
                val column = error.column?.takeIf { error.line != null }
                val detail = error.message
                    ?.takeIf { it.isNotBlank() }
                    ?: app.getString(R.string.asr_provider_manager_install_validation_failed)
                ValidationOutcome.Invalid(
                    AsrPluginEditorCheck.Failed(
                        message = formatValidationFailure(app, detail, line, column),
                        line = line,
                        column = column
                    )
                )
            } catch (error: PluginScriptRepositoryException) {
                Log.w(TAG, "Editor policy validation failed (${error.code})")
                val line = if (PluginInstallErrorUiMapper.isProviderConflict(error.code)) {
                    findManifestIdLineNumber(source)
                } else {
                    null
                }
                ValidationOutcome.Invalid(
                    AsrPluginEditorCheck.Failed(
                        message = app.getString(
                            PluginInstallErrorUiMapper.validationMessageRes(error.code)
                        ),
                        line = line
                    )
                )
            } catch (error: Exception) {
                Log.w(TAG, "Editor validation failed", error)
                ValidationOutcome.Invalid(
                    AsrPluginEditorCheck.Failed(
                        message = app.getString(R.string.asr_provider_manager_install_validation_failed)
                    )
                )
            }
        }
    }

    private fun buildInitialSource(
        mode: AsrPluginEditorMode,
        sourceProviderId: String?
    ): LoadResult = when (mode) {
        AsrPluginEditorMode.NEW_BATCH -> {
            val plugins = repository.listPlugins()
            val providerId = allocateUniqueTemplateId(TEMPLATE_BATCH_ID) {
                isProviderIdUnavailable(it, plugins)
            }
            LoadResult.Success(batchPluginTemplate(providerId), providerId)
        }

        AsrPluginEditorMode.NEW_STREAMING -> {
            val plugins = repository.listPlugins()
            val providerId = allocateUniqueTemplateId(TEMPLATE_STREAMING_ID) {
                isProviderIdUnavailable(it, plugins)
            }
            LoadResult.Success(streamingPluginTemplate(providerId), providerId)
        }

        AsrPluginEditorMode.EDIT -> {
            val providerId = parseProviderIdOrNull(sourceProviderId)
                ?: return LoadResult.Failure(R.string.asr_plugin_editor_load_failed)
            val snapshot = repository.readEffectiveSnapshot(providerId)
                ?: return LoadResult.Failure(R.string.asr_plugin_editor_load_failed)
            LoadResult.Success(snapshot.scriptSource, snapshot.providerId.value)
        }

        AsrPluginEditorMode.CLONE -> {
            val providerId = parseProviderIdOrNull(sourceProviderId)
                ?: return LoadResult.Failure(R.string.asr_plugin_editor_load_failed)
            val snapshot = repository.readEffectiveSnapshot(providerId)
                ?: return LoadResult.Failure(R.string.asr_plugin_editor_load_failed)
            val plugins = repository.listPlugins()
            val sourceId = snapshot.providerId.value
            val cloneId = allocateCloneProviderId(sourceId) {
                isProviderIdUnavailable(it, plugins)
            }
            val rewritten = clonePluginSource(snapshot.scriptSource, sourceId, cloneId)
                ?: throw CloneSourceRewriteException()
            LoadResult.Success(rewritten, cloneId)
        }
    }

    private fun isProviderIdUnavailable(
        candidate: String,
        plugins: List<PluginScriptEntry>
    ): Boolean {
        if (!ProviderId.ID_REGEX.matches(candidate)) return true
        val normalized = LegacyVendorIdMapper.normalize(candidate) ?: return true
        val providerId = runCatching { ProviderId(candidate) }.getOrNull() ?: return true
        if (AsrProviderRegistry.findById(providerId) != null) return true
        if (AsrProviderRegistry.providerIdForLegacyId(candidate) != null) return true
        val pluginConflict = plugins.any { entry ->
            entry.providerId.value == candidate ||
                LegacyVendorIdMapper.normalize(entry.providerId.value) == normalized ||
                entry.manifest.legacyIds.any { legacyId ->
                    legacyId.value == candidate ||
                        LegacyVendorIdMapper.normalize(legacyId.value) == normalized
                }
        }
        if (pluginConflict) return true
        return AsrProviderRegistry.all.any { provider ->
            val descriptor = provider.descriptor
            descriptor.id.value == candidate ||
                LegacyVendorIdMapper.normalize(descriptor.id.value) == normalized ||
                descriptor.legacyIds.any { legacyId ->
                    legacyId == candidate ||
                        LegacyVendorIdMapper.normalize(legacyId) == normalized
                }
        }
    }

    private fun parseProviderIdOrNull(raw: String?): ProviderId? = raw
        ?.takeIf { ProviderId.ID_REGEX.matches(it) }
        ?.let(::ProviderId)

    private fun PluginInstallCandidate.toCandidateInfo(
        trialCarriesSavedConfig: Boolean,
        trialStripsSavedCredentials: Boolean
    ): AsrPluginEditorCandidateInfo {
        val manifest = manifest
        val supportsTrial = manifest.runtime == AsrPluginRuntime.JS &&
            manifest
                .toJsProviderDescriptor(ProviderSource.JS_USER)
                .supportsBatchOnlyJsExecution
        return AsrPluginEditorCandidateInfo(
            providerId = providerId,
            displayName = manifest.name,
            version = version,
            allowedDomains = manifest.allowedDomains,
            allowUserConfiguredEndpointHost = manifest.allowUserConfiguredEndpointHost,
            trialSupported = supportsTrial,
            trialCarriesSavedConfig = trialCarriesSavedConfig,
            trialStripsSavedCredentials = trialStripsSavedCredentials
        )
    }

    private fun PluginInstallCandidate.toPendingInstall(
        installed: PluginScriptEntry?
    ): AsrProviderManagerPendingInstall = toProviderManagerPendingInstall(
        downloadHost = null,
        installed = installed
    )

    private fun formatValidationFailure(
        app: Application,
        detail: String,
        line: Int?,
        column: Int?
    ): String = when {
        line == null -> detail
        column == null -> app.getString(
            R.string.asr_plugin_editor_validation_error_line,
            line,
            detail
        )

        else -> app.getString(
            R.string.asr_plugin_editor_validation_error_line_column,
            line,
            column,
            detail
        )
    }

    private sealed interface LoadResult {
        data class Success(val source: String, val providerId: String) : LoadResult

        data class Failure(@param:StringRes val messageRes: Int) : LoadResult
    }

    private sealed interface ValidationOutcome {
        data class Valid(
            val candidate: PluginInstallCandidate,
            val check: AsrPluginEditorCheck.Passed,
            val installedPlugin: PluginScriptEntry?,
            val trialCarriesSavedConfig: Boolean,
            val trialStripsSavedCredentials: Boolean
        ) : ValidationOutcome

        data class Invalid(val check: AsrPluginEditorCheck.Failed) : ValidationOutcome
    }

    private class CloneSourceRewriteException : Exception()

    companion object {
        private const val TAG = "AsrPluginEditorVM"
        private const val TEMPLATE_BATCH_ID = "custom_batch_plugin"
        private const val TEMPLATE_STREAMING_ID = "custom_streaming_plugin"

        // Raw PCM16 16 kHz mono, 2.16 s, locally synthesized for this project; see
        // assets/licenses/AsrPluginTrialSample-LICENSE.txt for source and CC0 dedication.
        private const val TRIAL_SAMPLE_ASSET = "asr_plugin_trial/trial_sample_16k.pcm"
        private const val TRIAL_EVENT_LIMIT = 200
    }
}
