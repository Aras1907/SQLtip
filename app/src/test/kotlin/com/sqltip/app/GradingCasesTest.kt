package com.sqltip.app

import com.sqltip.app.content.ChartSpec
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Charts
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.Numbers
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@Serializable
private data class Case(
    val id: String,
    val exercise: JsonElement? = null,
    val inline: Exercise? = null,
    val sql: String? = null,
    val blanks: List<String>? = null,
    val choice: Int? = null,
    /** What is typed into a number exercise. */
    val text: String? = null,
    val code: Code,
    /** Text the feedback message must, or must not, contain. */
    val includes: String? = null,
    val excludes: String? = null,
    /** No tip must be given. */
    val tipless: Boolean = false,
)

@Serializable
private data class ChartCase(val id: String, val dataset: String, val chart: ChartSpec, val yTicks: List<Double>, val description: String)

@Serializable
private data class CaseFile(val version: Int, val cases: List<Case>, val charts: List<ChartCase>)

/** content/grading-cases.json is shared with every platform that grades this course. */
class GradingCasesTest {
    private val file = Json.decodeFromString<CaseFile>(File(contentDir, "grading-cases.json").readText())
    private val cases = file.cases

    @Test fun charts() = file.charts.forEach { c ->
        val built = Database(content.dataset(c.dataset)).use { Charts.build(c.chart, it.run(c.chart.sql)!!) }
        assertEquals(c.id, c.yTicks.map(Numbers::format), built.yTicks.map(Numbers::format))
        assertEquals(c.id, c.description, built.description)
    }

    @Test fun allCases() {
        val grader = Grader(content.datasets)
        val failures = cases.mapNotNull { c ->
            val e = c.inline ?: content.exercise(c.exercise!!.jsonPrimitive.content)!!
            val grade = when {
                e.type == ExerciseType.choice -> grader.gradeChoice(e, c.choice!!)
                c.blanks != null -> grader.gradeBlanks(e, c.blanks)
                else -> grader.grade(e, c.text ?: c.sql!!)
            }
            val advice = c.includes?.let { it in grade.message } != false && c.excludes?.let { it !in grade.message } != false
            if (grade.code == c.code && advice && !(c.tipless && grade.tip != null)) null else "${c.id} (${e.id}): expected ${c.code}, got ${grade.code}: ${grade.message}"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun everyCategoryIsCovered() {
        assertEquals(emptySet<Code>(), Code.entries.toSet() - cases.map { it.code }.toSet())
        assertEquals(cases.size, cases.map { it.id }.toSet().size)
    }
}
