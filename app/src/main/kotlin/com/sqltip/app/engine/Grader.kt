package com.sqltip.app.engine

import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.dax.DaxGrading
import com.sqltip.app.engine.dax.Model
import com.sqltip.app.engine.dax.daxModel
import java.sql.SQLException

/** Stable feedback category codes, shared with content/grading-cases.json. Do not rename. */
enum class Code {
    CORRECT, EMPTY_INPUT, SYNTAX_ERROR, UNKNOWN_TABLE, UNKNOWN_COLUMN, AMBIGUOUS_COLUMN, UNKNOWN_FUNCTION,
    MISUSED_AGGREGATE, MISSING_GROUP_BY, CONSTRAINT_VIOLATION, SQL_ERROR, TIMEOUT, ROW_LIMIT,
    MULTIPLE_STATEMENTS, NOT_A_QUERY, NULL_COMPARISON, WRONG_COLUMN_COUNT, WRONG_COLUMN_NAMES, EXTRA_ROWS,
    MISSING_ROWS, DUPLICATE_ROWS, WRONG_ORDER, WRONG_VALUES, NO_CHANGE, WRONG_STATE, TRANSACTION_OPEN,
    MISSING_TECHNIQUE, INDEX_NOT_USED, HARDCODED, WRONG_CHOICE,
    NOT_A_NUMBER, AMBIGUOUS_NUMBER, WRONG_NUMBER, TYPICAL_MISTAKE,
    UNKNOWN_MEASURE, NAKED_COLUMN, UNSUPPORTED, DAX_ERROR, WRONG_ROWS, WRONG_TOTAL, SAME_ON_EVERY_ROW, NEEDS_DIVIDE, WRONG_SLOT,
}

