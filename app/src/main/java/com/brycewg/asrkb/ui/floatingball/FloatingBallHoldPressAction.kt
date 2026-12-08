// Resolves the recording action when the floating-ball long press is recognized.
package com.brycewg.asrkb.ui.floatingball

internal enum class FloatingBallHoldPressAction {
    StartRecording,
    StopRecording,
    CancelProcessing,
    RevealEdge,
    None
}

internal fun resolveFloatingBallHoldPressAction(
    isRecording: Boolean,
    isProcessing: Boolean,
    isEdgeHandleVisible: Boolean
): FloatingBallHoldPressAction = when {
    isRecording -> FloatingBallHoldPressAction.StopRecording
    isProcessing -> FloatingBallHoldPressAction.CancelProcessing
    isEdgeHandleVisible -> FloatingBallHoldPressAction.RevealEdge
    else -> FloatingBallHoldPressAction.StartRecording
}
