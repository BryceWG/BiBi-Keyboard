/**
 * 将自定义键盘布局应用到 IME View 树。
 *
 * 归属模块：ime/layout
 */
package com.brycewg.asrkb.ime.layout

import android.graphics.Region
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ime.ImeKeyboardViewFactory

object KeyboardLayoutRuntimeApplier {
    private const val KEY_MARGIN_DP = 6f

    fun applyAll(root: View, bundle: KeyboardLayoutBundle, scale: Float, docked: Boolean): Boolean {
        val mainPanelVisible = root.findViewById<View>(R.id.layoutMainKeyboard)?.visibility == View.VISIBLE
        val maxPanelHeight = maxPanelHeight(root.resources.configuration.screenHeightDp, root.resources.displayMetrics.density)
        val changedMain = applyPanel(
            root = root,
            container = root.findViewById(R.id.keyboardLayoutCanvas),
            layout = bundle.main,
            scale = scale,
            maxHeight = maxPanelHeight,
            // A taller recording overlay grows upward when docked. Keep the main keys under the finger.
            anchorMainToBottom = docked,
            extraViews = mapOf("mic" to root.findViewById(R.id.groupMicStatus)),
            isPlacedViewVisible = { view -> view.id != R.id.groupMicStatus || mainPanelVisible }
        )
        val changedAi = applyPanel(
            root = root,
            container = root.findViewById(R.id.layoutAiEditPanel),
            layout = bundle.aiEdit,
            scale = scale,
            maxHeight = maxPanelHeight
        )
        val changedRecording = applyPanel(
            root = root,
            container = root.findViewById(R.id.rowRecordingGestures),
            layout = bundle.recording,
            scale = scale,
            maxHeight = maxPanelHeight
        )
        if (mainPanelVisible) {
            root.findViewById<View>(R.id.groupMicStatus)?.bringToFront()
        }
        return changedMain || changedAi || changedRecording
    }

    private fun applyPanel(
        root: View,
        container: View?,
        layout: KeyboardLayout,
        scale: Float,
        maxHeight: Int,
        anchorMainToBottom: Boolean = false,
        extraViews: Map<String, View?> = emptyMap(),
        isPlacedViewVisible: (View) -> Boolean = { true }
    ): Boolean {
        val frame = container as? FrameLayout ?: return false
        val registry = BlockDefRegistry.default
        val width = resolveFrameWidth(frame, root) ?: return false
        val geometry = PanelGeometry(layout.gridSize, width, maxHeight, scale, root.resources.displayMetrics.density)
        val targetHeight = geometry.height
        var changed = setSize(frame, ViewGroup.LayoutParams.MATCH_PARENT, targetHeight)
        val frameGravity = if (anchorMainToBottom) Gravity.BOTTOM else Gravity.TOP
        changed = alignPanel(frame, frameGravity) || changed

        val placedViewIds = mutableSetOf<Int>()
        val placedDynamicViews = mutableSetOf<View>()
        layout.blocks.forEachIndexed { index, block ->
            val def = registry.get(layout.panel, block.defId) ?: registry.get(block.defId) ?: return@forEachIndexed
            val view = extraViews[block.defId]
                ?: def.viewId?.let(root::findViewById)
                ?: findDynamicBlockView(frame, layout.panel, block.defId, index)
                ?: createDynamicBlockView(frame, layout.panel, def)
                ?: return@forEachIndexed
            KeyboardLayoutViewTags.markInstance(view, index, block)
            if (KeyboardLayoutViewTags.isDynamicBlockView(view)) placedDynamicViews.add(view)
            if (block.defId == RecordingLayoutButtons.PROMPT_POLISH && view is TextView) {
                val title = com.brycewg.asrkb.store.Prefs(view.context).getPromptPresets()
                    .firstOrNull { it.id == block.config[RecordingLayoutButtons.PROMPT_ID] }
                    ?.title ?: view.context.getString(R.string.keyboard_layout_prompt_required)
                view.text = title
                view.contentDescription = title
            }
            val bounds = geometry.bounds(block.placement)
            val micBounds = if (view.id == R.id.btnAiPanelMic) {
                scaledMicBounds(bounds.left, bounds.top, bounds.width, bounds.height)
            } else {
                bounds
            }
            val anchorToBottom = anchorMainToBottom && view.id == R.id.groupMicStatus
            changed = placeView(
                view = view,
                preferredParent = frame,
                left = micBounds.left,
                verticalOffset = if (anchorToBottom) targetHeight - micBounds.top - micBounds.height else micBounds.top,
                anchorToBottom = anchorToBottom,
                width = micBounds.width,
                height = micBounds.height,
                visible = isPlacedViewVisible(view)
            ) ||
                changed
            def.viewId?.let(placedViewIds::add)
        }

        registry.defsFor(layout.panel).forEach { def ->
            val id = def.viewId ?: return@forEach
            if (id !in placedViewIds && extraViews.values.none { it?.id == id }) {
                root.findViewById<View>(id)?.visibility = View.GONE
            }
        }
        hideUnplacedDynamicBlockViews(frame, layout.panel, placedDynamicViews)
        return changed
    }

