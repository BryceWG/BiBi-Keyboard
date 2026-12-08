/** 保存悬浮球菜单的完整顺序及普通功能的显示状态。 */
package com.brycewg.asrkb.store

internal data class FloatingMenuLayout(
    val order: List<FloatingMenuAction>,
    val hidden: Set<FloatingMenuAction>
) {
    fun isEnabled(action: FloatingMenuAction, bindings: FloatingBallGestureBindings): Boolean {
        val trigger = action.menuTrigger
        return if (trigger != null) bindings.actionFor(trigger) == action.gestureAction else action !in hidden
    }

    fun encode(): String = order.joinToString(",") { if (it in hidden) "-${it.id}" else it.id }

    companion object {
        fun decode(value: String): FloatingMenuLayout {
            val ordered = linkedMapOf<FloatingMenuAction, Boolean>()
            for (token in value.split(',')) {
                val action = FloatingMenuAction.entries.firstOrNull { it.id == token.removePrefix("-") } ?: continue
                ordered.putIfAbsent(action, action.menuTrigger == null && token.startsWith("-"))
            }
            for (action in FloatingMenuAction.entries) ordered.putIfAbsent(action, !action.enabledByDefault)
            return FloatingMenuLayout(ordered.keys.toList(), ordered.filterValues { it }.keys)
        }
    }
}
