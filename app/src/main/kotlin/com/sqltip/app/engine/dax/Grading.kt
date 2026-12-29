package com.sqltip.app.engine.dax

import com.sqltip.app.content.Exercise
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Grade
import com.sqltip.app.engine.QueryResult
import kotlin.math.abs

/** Grades a measure by the matrix it gives, against the reference solution's, never by its text. */
object DaxGrading {
    /** The measure without comments; with [blankStrings], also without the insides of texts and in lower case. */
    fun code(source: String, blankStrings: Boolean): String {
        val code = DaxLexer.tokens(source).filter { it.kind != DaxKind.COMMENT }
            .joinToString("") { if (blankStrings && it.kind == DaxKind.STRING) "\"\"" else it.text }
            .replace(Regex("\\s+"), " ").trim()
        return if (blankStrings) code.lowercase() else code
    }

    private fun sameValue(a: Any?, b: Any?): Boolean =
        if (a is Double && b is Double) a.equals(b) || a == b || abs(a - b) <= 1e-6 * maxOf(1.0, abs(a), abs(b))
        else a == b

    private fun sameRows(a: Matrix, b: Matrix) = a.rows.size == b.rows.size &&
        a.rows.indices.all { a.rows[it].label == b.rows[it].label && sameValue(a.rows[it].value, b.rows[it].value) }

    private fun table(exercise: Exercise, matrix: Matrix, name: String): QueryResult {
        val rows: MutableList<List<Any?>> = matrix.rows.mapTo(mutableListOf()) { listOf(it.label, Matrix.format(it.value)) }
        if (exercise.rows.isEmpty()) return QueryResult(listOf(name), listOf(listOf(Matrix.format(matrix.total))))
        rows.add(listOf("Total", Matrix.format(matrix.total)))
        return QueryResult(listOf(exercise.rows.substringAfter('[').dropLast(1), name), rows)
    }

    private val named = Regex("^\\s*([^=()\\[\\]'\"<>]+?)\\s*:?=")

    fun tip(exercise: Exercise, source: String): String? {
        val code = code(source, false)
        return exercise.mistakes.firstOrNull { Regex(it.pattern, RegexOption.IGNORE_CASE).containsMatchIn(code) }?.feedback
    }

    /** [models] is the sample data first, then each variant. */
    fun grade(exercise: Exercise, source: String, models: List<Model>): Grade {
        if (DaxLexer.tokens(source).none { it.kind != DaxKind.SPACE && it.kind != DaxKind.COMMENT }) return Grade(Code.EMPTY_INPUT, "Write a measure first.")
        fun run(model: Model, text: String) = Matrix.evaluate(model, text, exercise.rows, exercise.filters, exercise.measures)
        val name = named.find(exercise.solution)?.groupValues?.get(1) ?: "Your measure"
        fun compareOn(model: Model): Grade {
            val actual = run(model, source)
            val expected = run(model, exercise.solution)
            val got = table(exercise, actual, name)
            val want = table(exercise, expected, name)
            fun grade(code: Code, message: String) = Grade(code, message, actual = got, expected = want)
            val rowsRight = sameRows(actual, expected)
            val totalRight = sameValue(actual.total, expected.total)
            val need = exercise.require
            val code = code(source, true)
            val missing = need != null && !Regex(need.pattern, RegexOption.IGNORE_CASE).containsMatchIn(code)
            val slashed = missing && "divide" in need!!.pattern && '/' in code
            val divide = "Use `DIVIDE` here. With `/`, a zero or BLANK denominator gives Infinity or NaN instead of BLANK."
            if (rowsRight && totalRight) {
                if (slashed) return grade(Code.NEEDS_DIVIDE, "The numbers are right on this data. $divide")
                return if (missing) grade(Code.MISSING_TECHNIQUE, "The result is right. ${need!!.message}") else grade(Code.CORRECT, "Correct.")
            }
            val values = actual.rows.map { it.value } + actual.total
            if (slashed && values.any { it is Double && !it.isFinite() }) return grade(Code.NEEDS_DIVIDE, divide)
            if (exercise.rows.isEmpty()) return grade(Code.WRONG_VALUES, "That is not the expected value. Check what you aggregate and which filters apply.")
            if (actual.rows.size > 1 && actual.rows.all { sameValue(it.value, actual.rows[0].value) } &&
                !expected.rows.all { sameValue(it.value, expected.rows.firstOrNull()?.value) }
            ) {
                return grade(Code.SAME_ON_EVERY_ROW, "Every row shows the same value, so the row does not filter your calculation. Look for `ALL`, `REMOVEFILTERS` or a `CALCULATE` filter on the row's column, and check that the row filter can reach the table you calculate on.")
            }
            val labels = actual.rows.map { it.label }.toSet()
            val wanted = expected.rows.map { it.label }.toSet()
            val lacking = expected.rows.count { it.label !in labels }
            val extra = actual.rows.count { it.label !in wanted }
            if (lacking > 0) return grade(Code.MISSING_ROWS, "$lacking row(s) are missing: your measure is BLANK where it should have a value. A filter is probably too narrow, or looks at the wrong period.")
            if (extra > 0) return grade(Code.EXTRA_ROWS, "$extra row(s) should not be there: your measure has a value where it should be BLANK.")
            if (totalRight) return grade(Code.WRONG_ROWS, "The total is right, but the rows are not. Look at what the filter of a single row does to your calculation.")
            if (rowsRight) return grade(Code.WRONG_TOTAL, "The rows are right, but the total is not. A total is not the sum of the rows: it is your measure worked out again without the row filter.")
            return grade(Code.WRONG_VALUES, "The values are not the expected ones. Compare one row with the expected result, then check what you aggregate and which filters apply.")
        }
        return try {
            val base = compareOn(models[0])
            if (base.code != Code.CORRECT) return base.copy(tip = tip(exercise, source))
            for (model in models.drop(1)) {
                val other = try {
                    compareOn(model)
                } catch (e: DaxError) {
                    Grade(e.code, e.message!!)
                }
                if (other.code != Code.CORRECT) {
                    return Grade(
                        Code.HARDCODED,
                        "Right on the sample data, but wrong when the rows change. Do not hard-code values you read from the tables; let the measure work them out.",
                        tip(exercise, source) ?: other.message, other.actual, other.expected,
                    )
                }
            }
            base
        } catch (e: DaxError) {
            Grade(e.code, e.message!!, tip = tip(exercise, source))
        }
    }
}
