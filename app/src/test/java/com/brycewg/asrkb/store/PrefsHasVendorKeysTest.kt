// JVM regression tests for real Prefs ASR supplier configured checks.
package com.brycewg.asrkb.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.asr.AsrVendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsHasVendorKeysTest {
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        prefs = Prefs(context)
    }

    @Test
    fun openAiOfficialEndpointRequiresApiKey() {
        prefs.setPrefString(KEY_OA_ASR_ENDPOINT, Prefs.DEFAULT_OA_ASR_ENDPOINT)
        prefs.setPrefString(KEY_OA_ASR_MODEL, Prefs.DEFAULT_OA_ASR_MODEL)
        prefs.setPrefString(KEY_OA_ASR_API_KEY, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.OpenAI))

        prefs.setPrefString(KEY_OA_ASR_API_KEY, "oa-key")

        assertTrue(prefs.hasVendorKeys(AsrVendor.OpenAI))
    }

    @Test
    fun openAiCustomEndpointAllowsMissingApiKeyButRequiresEndpointAndModel() {
        prefs.setPrefString(KEY_OA_ASR_ENDPOINT, "https://example.test/v1/audio/transcriptions")
        prefs.setPrefString(KEY_OA_ASR_MODEL, Prefs.DEFAULT_OA_ASR_MODEL)
        prefs.setPrefString(KEY_OA_ASR_API_KEY, "")

        assertTrue(prefs.hasVendorKeys(AsrVendor.OpenAI))

        prefs.setPrefString(KEY_OA_ASR_MODEL, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.OpenAI))

        prefs.setPrefString(KEY_OA_ASR_MODEL, Prefs.DEFAULT_OA_ASR_MODEL)
        prefs.setPrefString(KEY_OA_ASR_ENDPOINT, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.OpenAI))
    }

    @Test
    fun openRouterRequiresApiKey() {
        prefs.setPrefString(KEY_OPENROUTER_ASR_ENDPOINT, Prefs.DEFAULT_OPENROUTER_ASR_ENDPOINT)
        prefs.setPrefString(KEY_OPENROUTER_ASR_MODEL, Prefs.DEFAULT_OPENROUTER_ASR_MODEL)
        prefs.setPrefString(KEY_OPENROUTER_ASR_API_KEY, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.OpenRouter))

        prefs.setPrefString(KEY_OPENROUTER_ASR_API_KEY, "or-key")

        assertTrue(prefs.hasVendorKeys(AsrVendor.OpenRouter))
    }

    @Test
    fun mimoCustomPresetRequiresEffectiveEndpoint() {
        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, Prefs.MIMO_ENDPOINT_PRESET_CUSTOM)
        prefs.setPrefString(KEY_MIMO_ASR_API_KEY, "mimo-key")
        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.MiMo))

        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT, "https://example.test/v1/chat/completions")

        assertTrue(prefs.hasVendorKeys(AsrVendor.MiMo))
    }

    @Test
    fun stepAudioEndpointPresetResolvesEffectiveEndpoint() {
        prefs.setPrefString(KEY_STEPAUDIO_API_KEY, "step-key")
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO)

        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))

        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN)

        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))

        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_CUSTOM)
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.StepAudio))

        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT, "https://example.test/v1/audio/asr/sse")

        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))
    }

    @Test
    fun stepAudioCustomPresetRequiresEffectiveEndpoint() {
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_CUSTOM)
        prefs.setPrefString(KEY_STEPAUDIO_API_KEY, "step-key")
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.StepAudio))

        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT, "https://example.test/v1/audio/asr/sse")

        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))
    }

    @Test
    fun mimoAndStepAudioKeepApiKeysPerEndpointPreset() {
        prefs.setPrefString(
            KEY_MIMO_ASR_API_KEYS_JSON,
            PrefsEndpointPresetApiKeyStore.encodeKeys(
                mapOf(
                    Prefs.MIMO_ENDPOINT_PRESET_PAYGO to "mimo-paygo",
                    Prefs.MIMO_ENDPOINT_PRESET_CN to "mimo-cn"
                )
            )
        )
        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, Prefs.MIMO_ENDPOINT_PRESET_PAYGO)
        assertTrue(prefs.hasVendorKeys(AsrVendor.MiMo))
        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, Prefs.MIMO_ENDPOINT_PRESET_CN)
        assertTrue(prefs.hasVendorKeys(AsrVendor.MiMo))
        prefs.setPrefString(KEY_MIMO_ASR_ENDPOINT_PRESET, Prefs.MIMO_ENDPOINT_PRESET_SGP)
        assertFalse(prefs.hasVendorKeys(AsrVendor.MiMo))

        prefs.setPrefString(
            KEY_STEPAUDIO_API_KEYS_JSON,
            PrefsEndpointPresetApiKeyStore.encodeKeys(
                mapOf(
                    Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO to "step-paygo",
                    Prefs.STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN to "step-plan"
                )
            )
        )
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_PAYGO)
        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_CODING_PLAN)
        assertTrue(prefs.hasVendorKeys(AsrVendor.StepAudio))
        prefs.setPrefString(KEY_STEPAUDIO_ENDPOINT_PRESET, Prefs.STEPAUDIO_ENDPOINT_PRESET_CUSTOM)
        assertFalse(prefs.hasVendorKeys(AsrVendor.StepAudio))
    }

    @Test
    fun siliconFlowFreeServiceCanConfigureWithoutKey() {
        prefs.sfFreeAsrEnabled = true
        prefs.sfApiKey = ""

        assertTrue(prefs.hasVendorKeys(AsrVendor.SiliconFlow))

        prefs.sfFreeAsrEnabled = false

        assertFalse(prefs.hasVendorKeys(AsrVendor.SiliconFlow))

        prefs.sfApiKey = "sf-key"

        assertTrue(prefs.hasVendorKeys(AsrVendor.SiliconFlow))
    }

    @Test
    fun volcOldAuthRequiresAppKeyAndAccessKey() {
        prefs.setPrefBoolean(KEY_VOLC_USE_NEW_AUTH, false)
        prefs.setPrefString(KEY_APP_KEY, "app-key")
        prefs.setPrefString(KEY_ACCESS_KEY, "")

        assertFalse(prefs.hasVendorKeys(AsrVendor.Volc))

        prefs.setPrefString(KEY_ACCESS_KEY, "access-key")

        assertTrue(prefs.hasVendorKeys(AsrVendor.Volc))
    }

    @Test
    fun volcNewAuthRequiresOnlyApiKey() {
        prefs.setPrefBoolean(KEY_VOLC_USE_NEW_AUTH, true)
        prefs.setPrefString(KEY_VOLC_API_KEY, "")
        prefs.setPrefString(KEY_APP_KEY, "")
        prefs.setPrefString(KEY_ACCESS_KEY, "legacy-access-key")

        assertFalse(prefs.hasVendorKeys(AsrVendor.Volc))

        prefs.setPrefString(KEY_VOLC_API_KEY, "api-key")

        assertTrue(prefs.hasVendorKeys(AsrVendor.Volc))
    }

    @Test
    fun cohereRequiresApiKeyAndModelButUsesSchemaDefaults() {
        val cohereFields = PrefsAsrVendorFields.fieldsFor(AsrVendor.Cohere)
        assertEquals(
            Prefs.DEFAULT_COHERE_ASR_MODEL,
            cohereFields.first { it.key == KEY_COHERE_ASR_MODEL }.default
        )
        assertEquals(
            Prefs.DEFAULT_COHERE_ASR_LANGUAGE,
            cohereFields.first { it.key == KEY_COHERE_ASR_LANGUAGE }.default
        )
        assertFalse(prefs.hasVendorKeys(AsrVendor.Cohere))

        prefs.setPrefString(KEY_COHERE_API_KEY, "cohere-key")
        assertTrue(prefs.hasVendorKeys(AsrVendor.Cohere))

        prefs.setPrefString(KEY_COHERE_ASR_MODEL, "")
        assertFalse(prefs.hasVendorKeys(AsrVendor.Cohere))
    }
}
