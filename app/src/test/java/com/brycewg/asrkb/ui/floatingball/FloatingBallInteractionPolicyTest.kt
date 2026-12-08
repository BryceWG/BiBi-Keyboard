// Tests long-press recording decisions when a session is already active.
package com.brycewg.asrkb.ui.floatingball

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingBallInteractionPolicyTest {
    @Test
    fun holdPressStopsExistingRecordingAndCancelsProcessing() {
        assertEquals(
            FloatingBallHoldPressAction.StopRecording,
            resolveFloatingBallHoldPressAction(
                isRecording = true,
                isProcessing = false,
                isEdgeHandleVisible = false
            )
        )
        assertEquals(
            FloatingBallHoldPressAction.CancelProcessing,
            resolveFloatingBallHoldPressAction(
                isRecording = false,
                isProcessing = true,
                isEdgeHandleVisible = false
            )
        )
    }
}
