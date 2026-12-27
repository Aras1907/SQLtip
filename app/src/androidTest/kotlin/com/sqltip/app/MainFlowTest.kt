package com.sqltip.app

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Main flows on a device. These reset the app's progress. */
class MainFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun startClean() {
        rule.runOnUiThread { ViewModelProvider(rule.activity)[AppViewModel::class.java].resetProgress() }
        rule.waitForIdle()
    }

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

    @Test fun profileAsksBeforeReset() {
        rule.onNodeWithContentDescription("Profile").performClick()
        click("Reset progress")
        waitFor("cannot be undone")
        rule.onNodeWithText("Cancel").performClick()
    }
}
