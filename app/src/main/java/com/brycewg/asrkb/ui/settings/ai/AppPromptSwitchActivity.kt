/**
 * 应用专属 Prompt 设置页面宿主。
 *
 * 归属模块：ui/settings/ai
 */
package com.brycewg.asrkb.ui.settings.ai

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.BaseActivity
import com.brycewg.asrkb.ui.settings.compose.core.BibiSettingsTheme
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.util.HapticFeedbackHelper

class AppPromptSwitchActivity : BaseActivity() {
    private lateinit var prefs: Prefs
    private lateinit var viewModel: AppPromptSwitchViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        viewModel = ViewModelProvider(this)[AppPromptSwitchViewModel::class.java]

        setContent {
            BibiSettingsTheme(
                uiMode = BibiUiMode.fromId(prefs.settingsUiMode),
                themeMode = prefs.settingsThemeMode
            ) {
                AppPromptSwitchScreen(
                    uiMode = BibiUiMode.fromId(prefs.settingsUiMode),
                    swipeBackEnabled = prefs.settingsSwipeBackEnabled,
                    onBack = { finish() },
                    onHapticTap = { HapticFeedbackHelper.performTap(this, prefs, null) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPromptPresets(this)
    }
}
