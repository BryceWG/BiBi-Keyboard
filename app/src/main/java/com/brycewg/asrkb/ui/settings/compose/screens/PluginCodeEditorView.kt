/**
 * Native AppCompatEditText-based code editor for ASR plugins with zero-span direct canvas syntax
 * and search rendering, pinned line-number gutter, 2D inertial fling scrolling, optional word wrap,
 * auto-indent, and incremental background lexing.
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.OverScroller
import androidx.annotation.ColorInt
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.widget.TextViewCompat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GUTTER_DIGITS_MIN = 3
private const val GUTTER_DIGITS_MAX = 5
private const val SYNTAX_EDIT_DEBOUNCE_MS = 24L
private const val SEARCH_DEBOUNCE_MS = 90L
private const val MAX_SEARCH_MATCHES = 5000
private const val AXIS_LOCK_RATIO = 2.2f

internal data class PluginCodeEditorColors(
    @param:ColorInt val text: Int,
    @param:ColorInt val gutterBackground: Int,
    @param:ColorInt val gutterText: Int,
    @param:ColorInt val gutterDivider: Int,
    @param:ColorInt val activeLineBg: Int,
    @param:ColorInt val errorLineBg: Int,
    @param:ColorInt val errorGutterText: Int,
    @param:ColorInt val searchMatchBg: Int,
    @param:ColorInt val searchCurrentMatchBg: Int,
    @param:ColorInt val cursor: Int,
    @param:ColorInt val selectionHighlight: Int,
    @param:ColorInt val keyword: Int,
    @param:ColorInt val literal: Int,
    @param:ColorInt val string: Int,
    @param:ColorInt val comment: Int,
    @param:ColorInt val property: Int,
    @param:ColorInt val function: Int,
    @param:ColorInt val host: Int
)

internal data class PluginEditorFindStatus(
    val matchCount: Int = 0,
    val currentIndex: Int = -1
)

internal class PluginCodeEditorController {
    private val _findStatus = MutableStateFlow(PluginEditorFindStatus())
    val findStatus: StateFlow<PluginEditorFindStatus> = _findStatus.asStateFlow()

    private var boundView: PluginCodeEditText? = null
    private var pendingText: String? = null
    private var pendingScrollLine: Int? = null
    private var cachedText: String = ""

    fun bind(view: PluginCodeEditText) {
        if (boundView === view) return
        boundView = view
        view.setFindStatusListener { count, currentIndex ->
            _findStatus.value = PluginEditorFindStatus(
                matchCount = count,
                currentIndex = currentIndex
            )
        }
        val initial = pendingText
        if (initial != null) {
            pendingText = null
            cachedText = initial
            view.setSourceProgrammatically(initial)
        }
        val line = pendingScrollLine
        if (line != null) {
            pendingScrollLine = null
            view.scrollToLine(line)
        }
    }

    fun unbind(view: PluginCodeEditText) {
        if (boundView !== view) return
        cachedText = view.text?.toString().orEmpty()
        view.setFindStatusListener(null)
        boundView = null
    }

    fun setSource(source: String) {
        cachedText = source
        val view = boundView
        if (view != null) {
            view.setSourceProgrammatically(source)
        } else {
            pendingText = source
        }
    }

    fun getSource(): String = boundView?.text?.toString() ?: pendingText ?: cachedText

    fun scrollToLine(lineNumber: Int) {
        val view = boundView
        if (view != null) {
            view.scrollToLine(lineNumber)
        } else {
            pendingScrollLine = lineNumber
        }
    }

    fun updateSearch(query: String, caseSensitive: Boolean, jumpToNearest: Boolean = true) {
        boundView?.updateSearch(query, caseSensitive, jumpToNearest)
    }

    fun findNext() {
        boundView?.stepSearchMatch(+1)
    }

    fun findPrevious() {
        boundView?.stepSearchMatch(-1)
    }

    fun clearSearch() {
        boundView?.clearSearch()
        _findStatus.value = PluginEditorFindStatus()
    }
}

internal class PluginCodeEditText(context: Context) : AppCompatEditText(context) {
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity

    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false
    private var stoppedFlingOnDown = false
    private var suppressBringPointIntoView = false

    private val syntaxEngine = PluginIncrementalSyntaxEngine()
    private var editorScope: CoroutineScope? = null
    private var syntaxJob: Job? = null
    private var searchJob: Job? = null

    private var colors: PluginCodeEditorColors? = null
    private var wordWrapEnabled: Boolean = false
    private var errorLineNumber: Int? = null
    private var suppressChangeCallback: Boolean = false
    private var onUserTextChanged: (() -> Unit)? = null
    private var onFindStatusChanged: ((Int, Int) -> Unit)? = null

    private var syntaxSnapshot: PluginSyntaxSnapshot? = null

    // Pending incremental edit tracking between debounced scans.
    private var pendingEditCount = 0
    private var pendingEditStart = 0
    private var pendingRemovedLength = 0
    private var pendingInsertedLength = 0

    // Search state.
    private var searchQuery: String = ""
    private var searchCaseSensitive: Boolean = false
    private var searchMatches: IntArray = IntArray(0)
    private var activeMatchIndex: Int = -1

    // Gutter & text drawing metrics.
    private var gutterDigits = GUTTER_DIGITS_MIN
    private var gutterWidthPx = 0
    private val textStartPaddingPx = dpToPx(10f)
    private val horizontalEndPaddingPx = dpToPx(14f)
    private val verticalPaddingPx = dpToPx(12f)
    private val gutterTrailingPaddingPx = dpToPx(7f)
    private val dividerWidthPx = (density * 1f).coerceAtLeast(1f)
    private val composingUnderlineHeightPx = (density * 1.5f).coerceAtLeast(1.5f)
    private var charAdvancePx = 0f
    private var observedMaxLineRightPx = 0f

    private val gutterBgPaint = Paint()
    private val gutterDividerPaint = Paint()
    private val lineBgPaint = Paint()
    private val searchBgPaint = Paint()
    private val composingUnderlinePaint = Paint()
    private val syntaxPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val gutterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
        textSize = spToPx(11f)
    }

    init {
        gravity = Gravity.TOP or Gravity.START
        background = null
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        TextViewCompat.setLineHeight(this, spToPx(20f).roundToInt())
        // Render base EditText text transparently; onDraw draws syntax-colored visible lines directly
        // with zero SpannableStringBuilder span mutations during scroll or typing.
        setTextColor(Color.TRANSPARENT)
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        } else {
            @Suppress("DEPRECATION")
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        }
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        setHorizontallyScrolling(true)
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isFocusable = true
        isFocusableInTouchMode = true
        syncSyntaxPaintFromTextPaint()
        charAdvancePx = paint.measureText("M").coerceAtLeast(dpToPx(7f).toFloat())
        updateGutterMetrics(lineCountEstimate = 1, force = true)
        filters = arrayOf(AutoIndentInputFilter())
        addTextChangedListener(EditorTextWatcher())
    }

    fun setOnUserTextChangedListener(listener: (() -> Unit)?) {
        onUserTextChanged = listener
    }

    fun setFindStatusListener(listener: ((Int, Int) -> Unit)?) {
        onFindStatusChanged = listener
    }

    fun applyColors(newColors: PluginCodeEditorColors) {
        if (colors == newColors) return
        colors = newColors
        setTextColor(Color.TRANSPARENT)
        highlightColor = newColors.selectionHighlight
        gutterBgPaint.color = newColors.gutterBackground
        gutterDividerPaint.color = newColors.gutterDivider
        composingUnderlinePaint.color = newColors.text
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            textCursorDrawable = GradientDrawable().apply {
                setSize(dpToPx(2f).coerceAtLeast(2), 0)
                setColor(newColors.cursor)
            }
        }
        invalidate()
    }

    fun setWordWrap(enabled: Boolean) {
        if (wordWrapEnabled == enabled) return
        wordWrapEnabled = enabled
        scroller.abortAnimation()
        suppressBringPointIntoView = true
        setHorizontallyScrolling(!enabled)
        isHorizontalScrollBarEnabled = !enabled
        if (enabled && scrollX != 0) {
            scrollTo(0, scrollY)
        }
        requestLayout()
        post {
            suppressBringPointIntoView = false
            clampScrollPosition()
            invalidate()
        }
    }

    fun setErrorLine(line: Int?) {
        if (errorLineNumber == line) return
        errorLineNumber = line
        invalidate()
    }

    fun setSourceProgrammatically(source: String) {
        suppressChangeCallback = true
        try {
            scroller.abortAnimation()
            syntaxSnapshot = null
            pendingEditCount = 0
            observedMaxLineRightPx = 0f
            searchMatches = IntArray(0)
            activeMatchIndex = -1
            setText(source)
            setSelection(0)
            scrollTo(0, 0)
            updateGutterMetrics(estimateLineCount(source), force = false)
        } finally {
            suppressChangeCallback = false
        }
        scheduleFullSyntaxScan(source)
        if (searchQuery.isNotEmpty()) {
            scheduleSearch(jumpToNearest = false)
        }
    }

    fun scrollToLine(lineNumber: Int) {
        if (lineNumber <= 0) return
        post {
            val editable = text ?: return@post
            val offset = sourceLineStartOffset(editable.toString(), lineNumber) ?: return@post
            val safeOffset = offset.coerceIn(0, editable.length)
            suppressBringPointIntoView = true
            try {
                setSelection(safeOffset)
            } finally {
                suppressBringPointIntoView = false
            }
            scrollOffsetIntoView(safeOffset, centerVertically = true)
        }
    }

    fun updateSearch(query: String, caseSensitive: Boolean, jumpToNearest: Boolean) {
        if (searchQuery == query && searchCaseSensitive == caseSensitive) return
        searchQuery = query
        searchCaseSensitive = caseSensitive
        if (query.isEmpty()) {
            clearSearch()
            return
        }
        scheduleSearch(jumpToNearest = jumpToNearest)
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        searchQuery = ""
        searchMatches = IntArray(0)
        activeMatchIndex = -1
        onFindStatusChanged?.invoke(0, -1)
        invalidate()
    }

    fun stepSearchMatch(delta: Int) {
        val count = searchMatches.size
        if (count == 0) return
        val nextIndex = if (activeMatchIndex < 0) {
            if (delta >= 0) 0 else count - 1
        } else {
            ((activeMatchIndex + delta) % count + count) % count
        }
        activeMatchIndex = nextIndex
        onFindStatusChanged?.invoke(count, activeMatchIndex)
        val matchStart = searchMatches[activeMatchIndex]
        val editable = text
        if (editable != null) {
            val safeStart = matchStart.coerceIn(0, editable.length)
            val safeEnd = (matchStart + searchQuery.length).coerceIn(safeStart, editable.length)
            suppressBringPointIntoView = true
            try {
                setSelection(safeStart, safeEnd)
            } finally {
                suppressBringPointIntoView = false
            }
            scrollOffsetIntoView(safeStart, centerVertically = true)
        }
        invalidate()
    }

    override fun bringPointIntoView(offset: Int): Boolean {
        if (suppressBringPointIntoView || isDragging || !scroller.isFinished) {
            return false
        }
        return super.bringPointIntoView(offset)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        editorScope = scope
        val currentText = text?.toString().orEmpty()
        if (syntaxSnapshot == null && currentText.isNotEmpty()) {
            scheduleFullSyntaxScan(currentText)
        }
    }

    override fun onDetachedFromWindow() {
        syntaxJob?.cancel()
        searchJob?.cancel()
        editorScope?.cancel()
        editorScope = null
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        invalidate()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val targetX = scroller.currX.coerceIn(0, maxScrollX())
            val targetY = scroller.currY.coerceIn(0, maxScrollY())
            if (targetX != scrollX || targetY != scrollY) {
                scrollTo(targetX, targetY)
            }
            awakenScrollBars()
            postInvalidateOnAnimation()
        } else {
            super.computeScroll()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        val tracker = velocityTracker
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stoppedFlingOnDown = !scroller.isFinished
                if (stoppedFlingOnDown) {
                    scroller.abortAnimation()
                }
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = false
                tracker?.clear()
                tracker?.addMovement(event)
                return if (stoppedFlingOnDown) {
                    true
                } else {
                    super.onTouchEvent(event)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                if (!isDragging && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (!stoppedFlingOnDown) {
                        val cancelEvent = MotionEvent.obtain(event).apply {
                            action = MotionEvent.ACTION_CANCEL
                        }
                        try {
                            super.onTouchEvent(cancelEvent)
                        } finally {
                            cancelEvent.recycle()
                        }
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                if (isDragging) {
                    val dx = if (wordWrapEnabled) 0 else (lastTouchX - event.x).roundToInt()
                    val dy = (lastTouchY - event.y).roundToInt()
                    lastTouchX = event.x
                    lastTouchY = event.y
                    val targetX = (scrollX + dx).coerceIn(0, maxScrollX())
                    val targetY = (scrollY + dy).coerceIn(0, maxScrollY())
                    if (targetX != scrollX || targetY != scrollY) {
                        scrollTo(targetX, targetY)
                        awakenScrollBars()
                    }
                    return true
                }
                return if (stoppedFlingOnDown) true else super.onTouchEvent(event)
            }

            MotionEvent.ACTION_UP -> {
                tracker?.addMovement(event)
                tracker?.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                val vx = tracker?.xVelocity ?: 0f
                val vy = tracker?.yVelocity ?: 0f
                val wasDragging = isDragging
                val wasStoppingFling = stoppedFlingOnDown
                isDragging = false
                stoppedFlingOnDown = false
                parent?.requestDisallowInterceptTouchEvent(false)
                recycleVelocityTracker()
                if (wasDragging) {
                    startInertialFling(vx, vy)
                    return true
                }
                if (wasStoppingFling) {
                    return true
                }
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                stoppedFlingOnDown = false
                parent?.requestDisallowInterceptTouchEvent(false)
                recycleVelocityTracker()
                return super.onTouchEvent(event)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val textLayout = layout
        val palette = colors
        val editable = text
        if (textLayout == null || palette == null || editable == null) {
            super.onDraw(canvas)
            return
        }

        val visibleTop = (scrollY - paddingTop).coerceAtLeast(0)
        val visibleBottom = (scrollY + height - paddingTop).coerceAtLeast(0)
        val firstVisVisual = textLayout.getLineForVertical(visibleTop)
        val lastVisVisual = textLayout.getLineForVertical(visibleBottom)

        val snap = syntaxSnapshot
        val snapshotValid = snap != null && snap.textLength == editable.length && snap.lineCount > 0
        val startLogicalLine = resolveLogicalLineNumber(
            layout = textLayout,
            editable = editable,
            snapshot = if (snapshotValid) snap else null,
            visualLine = firstVisVisual
        )
        val cursorLine = if (hasFocus() && selectionStart >= 0 && selectionStart == selectionEnd) {
            textLayout.getLineForOffset(selectionStart.coerceIn(0, editable.length))
        } else {
            -1
        }
        val contentLeft = scrollX.toFloat() + gutterWidthPx
        val contentRight = scrollX.toFloat() + width
        val clipTop = scrollY + paddingTop.toFloat()
        val clipBottom = (scrollY + height - paddingBottom.toFloat()).coerceAtLeast(clipTop)

        // 1. Active cursor line, validation error line, and search match backgrounds behind text.
        canvas.save()
        canvas.clipRect(contentLeft, clipTop, contentRight, clipBottom)
        var logicalLine = startLogicalLine
        for (visualLine in firstVisVisual..lastVisVisual) {
            if (!wordWrapEnabled) {
                val lineRight = textLayout.getLineRight(visualLine)
                if (lineRight > observedMaxLineRightPx) {
                    observedMaxLineRightPx = lineRight
                }
            }
            val lineStart = textLayout.getLineStart(visualLine)
            val isLogicalStart = visualLine == 0 ||
                (lineStart > 0 && editable.getOrNull(lineStart - 1) == '\n')
            if (visualLine > firstVisVisual && isLogicalStart) {
                logicalLine += 1
            }
            val top = paddingTop + textLayout.getLineTop(visualLine).toFloat()
            val bottom = paddingTop + textLayout.getLineBottom(visualLine).toFloat()
            if (errorLineNumber != null && logicalLine == errorLineNumber) {
                lineBgPaint.color = palette.errorLineBg
                canvas.drawRect(contentLeft, top, contentRight, bottom, lineBgPaint)
            } else if (visualLine == cursorLine) {
                lineBgPaint.color = palette.activeLineBg
                canvas.drawRect(contentLeft, top, contentRight, bottom, lineBgPaint)
            }
        }
        drawVisibleSearchHighlights(
            canvas = canvas,
            textLayout = textLayout,
            editable = editable,
            palette = palette,
            firstVisVisual = firstVisVisual,
            lastVisVisual = lastVisVisual
        )
        canvas.restore()

        // 2. Native EditText draws selection highlight and blinking cursor (base text is transparent).
        super.onDraw(canvas)

        // 3. Zero-span direct canvas syntax-colored text for visible lines only.
        canvas.save()
        canvas.clipRect(contentLeft, clipTop, contentRight, clipBottom)
        drawVisibleSyntaxText(
            canvas = canvas,
            textLayout = textLayout,
            editable = editable,
            palette = palette,
            snapshot = if (snapshotValid) snap else null,
            firstVisVisual = firstVisVisual,
            lastVisVisual = lastVisVisual,
            startLogicalLine = startLogicalLine
        )
        drawComposingUnderline(canvas, textLayout, editable, firstVisVisual, lastVisVisual)
        canvas.restore()

        // 4. Pinned line-number gutter drawn over horizontally scrolled content.
        val gutterLeft = scrollX.toFloat()
        val gutterRight = gutterLeft + gutterWidthPx
        val viewTop = scrollY.toFloat()
        val viewBottom = viewTop + height
        canvas.drawRect(gutterLeft, viewTop, gutterRight, viewBottom, gutterBgPaint)
        canvas.drawRect(
            gutterRight - dividerWidthPx,
            viewTop,
            gutterRight,
            viewBottom,
            gutterDividerPaint
        )

        canvas.save()
        canvas.clipRect(gutterLeft, clipTop, gutterRight, clipBottom)
        val numberX = gutterRight - gutterTrailingPaddingPx
        logicalLine = startLogicalLine
        for (visualLine in firstVisVisual..lastVisVisual) {
            val lineStart = textLayout.getLineStart(visualLine)
            val isLogicalStart = !wordWrapEnabled ||
                visualLine == 0 ||
                (lineStart > 0 && editable.getOrNull(lineStart - 1) == '\n')
            if (visualLine > firstVisVisual && isLogicalStart) {
                logicalLine += 1
            }
            if (!isLogicalStart) continue
            val baseline = paddingTop + textLayout.getLineBaseline(visualLine).toFloat()
            gutterTextPaint.color = if (errorLineNumber != null && logicalLine == errorLineNumber) {
                palette.errorGutterText
            } else {
                palette.gutterText
            }
            canvas.drawText(logicalLine.toString(), numberX, baseline, gutterTextPaint)
        }
        canvas.restore()
    }

    private fun drawVisibleSearchHighlights(
        canvas: Canvas,
        textLayout: Layout,
        editable: Editable,
        palette: PluginCodeEditorColors,
        firstVisVisual: Int,
        lastVisVisual: Int
    ) {
        val queryLen = searchQuery.length
        val matches = searchMatches
        if (queryLen == 0 || matches.isEmpty()) return
        val visStart = textLayout.getLineStart(firstVisVisual)
        val visEnd = textLayout.getLineEnd(lastVisVisual)
        val textLen = editable.length
        var idx = findNearestMatchIndex(matches, visStart)
        if (idx > 0 && matches[idx - 1] + queryLen > visStart) {
            idx -= 1
        }
        val textOriginX = paddingLeft.toFloat()
        while (idx < matches.size) {
            val matchStart = matches[idx]
            if (matchStart >= visEnd) break
            val matchEnd = (matchStart + queryLen).coerceAtMost(textLen)
            if (matchStart >= 0 && matchEnd > matchStart) {
                searchBgPaint.color = if (idx == activeMatchIndex) {
                    palette.searchCurrentMatchBg
                } else {
                    palette.searchMatchBg
                }
                val startLine = textLayout.getLineForOffset(matchStart).coerceAtLeast(firstVisVisual)
                val endLine = textLayout.getLineForOffset(matchEnd - 1).coerceAtMost(lastVisVisual)
                for (line in startLine..endLine) {
                    val segStart = if (line == startLine) matchStart else textLayout.getLineStart(line)
                    val segEnd = if (line == endLine) matchEnd else textLayout.getLineVisibleEnd(line)
                    if (segEnd <= segStart) continue
                    val left = textOriginX + textLayout.getPrimaryHorizontal(segStart)
                    val right = if (segEnd == textLayout.getLineVisibleEnd(line)) {
                        textOriginX + textLayout.getLineRight(line)
                    } else {
                        textOriginX + textLayout.getPrimaryHorizontal(segEnd)
                    }
                    val top = paddingTop + textLayout.getLineTop(line).toFloat()
                    val bottom = paddingTop + textLayout.getLineBottom(line).toFloat()
                    canvas.drawRect(left, top, right, bottom, searchBgPaint)
                }
            }
            idx += 1
        }
    }

    private fun drawVisibleSyntaxText(
        canvas: Canvas,
        textLayout: Layout,
        editable: Editable,
        palette: PluginCodeEditorColors,
        snapshot: PluginSyntaxSnapshot?,
        firstVisVisual: Int,
        lastVisVisual: Int,
        startLogicalLine: Int
    ) {
        val textOriginX = paddingLeft.toFloat()
        var logicalLineIdx = (startLogicalLine - 1).coerceAtLeast(0)
        for (visualLine in firstVisVisual..lastVisVisual) {
            val vStart = textLayout.getLineStart(visualLine)
            val vEnd = textLayout.getLineVisibleEnd(visualLine)
            val isLogicalStart = !wordWrapEnabled ||
                visualLine == 0 ||
                (vStart > 0 && editable.getOrNull(vStart - 1) == '\n')
            if (visualLine > firstVisVisual && isLogicalStart) {
                logicalLineIdx += 1
            }
            if (vStart >= vEnd) continue

            val baseline = paddingTop + textLayout.getLineBaseline(visualLine).toFloat()
            val tokens = if (snapshot != null && logicalLineIdx < snapshot.lineCount) {
                snapshot.lineTokens[logicalLineIdx]
            } else {
                null
            }
            if (tokens == null || tokens.isEmpty()) {
                syntaxPaint.color = palette.text
                syntaxPaint.isFakeBoldText = false
                canvas.drawText(editable, vStart, vEnd, textOriginX, baseline, syntaxPaint)
                continue
            }

            val lineStart = snapshot!!.lineStart(logicalLineIdx)
            var cursor = vStart
            for (packed in tokens) {
                val tokStart = lineStart + unpackPluginTokenStart(packed)
                val tokEnd = tokStart + unpackPluginTokenLength(packed)
                if (tokEnd <= vStart) continue
                if (tokStart >= vEnd) break
                val clampedStart = tokStart.coerceAtLeast(vStart)
                val clampedEnd = tokEnd.coerceAtMost(vEnd)
                if (clampedStart > cursor) {
                    drawStyledSegment(
                        canvas = canvas,
                        textLayout = textLayout,
                        editable = editable,
                        segStart = cursor,
                        segEnd = clampedStart,
                        textOriginX = textOriginX,
                        baseline = baseline,
                        color = palette.text,
                        bold = false
                    )
                }
                if (clampedEnd > clampedStart) {
                    val kind = unpackPluginTokenKind(packed)
                    drawStyledSegment(
                        canvas = canvas,
                        textLayout = textLayout,
                        editable = editable,
                        segStart = clampedStart,
                        segEnd = clampedEnd,
                        textOriginX = textOriginX,
                        baseline = baseline,
                        color = tokenColor(kind, palette),
                        bold = kind == PluginTokenKind.KEYWORD || kind == PluginTokenKind.HOST
                    )
                }
                cursor = clampedEnd
            }
            if (cursor < vEnd) {
                drawStyledSegment(
                    canvas = canvas,
                    textLayout = textLayout,
                    editable = editable,
                    segStart = cursor,
                    segEnd = vEnd,
                    textOriginX = textOriginX,
                    baseline = baseline,
                    color = palette.text,
                    bold = false
                )
            }
        }
        syntaxPaint.isFakeBoldText = false
    }

    private fun drawStyledSegment(
        canvas: Canvas,
        textLayout: Layout,
        editable: Editable,
        segStart: Int,
        segEnd: Int,
        textOriginX: Float,
        baseline: Float,
        @ColorInt color: Int,
        bold: Boolean
    ) {
        val x = textOriginX + textLayout.getPrimaryHorizontal(segStart)
        syntaxPaint.color = color
        syntaxPaint.isFakeBoldText = bold
        canvas.drawText(editable, segStart, segEnd, x, baseline, syntaxPaint)
    }

    private fun drawComposingUnderline(
        canvas: Canvas,
        textLayout: Layout,
        editable: Editable,
        firstVisVisual: Int,
        lastVisVisual: Int
    ) {
        val compStart = BaseInputConnection.getComposingSpanStart(editable)
        val compEnd = BaseInputConnection.getComposingSpanEnd(editable)
        if (compStart < 0 || compEnd <= compStart) return
        val startLine = textLayout.getLineForOffset(compStart).coerceAtLeast(firstVisVisual)
        val endLine = textLayout.getLineForOffset((compEnd - 1).coerceAtLeast(0))
            .coerceAtMost(lastVisVisual)
        if (startLine > endLine) return
        val textOriginX = paddingLeft.toFloat()
        for (line in startLine..endLine) {
            val segStart = if (line == startLine) compStart else textLayout.getLineStart(line)
            val segEnd = if (line == endLine) compEnd else textLayout.getLineVisibleEnd(line)
            if (segEnd <= segStart) continue
            val left = textOriginX + textLayout.getPrimaryHorizontal(segStart)
            val right = if (segEnd == textLayout.getLineVisibleEnd(line)) {
                textOriginX + textLayout.getLineRight(line)
            } else {
                textOriginX + textLayout.getPrimaryHorizontal(segEnd)
            }
            val y = paddingTop + textLayout.getLineBaseline(line).toFloat() + composingUnderlineHeightPx
            canvas.drawRect(left, y, right, y + composingUnderlineHeightPx, composingUnderlinePaint)
        }
    }

    @ColorInt
    private fun tokenColor(kind: Int, palette: PluginCodeEditorColors): Int = when (kind) {
        PluginTokenKind.KEYWORD -> palette.keyword
        PluginTokenKind.LITERAL -> palette.literal
        PluginTokenKind.STRING -> palette.string
        PluginTokenKind.COMMENT -> palette.comment
        PluginTokenKind.PROPERTY -> palette.property
        PluginTokenKind.FUNCTION -> palette.function
        PluginTokenKind.HOST -> palette.host
        else -> palette.text
    }

    private fun syncSyntaxPaintFromTextPaint() {
        syntaxPaint.set(paint)
    }

    private fun startInertialFling(vx: Float, vy: Float) {
        var flingX = if (wordWrapEnabled || abs(vx) < minFlingVelocity) 0 else -vx.roundToInt()
        var flingY = if (abs(vy) < minFlingVelocity) 0 else -vy.roundToInt()
        if (flingX != 0 && flingY != 0) {
            if (abs(flingY) > abs(flingX) * AXIS_LOCK_RATIO) {
                flingX = 0
            } else if (abs(flingX) > abs(flingY) * AXIS_LOCK_RATIO) {
                flingY = 0
            }
        }
        if (flingX == 0 && flingY == 0) return
        scroller.fling(
            scrollX,
            scrollY,
            flingX,
            flingY,
            0,
            maxScrollX(),
            0,
            maxScrollY()
        )
        postInvalidateOnAnimation()
    }

    private fun maxScrollX(): Int {
        if (wordWrapEnabled) return 0
        val longestChars = syntaxSnapshot?.maxLineLength ?: 0
        val estimatedLineWidth = ceil(longestChars * charAdvancePx).toInt()
        val maxLineWidth = maxOf(estimatedLineWidth, ceil(observedMaxLineRightPx).toInt())
        val contentWidth = maxLineWidth + paddingLeft + horizontalEndPaddingPx + dpToPx(24f)
        return (contentWidth - width).coerceAtLeast(0)
    }

    private fun maxScrollY(): Int {
        val textLayout = layout ?: return 0
        val totalHeight = textLayout.height + paddingTop + paddingBottom
        return (totalHeight - height).coerceAtLeast(0)
    }

    private fun clampScrollPosition() {
        val clampedX = scrollX.coerceIn(0, maxScrollX())
        val clampedY = scrollY.coerceIn(0, maxScrollY())
        if (clampedX != scrollX || clampedY != scrollY) {
            scrollTo(clampedX, clampedY)
        }
    }

    private fun scrollOffsetIntoView(offset: Int, centerVertically: Boolean) {
        val textLayout = layout ?: return
        val safeOffset = offset.coerceIn(0, text?.length ?: 0)
        val visualLine = textLayout.getLineForOffset(safeOffset)
        val lineTop = textLayout.getLineTop(visualLine)
        val targetY = if (centerVertically) {
            (lineTop + paddingTop - height / 3).coerceIn(0, maxScrollY())
        } else {
            scrollY.coerceIn(0, maxScrollY())
        }
        val targetX = if (wordWrapEnabled) {
            0
        } else {
            val primaryHorizontal = textLayout.getPrimaryHorizontal(safeOffset).toInt()
            val visibleContentWidth = (width - paddingLeft - horizontalEndPaddingPx).coerceAtLeast(1)
            val desiredX = primaryHorizontal - visibleContentWidth / 3
            desiredX.coerceIn(0, maxScrollX())
        }
        scroller.abortAnimation()
        scrollTo(targetX, targetY)
        invalidate()
    }

    private fun scheduleFullSyntaxScan(source: String) {
        val scope = editorScope ?: return
        syntaxJob?.cancel()
        syntaxJob = scope.launch {
            val snapshot = withContext(Dispatchers.Default) {
                syntaxEngine.resetAndScan(source)
            }
            if (text?.length != snapshot.textLength) return@launch
            syntaxSnapshot = snapshot
            updateGutterMetrics(snapshot.lineCount, force = false)
            invalidate()
        }
    }

    private fun scheduleIncrementalSyntaxScan() {
        val scope = editorScope ?: return
        syntaxJob?.cancel()
        syntaxJob = scope.launch {
            delay(SYNTAX_EDIT_DEBOUNCE_MS)
            val editable = text ?: return@launch
            val currentText = editable.toString()
            val editCount = pendingEditCount
            val editStart = pendingEditStart
            val removedLen = pendingRemovedLength
            val insertedLen = pendingInsertedLength
            pendingEditCount = 0
            val snapshot = withContext(Dispatchers.Default) {
                if (editCount == 1) {
                    syntaxEngine.applyEdit(
                        source = currentText,
                        editStart = editStart,
                        removedLength = removedLen,
                        insertedLength = insertedLen
                    )
                } else {
                    syntaxEngine.resetAndScan(currentText)
                }
            }
            if (text?.length != snapshot.textLength) return@launch
            syntaxSnapshot = snapshot
            updateGutterMetrics(snapshot.lineCount, force = false)
            invalidate()
        }
    }

    private fun scheduleSearch(jumpToNearest: Boolean) {
        val scope = editorScope ?: return
        val query = searchQuery
        val caseSensitive = searchCaseSensitive
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val editable = text ?: return@launch
            val snapshotText = editable.toString()
            val matches = withContext(Dispatchers.Default) {
                findAllMatchOffsets(snapshotText, query, caseSensitive)
            }
            if (searchQuery != query || searchCaseSensitive != caseSensitive) return@launch
            searchMatches = matches
            if (matches.isEmpty()) {
                activeMatchIndex = -1
                onFindStatusChanged?.invoke(0, -1)
                invalidate()
                return@launch
            }
            val referenceOffset = currentAnchorOffset()
            activeMatchIndex = findNearestMatchIndex(matches, referenceOffset)
            onFindStatusChanged?.invoke(matches.size, activeMatchIndex)
            if (jumpToNearest) {
                scrollOffsetIntoView(matches[activeMatchIndex], centerVertically = true)
            }
            invalidate()
        }
    }

    private fun currentAnchorOffset(): Int {
        val sel = selectionStart
        if (sel >= 0) return sel
        val textLayout = layout ?: return 0
        val topLine = textLayout.getLineForVertical((scrollY - paddingTop).coerceAtLeast(0))
        return textLayout.getLineStart(topLine)
    }

    private fun resolveLogicalLineNumber(
        layout: Layout,
        editable: Editable,
        snapshot: PluginSyntaxSnapshot?,
        visualLine: Int
    ): Int {
        if (!wordWrapEnabled) return visualLine + 1
        val lineStart = layout.getLineStart(visualLine)
        if (snapshot != null && snapshot.textLength == editable.length) {
            return snapshot.lineForOffset(lineStart) + 1
        }
        var line = 1
        val limit = lineStart.coerceAtMost(editable.length)
        for (i in 0 until limit) {
            if (editable[i] == '\n') line += 1
        }
        return line
    }

    private fun updateGutterMetrics(lineCountEstimate: Int, force: Boolean) {
        val digits = lineCountEstimate.coerceAtLeast(1).toString().length
            .coerceIn(GUTTER_DIGITS_MIN, GUTTER_DIGITS_MAX)
        if (!force && digits == gutterDigits) return
        gutterDigits = digits
        gutterWidthPx = dpToPx(12f + digits * 7.5f)
        suppressBringPointIntoView = true
        try {
            setPadding(
                gutterWidthPx + textStartPaddingPx,
                verticalPaddingPx,
                horizontalEndPaddingPx,
                verticalPaddingPx
            )
        } finally {
            suppressBringPointIntoView = false
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun dpToPx(dp: Float): Int = (dp * density).roundToInt()

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        sp,
        resources.displayMetrics
    )

    private inner class EditorTextWatcher : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (suppressChangeCallback) return
            pendingEditCount += 1
            pendingEditStart = start
            pendingRemovedLength = before
            pendingInsertedLength = count
        }

        override fun afterTextChanged(s: Editable?) {
            if (suppressChangeCallback) return
            onUserTextChanged?.invoke()
            scheduleIncrementalSyntaxScan()
            if (searchQuery.isNotEmpty()) {
                scheduleSearch(jumpToNearest = false)
            }
        }
    }

    /**
     * Preserves leading indentation on Enter and adds two spaces after an opening bracket.
     */
    private inner class AutoIndentInputFilter : InputFilter {
        override fun filter(
            source: CharSequence,
            start: Int,
            end: Int,
            dest: Spanned,
            dstart: Int,
            dend: Int
        ): CharSequence? {
            if (suppressChangeCallback) return null
            if (end - start != 1 || source[start] != '\n') return null
            var lineStart = dstart
            while (lineStart > 0 && dest[lineStart - 1] != '\n') {
                lineStart -= 1
            }
            var indentEnd = lineStart
            while (indentEnd < dstart && (dest[indentEnd] == ' ' || dest[indentEnd] == '\t')) {
                indentEnd += 1
            }
            var lastNonWs = dstart - 1
            while (lastNonWs >= lineStart && dest[lastNonWs].isWhitespace()) {
                lastNonWs -= 1
            }
            val openBlock = lastNonWs >= lineStart &&
                (dest[lastNonWs] == '{' || dest[lastNonWs] == '[' || dest[lastNonWs] == '(')
            if (indentEnd == lineStart && !openBlock) return null
            val indent = dest.subSequence(lineStart, indentEnd)
            return buildString(1 + indent.length + if (openBlock) 2 else 0) {
                append('\n')
                append(indent)
                if (openBlock) append("  ")
            }
        }
    }
}

private fun estimateLineCount(source: CharSequence): Int {
    var count = 1
    for (i in 0 until source.length) {
        if (source[i] == '\n') count += 1
    }
    return count
}

private fun findAllMatchOffsets(
    source: String,
    query: String,
    caseSensitive: Boolean
): IntArray {
    if (query.isEmpty() || source.length < query.length) return IntArray(0)
    val ignoreCase = !caseSensitive
    val result = IntArray(64)
    var size = 0
    var buf = result
    var index = source.indexOf(query, startIndex = 0, ignoreCase = ignoreCase)
    while (index >= 0 && size < MAX_SEARCH_MATCHES) {
        if (size == buf.size) {
            buf = buf.copyOf(buf.size * 2)
        }
        buf[size] = index
        size += 1
        index = source.indexOf(query, startIndex = index + query.length, ignoreCase = ignoreCase)
    }
    return if (size == buf.size) buf else buf.copyOf(size)
}

private fun findNearestMatchIndex(matches: IntArray, offset: Int): Int {
    var low = 0
    var high = matches.size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val value = matches[mid]
        when {
            value < offset -> low = mid + 1
            value > offset -> high = mid - 1
            else -> return mid
        }
    }
    return if (low < matches.size) low else 0
}
