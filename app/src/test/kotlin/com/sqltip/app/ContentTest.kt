package com.sqltip.app

import com.sqltip.app.content.ChartKind
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.content.Track
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.engine.Sql
import com.sqltip.app.engine.Steps
import com.sqltip.app.engine.dax.DaxParser
import com.sqltip.app.engine.formatValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs every exercise and exam question in content/ against the real engine. */
class ContentTest {
    private val grader = Grader(content.datasets)
    private val all = content.units.flatMap { it.exercises } + content.exams.flatMap { it.questions }
    private val sqlTasks = all.filter { it.type in setOf(ExerciseType.write, ExerciseType.fix, ExerciseType.blank) }
    private val daxTasks = all.filter { it.type == ExerciseType.dax }
    private val builds = all.filter { it.type == ExerciseType.build }
    private val orders = all.filter { it.type == ExerciseType.order }
    private val numbers = all.filter { it.type == ExerciseType.number }

    private fun check(failures: List<String>) = assertTrue(failures.joinToString("\n"), failures.isEmpty())

    @Test fun shape() {
        assertEquals((1..12).map { "u%02d".format(it) }, content.units(Track.SQL).map { it.id })
        assertEquals((1..12).map { "a%02d".format(it) }, content.units(Track.ANALYST).map { it.id })
        assertEquals((1..12).map { "b%02d".format(it) }, content.units(Track.POWERBI).map { it.id })
        assertEquals(content.units.size, 36)
        assertEquals(listOf("bi-1", "bi-2", "bi-pro"), content.exams(Track.POWERBI).map { it.id })
        assertEquals(listOf("bronze", "silver", "gold", "pro"), content.exams(Track.SQL).map { it.id })
        assertEquals(listOf("analyst-1", "analyst-2", "analyst-pro"), content.exams(Track.ANALYST).map { it.id })
        content.units.forEach { assertTrue(it.id, it.exercises.size in 5..7) }
        content.exams.forEach { exam -> assertTrue(exam.id, exam.units.all { content.unit(it)?.track == exam.track }) }
    }

