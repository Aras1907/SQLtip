package com.sqltip.app.engine.dax

import com.sqltip.app.engine.Code

enum class DaxKind { WORD, TABLE, BRACKET, STRING, NUMBER, OP, COMMENT, SPACE }

/** [value] is the name or text without its quotes. */
data class DaxToken(val kind: DaxKind, val text: String, val value: String, val start: Int, val unclosed: Boolean = false)

object DaxLexer {
    private val operators = listOf("==", "<>", "<=", ">=", "&&", "||", ":=", "!=", "=", "<", ">", "+", "-", "*", "/", "^", "&", "(", ")", ",", "{", "}", ";", ".", ":", "%", "!", "|")
    private val number = Regex("[0-9]*(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    /** Splits text into tokens, spaces and comments included. Never throws: an unclosed quote runs to the end. */
    fun tokens(source: String): List<DaxToken> {
        val out = mutableListOf<DaxToken>()
        var i = 0
        fun push(kind: DaxKind, end: Int, value: String? = null) {
            val text = source.substring(i, end)
            out.add(DaxToken(kind, text, value ?: text, i))
            i = end
        }
        fun quoted(kind: DaxKind, close: Char) {
            var j = i + 1
            val value = StringBuilder()
            while (j < source.length) {
                if (source[j] == close) {
                    if (source.getOrNull(j + 1) != close) return push(kind, j + 1, value.toString())
                    j++
                }
                value.append(source[j++])
            }
            out.add(DaxToken(kind, source.substring(i), value.toString(), i, unclosed = true))
            i = source.length
        }
        while (i < source.length) {
            val c = source[i]
            when {
                c.isWhitespace() -> {
                    var j = i + 1
                    while (j < source.length && source[j].isWhitespace()) j++
                    push(DaxKind.SPACE, j)
                }
                source.startsWith("//", i) || source.startsWith("--", i) -> {
                    val end = source.indexOf('\n', i)
                    push(DaxKind.COMMENT, if (end < 0) source.length else end)
                }
                source.startsWith("/*", i) -> {
                    val end = source.indexOf("*/", i + 2)
                    push(DaxKind.COMMENT, if (end < 0) source.length else end + 2)
                }
                c == '"' -> quoted(DaxKind.STRING, '"')
                c == '\'' -> quoted(DaxKind.TABLE, '\'')
                c == '[' -> quoted(DaxKind.BRACKET, ']')
                c in '0'..'9' || (c == '.' && source.getOrNull(i + 1)?.let { it in '0'..'9' } == true) ->
                    push(DaxKind.NUMBER, i + number.matchAt(source, i)!!.value.length)
                c.isLetter() || c == '_' -> {
                    var j = i + 1
                    while (j < source.length && (source[j].isLetterOrDigit() || source[j] == '_' || source[j] == '.')) j++
                    push(DaxKind.WORD, j)
                }
                else -> push(DaxKind.OP, i + (operators.firstOrNull { source.startsWith(it, i) }?.length ?: 1))
            }
        }
        return out
    }

    /** The tokens that matter, with unclosed quotes reported. */
    fun significant(source: String): List<DaxToken> {
        val tokens = tokens(source).filter { it.kind != DaxKind.SPACE && it.kind != DaxKind.COMMENT }
        for (t in tokens) {
            if (t.unclosed) {
                val close = when (t.kind) {
                    DaxKind.STRING -> "\""
                    DaxKind.TABLE -> "'"
                    else -> "]"
                }
                throw DaxError(Code.SYNTAX_ERROR, "A closing $close is missing.")
            }
        }
        return tokens
    }
}
