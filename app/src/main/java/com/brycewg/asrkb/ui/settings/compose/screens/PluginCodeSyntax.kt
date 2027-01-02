// Classifies JavaScript source spans for the plugin editor without changing the source.
package com.brycewg.asrkb.ui.settings.compose.screens

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object PluginTokenKind {
    const val KEYWORD = 1
    const val LITERAL = 2
    const val STRING = 3
    const val COMMENT = 4
    const val PROPERTY = 5
    const val FUNCTION = 6
    const val HOST = 7
}

private const val TOKEN_START_MASK = 0x0FFFFFFFL
private const val TOKEN_LENGTH_MASK = 0x0FFFFFFFL
private const val TOKEN_LENGTH_SHIFT = 28
private const val TOKEN_KIND_SHIFT = 56

internal fun packPluginToken(startInLine: Int, length: Int, kind: Int): Long = (startInLine.toLong() and TOKEN_START_MASK) or
    ((length.toLong() and TOKEN_LENGTH_MASK) shl TOKEN_LENGTH_SHIFT) or
    ((kind.toLong() and 0xFFL) shl TOKEN_KIND_SHIFT)

internal fun unpackPluginTokenStart(packed: Long): Int = (packed and TOKEN_START_MASK).toInt()

internal fun unpackPluginTokenLength(packed: Long): Int = ((packed ushr TOKEN_LENGTH_SHIFT) and TOKEN_LENGTH_MASK).toInt()

internal fun unpackPluginTokenKind(packed: Long): Int = ((packed ushr TOKEN_KIND_SHIFT) and 0xFFL).toInt()

private val EMPTY_LONG_ARRAY = LongArray(0)

private enum class Scope { BLOCK, OBJECT, PAREN, CONTROL_PAREN, BRACKETS, TEMPLATE_EXPRESSION }

private enum class Position { STATEMENT, EXPRESSION, OBJECT_KEY, VALUE, MEMBER }

private data class LexState(
    val inBlockComment: Boolean,
    val templateText: Boolean,
    val position: Position,
    val hostChain: Boolean,
    val pendingControl: Boolean,
    val scopes: List<Scope>
)

private val INITIAL_LEX_STATE = LexState(
    inBlockComment = false,
    templateText = false,
    position = Position.STATEMENT,
    hostChain = false,
    pendingControl = false,
    scopes = emptyList()
)

internal class PluginSyntaxSnapshot(
    val textLength: Int,
    val lineStartOffsets: IntArray,
    val maxLineLength: Int,
    val lineTokens: Array<LongArray>,
    private val lineEndOffsets: IntArray = defaultLineEndOffsets(lineStartOffsets, textLength)
) {
    val lineCount: Int get() = lineStartOffsets.size

    fun lineForOffset(offset: Int): Int {
        val count = lineStartOffsets.size
        if (count == 0) return 0
        val clamped = offset.coerceIn(0, textLength.coerceAtLeast(0))
        var low = 0
        var high = count - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (lineStartOffsets[mid] <= clamped) low = mid else high = mid - 1
        }
        return low
    }

    fun lineStart(lineIndex: Int): Int {
        val count = lineStartOffsets.size
        if (count == 0) return 0
        return lineStartOffsets[lineIndex.coerceIn(0, count - 1)]
    }

    fun lineEnd(lineIndex: Int): Int {
        val count = lineStartOffsets.size
        if (count == 0) return 0
        val index = lineIndex.coerceIn(0, count - 1)
        return if (index < lineEndOffsets.size) lineEndOffsets[index] else lineStartOffsets[index]
    }
}

private fun defaultLineEndOffsets(lineStartOffsets: IntArray, textLength: Int): IntArray {
    val count = lineStartOffsets.size
    if (count == 0) return IntArray(0)
    return IntArray(count) { index ->
        val start = lineStartOffsets[index]
        val end = if (index + 1 < count) lineStartOffsets[index + 1] - 1 else textLength
        if (end > start) end else start
    }
}

private class IntArrayBuilder(initialCapacity: Int = 64) {
    private var data = IntArray(initialCapacity)
    private var size = 0

    val count: Int get() = size