    internal fun recordingCoversMic(
        bundle: KeyboardLayoutBundle,
        width: Int,
        screenHeightDp: Int,
        density: Float,
        scale: Float,
        docked: Boolean
    ): Boolean {
        val mic = bundle.main.blocks.first { it.defId == "mic" }
        val maxHeight = maxPanelHeight(screenHeightDp, density)
        val main = PanelGeometry(bundle.main.gridSize, width, maxHeight, scale, density)
        val recording = PanelGeometry(bundle.recording.gridSize, width, maxHeight, scale, density)
        val bounds = main.bounds(mic.placement)
        // The recording layer is top-aligned. A docked main panel is bottom-aligned within the same frame.
        val mainOffset = if (docked) (recording.height - main.height).coerceAtLeast(0) else 0
        val top = bounds.top + mainOffset
        val exposed = Region(bounds.left, top, bounds.left + bounds.width, top + bounds.height)
        for (block in bundle.recording.blocks) {
            val cover = recording.bounds(block.placement)
            exposed.op(cover.left, cover.top, cover.left + cover.width, cover.top + cover.height, Region.Op.DIFFERENCE)
            if (exposed.isEmpty) return true
        }
        return false
    }

    private fun maxPanelHeight(screenHeightDp: Int, density: Float): Int = (screenHeightDp * density / 2f + 0.5f).toInt()

    private class PanelGeometry(grid: GridSize, width: Int, maxHeight: Int, scale: Float, density: Float) {
        private val margin = (KEY_MARGIN_DP * scale * density + 0.5f).toInt()
        private val cellWidth = width.toFloat() / grid.cols
        val height = (cellWidth * scale * grid.rows).toInt().coerceAtMost(maxHeight)
        private val cellHeight = height.toFloat() / grid.rows

        fun bounds(placement: BlockPlacement): PlacedBounds {
            val snapped = placement.snapped()
            return PlacedBounds(
                left = (snapped.col * cellWidth).toInt() + margin / 2,
                top = (snapped.row * cellHeight).toInt() + margin / 2,
                width = ((snapped.width * cellWidth).toInt() - margin).coerceAtLeast(1),
                height = ((snapped.height * cellHeight).toInt() - margin).coerceAtLeast(1)
            )
        }
    }

    internal data class PlacedBounds(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    )

    internal fun scaledMicBounds(left: Int, top: Int, width: Int, height: Int): PlacedBounds {
        val visualWidth = scaledMicDimension(width)
        val visualHeight = scaledMicDimension(height)
        return PlacedBounds(
            left = left + (width - visualWidth) / 2,
            top = top + (height - visualHeight) / 2,
            width = visualWidth,
            height = visualHeight
        )
    }

    private fun scaledMicDimension(value: Int): Int = (value.coerceAtLeast(1) * MIC_SIZE_RATIO).toInt().coerceAtLeast(1)

    private fun resolveFrameWidth(frame: FrameLayout, root: View): Int? {
        ancestorExplicitContentWidth(frame, R.id.keyboardContentPanel)?.let { return it }
        ancestorContentWidth(frame, R.id.keyboardFloatingPanel)?.let { return it }
        frame.width.takeIf { it > 0 }?.let { return it }
        val parentView = frame.parent as? View
        val parentContentWidth = parentView?.let { parent ->
            parent.width - parent.paddingStart - parent.paddingEnd
        } ?: 0
        parentContentWidth.takeIf { it > 0 }?.let { return it }
        val rootContentWidth = root.width - root.paddingStart - root.paddingEnd
        return rootContentWidth.takeIf { it > 0 }
    }

    private fun ancestorExplicitContentWidth(view: View, ancestorId: Int): Int? {
        var parent = view.parent as? View
        while (parent != null) {
            if (parent.id == ancestorId) {
                val lpWidth = parent.layoutParams?.width ?: 0
                return lpWidth.takeIf { it > 0 }?.let {
                    (it - parent.paddingStart - parent.paddingEnd).coerceAtLeast(1)
                }
            }
            parent = parent.parent as? View
        }
        return null
    }

    private fun ancestorContentWidth(view: View, ancestorId: Int): Int? {
        var parent = view.parent as? View
        while (parent != null) {
            if (parent.id == ancestorId) {
                val lpWidth = parent.layoutParams?.width ?: 0
                if (lpWidth > 0) {
                    return (lpWidth - parent.paddingStart - parent.paddingEnd).coerceAtLeast(1)
                }
                val measured = parent.width - parent.paddingStart - parent.paddingEnd
                if (measured > 0) return measured
                return null
            }
            parent = parent.parent as? View
        }
        return null
    }

