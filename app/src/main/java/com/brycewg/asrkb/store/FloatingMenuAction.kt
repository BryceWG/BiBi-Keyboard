/** 悬浮球菜单功能、默认顺序，以及与球体手势共用的菜单入口。 */
package com.brycewg.asrkb.store

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.brycewg.asrkb.R

internal enum class FloatingMenuAction(
    val id: String,
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int,
    val gestureAction: FloatingBallAction? = null,
    val menuTrigger: FloatingBallTrigger? = null,
    val enabledByDefault: Boolean = true
) {
    Prompt("prompt", R.drawable.article, R.string.label_radial_switch_prompt),
    Asr("asr", R.drawable.waveform, R.string.label_radial_switch_asr),
    Ime("ime", R.drawable.keyboard, R.string.label_radial_switch_ime),
    Move(
        "move",
        R.drawable.arrows_out_cardinal,
        R.string.label_radial_move,
        FloatingBallAction.Move,
        FloatingBallTrigger.MoveMenuItem
    ),
    AutoStop("auto_stop", R.drawable.hand_palm, R.string.label_radial_toggle_silence_autostop),
    Polish("polish", R.drawable.magic_wand, R.string.label_radial_postproc),
    Edit(
        "edit",
        R.drawable.pencil_simple_line,
        R.string.keyboard_layout_panel_ai_edit,
        FloatingBallAction.Edit,
        FloatingBallTrigger.EditMenuItem
    ),
    History("history", R.drawable.textbox, R.string.label_radial_open_history),
    Compatibility(
        "compatibility",
        R.drawable.ic_floating_compatibility_allowlist,
        R.string.label_floating_write_compatibility_apps
    ),
    ClipboardUpload("clipboard_upload", R.drawable.cloud_arrow_up, R.string.label_radial_clipboard_upload, enabledByDefault = false),
    ClipboardPull("clipboard_pull", R.drawable.cloud_arrow_down, R.string.label_radial_clipboard_pull, enabledByDefault = false),
    Settings("settings", R.drawable.gear, R.string.label_radial_open_settings);

    fun isRequiredBy(bindings: FloatingBallGestureBindings): Boolean {
        val action = gestureAction ?: return false
        return bindings.selection(action).singleOrNull() == menuTrigger
    }

    fun setEnabledIn(bindings: FloatingBallGestureBindings, enabled: Boolean): FloatingBallGestureBindings {
        val action = requireNotNull(gestureAction)
        val trigger = requireNotNull(menuTrigger)
        val current = bindings.selection(action)
        return requireNotNull(bindings.withSelection(action, if (enabled) current + trigger else current - trigger))
    }
}
