/**
 * 键盘 View 树使用的 Miuix 风格单选菜单。
 */
package com.brycewg.asrkb.ime

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.CheckedTextView
import android.widget.FrameLayout
import androidx.appcompat.widget.ListPopupWindow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.BibiViewTheme
import com.brycewg.asrkb.ui.BibiViewThemes
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.ListPopupDefaults

private const val POPUP_CORNER_RADIUS_DP = 16f

internal fun showMiuixKeyboardPicker(
    anchor: View,
    theme: BibiViewTheme,
    titles: List<String>,
    selectedIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    val context = anchor.context
    val density = Density(context)
    val horizontalPadding = with(density) { DropdownDefaults.InsideHorizontalPadding.roundToPx() }
    val edgePadding = with(density) { DropdownDefaults.FirstLastVerticalPadding.roundToPx() }
    val rowPadding = with(density) { DropdownDefaults.MiddleVerticalPadding.roundToPx() }
    val checkSpacing = with(density) { DropdownDefaults.CheckIconStartPadding.roundToPx() }
    val rowMinHeight = with(density) { 48.dp.roundToPx() }
    val minWidth = with(density) { ListPopupDefaults.MinWidth.roundToPx() }
    val maxWidth = with(density) { 288.dp.roundToPx() }.coerceAtMost(anchor.rootView.width)
    val checkTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(theme.primary, Color.TRANSPARENT)
    )

    val adapter = object : ArrayAdapter<String>(context, 0, titles) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as CheckedTextView? ?: CheckedTextView(context).apply {
                // 预量宽度时行还没加入 ListView，复用前就需要有布局参数。
                layoutParams = AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.CENTER_VERTICAL
                textSize = 17f
                minHeight = rowMinHeight
                setCheckMarkDrawable(0)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_ime_picker_check, 0)
                compoundDrawablePadding = checkSpacing
                compoundDrawableTintList = checkTint
            }
            row.text = titles[position]
            row.isChecked = position == selectedIndex
            row.setTextColor(if (row.isChecked) theme.primary else theme.panelContent)
            row.setPaddingRelative(
                horizontalPadding,
                if (position == 0) edgePadding else rowPadding,
                horizontalPadding,
                if (position == titles.lastIndex) edgePadding else rowPadding
            )
            return row
        }
    }

    val popup = ListPopupWindow(context)
    val anchorListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) = popup.dismiss()
    }
    popup.anchorView = anchor
    popup.setDropDownGravity(Gravity.START)
    popup.isModal = true
    popup.inputMethodMode = ListPopupWindow.INPUT_METHOD_NOT_NEEDED
    popup.setBackgroundDrawable(BibiViewThemes.roundedRect(context, theme.panelBackground, POPUP_CORNER_RADIUS_DP))
    popup.setListSelector(RippleDrawable(ColorStateList.valueOf(theme.ripple), null, ColorDrawable(Color.WHITE)))
    popup.setAdapter(adapter)
    popup.setOnItemClickListener { _, _, index, _ ->
        onSelect(index)
        popup.dismiss()
    }
    popup.setOnDismissListener {
        anchor.removeOnAttachStateChangeListener(anchorListener)
        onDismiss()
    }

    val measureParent = FrameLayout(context)
    val widthSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST)
    var row: View? = null
    var width = minWidth
    for (index in titles.indices) {
        row = adapter.getView(index, row, measureParent)
        row.measure(widthSpec, View.MeasureSpec.UNSPECIFIED)
        width = maxOf(width, row.measuredWidth)
    }
    popup.setContentWidth(width.coerceAtMost(maxWidth))
    anchor.addOnAttachStateChangeListener(anchorListener)
    popup.show()
    popup.listView!!.apply {
        divider = null
        background = BibiViewThemes.roundedRect(context, theme.panelBackground, POPUP_CORNER_RADIUS_DP)
        clipToOutline = true
    }
}
