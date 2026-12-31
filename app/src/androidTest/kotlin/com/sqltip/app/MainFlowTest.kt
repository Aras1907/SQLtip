package com.sqltip.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.content.Track
import com.sqltip.app.progress.Answer
import com.sqltip.app.progress.Rules
import com.sqltip.app.ui.motionOverride
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Main flows on a device. These reset the app's progress. */
class MainFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun startClean() {
        rule.runOnUiThread {
            motionOverride = null
            model().resetProgress()
            model().chooseTrack(Track.SQL)
        }
        rule.waitForIdle()
    }

    @After fun restoreMotion() {
        motionOverride = null
    }

    private fun model() = ViewModelProvider(rule.activity)[AppViewModel::class.java]

    private fun exists(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun tagged(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()

    private fun waitFor(text: String) = rule.waitUntil(15_000) { exists(text) }

    private fun click(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    /** For buttons in a bar or a panel, which do not scroll. */
    private fun press(text: String) = rule.onNodeWithText(text).performClick()

    private fun tab(route: String) = rule.onNodeWithTag("tab-$route").performClick()

    private fun tapNode(id: String) {
        rule.onNodeWithTag("map").performScrollToNode(hasTestTag("node-$id"))
        rule.onNodeWithTag("node-$id").performClick()
    }

    private fun openUnit(id: String) {
        tapNode(id)
        rule.onNodeWithTag("sheet-start").performClick()
        rule.waitForIdle()
        if (tagged("begin").isNotEmpty()) rule.onNodeWithTag("begin").performClick()
    }

    /** With the keyboard open the run button of the quick-insert row stands in for Check. */
    private fun check() {
        rule.waitForIdle()
        if (exists("Check")) press("Check") else rule.onNodeWithContentDescription("Run check").performClick()
    }

    private fun submit(sql: String) {
        rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(sql)
        check()
    }

    private fun answerRight(e: Exercise) {
        when (e.type) {
            ExerciseType.choice -> rule.onNodeWithTag("option${e.options.indexOfFirst { it.correct }}").performScrollTo().performClick()
            ExerciseType.blank -> e.blanks.forEachIndexed { i, b -> rule.onNodeWithTag("gap${i + 1}").performScrollTo().performTextReplacement(b) }
            ExerciseType.build -> e.answers.first().forEachIndexed { i, n -> pick(i, n) }
            // Move each step up with its button until it stands where it belongs.
            ExerciseType.order -> e.steps.forEachIndexed { target, step ->
                while (!stands(target, step.text)) rule.onNodeWithContentDescription("Move up: ${step.text}").performScrollTo().performClick()
            }
            else -> rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(e.solution)
        }
        check()
    }

    private fun pick(slot: Int, option: Int) {
        rule.onNodeWithTag("slot$slot").performScrollTo().performClick()
        rule.onNodeWithTag("pick$option").performScrollTo().performClick()
    }

    private fun stands(place: Int, step: String) =
        rule.onAllNodes(hasTestTag("step$place") and hasAnyDescendant(hasContentDescription("Move up: $step"))).fetchSemanticsNodes().isNotEmpty()

    /** Opens unit b11 (two measures at least, a build and an order task) with everything before it done. */
    private fun openPowerBiUnit(): List<Exercise> {
        val content = model().content
        solve(content.units(Track.POWERBI).take(10).flatMap { u -> u.exercises.map { it.id } })
        rule.runOnUiThread {
            val model = model()
            listOf("bi-1", "bi-2").forEach { id ->
                model.repository.update { Rules.recordExam(it, content.exam(id)!!, 100, System.currentTimeMillis(), model.today()) }
            }
            model.chooseTrack(Track.POWERBI)
        }
        openUnit("b11")
        return content.unit("b11")!!.exercises
    }

    @Test fun powerBiOrderBuildAndMeasureFeedback() {
        val (order, build, measure) = openPowerBiUnit()
        rule.onNodeWithContentDescription("Move up: ${order.steps[order.start.last()].text}").performScrollTo().performClick()
        check()
        waitFor("first one out of place")
        press("Try again")
        answerRight(order)
        waitFor("Correct")
        press("Continue")
        build.slots.indices.forEach { i -> pick(i, build.slots[i].options.indices.first { n -> build.answers.none { it[i] == n } }) }
        check()
        waitFor("Change “")
        press("Try again")
        // The choices are a draft: they are still there after the activity is made again.
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        answerRight(build)
        waitFor("Correct")
        press("Continue")
        submit("SUM(Sales[Amont])")
        waitFor("Amount")
        press("Try again")
        answerRight(measure)
        waitFor("Correct")
    }

    @Test fun powerBiAnswerSheetFillsInEveryKindOfTask() {
        val (order, _, _) = openPowerBiUnit()
        fun sheetThen(copy: String) {
            waitFor("Show answer (no XP)")
            press("Show answer (no XP)")
            rule.waitUntil(15_000) { exists("Correct answer") }
            click(copy)
            rule.waitUntil(15_000) { tagged("answer-sheet").isEmpty() }
            check()
            waitFor("Correct")
            press("Continue")
        }
        rule.onNodeWithContentDescription("Move up: ${order.steps[order.start.last()].text}").performScrollTo().performClick()
        check()
        sheetThen("Show in this order")
        waitFor("2/6")
        model().content.unit("b11")!!.exercises[1].let { b ->
            b.slots.indices.forEach { i -> pick(i, b.slots[i].options.indices.first { n -> b.answers.none { it[i] == n } }) }
        }
        check()
        sheetThen("Fill in the answer")
        waitFor("3/6")
        submit("COUNTROWS(Sales)")
        waitFor("Show answer (no XP)")
        press("Show answer (no XP)")
        rule.waitUntil(15_000) { exists("Your result") && exists("Expected result") }
        click("Copy into editor")
        rule.waitUntil(15_000) { tagged("answer-sheet").isEmpty() }
        check()
        waitFor("Correct")
        listOf("b11-1", "b11-2", "b11-3").forEach { assert(model().repository.progress.value.solved.getValue(it).xp == 0) }
    }

    @Test fun powerBiDataModelShowsEveryTableWithItsRowCount() {
        openPowerBiUnit()
        click("Data model")
        waitFor("Relationships")
        rule.waitUntil(15_000) { tagged("datamodel").isNotEmpty() }
        rule.onNodeWithTag("datamodel").performScrollToNode(hasText("1400 rows, the first 50 shown"))
        rule.onNodeWithTag("datamodel").performScrollToNode(hasText("Show all 1400 rows"))
        press("Show all 1400 rows")
        rule.onNodeWithTag("datamodel").performScrollToNode(hasText("Store", substring = false))
    }

    @Test fun powerBiExamWithEveryNewTypeIsPassed() {
        val content = model().content
        val exam = content.exam("bi-2")!!
        solve(exam.units.flatMap { id -> content.unit(id)!!.exercises.map { it.id } })
        rule.runOnUiThread {
            val model = model()
            model.repository.update { Rules.recordExam(it, content.exam("bi-1")!!, 100, System.currentTimeMillis(), model.today()) }
            model.chooseTrack(Track.POWERBI)
        }
        tapNode("bi-2")
        press("Start exam")
        rule.runOnUiThread {
            exam.questions.forEach { q ->
                val text = when (q.type) {
                    ExerciseType.build -> q.answers.first().joinToString(",")
                    ExerciseType.order -> q.steps.indices.joinToString(",")
                    else -> q.solution
                }
                model().answer(q.id, Answer(text, q.blanks, q.options.indexOfFirst { it.correct }))
            }
            model().submitExam(timedOut = false)
        }
        rule.waitUntil(60_000) { exists("Passed with 100%") || exists("Boss defeated!") }
    }

    private fun solve(ids: List<String>) = rule.runOnUiThread {
        val model = model()
        model.repository.update { start ->
            ids.fold(start) { p, id -> Rules.recordSolved(p, model.content.exercise(id)!!, System.currentTimeMillis(), model.today()) }
        }
    }

    @Test fun wrongThenRightAnswer() {
        openUnit("u01")
        submit("SELECT name, price FORM products")
        waitFor("typo for FROM")
        rule.onNodeWithText("Not quite").assertIsDisplayed()
        press("Try again")
        assert(tagged("feedback").isEmpty())
        press("Show feedback")
        waitFor("typo for FROM")
        press("Try again")
        submit("SELECT name, price FROM products")
        waitFor("Correct")
        rule.onNodeWithText("+20 XP").assertIsDisplayed()
        press("Continue")
        waitFor("2/6")
    }

    @Test fun comboThenLevelCompleteAndLevelUp() {
        val unit = model().content.unit("u01")!!
        solve(unit.exercises.take(4).map { it.id })
        // Just under level 3 (150 XP), so that finishing the unit crosses it.
        rule.runOnUiThread {
            val model = model()
            model.repository.update { p -> p.copy(reviewed = (1..(145 - Rules.xp(p)) / 5).associate { "x$it" to 1L }) }
        }
        openUnit("u01")
        waitFor("5/6")
        answerRight(unit.exercises[4])
        waitFor("Correct")
        assert(tagged("combo").isEmpty())
        press("Continue")
        waitFor("6/6")
        answerRight(unit.exercises[5])
        rule.waitUntil(15_000) { tagged("combo").isNotEmpty() }
        rule.onNodeWithText("combo x2").assertIsDisplayed()
        press("Continue")
        waitFor("Level complete")
        waitFor("XP in this level")
        rule.onNodeWithTag("level-up").assertExists()
        press("Back to map")
        rule.onNodeWithTag("node-u02").assertIsDisplayed()
    }

    @Test fun aFinishedLevelCanBePlayedAgainForABetterResult() {
        val unit = model().content.unit("u01")!!
        rule.runOnUiThread {
            val model = model()
            model.repository.update { start -> unit.exercises.fold(start) { p, e -> Rules.recordWrong(p, e.id, 1, model.today()) } }
        }
        solve(unit.exercises.map { it.id })
        fun stars() = Rules.stars(model().repository.progress.value, unit)
        assert(stars() == 2)
        openUnit("u01")
        waitFor("New round")
        unit.exercises.forEachIndexed { i, e ->
            waitFor("${i + 1}/${unit.exercises.size}")
            // The round survives the activity being recreated.
            if (i == 2) rule.activityRule.scenario.recreate()
            answerRight(e)
            waitFor("Correct")
            press("Continue")
        }
        waitFor("Level complete")
        assert(stars() == 3)
        press("Back to map")
        openUnit("u01")
        waitFor("New round")
        assert(model().attempts.values.none { it.solved })
    }

    @Test fun tabsAndBackReturnToTheMap() {
        tab("practice")
        rule.onNodeWithText("Daily review").assertIsDisplayed()
        tab("trophies")
        rule.onNodeWithText("Boss trophies").assertIsDisplayed()
        tab("profile")
        rule.onNodeWithText("Rookie").assertIsDisplayed()
        rule.onNodeWithTag("tab-profile").assertIsSelected()
        rule.activityRule.scenario.recreate()
        rule.onNodeWithTag("tab-profile").assertIsSelected()
        Espresso.pressBack()
        rule.onNodeWithTag("tab-home").assertIsSelected()
        rule.onNodeWithTag("map").assertIsDisplayed()
    }

    @Test fun aLockedNodeSaysWhatOpensIt() {
        tapNode("u02")
        waitFor("Finish Select, alias, distinct to unlock.")
        assert(tagged("sheet-start").isEmpty())
    }

    @Test fun closeAndBackLeaveALesson() {
        openUnit("u01")
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithTag("map").assertIsDisplayed()
        openUnit("u01")
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        rule.onNodeWithTag("map").assertIsDisplayed()
    }

    @Test fun theAnswerSheetOpensFromAWrongAnswerAndTypingGoesOn() {
        openUnit("u01")
        submit("SELECT name FROM products")
        press("Show answer (no XP)")
        rule.waitUntil(15_000) { exists("Correct answer") && exists("Expected result") }
        rule.onNodeWithTag("answer-sheet").assertExists()
        rule.activityRule.scenario.recreate()
        rule.waitUntil(15_000) { exists("Correct answer") }
        click("Close")
        rule.waitUntil(15_000) { tagged("answer-sheet").isEmpty() }
        press("Try again")
        submit("SELECT name, price FROM products")
        waitFor("Correct")
        assert(!exists("Show answer"))
        assert(model().repository.progress.value.solved.getValue("u01-1").xp == 0)
    }

    @Test fun bossFightFailAndPassAndLeaving() {
        val exam = model().content.exam("bronze")!!
        solve(exam.units.flatMap { id -> model().content.unit(id)!!.exercises.map { it.id } })
        tapNode("bronze")
        press("Start exam")
        Espresso.pressBack()
        waitFor("Leave the exam?")
        press("Stay")
        rule.onNodeWithTag("timer").assertExists()
        rule.onNodeWithContentDescription("Close").performClick()
        waitFor("Leave the exam?")
        press("Leave")
        rule.onNodeWithTag("map").assertIsDisplayed()

        tapNode("bronze")
        press("Start exam")
        click("Submit exam")
        press("Submit")
        waitFor("Not passed: 0%")
        waitFor("5 more right answer(s)")
        rule.onNodeWithContentDescription("Boss health 100%").assertExists()
        // Every empty question has its sheet.
        rule.waitUntil(30_000) { exam.questions.all { tagged("sheet-${it.id}").isNotEmpty() } }
        click("Retry")
        press("Start exam")
        rule.runOnUiThread {
            exam.questions.forEach { q ->
                model().answer(q.id, Answer(q.solution, q.blanks, q.options.indexOfFirst { it.correct }))
            }
            model().submitExam(timedOut = false)
        }
        waitFor("Boss defeated!")
        rule.onNodeWithContentDescription("Boss health 0%").assertExists()
    }

    @Test fun questsFollowTodaysWork() {
        tab("practice")
        rule.onNodeWithText("0/5").assertExists()
        solve(listOf("u01-1"))
        rule.waitForIdle()
        rule.onNodeWithText("1/5").assertExists()
        rule.onNodeWithText("20/50").assertExists()
    }

    private fun landed() = rule.onAllNodes(hasTestTag("star-landed"), useUnmergedTree = true)

    /** Opens the level-complete screen with the animation clock stopped. */
    private fun finishUnitWithTheClockStopped(reduced: Boolean) {
        rule.runOnUiThread { motionOverride = reduced }
        val unit = model().content.unit("u01")!!
        solve(unit.exercises.dropLast(1).map { it.id })
        openUnit("u01")
        answerRight(unit.exercises.last())
        waitFor("Continue")
        rule.mainClock.autoAdvance = false
        press("Continue")
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
    }

    @Test fun reducedMotionShowsTheEndStateAtOnce() {
        finishUnitWithTheClockStopped(reduced = true)
        landed().assertCountEquals(3)
        rule.mainClock.autoAdvance = true
    }

    @Test fun starsOtherwiseLandOneByOne() {
        finishUnitWithTheClockStopped(reduced = false)
        landed().assertCountEquals(0)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        landed().assertCountEquals(3)
    }

    @Test fun sandboxSurvivesARunawayQuery() {
        tab("practice")
        click("Open sandbox")
        rule.onNode(hasSetTextAction()).performTextReplacement(
            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) SELECT count(*) FROM n"
        )
        click("Run")
        waitFor("ran longer than")
        rule.onNode(hasSetTextAction()).performTextReplacement("SELECT 41 + 1")
        click("Run")
        waitFor("1 row(s).")
    }

    @Test fun textSurvivesRecreation() {
        tab("practice")
        click("Open sandbox")
        rule.onNode(hasSetTextAction()).performTextReplacement("SELECT 'kept'")
        rule.activityRule.scenario.recreate()
        waitFor("SELECT 'kept'")
    }

    @Test fun analystNumberExerciseAndTrackSurviveRecreation() {
        press("Analyst")
        openUnit("a01")
        click("Skip")
        click("Skip")
        submit("84")
        waitFor("orders per 100 users")
        press("Try again")
        submit("31,0 %")
        waitFor("Correct")
        rule.runOnUiThread { model().home() }
        rule.activityRule.scenario.recreate()
        waitFor("1. Questions and metrics")
    }

    @Test fun analystChartIsDrawnWithATextAlternative() {
        solve(model().content.units(Track.ANALYST).take(3).flatMap { u -> u.exercises.map { it.id } })
        rule.runOnUiThread { model().chooseTrack(Track.ANALYST) }
        openUnit("a04")
        rule.waitUntil(15_000) { rule.onAllNodes(hasContentDescription("Bar chart: Revenue in 2025.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("chart").performScrollTo().assertIsDisplayed()
    }

    @Test fun everyTabOffersLogInAndTheScreenCanBeLeftAsAGuest() {
        for (tab in listOf("home", "practice", "trophies", "profile")) {
            tab(tab)
            rule.onNodeWithTag("header-login").assertIsDisplayed()
        }
        rule.onNodeWithTag("header-login").performClick()
        rule.onNodeWithTag("submit-login").performScrollTo().performClick()
        waitFor("Enter your email and password.")
        rule.onNodeWithTag("mode-create").performScrollTo().performClick().assertIsSelected()
        assert(!exists("Forgot password?"))
        rule.onNodeWithTag("password").performScrollTo().performTextReplacement("abc123")
        rule.onNodeWithContentDescription("Show password", useUnmergedTree = true).performClick()
        rule.onNodeWithContentDescription("Hide password", useUnmergedTree = true).assertIsDisplayed()
        click("Continue as guest")
        rule.onNodeWithTag("account").assertIsDisplayed()
    }

    @Test fun profileAsksBeforeReset() {
        tab("profile")
        click("Reset progress")
        waitFor("cannot be undone")
        press("Cancel")
    }

    @Test fun theSchemaShowsEveryRow() {
        rule.runOnUiThread { model().chooseTrack(Track.ANALYST) }
        rule.waitForIdle()
        openUnit("a01")
        click("Schema")
        rule.waitUntil(15_000) { tagged("schema").isNotEmpty() }
        val schema = rule.onNodeWithTag("schema")
        schema.performScrollToNode(hasTestTag("table-experiment"))
        rule.onNodeWithTag("table-experiment").assertTextContains("First 50 of 400 rows", substring = true).performClick()
        schema.performScrollToNode(hasText("Show all 400 rows"))
        press("Show all 400 rows")
        rule.waitUntil(15_000) { !exists("Show all 400 rows") }
        schema.performScrollToNode(hasTestTag("row-experiment-399"))
        rule.onNodeWithTag("row-experiment-399").assertIsDisplayed()
        // The tables after the long one are still there.
        schema.performScrollToNode(hasTestTag("table-users"))
        rule.onNodeWithTag("table-users").assertIsDisplayed()
    }
}
