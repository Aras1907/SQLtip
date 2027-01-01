package com.sqltip.app.engine

/**
 * Explains a wrong answer to an ordered task whose only fault is the order, or the rows that LIMIT and
 * OFFSET keep. It reads the outermost ORDER BY of both queries and says nothing when it is unsure.
 * It only words the message: the verdict is decided before.
 */
object Ordering {
    private class Word(val token: Token, val depth: Int) {
        val text = token.text.lowercase()
    }

    /** [column] is the place in the result, or -1 for a column that is not selected, then named [name]. */
    private data class Key(val column: Int, val name: String, val descending: Boolean)

    private fun words(sql: String): List<Word> {
        var depth = 0
        return Sql.tokenize(sql).filter { it.kind != TokenKind.SPACE && it.kind != TokenKind.COMMENT }.map {
            if (it.text == ")") depth--
            val word = Word(it, depth)
            if (it.text == "(") depth++
            word
        }
    }

    private fun top(words: List<Word>, text: String) = words.indexOfLast { it.depth == 0 && it.text == text }

    /** The query without its ORDER BY, LIMIT and OFFSET: every row it could have shown. */
    fun unlimited(sql: String): String? {
        val statement = Sql.split(sql).singleOrNull() ?: return null
        val words = words(statement)
        val cut = listOf(top(words, "order"), top(words, "limit")).filter { it >= 0 }.minOrNull() ?: return statement
        return statement.substring(0, words[cut].token.start)
    }

    fun limits(sql: String) = top(words(sql), "limit") >= 0

    /** Splits at the commas that are not inside parentheses. */
    private fun list(words: List<Word>): List<List<Word>> {
        val parts = mutableListOf(mutableListOf<Word>())
        for (w in words) if (w.depth == 0 && w.text == ",") parts.add(mutableListOf()) else parts.last().add(w)
        return parts
    }

    private fun isName(t: Token) = t.kind == TokenKind.WORD || t.kind == TokenKind.QUOTED

    private fun bare(t: Token) = if (t.kind == TokenKind.QUOTED) t.text.drop(1).dropLast(1).lowercase() else t.text.lowercase()

    /** The column an expression names, such as price or p."price", or null if it is something else. */
    private fun columnName(e: List<Word>): String? = when {
        e.size == 1 && isName(e[0].token) -> bare(e[0].token)
        e.size == 3 && e[1].text == "." && isName(e[0].token) && isName(e[2].token) -> bare(e[2].token)
        else -> null
    }

    private fun joined(e: List<Word>) = e.joinToString(" ") { it.text }

    /** The expressions of the outermost SELECT without their aliases, or null if `*` hides the places. */
    private fun selected(words: List<Word>): List<List<Word>>? {
        val select = words.indexOfFirst { it.depth == 0 && it.text == "select" }
        if (select < 0) return null
        var rest = words.drop(select + 1)
        if (rest.firstOrNull()?.text == "distinct" || rest.firstOrNull()?.text == "all") rest = rest.drop(1)
        val end = rest.indexOfFirst { it.depth == 0 && it.text in setOf("from", "where", "group", "order", "limit") }
        if (end >= 0) rest = rest.take(end)
        return list(rest).map { item ->
            if (item.isEmpty() || item.last().text == "*" && (item.size == 1 || item[item.size - 2].text == ".")) return null
            val last = item.last().token
            val before = item.getOrNull(item.size - 2)
            when {
                before == null -> item
                before.text == "as" -> item.dropLast(2)
                isName(last) && (isName(before.token) || before.token.kind == TokenKind.NUMBER || before.token.kind == TokenKind.STRING || before.text == ")" || before.text == "end") -> item.dropLast(1)
                else -> item
            }
        }
    }

    /** The keys of the outermost ORDER BY, an empty list without one, or null if one cannot be read. */
    private fun keys(sql: String, columns: List<String>): List<Key>? {
        val words = words(Sql.split(sql).singleOrNull() ?: return null)
        val order = top(words, "order")
        if (order < 0) return emptyList()
        if (words.getOrNull(order + 1)?.text != "by") return null
        var rest = words.drop(order + 2)
        val limit = rest.indexOfFirst { it.depth == 0 && it.text == "limit" }
        if (limit >= 0) rest = rest.take(limit)
        val items = selected(words)
        val names = columns.map { it.lowercase() }
        return list(rest).map { term ->
            val descending = term.lastOrNull()?.text == "desc"
            val e = if (descending || term.lastOrNull()?.text == "asc") term.dropLast(1) else term
            if (e.isEmpty() || e.any { it.text == "nulls" || it.text == "collate" }) return null
            val name = columnName(e)
            val place = e.singleOrNull()?.token?.takeIf { it.kind == TokenKind.NUMBER }
            var column = -1
            if (place != null) {
                column = (place.text.toIntOrNull() ?: return null) - 1
                if (column !in names.indices) return null
            } else {
                if (name != null && e.size == 1) column = names.indexOf(name)
                if (column < 0 && items != null) {
                    val matches = items.indices.filter {
                        joined(items[it]) == joined(e) || name != null && columnName(items[it]) == name
                    }
                    if (matches.size > 1) return null
                    column = matches.singleOrNull() ?: -1
                }
                // An expression that is not selected cannot be compared.
                if (column < 0 && name == null) return null
                if (column >= names.size) return null
            }
            Key(column, if (column >= 0) columns[column] else name!!, descending)
        }
    }

    private fun direction(key: Key, expected: QueryResult): String {
        val value = if (key.column < 0) null else expected.rows.firstNotNullOfOrNull { it[key.column] }
        val (up, down) = when {
            value is Number -> "from low to high" to "from high to low"
            value is String && Regex("\\d{4}-\\d\\d.*").matches(value) -> "oldest first" to "newest first"
            value is String -> "from A to Z" to "from Z to A"
            else -> "in ascending order" to "in descending order"
        }
        return if (key.descending) "$down: DESC" else "$up: ASC"
    }

    /** What is wrong with the sort keys of [sql] compared with [solution], or null if that is not clear. */
    fun advice(sql: String, solution: String, expected: QueryResult): String? {
        val mine = keys(sql, expected.columns) ?: return null
        val wanted = keys(solution, expected.columns) ?: return null
        fun same(a: Key, b: Key) = if (a.column >= 0 || b.column >= 0) a.column == b.column else a.name == b.name
        for ((i, want) in wanted.withIndex()) {
            val got = mine.getOrNull(i)
            if (got == null) {
                return if (i == 0) "There is no ORDER BY, so the rows come in no set order. Sort by ${want.name} ${direction(want, expected)}."
                else "Rows with the same ${wanted[i - 1].name} have no set order yet. Add ${want.name} as the next column in ORDER BY, ${direction(want, expected)}."
            }
            if (same(got, want)) {
                if (got.descending != want.descending) return "${want.name} should go ${direction(want, expected)}."
                continue
            }
            val swapped = wanted.drop(i + 1).any { same(it, got) } || mine.drop(i + 1).any { same(it, want) }
            return when {
                swapped && i == 0 -> "You sort by ${got.name} first, so ${want.name} only matters when two rows have the same ${got.name}. The first column in ORDER BY decides the main order."
                swapped -> "After ${wanted[i - 1].name}, rows with equal values must be sorted by ${want.name} before ${got.name}. Change the order of the columns in ORDER BY."
                got.column < 0 -> null
                i == 0 -> "Sort by ${want.name} first, not by ${got.name}. The first column in ORDER BY decides the main order."
                else -> "Rows with the same ${wanted[i - 1].name} should be sorted by ${want.name}, not by ${got.name}."
            }
        }
        return null
    }
}
