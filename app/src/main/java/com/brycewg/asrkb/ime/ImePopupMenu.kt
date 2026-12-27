/**
 * 浮于 IME 窗口之上的非抢焦菜单，替代系统 PopupMenu，避免收起软键盘。
 *
 * 归属模块：ime
 */
package com.brycewg.asrkb.ime

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.UiColorTokens
import com.brycewg.asrkb.UiColors
import java.lang.ref.WeakReference

internal data class ImePopupMenuItem(
    val title: String,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

internal class ImePopupMenuController {
    private var activePopup: PopupWindow? = null
    private var activeAnchorRef: WeakReference<View>? = null
    private var lastOutsideDismissAnchorRef: WeakReference<View>? = null
    private var lastOutsideDismissAtMs: Long = 0L
    private var dismissingProgrammatically: Boolean = false

    fun show(anchor: View, items: List<ImePopupMenuItem>) {
        if (activePopup?.isShowing == true && activeAnchorRef?.get() === anchor) {
            dismiss()
            return
        }
        if (lastOutsideDismissAnchorRef?.get() === anchor &&
            SystemClock.elapsedRealtime() - lastOutsideDismissAtMs <= OUTSIDE_DISMISS_TOGGLE_WINDOW_MS
        ) {
            lastOutsideDismissAnchorRef = null
            return
        }
        dismiss()
        if (items.isEmpty()) return
        if (!anchor.isAttachedToWindow || anchor.windowToken == null || !anchor.isShown) return

        val context = anchor.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        val safeBounds = resolveSafeBounds(anchor)
        val gap = dp(8)
        val shadowPadding = dp(4)
        val maxMenuWidth = (safeBounds.width() - gap * 2 - shadowPadding * 2)
            .coerceAtLeast(dp(120))
            .coerceAtMost(dp(320))

        val panelBg = UiColors.get(context, UiColorTokens.panelBg)
        val panelFg = UiColors.get(context, UiColorTokens.panelFg)
        val panelFgVariant = UiColors.get(context, UiColorTokens.panelFgVariant)
        val primary = UiColors.get(context, UiColorTokens.primary)
        val selectedBg = UiColors.get(context, UiColorTokens.selectedBg)
        val rippleColor = UiColors.get(context, UiColorTokens.ripple)
        val outlineColor = UiColors.get(context, UiColorTokens.outlineVariant)

        val menuCornerRadius = dp(14).toFloat()
        val rowCornerRadius = dp(10).toFloat()
        val rowHorizontalPadding = dp(16)
        val rowVerticalPadding = dp(10)
        val rowMinHeight = dp(44)
        val columnPadding = dp(4)
        val minMenuWidth = dp(140)

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(columnPadding, columnPadding, columnPadding, columnPadding)
        }
        var desiredWidth = minMenuWidth

        items.forEach { item ->
            val rowBackground = GradientDrawable().apply {
                this.cornerRadius = rowCornerRadius
                setColor(if (item.checked) selectedBg else Color.TRANSPARENT)
            }
            val rippleMask = GradientDrawable().apply {
                this.cornerRadius = rowCornerRadius
                setColor(panelBg)
            }
            val row = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.CENTER_VERTICAL
                text = item.title
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                minHeight = rowMinHeight
                setPaddingRelative(
                    rowHorizontalPadding,
                    rowVerticalPadding,
                    rowHorizontalPadding,
                    rowVerticalPadding
                )
                isEnabled = item.enabled
                isClickable = item.enabled
                isFocusable = item.enabled
                setTextColor(
                    when {
                        !item.enabled -> panelFgVariant
                        item.checked -> primary
                        else -> panelFg
                    }
                )
                if (item.checked) {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(
                        R.drawable.ic_ime_picker_check,
                        0,
                        0,
                        0
                    )
                    compoundDrawablePadding = dp(8)
                    compoundDrawableTintList = ColorStateList.valueOf(primary)
                }
                background = RippleDrawable(
                    ColorStateList.valueOf(rippleColor),
                    rowBackground,
                    rippleMask
                )
                setOnClickListener {
                    if (!item.enabled) return@setOnClickListener
                    dismiss()
                    item.onClick()
                }
            }
            row.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            desiredWidth = maxOf(desiredWidth, row.measuredWidth + columnPadding * 2)
            column.addView(row)
        }

        val menuWidth = desiredWidth.coerceAtMost(maxMenuWidth)
            .coerceAtLeast(minOf(minMenuWidth, maxMenuWidth))
        val menuBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = menuCornerRadius
            setColor(panelBg)
            setStroke(maxOf(1, dp(1)), outlineColor)
        }
        val scrollView = ScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                menuWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            background = menuBackground
            clipToOutline = true
            elevation = dp(6).toFloat()
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                column,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val anchorLocation = IntArray(2)
        anchor.getLocationOnScreen(anchorLocation)
        val anchorLeft = anchorLocation[0]
        val anchorTop = anchorLocation[1]
        val anchorBottom = anchorTop + anchor.height
        val availableAbove = anchorTop - safeBounds.top - gap - shadowPadding * 2
        val availableBelow = safeBounds.bottom - anchorBottom - gap - shadowPadding * 2

        val initialMaxHeight = maxOf(availableAbove, availableBelow)
            .coerceAtMost(dp(320))
            .coerceAtLeast(0)
        scrollView.measure(
            View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(initialMaxHeight, View.MeasureSpec.AT_MOST)
        )
        var menuHeight = scrollView.measuredHeight
        val placeAbove = menuHeight <= availableAbove || availableAbove >= availableBelow
        val selectedAvailable = if (placeAbove) availableAbove else availableBelow
        val selectedMaxHeight = selectedAvailable.coerceAtLeast(dp(44))
        if (menuHeight > selectedMaxHeight) {
            scrollView.measure(
                View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(selectedMaxHeight, View.MeasureSpec.AT_MOST)
            )
            menuHeight = scrollView.measuredHeight
        }

        val popupWidth = menuWidth + shadowPadding * 2
        val popupHeight = menuHeight + shadowPadding * 2
        val root = FrameLayout(context).apply {
            setPadding(shadowPadding, shadowPadding, shadowPadding, shadowPadding)
            clipChildren = false
            clipToPadding = false
            addView(
                scrollView,
                FrameLayout.LayoutParams(menuWidth, menuHeight)
            )
        }

        val rootTop = if (placeAbove) {
            anchorTop - gap - popupHeight
        } else {
            anchorBottom + gap
        }
        val minPopupLeft = safeBounds.left + gap
        val maxPopupLeft = (safeBounds.right - gap - popupWidth).coerceAtLeast(minPopupLeft)
        val popupLeft = (anchorLeft + (anchor.width - popupWidth) / 2).coerceIn(minPopupLeft, maxPopupLeft)

        val newPopup = PopupWindow(
            root,
            popupWidth,
            popupHeight,
            false
        ).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        newPopup.setOnDismissListener {
            if (activePopup === newPopup) {
                if (!dismissingProgrammatically) {
                    lastOutsideDismissAnchorRef = activeAnchorRef
                    lastOutsideDismissAtMs = SystemClock.elapsedRealtime()
                }
                activePopup = null
                activeAnchorRef = null
            }
        }
        activeAnchorRef = WeakReference(anchor)
        activePopup = newPopup
        try {
            newPopup.showAtLocation(
                anchor,
                Gravity.NO_GRAVITY,
                popupLeft,
                rootTop
            )
        } catch (t: Throwable) {
            if (activePopup === newPopup) {
                activePopup = null
                activeAnchorRef = null
            }
            dismissingProgrammatically = true
            try {
                newPopup.dismiss()
            } catch (_: Throwable) { } finally {
                dismissingProgrammatically = false
            }
            Log.w(TAG, "Failed to show IME popup menu", t)
        }
    }

    fun dismiss() {
        lastOutsideDismissAnchorRef = null
        val current = activePopup
        if (current == null) {
            activeAnchorRef = null
            return
        }
        activePopup = null
        activeAnchorRef = null
        dismissingProgrammatically = true
        try {
            current.dismiss()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to dismiss IME popup menu", t)
        } finally {
            dismissingProgrammatically = false
        }
    }

    private fun resolveSafeBounds(anchor: View): Rect {
        val context = anchor.context
        val metrics = context.resources.displayMetrics
        val bounds = Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowMetrics = context.getSystemService(WindowManager::class.java)
                ?.currentWindowMetrics
            if (windowMetrics != null) {
                bounds.set(windowMetrics.bounds)
            }
        }
        val rootInsets = ViewCompat.getRootWindowInsets(anchor)
        if (rootInsets != null) {
            val safe = rootInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            bounds.left += safe.left
            bounds.top += safe.top
            bounds.right -= safe.right
            bounds.bottom -= safe.bottom
        } else {
            val statusBarId = context.resources.getIdentifier(
                "status_bar_height",
                "dimen",
                "android"
            )
            if (statusBarId > 0) {
                bounds.top += context.resources.getDimensionPixelSize(statusBarId)
            }
        }
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            bounds.set(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
        return bounds
    }

    companion object {
        private const val TAG = "ImePopupMenu"
        private const val OUTSIDE_DISMISS_TOGGLE_WINDOW_MS = 280L
    }
}