    operator fun get(index: Int): Int = data[index]

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = value
    }

    fun toArray(): IntArray = data.copyOf(size)
}

private class LongArrayBuilder(initialCapacity: Int = 8) {
    private var data = LongArray(initialCapacity)
    private var size = 0

    fun clear() {
        size = 0
    }

    fun add(startInLine: Int, length: Int, kind: Int) {
        if (length <= 0) return
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = packPluginToken(startInLine, length, kind)
    }

    fun toArray(): LongArray {
        if (size == 0) return EMPTY_LONG_ARRAY
        return data.copyOf(size)
    }
}

private class LineScanner {
    private var source: CharSequence = ""
    private var lineStart = 0
    private var lineEnd = 0
    private var index = 0
    private var position = Position.STATEMENT
    private var hostChain = false
    private var pendingControl = false
    private var templateText = false
    private var inBlockComment = false
    private var unterminatedRegexEnd = 0
    private val scopes = ArrayDeque<Scope>()
    private val tokenBuffer = LongArrayBuilder()

    var outTokens: LongArray = EMPTY_LONG_ARRAY
        private set

    var outState: LexState = INITIAL_LEX_STATE
        private set

    fun scan(source: CharSequence, start: Int, end: Int, state: LexState) {
        this.source = source
        lineStart = start
        lineEnd = end
        index = start
        position = state.position
        hostChain = state.hostChain
        pendingControl = state.pendingControl
        templateText = state.templateText
        inBlockComment = state.inBlockComment
        unterminatedRegexEnd = start
        scopes.clear()
        for (scope in state.scopes) scopes.addLast(scope)
        tokenBuffer.clear()

        if (inBlockComment) scanBlockCommentContinuation()
        while (index < lineEnd) {
            val startIndex = index
            val char = source[index]
            val next = if (index + 1 < lineEnd) source[index + 1] else null
            when {
                templateText || char == '`' -> scanTemplate()
                char.isWhitespace() -> index += 1
                (char == '/' && next == '/') || (index == 0 && char == '#' && next == '!') -> {
                    index += 2
                    while (index < lineEnd && !source[index].isJsLineBreak()) index += 1
                    add(PluginTokenKind.COMMENT, startIndex, index)
                }

                char == '/' && next == '*' -> scanBlockComment(startIndex)
                char == '\'' || char == '"' -> {
                    scanString(char)
                    val key = position == Position.OBJECT_KEY && nextNonWhitespace() == ':'
                    add(if (key) PluginTokenKind.PROPERTY else PluginTokenKind.STRING, startIndex, index)
                    setPosition(Position.VALUE)
                }

                char.isJsDigit() || (char == '.' && next?.isJsDigit() == true) -> {
                    scanNumber()
                    add(PluginTokenKind.LITERAL, startIndex, index)
                    setPosition(Position.VALUE)
                }

                char.isJavaIdentifierStart() -> scanWord()
                char == '/' &&
                    position != Position.VALUE &&
                    position != Position.MEMBER &&
                    index >= unterminatedRegexEnd -> {
                    val regexEnd = regularExpressionEnd()
                    if (regexEnd == null) {
                        scanSymbol(char, next)
                    } else {
                        index = regexEnd
                        add(PluginTokenKind.STRING, startIndex, index)
                        setPosition(Position.VALUE)
                    }
                }

                else -> scanSymbol(char, next)
            }
        }
        outTokens = tokenBuffer.toArray()
        outState = LexState(
            inBlockComment = inBlockComment,
            templateText = templateText,
            position = position,
            hostChain = hostChain,
            pendingControl = pendingControl,
            scopes = if (scopes.isEmpty()) emptyList() else scopes.toList()
        )
    }

    private fun scanBlockCommentContinuation() {
        val start = index
        var cursor = start
        var close = -1
        while (cursor + 1 < lineEnd) {
            if (source[cursor] == '*' && source[cursor + 1] == '/') {
                close = cursor
                break
            }
            cursor += 1
        }
        if (close >= 0) {
            index = close + 2
            inBlockComment = false
            add(PluginTokenKind.COMMENT, start, index)
        } else {
            index = lineEnd
            add(PluginTokenKind.COMMENT, start, lineEnd)
        }
    }

