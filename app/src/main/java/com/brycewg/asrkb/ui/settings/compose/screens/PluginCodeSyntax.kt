// Classifies JavaScript source spans for the plugin editor without changing the source.
package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val jsKeywords = setOf(
    "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
    "default", "delete", "do", "else", "export", "extends", "finally", "for", "from", "function",
    "if", "import", "in", "instanceof", "let", "new", "of", "return", "super", "switch", "this",
    "throw", "try", "typeof", "var", "void", "while", "with", "yield"
)
private val jsLiterals = setOf("false", "true", "null", "undefined", "NaN", "Infinity")
private val controlKeywords = setOf("catch", "for", "if", "switch", "while", "with")
private val statementKeywords = setOf("do", "else", "finally", "try")
private val expressionKeywords = setOf(
    "await", "case", "default", "delete", "in", "instanceof", "new", "of", "return", "throw", "typeof", "void", "yield"
)

internal data class PluginSyntaxStyles(
    val keyword: SpanStyle,
    val literal: SpanStyle,
    val string: SpanStyle,
    val comment: SpanStyle,
    val property: SpanStyle,
    val function: SpanStyle,
    val host: SpanStyle
)

internal suspend fun highlightPluginCode(
    source: String,
    styles: PluginSyntaxStyles
): List<AnnotatedString.Range<SpanStyle>> = JavaScriptHighlighter(source, styles, currentCoroutineContext()).scan()

