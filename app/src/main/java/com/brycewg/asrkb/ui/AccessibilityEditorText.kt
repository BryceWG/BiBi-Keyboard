/** 从无障碍编辑节点读取可用的正文和选区。 */
package com.brycewg.asrkb.ui

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

internal data class AccessibilityEditorText(
    val text: String,
    val selection: IntRange?
) {
    companion object {
        fun read(node: AccessibilityNodeInfo): AccessibilityEditorText? {
            val sensitive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                node.isAccessibilityDataSensitive
            if (!AccessibilityEditorPrivacy.isEligible(node.isPassword, node.inputType, sensitive)) return null
            val raw = node.text?.toString()
            val text = if (node.isShowingHintText ||
                raw == node.hintText?.toString() ||
                raw == node.contentDescription?.toString()
            ) {
                ""
            } else {
                raw.orEmpty()
            }
            val start = node.textSelectionStart
            val end = node.textSelectionEnd
            val selection = if (start in 0..text.length && end in 0..text.length) {
                minOf(start, end)..maxOf(start, end)
            } else {
                null
            }
            return AccessibilityEditorText(text, selection)
        }
    }
}