    private fun scanBlockComment(start: Int) {
        var cursor = start + 2
        var close = -1
        while (cursor + 1 < lineEnd) {
            if (source[cursor] == '*' && source[cursor + 1] == '/') {
                close = cursor
                break
            }
            cursor += 1
        }
        if (close >= 0) {
            index = close + 2
            inBlockComment = false
            add(PluginTokenKind.COMMENT, start, index)
        } else {
            index = lineEnd
            inBlockComment = true
            add(PluginTokenKind.COMMENT, start, lineEnd)
        }
    }

    private fun scanString(quote: Char) {
        index += 1
        while (index < lineEnd) {
            val char = source[index]
            if (char.isJsLineBreak()) return
            index += 1
            if (char == quote) return
            if (char == '\\') skipEscape()
        }
    }

    private fun scanTemplate() {
        val start = index
        if (!templateText) index += 1
        templateText = false
        while (index < lineEnd) {
            val char = source[index]
            if (char == '$' && index + 1 < lineEnd && source[index + 1] == '{') {
                add(PluginTokenKind.STRING, start, index)
                val delimiter = index
                index += 2
                add(PluginTokenKind.LITERAL, delimiter, index)
                scopes.addLast(Scope.TEMPLATE_EXPRESSION)
                setPosition(Position.EXPRESSION)
                return
            }
            index += 1
            if (char == '`') {
                add(PluginTokenKind.STRING, start, index)
                setPosition(Position.VALUE)
                return
            }
            if (char == '\\') skipEscape()
        }
        add(PluginTokenKind.STRING, start, index)
        templateText = true
        setPosition(Position.VALUE)
    }

    private fun skipEscape() {
        if (index >= lineEnd) return
        if (source[index] == '\r' && index + 1 < lineEnd && source[index + 1] == '\n') index += 1
        index += 1
    }

    private fun scanWord() {
        val start = index
        do {
            index += 1
        } while (index < lineEnd && source[index].isJavaIdentifierPart())

        val length = index - start
        val member = position == Position.MEMBER
        val following = nextNonWhitespace()
        val objectKey = position == Position.OBJECT_KEY && following == ':'
        val host = if (member) hostChain else !objectKey && wordEquals(source, start, length, "host")
        val keyword = !member && !objectKey && isJsKeyword(source, start, length)
        val kind = when {
            host -> PluginTokenKind.HOST
            objectKey -> PluginTokenKind.PROPERTY
            keyword -> PluginTokenKind.KEYWORD
            !member && isJsLiteral(source, start, length) -> PluginTokenKind.LITERAL
            following == '(' -> PluginTokenKind.FUNCTION
            member -> PluginTokenKind.PROPERTY
            else -> 0
        }
        if (kind != 0) add(kind, start, index)

        setPosition(
            when {
                keyword && isStatementKeyword(source, start, length) -> Position.STATEMENT
                keyword && isExpressionKeyword(source, start, length) -> Position.EXPRESSION
                else -> Position.VALUE
            }
        )
        hostChain = host
        pendingControl = keyword && isControlKeyword(source, start, length)
    }

