package com.sqltip.app.engine

import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import java.sql.SQLException

/** Stable feedback category codes, shared with content/grading-cases.json. Do not rename. */
enum class Code {
    CORRECT, EMPTY_INPUT, SYNTAX_ERROR, UNKNOWN_TABLE, UNKNOWN_COLUMN, AMBIGUOUS_COLUMN, UNKNOWN_FUNCTION,
    MISUSED_AGGREGATE, MISSING_GROUP_BY, CONSTRAINT_VIOLATION, SQL_ERROR, TIMEOUT, ROW_LIMIT,
    MULTIPLE_STATEMENTS, NOT_A_QUERY, NULL_COMPARISON, WRONG_COLUMN_COUNT, WRONG_COLUMN_NAMES, EXTRA_ROWS,
    MISSING_ROWS, DUPLICATE_ROWS, WRONG_ORDER, WRONG_VALUES, NO_CHANGE, WRONG_STATE, TRANSACTION_OPEN,
    MISSING_TECHNIQUE, INDEX_NOT_USED, HARDCODED, WRONG_CHOICE,
    NOT_A_NUMBER, AMBIGUOUS_NUMBER, WRONG_NUMBER, TYPICAL_MISTAKE,
}

data class Grade(
    val code: Code,
    val message: String,
    /** Extra exercise-specific advice. */
    val tip: String? = null,
    val actual: QueryResult? = null,
    val expected: QueryResult? = null,
) {
    val correct: Boolean get() = code == Code.CORRECT

    /** Nothing was answered yet, so it does not count as a try. */
    val unanswered: Boolean get() = code == Code.EMPTY_INPUT || code == Code.NOT_A_NUMBER || code == Code.AMBIGUOUS_NUMBER
}

/** Grades on what a query does, never on how it is written. */
class Grader(private val datasets: Map<String, Dataset>) {

    fun gradeChoice(exercise: Exercise, index: Int): Grade {
        val option = exercise.options.getOrNull(index)
            ?: return Grade(Code.EMPTY_INPUT, "Pick one of the options first.")
        return if (option.correct) Grade(Code.CORRECT, option.why)
        else Grade(Code.WRONG_CHOICE, option.why)
    }

    fun gradeBlanks(exercise: Exercise, filled: List<String>): Grade {
        val gaps = exercise.template.split("___").size - 1
        if (filled.size < gaps || filled.any { it.isBlank() }) return Grade(Code.EMPTY_INPUT, "Fill in every gap first.")
        return grade(exercise, exercise.assemble(filled))
    }

    fun gradeNumber(exercise: Exercise, text: String): Grade {
        if (text.isBlank()) return Grade(Code.EMPTY_INPUT, "Type your answer first.")
        val value = when (val parsed = Numbers.parse(text)) {
            Numbers.Parsed.NotANumber -> return Grade(
                Code.NOT_A_NUMBER,
                "Type just one number, such as 12.5, without words, currency signs or thousands separators.",
            )
            is Numbers.Parsed.Ambiguous -> return Grade(
                Code.AMBIGUOUS_NUMBER,
                "Is that comma a thousands separator or a decimal comma? Write ${parsed.whole}${parsed.fraction} for thousands, or ${parsed.whole}.${parsed.fraction} for a decimal.",
            )
            is Numbers.Parsed.Value -> parsed.value
        }
        val answer = exercise.answer!!
        val tolerance = exercise.tolerance ?: DEFAULT_TOLERANCE
        fun near(target: Double, allowed: Double) = Math.abs(value - target) <= allowed + 1e-9
        if (near(answer, tolerance)) return Grade(Code.CORRECT, "Correct.")
        exercise.traps.firstOrNull { near(it.value, it.tolerance ?: tolerance) }?.let { return Grade(Code.TYPICAL_MISTAKE, it.feedback) }
        if (exercise.unit == "%" && Math.abs(value * 100 - answer) <= tolerance + 1e-9) {
            return Grade(Code.TYPICAL_MISTAKE, "That is the fraction. Give it as a percentage: multiply by 100.")
        }
        return Grade(Code.WRONG_NUMBER, "That is not the expected number. Check what you count, what you divide by and how you round.")
    }

