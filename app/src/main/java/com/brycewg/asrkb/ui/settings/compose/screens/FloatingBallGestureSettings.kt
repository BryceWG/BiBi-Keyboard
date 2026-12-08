/** 设置页的悬浮球手势分配，复用设置项的下拉选择器。 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.FloatingBallAction
import com.brycewg.asrkb.store.FloatingBallGestureBindings
import com.brycewg.asrkb.store.FloatingBallTrigger
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.model.DropdownOption
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry

@Composable
internal fun FloatingBallGestureSettings(
    prefs: Prefs,
    bindings: FloatingBallGestureBindings,
    firstIndex: Int,
    count: Int,
    onBindingsChanged: (FloatingBallGestureBindings) -> Unit
) {
    val context = LocalContext.current

    FloatingBallAction.entries.forEachIndexed { index, action ->
        val multiSelect = action != FloatingBallAction.Record
        val selected = bindings.selection(action)
        val options = action.options.map { trigger ->
            val occupant = bindings.actionFor(trigger)?.takeUnless { it == action }
            val mustKeep = multiSelect && selected.size == 1 && trigger in selected
            DropdownOption(
                id = trigger.id,
                label = context.getString(trigger.labelRes(action)),
                summary = when {
                    occupant != null -> context.gestureOccupancy(occupant)
                    mustKeep -> context.getString(R.string.floating_gesture_keep_one)
                    action == FloatingBallAction.Record -> context.getString(trigger.recordingDescriptionRes())
                    else -> null
                },
                enabled = occupant == null && !mustKeep
            )
        }
        SettingsPreference(
            entry = SettingsEntry.Dropdown(
                id = action.entryId(),
                titleRes = action.titleRes(),
                summary = if (multiSelect) {
                    action.options.filter { it in selected }
                        .joinToString(context.getString(R.string.floating_gesture_list_separator)) {
                            context.getString(it.labelRes(action))
                        }
                } else {
                    null
                },
                options = options,
                selectedOptionId = if (multiSelect) "" else selected.single().id,
                selectedOptionIds = if (multiSelect) selected.mapTo(mutableSetOf()) { it.id } else null,
                onSelectedOptionChange = { id ->
                    val current = prefs.floatingBallGestureBindings
                    val trigger = action.options.first { it.id == id }
                    val selection = current.selection(action)
                    val updatedSelection = when {
                        !multiSelect -> setOf(trigger)
                        trigger in selection -> selection - trigger
                        else -> selection + trigger
                    }
                    current.withSelection(action, updatedSelection)?.let { updated ->
                        prefs.floatingBallGestureBindings = updated
                        onBindingsChanged(updated)
                    }
                }
            ),
            index = firstIndex + index,
            count = count
        )
    }
}

private fun Context.gestureOccupancy(action: FloatingBallAction): String = getString(
    when (action) {
        FloatingBallAction.Record -> R.string.floating_gesture_used_by_recording
        FloatingBallAction.Menu -> R.string.floating_gesture_used_by_menu
        FloatingBallAction.Move -> R.string.floating_gesture_used_by_move
        FloatingBallAction.Edit -> R.string.floating_gesture_used_by_edit
    }
)

private fun FloatingBallAction.entryId(): String = when (this) {
    FloatingBallAction.Record -> "floating_hold_to_record"
    FloatingBallAction.Menu -> "floating_menu_gestures"
    FloatingBallAction.Move -> "floating_direct_drag"
    FloatingBallAction.Edit -> "floating_ai_edit_gesture"
}

private fun FloatingBallAction.titleRes(): Int = when (this) {
    FloatingBallAction.Record -> R.string.label_floating_hold_to_record
    FloatingBallAction.Menu -> R.string.label_floating_menu_gestures
    FloatingBallAction.Move -> R.string.label_floating_direct_drag
    FloatingBallAction.Edit -> R.string.label_floating_ai_edit_gesture
}

private fun FloatingBallTrigger.labelRes(action: FloatingBallAction): Int = when (this) {
    FloatingBallTrigger.Tap -> R.string.option_floating_record_gesture_tap
    FloatingBallTrigger.DoubleTap -> if (action == FloatingBallAction.Move) {
        R.string.option_floating_move_double_tap
    } else {
        R.string.option_floating_gesture_double_tap
    }
    FloatingBallTrigger.LongPress -> R.string.option_floating_record_gesture_hold
    FloatingBallTrigger.Swipe -> if (action == FloatingBallAction.Move) {
        R.string.option_floating_move_drag
    } else {
        R.string.option_floating_gesture_swipe
    }
    FloatingBallTrigger.HoldSwipe -> if (action == FloatingBallAction.Move) {
        R.string.option_floating_move_hold_drag
    } else {
        R.string.option_floating_gesture_hold_swipe
    }
    FloatingBallTrigger.MoveMenuItem -> R.string.option_floating_move_menu_item
    FloatingBallTrigger.EditMenuItem -> R.string.option_floating_edit_menu_item
}

private fun FloatingBallTrigger.recordingDescriptionRes(): Int = when (this) {
    FloatingBallTrigger.Tap -> R.string.feature_floating_hold_to_record_off_desc
    FloatingBallTrigger.DoubleTap -> R.string.desc_floating_double_tap_record
    FloatingBallTrigger.LongPress -> R.string.feature_floating_hold_to_record_on_desc
    else -> error("Unsupported recording gesture: $this")
}