    private fun scanSymbol(char: Char, next: Char?) {
        index += 1
        val previousPosition = position
        val previousHostChain = hostChain
        val control = pendingControl
        setPosition(Position.EXPRESSION)
        when (char) {
            '(' -> scopes.addLast(if (control) Scope.CONTROL_PAREN else Scope.PAREN)
            ')' -> position = when (scopes.lastOrNull()) {
                Scope.CONTROL_PAREN -> {
                    scopes.removeLast()
                    Position.STATEMENT
                }

                Scope.PAREN -> {
                    scopes.removeLast()
                    Position.VALUE
                }

                else -> Position.VALUE
            }

            '[' -> scopes.addLast(Scope.BRACKETS)
            ']' -> {
                if (scopes.lastOrNull() == Scope.BRACKETS) scopes.removeLast()
                position = Position.VALUE
            }

            '{' -> {
                val isObject = previousPosition == Position.EXPRESSION
                scopes.addLast(if (isObject) Scope.OBJECT else Scope.BLOCK)
                position = if (isObject) Position.OBJECT_KEY else Position.STATEMENT
            }

            '}' -> {
                when (scopes.lastOrNull()) {
                    Scope.TEMPLATE_EXPRESSION -> {
                        scopes.removeLast()
                        templateText = true
                        add(PluginTokenKind.LITERAL, index - 1, index)
                    }

                    Scope.BLOCK, Scope.OBJECT -> scopes.removeLast()
                    else -> Unit
                }
                position = Position.VALUE
            }

            ',' -> if (scopes.lastOrNull() == Scope.OBJECT) position = Position.OBJECT_KEY
            ';' -> position = Position.STATEMENT
            '.' -> if (index + 1 < lineEnd && source[index] == '.' && source[index + 1] == '.') {
                index += 2
            } else {
                position = Position.MEMBER
                hostChain = previousHostChain
            }

            '?' -> if (next == '.' && (if (index + 1 < lineEnd) source[index + 1] else null)?.isJsDigit() != true) {
                index += 1
                position = Position.MEMBER
                hostChain = previousHostChain
            }

            '=' -> if (next == '>') {
                index += 1
                position = Position.STATEMENT
            }

            '+', '-' -> if (next == char) {
                index += 1
                position = previousPosition
            }
        }
    }

    private fun scanNumber() {
        if (source[index] == '0') {
            val next = if (index + 1 < lineEnd) source[index + 1] else null
            val radix = when (next?.lowercaseChar()) {
                'x' -> 16
                'o' -> 8
                'b' -> 2
                else -> 10
            }
            if (radix != 10) {
                val digitsStart = index + 2
                val firstDigit = if (digitsStart < lineEnd) source[digitsStart] else null
                if (firstDigit?.digitToIntOrNull(radix) != null) {
                    index = digitsEnd(digitsStart, radix)
                    if (index < lineEnd && source[index] == 'n') index += 1
                    return
                }
            }
        }

        index = digitsEnd(index, 10)
        val fraction = index < lineEnd && source[index] == '.'
        if (fraction) index = digitsEnd(index + 1, 10)
        val exponent = index < lineEnd && source[index].lowercaseChar() == 'e'
        if (exponent) {
            var digitsStart = index + 1
            val sign = if (digitsStart < lineEnd) source[digitsStart] else null
            if (sign == '+' || sign == '-') digitsStart += 1
            val firstExpDigit = if (digitsStart < lineEnd) source[digitsStart] else null
            if (firstExpDigit?.isJsDigit() == true) {
                index = digitsEnd(digitsStart, 10)
            }
        }
        if (!fraction && !exponent && index < lineEnd && source[index] == 'n') index += 1
    }

    private fun digitsEnd(start: Int, radix: Int): Int {
        var end = start
        while (end < lineEnd) {
            val char = source[end]
            if (char != '_' && char.digitToIntOrNull(radix) == null) break
            end += 1
        }
        return end
    }

    // A slash can introduce a regex in expression position. An open regex never consumes another line.
    private fun regularExpressionEnd(): Int? {
        var end = index + 1
        var inClass = false
        while (end < lineEnd && !source[end].isJsLineBreak()) {
            when (source[end]) {
                '\\' -> {
                    val next = if (end + 1 < lineEnd) source[end + 1] else null
                    if (next?.isJsLineBreak() != false) break
                    end += 1
                }

                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) {
                    end += 1
                    while (end < lineEnd && source[end].isJavaIdentifierPart()) end += 1
                    return end
                }
            }
            end += 1
        }
        // Avoid rescanning the same unfinished regex through every later slash on the line.
        unterminatedRegexEnd = end
        return null
    }

    private fun nextNonWhitespace(): Char? {
        var next = index
        while (next < lineEnd && source[next].isWhitespace()) next += 1
        return if (next < lineEnd) source[next] else null
    }

    private fun setPosition(value: Position) {
        position = value
        hostChain = false
        pendingControl = false
    }

    private fun add(kind: Int, start: Int, end: Int) {
        if (start < end) tokenBuffer.add(start - lineStart, end - start, kind)
    }
}

