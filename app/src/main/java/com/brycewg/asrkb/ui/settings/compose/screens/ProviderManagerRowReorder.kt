// Reorders variable-height provider rows within their current card.
package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

@Stable
internal class ProviderManagerRowReorder {
    var fromIndex by mutableIntStateOf(-1)
        private set
    var center by mutableFloatStateOf(0f)
        private set

    private var centers = emptyList<Float>()
    private var rowHeight = 0f

    val targetIndex: Int
        get() {
            if (fromIndex < 0) return -1
            return if (center > centers[fromIndex]) {
                centers.indexOfLast { it <= center }
            } else {
                centers.indexOfFirst { it >= center }
            }
        }

    fun start(index: Int, heights: List<Int>) {
        var top = 0
        centers = heights.map { height ->
            val rowCenter = top + height / 2f
            top += height
            rowCenter
        }
        rowHeight = heights[index].toFloat()
        center = centers[index]
        fromIndex = index
    }

    fun dragBy(delta: Float) {
        center = (center + delta).coerceIn(centers.first(), centers.last())
    }

    fun translationFor(index: Int): Float = when {
        index == fromIndex -> center - centers[index]
        index > fromIndex && index <= targetIndex -> -rowHeight
        index < fromIndex && index >= targetIndex -> rowHeight
        else -> 0f
    }

    fun edgeScrollDelta(
        centerInList: Float,
        startEdge: Float,
        endEdge: Float,
        edgeSize: Float,
        seconds: Float
    ): Float {
        val distance = when {
            centerInList < startEdge && center > centers.first() -> centerInList - startEdge
            centerInList > endEdge && center < centers.last() -> centerInList - endEdge
            else -> 0f
        }
        val delta = distance.coerceIn(-edgeSize, edgeSize) * 10f * seconds
        return delta.coerceIn(centers.first() - center, centers.last() - center)
    }

    fun finish() {
        fromIndex = -1
    }
}
