package com.sqltip.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import com.sqltip.app.content.Track
import com.sqltip.app.progress.Rules
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Main flows on a device. These reset the app's progress. */
class MainFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun startClean() {
        rule.runOnUiThread {
            model().resetProgress()
            model().chooseTrack(Track.SQL)
        }
        rule.waitForIdle()
    }

    private fun model() = ViewModelProvider(rule.activity)[AppViewModel::class.java]

    private fun waitFor(text: String) = rule.waitUntil(15_000) {
        rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    private fun submit(sql: String) {
        rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(sql)
        click("Check")
    }

    @Test fun wrongThenRightAnswer() {
        click("1. Select, alias, distinct")
        submit("SELECT name, price FORM products")
        waitFor("typo for FROM")
        submit("SELECT name, price FROM products")
        waitFor("Correct")
    }

    @Test fun sandboxSurvivesARunawayQuery() {
        rule.onNodeWithText("Sandbox").performClick()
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
        rule.onNodeWithText("Sandbox").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("SELECT 'kept'")
        rule.activityRule.scenario.recreate()
        waitFor("SELECT 'kept'")
    }

    @Test fun analystNumberExerciseAndTrackSurviveRecreation() {
        click("Data analyst")
        click("1. Questions and metrics")
        click("Skip")
        click("Skip")
        submit("84")
        waitFor("orders per 100 users")
        submit("31,0 %")
        waitFor("Correct")
        rule.runOnUiThread { model().home() }
        rule.activityRule.scenario.recreate()
        waitFor("1. Questions and metrics")
    }

    @Test fun analystChartIsDrawnWithATextAlternative() {
        rule.runOnUiThread {
            val model = model()
            model.repository.update { start ->
                model.content.units(Track.ANALYST).take(3).flatMap { it.exercises }
                    .fold(start) { p, e -> Rules.recordSolved(p, e, 1, model.today()) }
            }
            model.chooseTrack(Track.ANALYST)
        }
        click("4. Charts")
        rule.waitUntil(15_000) { rule.onAllNodes(hasContentDescription("Bar chart: Revenue in 2025.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("chart").performScrollTo().assertIsDisplayed()
    }

    @Test fun profileAsksBeforeReset() {
        rule.onNodeWithContentDescription("Profile").performClick()
        click("Reset progress")
        waitFor("cannot be undone")
        rule.onNodeWithText("Cancel").performClick()
    }
}