internal class PluginIncrementalSyntaxEngine {
    private val scanner = LineScanner()
    private var snapshot: PluginSyntaxSnapshot? = null
    private var lineEndStates: Array<LexState> = emptyArray()
    private var lineContentEnds: IntArray = IntArray(0)

    suspend fun resetAndScan(source: CharSequence): PluginSyntaxSnapshot {
        val startsBuilder = IntArrayBuilder()
        val endsBuilder = IntArrayBuilder()
        var lineStart = 0
        val length = source.length
        for (i in 0 until length) {
            if (source[i] == '\n') {
                var contentEnd = i
                if (contentEnd > lineStart && source[contentEnd - 1] == '\r') contentEnd -= 1
                startsBuilder.add(lineStart)
                endsBuilder.add(contentEnd)
                lineStart = i + 1
            }
        }
        var lastContentEnd = length
        if (lastContentEnd > lineStart && source[lastContentEnd - 1] == '\r') lastContentEnd -= 1
        startsBuilder.add(lineStart)
        endsBuilder.add(lastContentEnd)
        val lineStarts = startsBuilder.toArray()
        val lineEnds = endsBuilder.toArray()
        val lineCount = lineStarts.size
        val tokens = Array(lineCount) { EMPTY_LONG_ARRAY }
        val states = Array(lineCount) { INITIAL_LEX_STATE }
        var state = INITIAL_LEX_STATE
        var maxLineLength = 0
        for (lineIndex in 0 until lineCount) {
            if ((lineIndex and 63) == 0) currentCoroutineContext().ensureActive()
            val start = lineStarts[lineIndex]
            val end = lineEnds[lineIndex]
            val lineLength = end - start
            if (lineLength > maxLineLength) maxLineLength = lineLength
            scanner.scan(source, start, end, state)
            tokens[lineIndex] = scanner.outTokens
            state = scanner.outState
            states[lineIndex] = state
        }
        val result = PluginSyntaxSnapshot(length, lineStarts, maxLineLength, tokens, lineEnds)
        snapshot = result
        lineEndStates = states
        lineContentEnds = lineEnds
        return result
    }

