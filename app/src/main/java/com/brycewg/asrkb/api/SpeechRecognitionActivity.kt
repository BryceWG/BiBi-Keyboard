// 对外语音识别入口：在前台录音，通过 Activity Result 返回单条终稿。
package com.brycewg.asrkb.api

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.plugin.provider.JsPluginProviderRegistrar
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.BibiViewThemes
import com.brycewg.asrkb.ui.WindowInsetsHelper
import com.brycewg.asrkb.ui.floatingball.RecordingRibbonOverlayView
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogAction
import com.brycewg.asrkb.ui.settings.compose.components.SettingsDialogActionRow
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsTheme
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.ProvideAppUiScale
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class SpeechRecognitionActivity :
    ComponentActivity(),
    ExternalSpeechCallbacks {
    private val prefs by lazy { Prefs(this) }
    private lateinit var ribbon: RecordingRibbonOverlayView
    private var session: ExternalSpeechSession? = null
    private var pendingPrepareJob: Job? = null
    private var listening by mutableStateOf(false)
    private var preview by mutableStateOf("")
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != RecognizerIntent.ACTION_RECOGNIZE_SPEECH) {
            finish()
            return
        }
        WindowInsetsHelper.configureEdgeToEdge(window)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.36f)
        val theme = BibiViewThemes.resolve(this, prefs)
        ribbon = RecordingRibbonOverlayView(this).apply { setTheme(theme) }
        onBackPressedDispatcher.addCallback(this) { cancelRecognition() }
        val mode = BibiUiMode.fromId(prefs.settingsUiMode)
        val themeMode = prefs.settingsThemeMode
        val pageScale = prefs.settingsPageScale
        setContent {
            BibiSettingsTheme(mode, themeMode, useMiuixScaffold = false) {
                ProvideAppUiScale(pageScale) {
                    RecognitionPanel(mode)
                }
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (session != null || pendingPrepareJob != null) return
        if (AsrProviderRegistry.isPluginCatalogInitializing()) {
            val job = lifecycleScope.launch {
                JsPluginProviderRegistrar.awaitInFlightRegistration(CATALOG_WAIT_MAX_MS)
                pendingPrepareJob = null
                if (!isFinishing && !isDestroyed && session == null) {
                    startPreparedSession()
                }
            }
            pendingPrepareJob = job
            job.invokeOnCompletion {
                if (pendingPrepareJob === job) pendingPrepareJob = null
            }
            return
        }
        startPreparedSession()
    }

    private fun startPreparedSession() {
        val active = ExternalSpeechSession(1, this, prefs, this, callerControlsStop = false)
        if (!active.prepare()) {
            Toast.makeText(this, R.string.history_fail_reason_unknown, Toast.LENGTH_SHORT).show()
            setResult(RecognizerIntent.RESULT_CLIENT_ERROR)
            finish()
            return
        }
        session = active
        active.start()
    }

    override fun onPause() {
        pendingPrepareJob?.cancel()
        pendingPrepareJob = null
        if (session != null) cancelRecognition()
        super.onPause()
    }

    private fun cancelRecognition() {
        pendingPrepareJob?.cancel()
        pendingPrepareJob = null
        val active = session
        session = null
        active?.cancel()
        finish()
    }

    private fun updateSession(action: () -> Unit) {
        runOnUiThread {
            if (session != null) action()
        }
    }

    override fun onState(sessionId: Int, state: Int, message: String) = updateSession {
        when (state) {
            ExternalSpeechSessionState.RECORDING -> {
                listening = true
                ribbon.beginRecording()
            }
            ExternalSpeechSessionState.PROCESSING -> {
                listening = false
                ribbon.beginLoading()
            }
        }
    }

    override fun onAmplitude(sessionId: Int, amplitude: Float) = updateSession {
        ribbon.updateLevel(amplitude)
    }

    override fun onPartial(sessionId: Int, text: String) = updateSession {
        preview = text
    }

    override fun onFinal(sessionId: Int, text: String) = updateSession {
        session = null
        if (text.isBlank()) {
            setResult(RecognizerIntent.RESULT_NO_MATCH)
        } else {
            setResult(RESULT_OK, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(text)))
        }
        finish()
    }

    override fun onError(sessionId: Int, code: Int, message: String) = updateSession {
        session = null
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        setResult(RecognizerIntent.RESULT_CLIENT_ERROR)
        finish()
    }

    override fun onSessionDone(sessionId: Int) = Unit

    @Composable
    private fun RecognitionPanel(mode: BibiUiMode) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            AndroidView(factory = { ribbon }, modifier = Modifier.fillMaxSize().padding(bottom = 76.dp))
            if (preview.isNotBlank()) {
                RecognitionCard(mode, Modifier.align(Alignment.Center).padding(horizontal = SettingsLayoutMetrics.ComponentSpacing).padding(bottom = 120.dp)) {
                    val inset = Modifier.fillMaxWidth().padding(SettingsLayoutMetrics.ComponentSpacing)
                    when (mode) {
                        BibiUiMode.Material -> Text(
                            preview,
                            modifier = inset,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            maxLines = 3
                        )

                        BibiUiMode.Miuix -> MiuixText(
                            preview,
                            modifier = inset,
                            style = MiuixTheme.textStyles.body1,
                            textAlign = TextAlign.Center,
                            maxLines = 3
                        )
                    }
                }
            }
            RecognitionCard(mode, Modifier.padding(SettingsLayoutMetrics.ComponentSpacing)) {
                Column(
                    modifier = Modifier.padding(SettingsLayoutMetrics.ComponentSpacing),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val status = stringResource(if (listening) R.string.status_listening else R.string.status_recognizing)
                    when (mode) {
                        BibiUiMode.Material -> Text(status, style = MaterialTheme.typography.titleMedium)
                        BibiUiMode.Miuix -> MiuixText(status, style = MiuixTheme.textStyles.title4)
                    }
                    SettingsDialogActionRow(
                        uiMode = mode,
                        modifier = Modifier.padding(top = SettingsLayoutMetrics.ComponentSpacing),
                        actions = listOf(
                            SettingsDialogAction(stringResource(R.string.btn_cancel), ::cancelRecognition),
                            SettingsDialogAction(
                                text = stringResource(R.string.onboarding_btn_finish),
                                primary = true,
                                enabled = listening,
                                onClick = {
                                    listening = false
                                    session?.stop()
                                }
                            )
                        )
                    )
                }
            }
        }
    }

    @Composable
    private fun RecognitionCard(mode: BibiUiMode, modifier: Modifier, content: @Composable () -> Unit) {
        val card = modifier.widthIn(max = 480.dp).fillMaxWidth()
        when (mode) {
            BibiUiMode.Material -> Surface(
                modifier = card,
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                content = content
            )

            BibiUiMode.Miuix -> MiuixCard(modifier = card) { content() }
        }
    }

    companion object {
        private const val CATALOG_WAIT_MAX_MS = 3_000L
    }
}
