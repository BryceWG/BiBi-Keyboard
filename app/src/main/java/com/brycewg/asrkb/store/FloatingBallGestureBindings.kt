/** 悬浮球手势的可用选项、占用规则及存储格式。 */
package com.brycewg.asrkb.store

internal enum class FloatingBallTrigger(val id: String) {
    Tap("tap"),
    DoubleTap("double_tap"),
    LongPress("long_press"),
    Swipe("swipe"),
    HoldSwipe("hold_swipe"),
    MoveMenuItem("menu_item")
}

internal enum class FloatingBallAction(val options: List<FloatingBallTrigger>) {
    Record(listOf(FloatingBallTrigger.Tap, FloatingBallTrigger.DoubleTap, FloatingBallTrigger.LongPress)),
    Menu(
        listOf(
            FloatingBallTrigger.HoldSwipe,
            FloatingBallTrigger.Swipe,
            FloatingBallTrigger.LongPress,
            FloatingBallTrigger.DoubleTap
        )
    ),
    Move(
        listOf(
            FloatingBallTrigger.HoldSwipe,
            FloatingBallTrigger.Swipe,
            FloatingBallTrigger.DoubleTap,
            FloatingBallTrigger.MoveMenuItem
        )
    )
}

@ConsistentCopyVisibility
internal data class FloatingBallGestureBindings private constructor(
    val recording: FloatingBallTrigger,
    val menu: Set<FloatingBallTrigger>,
    val move: Set<FloatingBallTrigger>
) {
    fun selection(action: FloatingBallAction): Set<FloatingBallTrigger> = when (action) {
        FloatingBallAction.Record -> setOf(recording)
        FloatingBallAction.Menu -> menu
        FloatingBallAction.Move -> move
    }

    fun actionFor(trigger: FloatingBallTrigger): FloatingBallAction? = when {
        trigger == recording -> FloatingBallAction.Record
        trigger in menu -> FloatingBallAction.Menu
        trigger in move -> FloatingBallAction.Move
        else -> null
    }

    fun withSelection(action: FloatingBallAction, triggers: Set<FloatingBallTrigger>): FloatingBallGestureBindings? {
        if (triggers.any { trigger -> actionFor(trigger)?.let { it != action } == true }) return null
        val updated = when (action) {
            FloatingBallAction.Record -> copy(recording = triggers.singleOrNull() ?: return null)
            FloatingBallAction.Menu -> copy(menu = triggers)
            FloatingBallAction.Move -> copy(move = triggers)
        }
        return updated.takeIf { it.isValid() }
    }

    fun encode(): String = listOf(
        recording.id,
        menu.sorted().joinToString(",") { it.id },
        move.sorted().joinToString(",") { it.id }
    ).joinToString("|")

    private fun isValid(): Boolean = recording in FloatingBallAction.Record.options &&
        menu.isNotEmpty() &&
        menu.all { it in FloatingBallAction.Menu.options } &&
        move.isNotEmpty() &&
        move.all { it in FloatingBallAction.Move.options } &&
        recording !in menu &&
        recording !in move &&
        menu.none { it in move }

    companion object {
        val Default = fromLegacy(holdToRecord = false, directDrag = true)

        fun fromLegacy(holdToRecord: Boolean, directDrag: Boolean): FloatingBallGestureBindings {
            val move = if (directDrag) {
                setOf(FloatingBallTrigger.Swipe, FloatingBallTrigger.MoveMenuItem)
            } else {
                setOf(FloatingBallTrigger.MoveMenuItem)
            }
            return FloatingBallGestureBindings(
                recording = if (holdToRecord) FloatingBallTrigger.LongPress else FloatingBallTrigger.Tap,
                menu = setOf(FloatingBallTrigger.HoldSwipe),
                move = move
            )
        }

        fun decode(value: String): FloatingBallGestureBindings? {
            val parts = value.split('|')
            if (parts.size != 3) return null
            val recording = decodeTrigger(parts[0]) ?: return null
            val menu = decodeTriggers(parts[1]) ?: return null
            val move = decodeTriggers(parts[2]) ?: return null
            return FloatingBallGestureBindings(recording, menu, move).takeIf { it.isValid() }
        }

        private fun decodeTriggers(value: String): Set<FloatingBallTrigger>? {
            return value.split(',').map { decodeTrigger(it) ?: return null }.toSet()
        }

        private fun decodeTrigger(id: String): FloatingBallTrigger? = FloatingBallTrigger.entries.firstOrNull { it.id == id }
    }
}