    suspend fun applyEdit(
        source: CharSequence,
        editStart: Int,
        removedLength: Int,
        insertedLength: Int
    ): PluginSyntaxSnapshot {
        val oldSnapshot = snapshot ?: return resetAndScan(source)
        val oldLength = oldSnapshot.textLength
        if (editStart < 0 ||
            removedLength < 0 ||
            insertedLength < 0 ||
            editStart > oldLength ||
            removedLength > oldLength - editStart ||
            oldLength - removedLength + insertedLength != source.length ||
            lineEndStates.size != oldSnapshot.lineCount ||
            lineContentEnds.size != oldSnapshot.lineCount
        ) {
            return resetAndScan(source)
        }

        val oldStarts = oldSnapshot.lineStartOffsets
        val oldEnds = lineContentEnds
        val oldTokens = oldSnapshot.lineTokens
        val oldStates = lineEndStates
        val oldLineCount = oldSnapshot.lineCount
        val editStartLine = oldSnapshot.lineForOffset(editStart)
        val editEndLine = oldSnapshot.lineForOffset(editStart + removedLength)
        val oldLineStart = oldStarts[editStartLine]
        val oldLineAfterEnd = if (editEndLine + 1 < oldLineCount) oldStarts[editEndLine + 1] else oldLength
        val delta = insertedLength - removedLength
        val newRegionEnd = oldLineAfterEnd + delta
        val hasFollowingOldLine = editEndLine + 1 < oldLineCount

        val affectedStarts = IntArrayBuilder(8)
        val affectedEnds = IntArrayBuilder(8)
        var currentStart = oldLineStart
        var cursor = oldLineStart
        while (cursor < newRegionEnd) {
            if (source[cursor] == '\n') {
                var contentEnd = cursor
                if (contentEnd > currentStart && source[contentEnd - 1] == '\r') contentEnd -= 1
                affectedStarts.add(currentStart)
                affectedEnds.add(contentEnd)
                currentStart = cursor + 1
            }
            cursor += 1
        }
        if (!hasFollowingOldLine) {
            var contentEnd = newRegionEnd
            if (contentEnd > currentStart && source[contentEnd - 1] == '\r') contentEnd -= 1
            affectedStarts.add(currentStart)
            affectedEnds.add(contentEnd)
        }

        val affectedCount = affectedStarts.count
        val newSuffixStart = editStartLine + affectedCount
        val suffixCount = oldLineCount - (editEndLine + 1)
        val newLineCount = newSuffixStart + suffixCount
        val newStarts = IntArray(newLineCount)
        val newEnds = IntArray(newLineCount)
        val newTokens = Array(newLineCount) { EMPTY_LONG_ARRAY }
        val newStates = Array(newLineCount) { INITIAL_LEX_STATE }
        for (i in 0 until editStartLine) {
            newStarts[i] = oldStarts[i]
            newEnds[i] = oldEnds[i]
            newTokens[i] = oldTokens[i]
            newStates[i] = oldStates[i]
        }
        for (k in 0 until affectedCount) {
            val lineIndex = editStartLine + k
            newStarts[lineIndex] = affectedStarts[k]
            newEnds[lineIndex] = affectedEnds[k]
        }
        val oldSuffixStart = editEndLine + 1
        for (k in 0 until suffixCount) {
            val newIndex = newSuffixStart + k
            val oldIndex = oldSuffixStart + k
            newStarts[newIndex] = oldStarts[oldIndex] + delta
            newEnds[newIndex] = oldEnds[oldIndex] + delta
        }

        var state = if (editStartLine == 0) INITIAL_LEX_STATE else oldStates[editStartLine - 1]
        var scannedLines = 0
        for (k in 0 until affectedCount) {
            if ((scannedLines++ and 63) == 0) currentCoroutineContext().ensureActive()
            val lineIndex = editStartLine + k
            scanner.scan(source, newStarts[lineIndex], newEnds[lineIndex], state)
            newTokens[lineIndex] = scanner.outTokens
            state = scanner.outState
            newStates[lineIndex] = state
        }

        var reuseOldIndex = -1
        var reuseNewIndex = newSuffixStart
        if (suffixCount > 0 && state == oldStates[editEndLine]) {
            reuseOldIndex = oldSuffixStart
            reuseNewIndex = newSuffixStart
        } else if (suffixCount > 0) {
            var oldIndex = oldSuffixStart
            var newIndex = newSuffixStart
            while (oldIndex < oldLineCount) {
                if ((scannedLines++ and 63) == 0) currentCoroutineContext().ensureActive()
                scanner.scan(source, newStarts[newIndex], newEnds[newIndex], state)
                newTokens[newIndex] = scanner.outTokens
                state = scanner.outState
                newStates[newIndex] = state
                if (state == oldStates[oldIndex]) {
                    reuseOldIndex = oldIndex + 1
                    reuseNewIndex = newIndex + 1
                    break
                }
                oldIndex += 1
                newIndex += 1
            }
        }
        if (reuseOldIndex >= 0) {
            for (oldIndex in reuseOldIndex until oldLineCount) {
                val newIndex = reuseNewIndex + (oldIndex - reuseOldIndex)
                newTokens[newIndex] = oldTokens[oldIndex]
                newStates[newIndex] = oldStates[oldIndex]
            }
        }

        var maxLineLength = 0
        for (i in 0 until newLineCount) {
            val lineLength = newEnds[i] - newStarts[i]
            if (lineLength > maxLineLength) maxLineLength = lineLength
        }
        val result = PluginSyntaxSnapshot(source.length, newStarts, maxLineLength, newTokens, newEnds)
        snapshot = result
        lineEndStates = newStates
        lineContentEnds = newEnds
        return result
    }
}

private fun wordEquals(source: CharSequence, start: Int, length: Int, target: String): Boolean {
    if (length != target.length) return false
    for (i in 0 until length) {
        if (source[start + i] != target[i]) return false
    }
    return true
}

