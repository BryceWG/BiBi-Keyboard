/** 识别悬浮球手势，并按本次触摸开始时的分配派发动作。 */
package com.brycewg.asrkb.ui.floatingball

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.brycewg.asrkb.store.FloatingBallAction
import com.brycewg.asrkb.store.FloatingBallGestureBindings
import com.brycewg.asrkb.store.FloatingBallTrigger
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.util.HapticFeedbackHelper
import com.brycewg.asrkb.util.currentUsableWindowSize
import com.brycewg.asrkb.util.legacyUsableWindowSize

internal class FloatingBallTouchHandler(
    private val context: Context,
    private val prefs: Prefs,
    private val viewManager: FloatingBallViewManager,
    private val windowManager: WindowManager,
    private val listener: TouchEventListener
) {
    interface TouchEventListener {
        fun onDiscreteGesture(action: FloatingBallAction?)
        fun allowsDictationGesture(): Boolean
        fun onHoldRecordingStart()
        fun onHoldRecordingMoved()
        fun onHoldRecordingRelease()
        fun onHoldRecordingCancel()
        fun onMenuDragStart(rawX: Float, rawY: Float)
        fun onMenuDragMove(rawX: Float, rawY: Float)
        fun onMenuDragRelease(rawX: Float, rawY: Float)
        fun onMenuDragCancel()
        fun onMoveStarted()
        fun onMoveEnded()
    }

    private enum class Phase {
        Idle,
        Pressed,
        Held,
        HeldMenu,
        Swiping,
        HeldSwiping,
        SelectingMenu,
        Moving
    }

    private data class PendingTap(
        val downX: Float,
        val downY: Float,
        val upTime: Long,
        val bindings: FloatingBallGestureBindings
    )

    private val handler = Handler(Looper.getMainLooper())
    private val viewConfig = ViewConfiguration.get(context)
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val density = context.resources.displayMetrics.density
    private val slops = resolveFloatingBallGestureSlops(density, viewConfig.scaledTouchSlop, false, true)
    private val recordingSlops = resolveFloatingBallGestureSlops(density, viewConfig.scaledTouchSlop, true, false)

    private var bindings = FloatingBallGestureBindings.Default
    private var phase = Phase.Idle
    private var pendingTap: PendingTap? = null
    private var secondTap = false
    private var holdRecording = false
    private var moveStarted = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var screenWidth = 0
    private var screenHeight = 0

    // 长按录音必须在松手前开始，之后若命中长按滑动，由菜单或移动接管。
    private val longPress = Runnable {
        phase = Phase.Held
        when (bindings.actionFor(FloatingBallTrigger.LongPress)) {
            FloatingBallAction.Record -> {
                if (listener.allowsDictationGesture()) {
                    holdRecording = true
                    hapticFeedback()
                    listener.onHoldRecordingStart()
                }
            }
            FloatingBallAction.Menu -> {
                // 如果按住后拖动用于移动球体，等松手再确认单纯长按。
                if (bindings.actionFor(FloatingBallTrigger.HoldSwipe) != FloatingBallAction.Move) {
                    phase = Phase.HeldMenu
                    hapticFeedback()
                    listener.onMenuDragStart(downX, downY)
                }
            }
            else -> Unit
        }
    }
    private val confirmTap = Runnable { dispatchPendingTap() }

    fun createTouchListener(isMoveMode: () -> Boolean): View.OnTouchListener = View.OnTouchListener { view, event ->
        if (viewManager.getLayoutParams() == null) return@OnTouchListener false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                viewManager.setBallGestureActive(true)
                handleDown(event, isMoveMode())
            }
            MotionEvent.ACTION_MOVE -> handleMove(view, event)
            MotionEvent.ACTION_UP -> {
                try {
                    handleUp(view, event)
                } finally {
                    viewManager.setBallGestureActive(false)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cleanup()
        }
        true
    }

    fun cleanup() {
        clearPendingTap()
        handler.removeCallbacks(longPress)
        val wasHoldingRecord = holdRecording
        val previous = phase
        resetTouch()
        when {
            wasHoldingRecord -> listener.onHoldRecordingCancel()
            previous == Phase.HeldMenu || previous == Phase.SelectingMenu -> listener.onMenuDragCancel()
            previous == Phase.Moving -> listener.onMoveEnded()
        }
        viewManager.setBallGestureActive(false)
    }

    private fun handleDown(event: MotionEvent, moving: Boolean) {
        bindings = prefs.floatingBallGestureBindings
        val prev = pendingTap
        secondTap = !moving &&
            prev != null &&
            prev.bindings == bindings &&
            event.eventTime - prev.upTime in 0L..doubleTapTimeout &&
            !exceedsFloatingBallMoveSlop(
                (event.rawX - prev.downX).toInt(),
                (event.rawY - prev.downY).toInt(),
                viewConfig.scaledDoubleTapSlop
            )
        if (secondTap || moving || prev?.bindings != bindings) {
            clearPendingTap()
        } else {
            dispatchPendingTap()
        }

        phase = if (moving) Phase.Moving else Phase.Pressed
        downX = event.rawX
        downY = event.rawY
        val (x, y) = viewManager.getLogicalBallPositionSnapshot()
        startX = x
        startY = y
        val (width, height) = getUsableScreenSize()
        screenWidth = width
        screenHeight = height
        if (phase == Phase.Pressed) handler.postDelayed(longPress, longPressTimeout)
    }

    private fun handleMove(view: View, event: MotionEvent) {
        if (phase == Phase.Idle) return
        if (phase == Phase.SelectingMenu) {
            listener.onMenuDragMove(event.rawX, event.rawY)
            return
        }
        val dx = (event.rawX - downX).toInt()
        val dy = (event.rawY - downY).toInt()
        if (phase == Phase.HeldMenu) {
            if (bindings.actionFor(FloatingBallTrigger.HoldSwipe) == FloatingBallAction.Menu &&
                shouldStartFloatingBallMenuSelection(dx, dy, maxOf(viewConfig.scaledTouchSlop, slops.menuSelectionPx))
            ) {
                phase = Phase.SelectingMenu
                listener.onMenuDragMove(event.rawX, event.rawY)
            }
            return
        }
        if (phase == Phase.Moving) {
            if (moveStarted || exceedsFloatingBallMoveSlop(dx, dy, slops.moveActivationPx)) {
                updatePosition(view, dx, dy)
            }
            return
        }

        val moveSlop = when {
            holdRecording -> recordingSlops.moveActivationPx
            phase == Phase.Held && bindings.actionFor(FloatingBallTrigger.HoldSwipe) == FloatingBallAction.Move ->
                slops.directMovePx
            else -> viewConfig.scaledTouchSlop
        }
        if (!exceedsFloatingBallMoveSlop(dx, dy, moveSlop)) return
        when (phase) {
            Phase.Pressed -> {
                handler.removeCallbacks(longPress)
                phase = Phase.Swiping
            }
            Phase.Held -> {
                phase = Phase.HeldSwiping
                if (holdRecording) listener.onHoldRecordingMoved()
            }
            else -> Unit
        }

        val trigger = if (phase == Phase.HeldSwiping) FloatingBallTrigger.HoldSwipe else FloatingBallTrigger.Swipe
        when (bindings.actionFor(trigger)) {
            FloatingBallAction.Menu -> {
                val opensMenu = if (holdRecording) {
                    shouldStartFloatingBallMenuTowardCenter(
                        dx,
                        dy,
                        recordingSlops.menuSelectionPx,
                        downX,
                        downY,
                        screenWidth,
                        screenHeight
                    )
                } else {
                    shouldStartFloatingBallMenuSelection(dx, dy, slops.menuSelectionPx)
                }
                if (opensMenu) {
                    holdRecording = false
                    phase = Phase.SelectingMenu
                    listener.onMenuDragStart(event.rawX, event.rawY)
                }
            }
            FloatingBallAction.Move -> {
                if (exceedsFloatingBallMoveSlop(dx, dy, slops.directMovePx)) {
                    holdRecording = false
                    phase = Phase.Moving
                    updatePosition(view, dx, dy)
                }
            }
            else -> Unit
        }
    }

    private fun handleUp(view: View, event: MotionEvent) {
        handler.removeCallbacks(longPress)
        when (phase) {
            Phase.Pressed, Phase.Held, Phase.HeldMenu, Phase.Swiping, Phase.HeldSwiping -> handleMove(view, event)
            else -> Unit
        }
        val completed = phase
        val wasHoldingRecord = holdRecording
        val wasSecondTap = secondTap
        val longPressAction = bindings.actionFor(FloatingBallTrigger.LongPress)
        resetTouch()
        when {
            completed == Phase.SelectingMenu -> listener.onMenuDragRelease(event.rawX, event.rawY)
            completed == Phase.Moving -> snapToEdge(view)
            wasHoldingRecord -> listener.onHoldRecordingRelease()
            completed == Phase.Held &&
                (longPressAction == FloatingBallAction.Menu || longPressAction == FloatingBallAction.Edit) -> {
                hapticFeedback()
                listener.onDiscreteGesture(longPressAction)
            }
            completed == Phase.Pressed -> completeTap(event, wasSecondTap)
        }
    }

    private fun completeTap(event: MotionEvent, wasSecondTap: Boolean) {
        val doubleTap = bindings.actionFor(FloatingBallTrigger.DoubleTap)
        if (wasSecondTap && doubleTap != null) {
            hapticFeedback()
            listener.onDiscreteGesture(doubleTap)
        } else if (doubleTap != null) {
            pendingTap = PendingTap(downX, downY, event.eventTime, bindings)
            handler.postAtTime(confirmTap, event.eventTime + doubleTapTimeout)
        } else {
            dispatchSingleTap(bindings)
        }
    }

    private fun dispatchPendingTap() {
        val tap = pendingTap ?: return
        clearPendingTap()
        if (tap.bindings == prefs.floatingBallGestureBindings) dispatchSingleTap(tap.bindings)
    }

    private fun clearPendingTap() {
        handler.removeCallbacks(confirmTap)
        pendingTap = null
    }

    private fun dispatchSingleTap(bindings: FloatingBallGestureBindings) {
        val action = bindings.actionFor(FloatingBallTrigger.Tap)
        if (action != null) hapticFeedback()
        listener.onDiscreteGesture(action)
    }

    private fun resetTouch() {
        phase = Phase.Idle
        secondTap = false
        holdRecording = false
        moveStarted = false
    }

    private fun updatePosition(view: View, dx: Int, dy: Int) {
        if (!moveStarted) {
            moveStarted = true
            listener.onMoveStarted()
        }
        val ballSize = viewManager.getLogicalBallSizeSnapshotPx()
        val x = (startX + dx).coerceIn(0, (screenWidth - ballSize).coerceAtLeast(0))
        val y = (startY + dy).coerceIn(0, (screenHeight - ballSize).coerceAtLeast(0))
        val (currentX, currentY) = viewManager.getLogicalBallPositionSnapshot()
        if (x != currentX || y != currentY) viewManager.updateLogicalBallPosition(view, x, y)
    }

    private fun snapToEdge(view: View) {
        val target = viewManager.getBallView() ?: view
        try {
            viewManager.animateSnapToEdge(target) { listener.onMoveEnded() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to animate snap to edge", e)
            viewManager.snapToEdge(target)
            listener.onMoveEnded()
        }
    }

    private fun hapticFeedback() {
        HapticFeedbackHelper.performTap(context, prefs, viewManager.getBallView())
    }

    private fun getUsableScreenSize(): Pair<Int, Int> = try {
        val size = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentUsableWindowSize()
        } else {
            windowManager.legacyUsableWindowSize()
        }
        size.width to size.height
    } catch (e: Exception) {
        Log.w(TAG, "Failed to get usable screen size", e)
        val metrics = context.resources.displayMetrics
        metrics.widthPixels to metrics.heightPixels
    }

    private companion object {
        const val TAG = "FloatingBallTouchHandler"
    }
}