    /** Grades a submitted script for write, blank and fix exercises, or the text of a number exercise. */
    fun grade(exercise: Exercise, sql: String): Grade {
        require(exercise.type != ExerciseType.choice)
        if (exercise.type == ExerciseType.number) return gradeNumber(exercise, sql)
        val statements = Sql.split(sql)
        if (statements.isEmpty()) return Grade(Code.EMPTY_INPUT, "Write a query first.")
        if (!isScript(exercise)) {
            if (statements.size > 1) return Grade(Code.MULTIPLE_STATEMENTS, "This task needs a single query, but you wrote ${statements.size} statements.")
            if (Sql.firstWord(statements[0]) in otherCommands) {
                return Grade(Code.NOT_A_QUERY, "This task only reads data. Write a SELECT (or WITH ... SELECT) query.")
            }
        }
        val dataset = datasets.getValue(exercise.dataset)
        val base = attempt(exercise, sql, statements, dataset, null)
        if (!base.correct) return base.copy(tip = tipFor(exercise, sql))
        for (variant in dataset.variants) {
            val other = attempt(exercise, sql, statements, dataset, variant.id)
            if (!other.correct) {
                return Grade(
                    Code.HARDCODED,
                    "Right on the sample data, but wrong when the rows change. Do not hard-code values you read from the tables; let the query work them out.",
                    tipFor(exercise, sql) ?: other.message,
                    other.actual, other.expected,
                )
            }
        }
        return base
    }

    private fun isScript(exercise: Exercise) = exercise.state.isNotEmpty() || exercise.planQuery.isNotEmpty()

    private fun attempt(exercise: Exercise, sql: String, statements: List<String>, dataset: Dataset, variant: String?): Grade {
        val joins = hasJoin(sql, exercise.solution)
        Database(dataset, variant).use { db ->
            val tables = db.tableNames().associateWith(db::columns)
            var actual: QueryResult? = null
            try {
                for (s in statements) db.run(s)?.let { actual = it }
            } catch (e: SqlTimeout) {
                return Grade(Code.TIMEOUT, "Stopped after ${Database.TIMEOUT_MS / 1000.0} seconds. Look for a recursive CTE with no end condition${if (joins) " or a join without ON" else ""}.")
            } catch (e: SQLException) {
                val ex = ErrorExplainer.explain(e.message.orEmpty(), sql, tables)
                return Grade(ex.code, ex.message)
            }
            val grade = if (isScript(exercise)) {
                gradeScript(exercise, db, dataset, variant)
            } else {
                val result = actual ?: return Grade(Code.NOT_A_QUERY, "Your statement returned no result. Write a SELECT query.")
                if (result.truncated) return Grade(Code.ROW_LIMIT, "More than ${Database.MAX_ROWS} rows. ${if (joins) "Check your join conditions and recursion limit." else "Check your filter and recursion limit."}", actual = result)
                val expected = Database(dataset, variant).use { it.run(exercise.solution)!! }
                compare(exercise, sql, result, expected)
            }
            val missing = exercise.require?.takeUnless { Regex(it.pattern, RegexOption.IGNORE_CASE).containsMatchIn(Sql.codeOnly(sql)) }
            return if (grade.correct && missing != null)
                Grade(Code.MISSING_TECHNIQUE, "The result is right. ${missing.message}", actual = grade.actual, expected = grade.expected)
            else grade
        }
    }

    private fun gradeScript(exercise: Exercise, db: Database, dataset: Dataset, variant: String?): Grade {
        if (db.rollbackIfOpen()) return Grade(Code.TRANSACTION_OPEN, "Your transaction was never committed, so the changes are lost. Finish it with COMMIT.")
        Database(dataset, variant).use { reference ->
            Sql.split(exercise.solution).forEach { reference.run(it) }
            reference.rollbackIfOpen()
            for (table in exercise.state) {
                val query = "SELECT * FROM \"$table\""
                if (table !in db.tableNames()) return Grade(Code.WRONG_STATE, "Table `$table` no longer exists.")
                val got = db.run(query)!!
                val want = reference.run(query)!!
                if (got.columns.size != want.columns.size || !sameRows(got.rows, want.rows)) {
                    val untouched = Database(dataset, variant).use { it.run(query)!! }
                    if (sameRows(got.rows, untouched.rows)) return Grade(Code.NO_CHANGE, "The `$table` table did not change.")
                    val extra = subtract(got.rows, want.rows)
                    val lacking = subtract(want.rows, got.rows)
                    return Grade(
                        Code.WRONG_STATE,
                        "`$table` ends up different from expected: ${extra.size} row(s) should not be there and ${lacking.size} are missing. Below: only the differing rows.",
                        actual = QueryResult(got.columns, extra), expected = QueryResult(want.columns, lacking),
                    )
                }
            }
            if (exercise.planQuery.isNotEmpty()) {
                val plan = db.run("EXPLAIN QUERY PLAN ${exercise.planQuery}")!!
                val used = plan.rows.any { row -> row.last().toString().let { it.startsWith("SEARCH") && it.contains("INDEX") } }
                if (!used) return Grade(Code.INDEX_NOT_USED, "The query plan still does not search with an index. Index the column(s) in the WHERE clause, leading with the equality column.", actual = plan)
            }
        }
        return Grade(Code.CORRECT, "Correct.")
    }