private fun isJsKeyword(source: CharSequence, start: Int, length: Int): Boolean = when (length) {
    2 -> wordEquals(source, start, length, "as") ||
        wordEquals(source, start, length, "do") ||
        wordEquals(source, start, length, "if") ||
        wordEquals(source, start, length, "in") ||
        wordEquals(source, start, length, "of")

    3 -> wordEquals(source, start, length, "for") ||
        wordEquals(source, start, length, "let") ||
        wordEquals(source, start, length, "new") ||
        wordEquals(source, start, length, "try") ||
        wordEquals(source, start, length, "var")

    4 -> wordEquals(source, start, length, "case") ||
        wordEquals(source, start, length, "else") ||
        wordEquals(source, start, length, "from") ||
        wordEquals(source, start, length, "this") ||
        wordEquals(source, start, length, "void") ||
        wordEquals(source, start, length, "with")

    5 -> wordEquals(source, start, length, "async") ||
        wordEquals(source, start, length, "await") ||
        wordEquals(source, start, length, "break") ||
        wordEquals(source, start, length, "catch") ||
        wordEquals(source, start, length, "class") ||
        wordEquals(source, start, length, "const") ||
        wordEquals(source, start, length, "super") ||
        wordEquals(source, start, length, "throw") ||
        wordEquals(source, start, length, "while") ||
        wordEquals(source, start, length, "yield")

    6 -> wordEquals(source, start, length, "delete") ||
        wordEquals(source, start, length, "export") ||
        wordEquals(source, start, length, "import") ||
        wordEquals(source, start, length, "return") ||
        wordEquals(source, start, length, "switch") ||
        wordEquals(source, start, length, "typeof")

    7 -> wordEquals(source, start, length, "default") ||
        wordEquals(source, start, length, "extends") ||
        wordEquals(source, start, length, "finally")

    8 -> wordEquals(source, start, length, "continue") ||
        wordEquals(source, start, length, "debugger") ||
        wordEquals(source, start, length, "function")

    10 -> wordEquals(source, start, length, "instanceof")
    else -> false
}

private fun isJsLiteral(source: CharSequence, start: Int, length: Int): Boolean = when (length) {
    3 -> wordEquals(source, start, length, "NaN")
    4 -> wordEquals(source, start, length, "true") || wordEquals(source, start, length, "null")
    5 -> wordEquals(source, start, length, "false")
    8 -> wordEquals(source, start, length, "Infinity")
    9 -> wordEquals(source, start, length, "undefined")
    else -> false
}

private fun isControlKeyword(source: CharSequence, start: Int, length: Int): Boolean = when (length) {
    2 -> wordEquals(source, start, length, "if")
    3 -> wordEquals(source, start, length, "for")
    4 -> wordEquals(source, start, length, "with")
    5 -> wordEquals(source, start, length, "catch") || wordEquals(source, start, length, "while")
    6 -> wordEquals(source, start, length, "switch")
    else -> false
}

private fun isStatementKeyword(source: CharSequence, start: Int, length: Int): Boolean = when (length) {
    2 -> wordEquals(source, start, length, "do")
    3 -> wordEquals(source, start, length, "try")
    4 -> wordEquals(source, start, length, "else")
    7 -> wordEquals(source, start, length, "finally")
    else -> false
}

private fun isExpressionKeyword(source: CharSequence, start: Int, length: Int): Boolean = when (length) {
    2 -> wordEquals(source, start, length, "in") || wordEquals(source, start, length, "of")
    3 -> wordEquals(source, start, length, "new")
    4 -> wordEquals(source, start, length, "case") || wordEquals(source, start, length, "void")
    5 -> wordEquals(source, start, length, "await") ||
        wordEquals(source, start, length, "throw") ||
        wordEquals(source, start, length, "yield")

    6 -> wordEquals(source, start, length, "delete") ||
        wordEquals(source, start, length, "return") ||
        wordEquals(source, start, length, "typeof")

    7 -> wordEquals(source, start, length, "default")
    10 -> wordEquals(source, start, length, "instanceof")
    else -> false
}

private fun Char.isJsDigit(): Boolean = this in '0'..'9'

private fun Char.isJsLineBreak(): Boolean = this == '\r' || this == '\n' || this == '\u2028' || this == '\u2029'