    @Test fun examQuestionsAreNotCopiedFromLessons() {
        val lessons = content.units.flatMap { it.exercises }
        val copies = (content.exams(Track.ANALYST) + content.exams(Track.POWERBI)).flatMap { it.questions }
            .filter { q -> lessons.any { it.prompt == q.prompt || (q.solution.isNotEmpty() && it.solution == q.solution) } }
        assertEquals(emptyList<String>(), copies.map { it.id })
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

    @Test fun daxSolutionsPassAndStartersFail() = check(daxTasks.mapNotNull { e ->
        val grade = grader.grade(e, e.solution)
        when {
            !grade.correct -> "${e.id}: ${grade.code} ${grade.message} ${grade.tip.orEmpty()}"
            e.starter.isNotEmpty() && grader.grade(e, e.starter).correct -> "${e.id}: the starter passes"
            else -> null
        }
    })

    @Test fun everyBuildCombinationIsGradedAndExplained() = check(builds.flatMap { e ->
        val accepted = e.answers.map { it.joinToString(",") }.toSet()
        val failures = mutableListOf<String>()
        if (e.slots.size !in 2..5) failures += "${e.id}: ${e.slots.size} slots"
        e.slots.forEach { slot ->
            if (slot.options.size < 2 || slot.options.map { it.text }.toSet().size != slot.options.size) failures += "${e.id}: options of ${slot.id}"
            slot.options.filter { it.why.isBlank() }.forEach { failures += "${e.id}: ${it.text} has no why" }
        }
        val all = e.slots.fold(listOf(emptyList<Int>())) { acc, slot -> acc.flatMap { a -> slot.options.indices.map { a + it } } }
        for (picks in all) {
            val text = picks.joinToString(",")
            val code = grader.grade(e, text).code
            if (code != (if (text in accepted) Code.CORRECT else Code.WRONG_SLOT)) failures += "${e.id}: $text gives $code"
            Steps.preview(e, text)?.let { query(e, it.sql) }
        }
        if (e.preview != null && e.answers.any { Steps.preview(e, it.joinToString(",")) == null }) failures += "${e.id}: a right answer draws nothing"
        failures
    })

    @Test fun orderTasksUseEveryStepAndStartUnsolved() = check(orders.flatMap { e ->
        val right = Steps.acceptedOrders(e)
        val failures = mutableListOf<String>()
        if (e.steps.any { it.text.isBlank() || it.why.isBlank() }) failures += "${e.id}: a step has no why"
        if (right.any { it.sorted() != e.steps.indices.toList() }) failures += "${e.id}: an order misses a step"
        if (right.any { !grader.grade(e, it.joinToString(",")).correct }) failures += "${e.id}: an order is refused"
        if (grader.grade(e, e.start.joinToString(",")).code != Code.WRONG_ORDER) failures += "${e.id}: start"
        failures
    })

    @Test fun powerBiHasTheExercisesAndTryItSteps() {
        val units = content.units(Track.POWERBI)
        assertTrue(units.sumOf { u -> u.exercises.count { it.type == ExerciseType.dax } } >= 28)
        val questions = content.exams(Track.POWERBI).flatMap { it.questions }
        assertTrue(questions.count { it.type == ExerciseType.dax } >= 0.4 * questions.size)
        assertTrue(content.exams(Track.POWERBI).all { it.passPercent == 80 })
        units.forEach {
            assertTrue(it.id, it.tryIt.size in 3..6)
            assertTrue(it.id, it.exercises.size in 5..6)
        }
    }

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

    private fun query(e: Exercise, sql: String) = Database(content.dataset(e.dataset)).use { it.run(sql)!! }

    @Test fun numberAnswersMatchTheDatabase() = check(numbers.mapNotNull { e ->
        val answer = e.answer ?: return@mapNotNull "${e.id}: no answer"
        val tolerance = e.tolerance ?: Grader.DEFAULT_TOLERANCE
        if (e.solution.isEmpty()) return@mapNotNull "${e.id}: no solution"
        val rows = query(e, e.solution).rows
        val real = rows.singleOrNull()?.singleOrNull() as? Number ?: return@mapNotNull "${e.id}: the solution must give one number"
        if (Math.abs(real.toDouble() - answer) > tolerance + 1e-9) return@mapNotNull "${e.id}: says $answer, database says $real"
        if (!grader.grade(e, e.answerText.removeSuffix(" ${e.unit}")).correct) "${e.id}: the shown answer is not accepted" else null
    })

    @Test fun trapsDoNotOverlapTheAnswer() = check(numbers.flatMap { e ->
        val tolerance = e.tolerance ?: Grader.DEFAULT_TOLERANCE
        e.traps.mapNotNull { trap ->
            val allowed = tolerance + (trap.tolerance ?: tolerance)
            if (trap.feedback.isBlank() || Math.abs(trap.value - e.answer!!) <= allowed) "${e.id}: trap ${trap.value}" else null
        }
    })

    @Test fun chartsAndDataTablesHaveSomethingToShow() = check(all.mapNotNull { e ->
        if (e.data.isNotEmpty() && query(e, e.data).rows.size !in 1..40) return@mapNotNull "${e.id}: data table size"
        val chart = e.chart ?: return@mapNotNull null
        val result = query(e, chart.sql)
        val limit = if (chart.kind == ChartKind.bar) 6 else 80
        when {
            e.type != ExerciseType.choice && e.type != ExerciseType.number -> "${e.id}: charts belong to choice and number"
            result.columns.size != 2 || result.rows.size !in 2..limit -> "${e.id}: chart shape ${result.rows.size}"
            result.rows.any { it[1] !is Number || (chart.kind == ChartKind.scatter && it[0] !is Number) } -> "${e.id}: chart values"
            chart.yMin != null && result.rows.any { (it[1] as Number).toDouble() < chart.yMin!! } -> "${e.id}: values under the axis"
            else -> null
        }
    })

    @Test fun choiceSqlRuns() = check(all.filter { it.type == ExerciseType.choice && it.sql.isNotEmpty() }.mapNotNull { e ->
        Database(content.dataset(e.dataset)).use { db ->
            val error = runCatching { db.run(e.sql) }.exceptionOrNull()
            // A question may be about a statement that is meant to fail.
            if (error != null && "constraint" !in error.message.orEmpty()) "${e.id}: ${error.message}" else null
        }
    })

    @Test fun cardExamplesRun() = check(content.units.mapNotNull { u ->
        if (u.track == Track.POWERBI) {
            return@mapNotNull u.card.example.takeIf { it.isNotEmpty() }
                ?.let { runCatching { DaxParser.parse(it) }.exceptionOrNull() }?.let { "${u.id}: ${it.message}" }
        }
        Database(content.dataset(if (u.track == Track.ANALYST) "product" else "shop")).use { db ->
            runCatching { Sql.split(u.card.example).forEach { db.run(it) } }.exceptionOrNull()?.let { "${u.id}: ${it.message}" }
        }
    })

    @Test fun mistakePatternsCompile() {
        all.forEach { e -> e.mistakes.forEach { Regex(it.pattern) }; e.require?.let { Regex(it.pattern) } }
    }

    @Test fun everyWrongQueryGivesExplanations() = check(all.filter { it.explain.isBlank() }.map { it.id })
}