data class Grade(
    val code: Code,
    val message: String,
    /** Extra exercise-specific advice. */
    val tip: String? = null,
    val actual: QueryResult? = null,
    val expected: QueryResult? = null,
    /** The message explains the order, so no other tip is needed beside it. */
    val ordering: Boolean = false,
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
        return Grade(Code.WRONG_NUMBER, "That is not the right number. Check what you count, what you divide by and how you round.")
    }

    private val models = java.util.concurrent.ConcurrentHashMap<String, List<Model>>()

    /** The data model of a dataset: the sample rows first, then each variant. Content never changes, so each is read once. */
    private fun models(dataset: Dataset): List<Model> = models.getOrPut(dataset.id) {
        (listOf(null) + dataset.variants.map { it.id }).map { v -> Database(dataset, v).use { daxModel(it, dataset) } }
    }

    /** Grades what was submitted: a script, a measure, a number, or the choices of a "build" or "order" exercise. */
    fun grade(exercise: Exercise, sql: String): Grade {
        require(exercise.type != ExerciseType.choice)
        when (exercise.type) {
            ExerciseType.number -> return gradeNumber(exercise, sql)
            ExerciseType.build -> return Steps.gradeBuild(exercise, sql)
            ExerciseType.order -> return Steps.gradeOrder(exercise, sql)
            ExerciseType.dax -> return DaxGrading.grade(exercise, sql, models(datasets.getValue(exercise.dataset)))
            else -> Unit
        }
        val statements = Sql.split(sql)
        if (statements.isEmpty()) return Grade(Code.EMPTY_INPUT, "Write a query first.")
        if (!isScript(exercise)) {
            if (statements.size > 1) return Grade(Code.MULTIPLE_STATEMENTS, "This task needs a single query, but you wrote ${statements.size} statements.")
            if (Sql.firstWord(statements[0]) in otherCommands) {
                return Grade(Code.NOT_A_QUERY, "This task only reads data. Write a query that starts with SELECT or WITH.")
            }
        }
        val dataset = datasets.getValue(exercise.dataset)
        val base = attempt(exercise, sql, statements, dataset, null)
        // A tip is about what the query returns, so it would only mislead when the query did not run.
        if (!base.correct) return if (base.code in errorCodes || base.ordering) base else base.copy(tip = tipFor(exercise, sql))
        for (variant in dataset.variants) {
            val other = attempt(exercise, sql, statements, dataset, variant.id)
            if (!other.correct) {
                return Grade(
                    Code.HARDCODED,
                    "Your answer is right on the sample data, but wrong when the rows change. Check what happens with empty (NULL) values, equal values, values exactly on a limit, and two rows with the same name. Do not type values that you read from the tables into your query. Result tables here show the changed data, not the tables in the schema.",
                    if (other.ordering) other.message else tipFor(exercise, sql) ?: other.message,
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
                if (result.truncated) return Grade(Code.ROW_LIMIT, "More than ${Database.MAX_ROWS} rows. ${if (joins) "Check your join conditions, and check that any recursive query stops." else "Check your filter, and check that any recursive query stops."}", actual = result)
                val expected = Database(dataset, variant).use { it.run(exercise.solution)!! }
                val compared = compare(exercise, sql, result, expected)
                if (compared.correct || !exercise.ordered) compared else explainOrder(db, exercise, sql, compared)
            }
            val missing = exercise.require?.takeUnless { Regex(it.pattern, RegexOption.IGNORE_CASE).containsMatchIn(Sql.codeOnly(sql)) }
            return if (grade.correct && missing != null)
                Grade(Code.MISSING_TECHNIQUE, "The result is right. ${missing.message}", actual = grade.actual, expected = grade.expected)
            else grade
        }
    }

    /**
     * Rewords a wrong answer whose columns and filter are right, so that only the order or the rows kept by
     * LIMIT and OFFSET are at fault. The code stays.
     */
    private fun explainOrder(db: Database, exercise: Exercise, sql: String, grade: Grade): Grade {
        val actual = grade.actual ?: return grade
        val expected = grade.expected ?: return grade
        if (actual.columns.size != expected.columns.size) return grade
        fun all(query: String): List<List<Any?>>? = Ordering.unlimited(query)?.let {
            try {
                db.run(it)?.takeUnless { r -> r.truncated }?.rows
            } catch (e: SqlTimeout) {
                null
            } catch (e: SQLException) {
                null
            }
        }
        val wanted = all(exercise.solution) ?: return grade
        val mine = all(sql)
        if (mine != null && sameRows(mine, wanted)) {
            Ordering.advice(sql, exercise.solution, expected)?.let { return grade.copy(message = it, ordering = true) }
        }
        // The rows are real ones, only not the ones that LIMIT and OFFSET should keep.
        if (Ordering.limits(exercise.solution) && !sameRows(actual.rows, expected.rows) && subtract(actual.rows, wanted).isEmpty()) {
            return grade.copy(message = "These rows are in the table, but they are not the ones asked for. Which rows LIMIT and OFFSET keep depends on the order: check ORDER BY first (which column comes first, ASC or DESC, and the column used for equal values), then the LIMIT and OFFSET numbers and any WHERE.", ordering = true)
        }
        return grade
    }

    private fun gradeScript(exercise: Exercise, db: Database, dataset: Dataset, variant: String?): Grade {
        if (db.rollbackIfOpen()) return Grade(Code.TRANSACTION_OPEN, "Your changes were not saved, because the transaction was not finished. End it with COMMIT.")
        Database(dataset, variant).use { reference ->
            Sql.split(exercise.solution).forEach { reference.run(it) }
            reference.rollbackIfOpen()
            // The tables the task is about first, then the rest, which must be left as they were.
            for (table in (exercise.state + if (exercise.state.isEmpty()) emptyList() else reference.tableNames()).distinct()) {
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
                        "`$table` ends up different from expected: ${extra.size} row(s) should not be there and ${lacking.size} ${if (lacking.size == 1) "is" else "are"} missing. Below: only the differing rows.",
                        actual = QueryResult(got.columns, extra), expected = QueryResult(want.columns, lacking),
                    )
                }
            }
            if (exercise.planQuery.isNotEmpty()) {
                val plan = db.run("EXPLAIN QUERY PLAN ${exercise.planQuery}")!!
                val used = plan.rows.any { row -> row.last().toString().let { it.startsWith("SEARCH") && it.contains("INDEX") } }
                if (!used) return Grade(Code.INDEX_NOT_USED, "The database still cannot use an index for this query. Create an index on the columns in WHERE, and put the column tested with = first.", actual = plan)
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
            if (actual.rows.size < expected.rows.size && "group by" in solution && "group by" !in code && Regex("\\b(count|sum|avg|min|max|total) ?\\(").containsMatchIn(code)) {
                return wrong(Code.MISSING_GROUP_BY, "You need one row for each group. Without GROUP BY, all rows become one row.")
            }
            val extra = subtract(actual.rows, expected.rows)
            val lacking = subtract(expected.rows, actual.rows)
            val counts = "You returned ${actual.rows.size} row(s); expected ${expected.rows.size}."
            val joins = hasJoin(sql, exercise.solution)
            return when {
                actual.rows.size > expected.rows.size && lacking.isEmpty() && extra.all { e -> expected.rows.any { sameRow(it, e) } } ->
                    wrong(Code.DUPLICATE_ROWS, "$counts Some rows are repeated: ${if (joins) "you may need DISTINCT, or your join may repeat rows." else "perhaps a missing DISTINCT or GROUP BY."}")
                actual.rows.size > expected.rows.size ->
                    wrong(Code.EXTRA_ROWS, "$counts Too many rows: your ${if (joins) "filter or join condition" else "filter"} lets through rows it should not.")
                actual.rows.size < expected.rows.size ->
                    wrong(Code.MISSING_ROWS, "$counts Rows are missing: check for a filter that is too strict, ${if (joins) "an INNER JOIN that removes rows with no match, " else ""}or NULLs.")
                else -> wrong(Code.WRONG_VALUES, "Right number of rows, but ${extra.size} of them ${if (extra.size == 1) "has" else "have"} different values. Check which columns you select, in which order, and how they are calculated.")
            }
        }
        if (exercise.ordered && !actual.rows.indices.all { sameRow(actual.rows[it], expected.rows[it]) }) {
            return wrong(Code.WRONG_ORDER, "You have the right rows, but in the wrong order. In ORDER BY, check the columns, ASC or DESC, and how equal values are sorted.")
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
        private val errorCodes = setOf(
            Code.SYNTAX_ERROR, Code.UNKNOWN_TABLE, Code.UNKNOWN_COLUMN, Code.AMBIGUOUS_COLUMN, Code.UNKNOWN_FUNCTION,
            Code.MISUSED_AGGREGATE, Code.CONSTRAINT_VIOLATION, Code.SQL_ERROR, Code.TIMEOUT,
        )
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

        /** Where the answer sheet points: the first row of each result that the other one does not match, if any. */
        fun firstDifference(actual: QueryResult, expected: QueryResult, ordered: Boolean): Pair<Int?, Int?> {
            if (actual.columns.size != expected.columns.size) return null to null
            val a = actual.rows
            val e = expected.rows
            if (ordered) {
                var i = 0
                while (i < a.size && i < e.size && sameRow(a[i], e[i])) i++
                return i.takeIf { it < a.size } to i.takeIf { it < e.size }
            }
            fun first(rows: List<List<Any?>>, others: List<List<Any?>>): Int? {
                val row = subtract(rows, others).firstOrNull() ?: return null
                return rows.indexOfFirst { it === row }
            }
            return first(a, e) to first(e, a)
        }
    }
}
