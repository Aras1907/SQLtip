package com.sqltip.app.engine

enum class TokenKind { KEYWORD, WORD, STRING, NUMBER, COMMENT, SYMBOL, QUOTED, SPACE }

data class Token(val kind: TokenKind, val text: String, val start: Int)

/** A small SQL tokenizer used for statement splitting, highlighting and feedback. */
object Sql {
    val keywords: Set<String> = (
        "select from where group by having order limit offset as distinct all and or not in like between is null " +
            "join inner left right full outer cross on using union intersect except exists case when then else end " +
            "insert into values update set delete create table index view drop alter add column primary key foreign " +
            "references unique check default constraint begin commit rollback savepoint release transaction conflict " +
            "do nothing returning with recursive over partition rows range preceding following current row unbounded " +
            "asc desc nulls first last explain query plan pragma if replace window filter cast glob escape collate"
        ).split(" ").toSet()

    fun tokenize(sql: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val n = sql.length
        fun add(kind: TokenKind, end: Int) {
            out.add(Token(kind, sql.substring(i, end), i))
            i = end
        }
        while (i < n) {
            val c = sql[i]
            when {
                c.isWhitespace() -> {
                    var e = i + 1
                    while (e < n && sql[e].isWhitespace()) e++
                    add(TokenKind.SPACE, e)
                }
                sql.startsWith("--", i) -> {
                    val e = sql.indexOf('\n', i)
                    add(TokenKind.COMMENT, if (e < 0) n else e)
                }
                sql.startsWith("/*", i) -> {
                    val e = sql.indexOf("*/", i + 2)
                    add(TokenKind.COMMENT, if (e < 0) n else e + 2)
                }
                c == '\'' || c == '"' || c == '`' || c == '[' -> {
                    val close = if (c == '[') ']' else c
                    var e = i + 1
                    while (e < n) {
                        if (sql[e] == close) {
                            if (close != ']' && e + 1 < n && sql[e + 1] == close) e += 2 else break
                        } else e++
                    }
                    add(if (c == '\'') TokenKind.STRING else TokenKind.QUOTED, minOf(e + 1, n))
                }
                c.isDigit() -> {
                    var e = i + 1
                    while (e < n && (sql[e].isLetterOrDigit() || sql[e] == '.')) e++
                    add(TokenKind.NUMBER, e)
                }
                c.isLetter() || c == '_' -> {
                    var e = i + 1
                    while (e < n && (sql[e].isLetterOrDigit() || sql[e] == '_')) e++
                    add(if (sql.substring(i, e).lowercase() in keywords) TokenKind.KEYWORD else TokenKind.WORD, e)
                }
                else -> add(TokenKind.SYMBOL, i + 1)
            }
        }
        return out
    }

    /** Splits a script into statements, dropping empty and comment-only ones. */
    fun split(sql: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var words = ArrayList<String>()
        var depth = 0 // BEGIN/CASE ... END nesting inside CREATE TRIGGER
        var hasCode = false
        fun flush() {
            if (hasCode) result.add(current.toString().trim())
            current.clear()
            words = ArrayList()
            depth = 0
            hasCode = false
        }
        for (t in tokenize(sql)) {
            if (t.kind == TokenKind.SYMBOL && t.text == ";" && depth == 0) {
                flush()
                continue
            }
            current.append(t.text)
            if (t.kind == TokenKind.SPACE || t.kind == TokenKind.COMMENT) continue
            hasCode = true
            if (t.kind == TokenKind.KEYWORD || t.kind == TokenKind.WORD) {
                val w = t.text.lowercase()
                words.add(w)
                val trigger = words.firstOrNull() == "create" && "trigger" in words.take(3)
                if (trigger && (w == "begin" || w == "case")) depth++
                if (trigger && w == "end") depth--
            }
        }
        flush()
        return result
    }

    /** Lower-cased code with comments removed and string literals blanked, for pattern checks. */
    fun codeOnly(sql: String): String = tokenize(sql).joinToString("") {
        when (it.kind) {
            TokenKind.COMMENT, TokenKind.SPACE -> " "
            TokenKind.STRING -> "''"
            else -> it.text.lowercase()
        }
    }.replace(Regex("\\s+"), " ").trim()

    fun firstWord(statement: String): String =
        tokenize(statement).firstOrNull { it.kind == TokenKind.KEYWORD || it.kind == TokenKind.WORD }?.text?.lowercase() ?: ""
}