private class JavaScriptHighlighter(
    private val source: String,
    private val styles: PluginSyntaxStyles,
    private val context: CoroutineContext
) {
    private enum class Scope { BLOCK, OBJECT, PAREN, CONTROL_PAREN, BRACKETS, TEMPLATE_EXPRESSION }

    private enum class Position { STATEMENT, EXPRESSION, OBJECT_KEY, VALUE, MEMBER }

    private val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
    private val scopes = ArrayDeque<Scope>()
    private var index = 0
    private var position = Position.STATEMENT
    private var hostChain = false
    private var pendingControl = false
    private var templateText = false
    private var unterminatedRegexEnd = 0

    fun scan(): List<AnnotatedString.Range<SpanStyle>> {
        while (index < source.length) {
            context.ensureActive()
            val start = index
            val char = source[index]
            val next = source.getOrNull(index + 1)
            when {
                templateText || char == '`' -> scanTemplate()
                char.isWhitespace() -> index += 1
                (char == '/' && next == '/') || (index == 0 && char == '#' && next == '!') -> {
                    index += 2
                    while (index < source.length && !source[index].isJsLineBreak()) index += 1
                    add(styles.comment, start)
                }

                char == '/' && next == '*' -> {
                    val end = source.indexOf("*/", index + 2)
                    index = if (end < 0) source.length else end + 2
                    add(styles.comment, start)
                }

                char == '\'' || char == '"' -> {
                    scanString(char)
                    val key = position == Position.OBJECT_KEY && nextNonWhitespace() == ':'
                    add(if (key) styles.property else styles.string, start)
                    setPosition(Position.VALUE)
                }

                char.isJsDigit() || (char == '.' && next?.isJsDigit() == true) -> {
                    scanNumber()
                    add(styles.literal, start)
                    setPosition(Position.VALUE)
                }

                char.isJavaIdentifierStart() -> scanWord()
                char == '/' &&
                    position != Position.VALUE &&
                    position != Position.MEMBER &&
                    index >= unterminatedRegexEnd -> {
                    val end = regularExpressionEnd()
                    if (end == null) {
                        scanSymbol(char, next)
                    } else {
                        index = end
                        add(styles.string, start)
                        setPosition(Position.VALUE)
                    }
                }

                else -> scanSymbol(char, next)
            }
        }
        return spans
    }

    private fun scanWord() {
        val start = index
        do {
            index += 1
        } while (index < source.length && source[index].isJavaIdentifierPart())

        val word = source.substring(start, index)
        val member = position == Position.MEMBER
        val following = nextNonWhitespace()
        val objectKey = position == Position.OBJECT_KEY && following == ':'
        val host = if (member) hostChain else !objectKey && word == "host"
        val keyword = !member && !objectKey && word in jsKeywords
        val style = when {
            host -> styles.host
            objectKey -> styles.property
            keyword -> styles.keyword
            !member && word in jsLiterals -> styles.literal
            following == '(' -> styles.function
            member -> styles.property
            else -> null
        }
        if (style != null) add(style, start)

        setPosition(
            when {
                keyword && word in statementKeywords -> Position.STATEMENT
                keyword && word in expressionKeywords -> Position.EXPRESSION
                else -> Position.VALUE
            }
        )
        hostChain = host
        pendingControl = keyword && word in controlKeywords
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
                        add(styles.literal, index - 1)
                    }

                    Scope.BLOCK, Scope.OBJECT -> scopes.removeLast()
                    else -> Unit
                }
                position = Position.VALUE
            }

            ',' -> if (scopes.lastOrNull() == Scope.OBJECT) position = Position.OBJECT_KEY
            ';' -> position = Position.STATEMENT
            '.' -> if (source.startsWith("..", index)) {
                index += 2
            } else {
                position = Position.MEMBER
                hostChain = previousHostChain
            }

            '?' -> if (next == '.' && source.getOrNull(index + 1)?.isJsDigit() != true) {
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

    private fun scanString(quote: Char) {
        index += 1
        while (index < source.length) {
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
        while (index < source.length) {
            val char = source[index]
            if (char == '$' && source.getOrNull(index + 1) == '{') {
                add(styles.string, start)
                val delimiter = index
                index += 2
                add(styles.literal, delimiter)
                scopes.addLast(Scope.TEMPLATE_EXPRESSION)
                setPosition(Position.EXPRESSION)
                return
            }
            index += 1
            if (char == '`') break
            if (char == '\\') skipEscape()
        }
        add(styles.string, start)
        setPosition(Position.VALUE)
    }

    private fun skipEscape() {
        if (index == source.length) return
        if (source[index] == '\r' && source.getOrNull(index + 1) == '\n') index += 1
        index += 1
    }

    private fun scanNumber() {
        if (source[index] == '0') {
            val radix = when (source.getOrNull(index + 1)?.lowercaseChar()) {
                'x' -> 16
                'o' -> 8
                'b' -> 2
                else -> 10
            }
            if (radix != 10) {
                val digitsStart = index + 2
                if (source.getOrNull(digitsStart)?.digitToIntOrNull(radix) != null) {
                    index = digitsEnd(digitsStart, radix)
                    if (source.getOrNull(index) == 'n') index += 1
                    return
                }
            }
        }

        index = digitsEnd(index, radix = 10)
        val fraction = source.getOrNull(index) == '.'
        if (fraction) index = digitsEnd(index + 1, radix = 10)
        val exponent = source.getOrNull(index)?.lowercaseChar() == 'e'
        if (exponent) {
            var digitsStart = index + 1
            val sign = source.getOrNull(digitsStart)
            if (sign == '+' || sign == '-') digitsStart += 1
            if (source.getOrNull(digitsStart)?.isJsDigit() == true) {
                index = digitsEnd(digitsStart, radix = 10)
            }
        }
        if (!fraction && !exponent && source.getOrNull(index) == 'n') index += 1
    }

    private fun digitsEnd(start: Int, radix: Int): Int {
        var end = start
        while (end < source.length) {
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
        while (end < source.length && !source[end].isJsLineBreak()) {
            when (source[end]) {
                '\\' -> {
                    if (source.getOrNull(end + 1)?.isJsLineBreak() != false) break
                    end += 1
                }

                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) {
                    end += 1
                    while (source.getOrNull(end)?.isJavaIdentifierPart() == true) end += 1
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
        while (next < source.length && source[next].isWhitespace()) next += 1
        return source.getOrNull(next)
    }

    private fun setPosition(value: Position) {
        position = value
        hostChain = false
        pendingControl = false
    }

    private fun add(style: SpanStyle, start: Int) {
        if (start < index) spans += AnnotatedString.Range(style, start, index)
    }
}

private fun Char.isJsDigit(): Boolean = this in '0'..'9'

private fun Char.isJsLineBreak(): Boolean = this == '\r' || this == '\n' || this == '\u2028' || this == '\u2029'
