// Verifies migration of existing ASR settings and the settings backup round trip.
package com.brycewg.asrkb.plugin.e2e

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.BuildConfig
import com.brycewg.asrkb.asr.provider.ConfigValue
import com.brycewg.asrkb.asr.provider.ProviderConfigStore
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.LegacyProviderConfigMigrator
import com.brycewg.asrkb.store.Prefs
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LegacyMigrationAndBackupE2eTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)
    private val store = ProviderConfigStore(context)

    @Test
    fun restoresSiliconFlowFreeAndPaidSelectionsFromLegacyBackups() {
        val free = importBackup(
            """{"_version":2,"asr_vendor":"siliconflow","sf_free_asr_enabled":true}"""
        )
        assertEquals(ProviderId.SILICONFLOW_FREE, free.primaryProviderId)
        assertEquals(ProviderId.SILICONFLOW_FREE, free.backupProviderId)
        assertNull(store.read(ProviderId.SILICONFLOW_FREE))
        val restoredFollow = importBackup(free.exportJsonString())
        restoredFollow.primaryProviderId = ProviderId.OPENAI
        assertEquals(ProviderId.OPENAI, restoredFollow.backupProviderId)

        val paid = importBackup(
            """{
                "_version":2,
                "asr_vendor":"openai",
                "backup_asr_vendor":"siliconflow",
                "sf_free_asr_enabled":false,
                "sf_api_key":"test-user-siliconflow-key"
            }"""
        )
        assertEquals(ProviderId.OPENAI, paid.primaryProviderId)
        assertEquals(ProviderId.SILICONFLOW, paid.backupProviderId)
        assertEquals("test-user-siliconflow-key", activeString(ProviderId.SILICONFLOW, "apiKey"))

        val paidBackup = paid.exportJsonString()
        val restored = importBackup(paidBackup)
        assertEquals(ProviderId.OPENAI, restored.primaryProviderId)
        assertEquals(ProviderId.SILICONFLOW, restored.backupProviderId)
        assertEquals("test-user-siliconflow-key", activeString(ProviderId.SILICONFLOW, "apiKey"))
        assertTrue(restored.importJsonString("""{"asr_vendor":"gemini"}"""))
        assertEquals(ProviderId.GEMINI, restored.primaryProviderId)
        assertEquals(ProviderId.SILICONFLOW, restored.backupProviderId)

        val bundledKey = BuildConfig.SF_FREE_API_KEY
        if (bundledKey.isNotEmpty()) {
            restored.sfApiKey = bundledKey
            assertFalse(
                "The backup must exclude the bundled SiliconFlow credential",
                restored.exportJsonString().contains(bundledKey)
            )
        }
    }

    @Test
    fun roundTripsMigratedOpenAiProfilesAndKeepsTheEditedStepAudioModel() {
        preferences.edit().clear()
            .putString(
                "oa_asr_providers",
                """[
                    {"id":"first","name":"First","endpoint":"https://first.example.test/v1/audio/transcriptions",
                     "apiKey":"first-user-key","model":"whisper-1"},
                    {"id":"second","name":"Second","endpoint":"https://second.example.test/v1/audio/transcriptions",
                     "apiKey":"second-user-key","model":"custom-openai","usePrompt":true,"prompt":"BiBi"}
                ]"""
            )
            .putString("oa_asr_active_id", "second")
            .putBoolean("stepaudio_custom_model", true)
            .putString("stepaudio_model", "custom-v2")
            .commit()

        val prefs = Prefs(context)
        LegacyProviderConfigMigrator.migrateIfNeeded(prefs)
        val openAi = checkNotNull(store.read(ProviderId.OPENAI))
        assertEquals(listOf("first", "second"), openAi.profiles.map { it.id })
        assertEquals(listOf("First", "Second"), openAi.profiles.map { it.name })
        assertEquals("second", openAi.activeProfileId)
        assertEquals("second-user-key", activeString(ProviderId.OPENAI, "apiKey"))
        assertEquals("BiBi", activeString(ProviderId.OPENAI, "prompt"))
        assertEquals("custom-v2", activeString(ProviderId.STEP_AUDIO, "model"))

        store.update(ProviderId.STEP_AUDIO) { existing ->
            val config = checkNotNull(existing)
            val profile = config.profiles.single()
            config.copy(profiles = listOf(profile.copy(values = profile.values + ("model" to ConfigValue.StringValue("edited-v3")))))
        }
        LegacyProviderConfigMigrator.migrateIfNeeded(prefs)
        assertEquals("edited-v3", activeString(ProviderId.STEP_AUDIO, "model"))
        val backup = prefs.exportJsonString()
        val exportedStepAudio = JSONObject(backup).getJSONObject("providerConfigs").getJSONObject("stepaudio")
        val exportedValues = exportedStepAudio.getJSONArray("profiles").getJSONObject(0).getJSONObject("values")
        assertEquals("edited-v3", exportedValues.getString("model"))

        importBackup(backup)
        assertEquals(openAi, store.read(ProviderId.OPENAI))
        assertEquals("edited-v3", activeString(ProviderId.STEP_AUDIO, "model"))
    }

    private fun activeString(id: ProviderId, field: String): String? = (store.readActiveValues(id)?.get(field) as? ConfigValue.StringValue)?.value

    private fun importBackup(json: String): Prefs {
        preferences.edit().clear().commit()
        File(context.filesDir, "asr_plugins/configs").deleteRecursively()
        return Prefs(context).also { assertTrue(it.importJsonString(json)) }
    }
}
