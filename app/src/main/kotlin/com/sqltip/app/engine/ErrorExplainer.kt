package com.sqltip.app.engine

data class Explanation(val code: Code, val message: String)

/** Turns raw SQLite errors into plain English with a suggestion where possible. */
object ErrorExplainer {
    fun explain(raw: String, sql: String, tables: Map<String, List<String>>): Explanation {
        // xerial wraps errors as "[CODE] description (actual message)".
        val message = if (raw.startsWith("[") && raw.endsWith(")") && raw.indexOf('(') > 0)
            raw.substring(raw.indexOf('(') + 1, raw.length - 1) else raw
        val allColumns = tables.values.flatten().distinct()

        fun after(prefix: String): String? =
            if (message.startsWith(prefix)) message.removePrefix(prefix).trim() else null

        after("no such table:")?.let { name ->
            val guess = closest(name.substringAfterLast('.'), tables.keys)
            return Explanation(
                Code.UNKNOWN_TABLE,
                "There is no table called `$name`." +
                    (guess?.let { " Did you mean `$it`?" } ?: " Available tables: ${tables.keys.joinToString()}.")
            )
        }
        after("no such column:")?.let { rest ->
            val name = rest.substringBefore(" - ").trim().trim('"')
            val column = name.substringAfterLast('.')
            val owners = tables.filterValues { cols -> cols.any { it.equals(column, true) } }.keys
            val guess = closest(column, allColumns)
            val tip = when {
                owners.isNotEmpty() ->
                    " `$column` exists in ${owners.joinToString { "`$it`" }} - check your FROM/JOIN and table aliases."
                guess != null -> " Did you mean `$guess`?"
                else -> " Text values need single quotes, like 'Paris'. Open the schema to see column names."
            }
            return Explanation(Code.UNKNOWN_COLUMN, "There is no column called `$name` here.$tip")
        }
        after("ambiguous column name:")?.let {
            return Explanation(
                Code.AMBIGUOUS_COLUMN,
                "`$it` exists in more than one of your tables. Say which one, for example `table_alias.$it`."
            )
        }
        after("no such function:")?.let {
            return Explanation(Code.UNKNOWN_FUNCTION, "SQLite has no function called `$it`. Check the spelling. (SQLite uses strftime, substr, length, and || to join text.)")
        }
        if (message.contains("misuse of aggregate") || message.contains("misuse of window function")) {
            return Explanation(
                Code.MISUSED_AGGREGATE,
                "COUNT, SUM, AVG or a window function is in a place where it cannot be used. WHERE works before the rows are grouped. To filter groups, use HAVING. To filter window results, use an outer query or a CTE."
            )
        }
        if (message.contains("aggregate functions are not allowed in the GROUP BY")) {
            return Explanation(Code.MISUSED_AGGREGATE, "You cannot GROUP BY a total such as COUNT or SUM. Group by normal columns, and use COUNT or SUM in SELECT or HAVING.")
        }
        if (message.contains("HAVING clause on a non-aggregate")) {
            return Explanation(Code.MISSING_GROUP_BY, "HAVING filters groups, but this query has no groups. Add GROUP BY, or use WHERE to filter rows.")
        }
        if (message.contains("constraint failed")) {
            val kind = message.substringBefore(" constraint")
            val what = message.substringAfter("failed:", "").trim()
            val tip = when (kind) {
                "UNIQUE" -> "This value already exists, and each value may appear only once. To change the existing row instead, use ON CONFLICT."
                "NOT NULL" -> "A column that must have a value got none."
                "FOREIGN KEY" -> "A row refers to another row that does not exist, or you deleted a row that other rows still use. Change or delete those other rows first."
                else -> "The value breaks a rule defined on the table."
            }
            return Explanation(Code.CONSTRAINT_VIOLATION, "$kind constraint failed${if (what.isEmpty()) "" else " on `$what`"}. $tip")
        }
        Regex("near \"(.*)\": syntax error").find(message)?.let { m ->
            val near = m.groupValues[1]
            return Explanation(Code.SYNTAX_ERROR, "Syntax error near `$near`. " + syntaxTip(sql, near, tables))
        }
        if (message.contains("incomplete input")) {
            return Explanation(Code.SYNTAX_ERROR, "The query ends too early. Check for a missing closing bracket, quote or END, or a keyword with nothing after it.")
        }
        if (message.contains("unrecognized token")) {
            return Explanation(Code.SYNTAX_ERROR, "SQLite could not read part of the query ($message). Check for an unclosed quote or a stray character.")
        }
        if (message.contains("do not have the same number of result columns")) {
            return Explanation(Code.SQL_ERROR, "The two queries joined by UNION, INTERSECT or EXCEPT must show the same number of columns.")
        }
        if (message.contains("sub-select returns")) {
            return Explanation(Code.SQL_ERROR, "A query inside your query is used as one value, so it must show exactly one column.")
        }
        return Explanation(Code.SQL_ERROR, "The database rejected the query: $message")
    }

    private fun syntaxTip(sql: String, near: String, tables: Map<String, List<String>>): String {
        val known = (tables.keys + tables.values.flatten()).map { it.lowercase() }.toSet()
        val tokens = Sql.tokenize(sql).filter { it.kind != TokenKind.SPACE && it.kind != TokenKind.COMMENT }
        for (t in tokens) {
            val w = t.text.lowercase()
            if (t.kind != TokenKind.WORD || w in known || w.length < 3) continue
            val kw = common.firstOrNull { distance(w, it) == 1 }
            if (kw != null) return "`${t.text}` looks like a typo for ${kw.uppercase()}."
        }
        for (i in 1 until tokens.size) {
            val prev = tokens[i - 1].text
            val cur = tokens[i].text.lowercase()
            if (prev == "," && (cur == "from" || cur == "where" || cur == ")")) return "There is an extra comma before `${tokens[i].text}`."
        }
        return when (near.lowercase()) {
            "where" -> "WHERE goes after FROM and any JOINs, and only once."
            "from" -> "Check the column list before FROM: a missing column or an extra comma."
            "order", "group", "limit", "having" -> "Clause order is: SELECT, FROM, WHERE, GROUP BY, HAVING, ORDER BY, LIMIT."
            else -> "Look at the word just before it. Usually a comma, keyword or bracket is missing there."
        }
    }

    private val common = listOf(
        "select", "from", "where", "group", "order", "having", "limit", "join", "inner", "left", "distinct",
        "between", "like", "count", "union", "insert", "update", "delete", "values", "over", "partition", "with", "case", "when", "then"
    )

    fun closest(name: String, candidates: Collection<String>): String? {
        val n = name.lowercase()
        val best = candidates.minByOrNull { distance(n, it.lowercase()) } ?: return null
        val d = distance(n, best.lowercase())
        val partial = n.length >= 4 && (best.lowercase().contains(n) || n.contains(best.lowercase()))
        return if (d <= maxOf(1, n.length / 3) || partial) best else null
    }

    /** Edit distance where swapping two neighbouring letters counts as one. */
    fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