    private fun compare(exercise: Exercise, sql: String, actual: QueryResult, expected: QueryResult): Grade {
        fun wrong(code: Code, message: String) = Grade(code, message, actual = actual, expected = expected)
        val code = Sql.codeOnly(sql)
        val solution = Sql.codeOnly(exercise.solution)
        val rowsMatch = actual.columns.size == expected.columns.size && sameRows(actual.rows, expected.rows)

        if (!rowsMatch) {
            if (Regex("(=|!=|<>) *null\\b").containsMatchIn(code)) {
                return wrong(Code.NULL_COMPARISON, "Nothing is ever equal (or unequal) to NULL, not even NULL. Use IS NULL or IS NOT NULL.")
            }
            if (actual.columns.size != expected.columns.size) {
                return wrong(Code.WRONG_COLUMN_COUNT, "Expected ${expected.columns.size} column(s) but got ${actual.columns.size}.")
            }
            if ("group by" in solution && "group by" !in code && Regex("\\b(count|sum|avg|min|max|total) ?\\(").containsMatchIn(code)) {
                return wrong(Code.MISSING_GROUP_BY, "You need one result per group, but there is no GROUP BY, so the aggregate collapses everything together.")
            }
            val extra = subtract(actual.rows, expected.rows)
            val lacking = subtract(expected.rows, actual.rows)
            val counts = "You returned ${actual.rows.size} row(s); expected ${expected.rows.size}."
            val joins = hasJoin(sql, exercise.solution)
            return when {
                actual.rows.size > expected.rows.size && lacking.isEmpty() && extra.all { e -> expected.rows.any { sameRow(it, e) } } ->
                    wrong(Code.DUPLICATE_ROWS, "$counts Some rows are repeated: ${if (joins) "perhaps a missing DISTINCT, or a join that multiplies rows (fan-out)." else "perhaps a missing DISTINCT or GROUP BY."}")
                actual.rows.size > expected.rows.size ->
                    wrong(Code.EXTRA_ROWS, "$counts Too many rows: your ${if (joins) "filter or join condition" else "filter"} lets through rows it should not.")
                actual.rows.size < expected.rows.size ->
                    wrong(Code.MISSING_ROWS, "$counts Rows are missing: check for a filter that is too strict, ${if (joins) "an INNER JOIN that drops unmatched rows, " else ""}or NULLs.")
                else -> wrong(Code.WRONG_VALUES, "Right number of rows, but ${extra.size} of them have different values. Check which columns you select and how they are calculated.")
            }
        }
        if (exercise.ordered && !actual.rows.indices.all { sameRow(actual.rows[it], expected.rows[it]) }) {
            return wrong(Code.WRONG_ORDER, "The rows are right but in the wrong order. Check ORDER BY: which columns, ASC or DESC, and the tie-breaker.")
        }
        if (exercise.checkNames && actual.columns.map { it.lowercase() } != expected.columns.map { it.lowercase() }) {
            return wrong(Code.WRONG_COLUMN_NAMES, "The data is right, but the column names must be: ${expected.columns.joinToString()}. Use AS.")
        }
        return Grade(Code.CORRECT, "Correct.", actual = actual, expected = expected)
    }

    private fun hasJoin(sql: String, solution: String) =
        listOf(sql, solution).any { Regex("\\bjoin\\b").containsMatchIn(Sql.codeOnly(it)) }

    private fun tipFor(exercise: Exercise, sql: String): String? {
        val code = Sql.tokenize(sql).filter { it.kind != TokenKind.COMMENT }.joinToString("") { it.text }.replace(Regex("\\s+"), " ")
        return exercise.mistakes.firstOrNull { Regex(it.pattern, RegexOption.IGNORE_CASE).containsMatchIn(code) }?.feedback
    }

    companion object {
        const val DEFAULT_TOLERANCE = 1e-7
        private val otherCommands = setOf("insert", "update", "delete", "create", "drop", "alter", "replace", "begin", "commit", "rollback", "pragma", "explain", "attach")

        fun sameValue(a: Any?, b: Any?): Boolean = when {
            a == null || b == null -> a == null && b == null
            a is Number && b is Number -> {
                val x = a.toDouble()
                val y = b.toDouble()
                x == y || Math.abs(x - y) <= 1e-6 * maxOf(1.0, Math.abs(x), Math.abs(y))
            }
            a is ByteArray && b is ByteArray -> a.contentEquals(b)
            else -> a == b
        }

        fun sameRow(a: List<Any?>, b: List<Any?>): Boolean = a.size == b.size && a.indices.all { sameValue(a[it], b[it]) }

        /** Multiset difference: rows of [a] that have no partner in [b]. */
        fun subtract(a: List<List<Any?>>, b: List<List<Any?>>): List<List<Any?>> {
            val pool = b.toMutableList()
            return a.filter { row ->
                val i = pool.indexOfFirst { sameRow(it, row) }
                if (i >= 0) pool.removeAt(i)
                i < 0
            }
        }

        fun sameRows(a: List<List<Any?>>, b: List<List<Any?>>): Boolean = a.size == b.size && subtract(a, b).isEmpty()
    }
}