    private fun placeView(
        view: View,
        preferredParent: FrameLayout,
        left: Int,
        verticalOffset: Int,
        anchorToBottom: Boolean,
        width: Int,
        height: Int,
        visible: Boolean
    ): Boolean {
        var changed = false
        if (view.parent == null && view.id != R.id.groupMicStatus) {
            preferredParent.addView(view)
            changed = true
        }
        val targetVisibility = if (visible) View.VISIBLE else View.GONE
        if (view.visibility != targetVisibility) {
            view.visibility = targetVisibility
            changed = true
        }
        val finalWidth = width.coerceAtLeast(1)
        val finalHeight = height.coerceAtLeast(1)
        val lp = (view.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(finalWidth, finalHeight)
        val gravity = Gravity.START or (if (anchorToBottom) Gravity.BOTTOM else Gravity.TOP)
        val top = if (anchorToBottom) 0 else verticalOffset
        val bottom = if (anchorToBottom) verticalOffset else 0
        if (lp.width != finalWidth ||
            lp.height != finalHeight ||
            lp.leftMargin != left ||
            lp.topMargin != top ||
            lp.bottomMargin != bottom ||
            lp.gravity != gravity
        ) {
            lp.width = finalWidth
            lp.height = finalHeight
            lp.leftMargin = left
            lp.topMargin = top
            lp.bottomMargin = bottom
            lp.gravity = gravity
            view.layoutParams = lp
            changed = true
        }
        changed = applyPlacedMicSizing(view, finalWidth, finalHeight) || changed
        return changed
    }

    private fun applyPlacedMicSizing(view: View, width: Int, height: Int): Boolean = when (view.id) {
        R.id.btnAiPanelMic -> applyMicButtonSizing(view as? ImageButton, width, height)
        R.id.groupMicStatus -> {
            val centered = applyMainMicContainerGravity(view)
            val micBounds = scaledMicBounds(0, 0, width, height)
            applyMicButtonSizing(
                button = view.findViewById(R.id.btnMic),
                width = micBounds.width,
                height = micBounds.height
            ) ||
                centered
        }
        else -> false
    }

    private fun applyMainMicContainerGravity(view: View): Boolean {
        val group = view as? LinearLayout ?: return false
        if (group.gravity == Gravity.CENTER) return false
        group.gravity = Gravity.CENTER
        return true
    }

    private fun applyMicButtonSizing(button: ImageButton?, width: Int, height: Int): Boolean {
        if (button == null) return false
        val finalWidth = width.coerceAtLeast(1)
        val finalHeight = height.coerceAtLeast(1)
        var changed = false
        val lp = button.layoutParams ?: LinearLayout.LayoutParams(finalWidth, finalHeight)
        if (lp.width != finalWidth || lp.height != finalHeight) {
            lp.width = finalWidth
            lp.height = finalHeight
            button.layoutParams = lp
            changed = true
        }
        val iconSize = (minOf(finalWidth, finalHeight) * MIC_ICON_SIZE_RATIO).toInt().coerceAtLeast(1)
        val horizontalPadding = ((finalWidth - iconSize) / 2).coerceAtLeast(0)
        val verticalPadding = ((finalHeight - iconSize) / 2).coerceAtLeast(0)
        if (button.paddingLeft != horizontalPadding ||
            button.paddingRight != horizontalPadding ||
            button.paddingTop != verticalPadding ||
            button.paddingBottom != verticalPadding
        ) {
            button.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
            changed = true
        }
        if (button.scaleType != ImageView.ScaleType.FIT_CENTER) {
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            changed = true
        }
        return changed
    }

    private fun setSize(view: View, width: Int, height: Int): Boolean {
        val lp = view.layoutParams ?: return false
        if (lp.width == width && lp.height == height) return false
        lp.width = width
        lp.height = height
        view.layoutParams = lp
        return true
    }

    private fun alignPanel(view: View, gravity: Int): Boolean {
        val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return false
        if (lp.topMargin == 0 && lp.leftMargin == 0 && lp.gravity == gravity) return false
        lp.topMargin = 0
        lp.leftMargin = 0
        lp.gravity = gravity
        view.layoutParams = lp
        return true
    }

    private fun findDynamicBlockView(frame: FrameLayout, panel: KeyboardLayoutPanel, defId: String, index: Int): View? {
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            if (KeyboardLayoutViewTags.panelOf(child) == panel &&
                KeyboardLayoutViewTags.defIdOf(child) == defId &&
                (KeyboardLayoutViewTags.indexOf(child) == index || KeyboardLayoutViewTags.indexOf(child) == null) &&
                KeyboardLayoutViewTags.isDynamicBlockView(child)
            ) {
                return child
            }
        }
        return null
    }

    private fun createDynamicBlockView(frame: FrameLayout, panel: KeyboardLayoutPanel, def: BlockDef): View? {
        if (def.viewId != null) return null
        return ImeKeyboardViewFactory.createLayoutBlockButton(frame.context, panel, def).also { frame.addView(it) }
    }

    private fun hideUnplacedDynamicBlockViews(frame: FrameLayout, panel: KeyboardLayoutPanel, placedViews: Set<View>) {
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            if (KeyboardLayoutViewTags.panelOf(child) == panel &&
                KeyboardLayoutViewTags.isDynamicBlockView(child) &&
                child !in placedViews
            ) {
                child.visibility = View.GONE
            }
        }
    }

    private const val MIC_SIZE_RATIO = 1f
    private const val MIC_ICON_SIZE_RATIO = 0.42f
}
