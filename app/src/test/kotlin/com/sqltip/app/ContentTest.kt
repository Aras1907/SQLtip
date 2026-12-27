package com.sqltip.app

import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.engine.Sql
import com.sqltip.app.engine.formatValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs every exercise and exam question in content/ against the real engine. */
class ContentTest {
    private val grader = Grader(content.datasets)
    private val all = content.units.flatMap { it.exercises } + content.exams.flatMap { it.questions }
    private val sqlTasks = all.filter { it.type != ExerciseType.choice }

    private fun check(failures: List<String>) = assertTrue(failures.joinToString("\n"), failures.isEmpty())

    @Test fun shape() {
        assertEquals(12, content.units.size)
        assertEquals(listOf("bronze", "silver", "gold", "pro"), content.exams.map { it.id })
        content.units.forEach { assertTrue(it.id, it.exercises.size in 5..7) }
    }

    @Test fun idsAreUnique() {
        val ids = all.map { it.id } + content.units.map { it.id } + content.exams.map { it.id }
        assertEquals(emptyList<String>(), ids.groupBy { it }.filter { it.value.size > 1 }.keys.toList())
    }

    @Test fun referenceSolutionsGradeAsCorrect() = check(sqlTasks.mapNotNull { e ->
        val grade = if (e.type == ExerciseType.blank) grader.gradeBlanks(e, e.blanks) else grader.grade(e, e.solution)
        if (grade.correct) null else "${e.id}: ${grade.code} ${grade.message} ${grade.tip.orEmpty()}"
    })

    @Test fun brokenStartersFail() = check(all.filter { it.type == ExerciseType.fix }.mapNotNull { e ->
        if (e.starter.isBlank() || grader.grade(e, e.starter).correct) "${e.id}: starter passes or is empty" else null
    })

    @Test fun blanksAssemble() = check(all.filter { it.type == ExerciseType.blank }.mapNotNull { e ->
        if (e.template.split("___").size - 1 != e.blanks.size || e.blanks.isEmpty()) "${e.id}: gap count" else null
    })

    private fun results(e: Exercise, variant: String?, reverse: Boolean = false): QueryResult =
        Database(content.dataset(e.dataset), variant).use { db ->
            if (reverse) db.run("PRAGMA reverse_unordered_selects = ON")
            db.run(e.solution)!!
        }

    private val variants = { e: Exercise -> listOf<String?>(null) + content.dataset(e.dataset).variants.map { it.id } }

    @Test fun expectedResultsAreNotEmpty() = check(sqlTasks.filter { it.state.isEmpty() && it.planQuery.isEmpty() && !it.allowEmpty }.flatMap { e ->
        variants(e).mapNotNull { v -> if (results(e, v).rows.isEmpty()) "${e.id}: empty on $v" else null }
    })

    @Test fun orderedTasksAreDeterministic() = check(sqlTasks.filter { it.ordered }.flatMap { e ->
        variants(e).mapNotNull { v ->
            val a = results(e, v).rows
            val b = results(e, v, reverse = true).rows
            if (a == b && "order by" in Sql.codeOnly(e.solution)) null else "${e.id}: unstable order on $v"
        }
    })

    @Test fun orderedTasksStateTheOrder() {
        val words = Regex("first|order|sorted|highest|lowest|newest|oldest|cheapest|ascending|descending|a to z", RegexOption.IGNORE_CASE)
        check(all.filter { it.ordered && !words.containsMatchIn(it.prompt) }.map { it.id })
    }

    @Test fun dataChangingTasksChangeSomething() = check(sqlTasks.filter { it.state.isNotEmpty() }.flatMap { e ->
        variants(e).flatMap { v ->
            e.state.mapNotNull { table ->
                val before = Database(content.dataset(e.dataset), v).use { it.run("SELECT * FROM $table")!!.rows }
                val after = Database(content.dataset(e.dataset), v).use { db ->
                    Sql.split(e.solution).forEach { db.run(it) }
                    db.run("SELECT * FROM $table")!!.rows
                }
                if (before == after) "${e.id}: $table unchanged on $v" else null
            }
        }
    })

    @Test fun indexTasksStartWithoutTheIndex() = check(sqlTasks.filter { it.planQuery.isNotEmpty() }.mapNotNull { e ->
        if (grader.grade(e, "SELECT 1").code == Code.INDEX_NOT_USED) null else "${e.id}: already indexed"
    })

    @Test fun choicesHaveOneCorrectAnswerThatMatchesTheDatabase() = check(all.filter { it.type == ExerciseType.choice }.mapNotNull { e ->
        val correct = e.options.filter { it.correct }
        if (correct.size != 1 || e.options.size < 3 || e.options.any { it.why.isBlank() }) return@mapNotNull "${e.id}: options"
        if (e.verify.isEmpty()) return@mapNotNull null
        val result = Database(content.dataset(e.dataset)).use { it.run(e.sql)!! }
        val real = when (e.verify) {
            "rowCount" -> result.rows.size.toString()
            "rows" -> result.rows.joinToString("; ") { row -> row.joinToString(", ", transform = ::formatValue) }
            else -> "unknown verify ${e.verify}"
        }
        if (correct[0].text == real) null else "${e.id}: says ${correct[0].text}, database says $real"
    })

    @Test fun choiceSqlRuns() = check(all.filter { it.type == ExerciseType.choice && it.sql.isNotEmpty() }.mapNotNull { e ->
        Database(content.dataset(e.dataset)).use { db ->
            val error = runCatching { db.run(e.sql) }.exceptionOrNull()
            // A question may be about a statement that is meant to fail.
            if (error != null && "constraint" !in error.message.orEmpty()) "${e.id}: ${error.message}" else null
        }
    })

    @Test fun cardExamplesRun() = check(content.units.mapNotNull { u ->
        Database(content.dataset("shop")).use { db ->
            runCatching { Sql.split(u.card.example).forEach { db.run(it) } }.exceptionOrNull()?.let { "${u.id}: ${it.message}" }
        }
    })

    @Test fun mistakePatternsCompile() {
        all.forEach { e -> e.mistakes.forEach { Regex(it.pattern) }; e.require?.let { Regex(it.pattern) } }
    }

    @Test fun everyWrongQueryGivesExplanations() = check(all.filter { it.explain.isBlank() }.map { it.id })
}
