package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Grade
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.progress.Answer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnswerDialog(model: AppViewModel, exercise: Exercise, answer: Answer, grade: Grade?, copy: Pair<String, () -> Unit>?, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().testTag("answer-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Heading("Answer")
            AnswerSheet(model, exercise, answer, grade)
            if (copy != null) GameButton(copy.first, copy.second, Modifier.fillMaxWidth(), secondary = true)
            GameButton("Close", close, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        }
    }
}

private class Checked(val grade: Grade, val expected: QueryResult?)

/** The learner's answer beside the right one. It grades [answer] itself if there is no [grade] yet. */
@Composable
fun AnswerSheet(model: AppViewModel, exercise: Exercise, answer: Answer, grade: Grade?) {
    val checked by produceState<Checked?>(null, exercise.id, answer, grade) {
        value = withContext(Dispatchers.Default) {
            val g = grade ?: model.grade(exercise, answer)
            val query = exercise.type != ExerciseType.choice && exercise.type != ExerciseType.number &&
                exercise.type != ExerciseType.build && exercise.type != ExerciseType.order &&
                exercise.state.isEmpty() && exercise.planQuery.isEmpty()
            Checked(g, g.expected ?: if (query) model.expectedResult(exercise) else null)
        }
    }
    val c = checked ?: return Text("Loading...")
    Column(Modifier.fillMaxWidth().testTag("sheet-${exercise.id}"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (exercise.type) {
            ExerciseType.choice -> ChoiceAnswers(exercise, answer)
            ExerciseType.build, ExerciseType.order -> PickedAnswers(exercise, answer, c.grade)
            else -> WrittenAnswers(exercise, answer, c)
        }
        Text(rich(exercise.explain))
    }
}

/** One above the other, or side by side when there is room. */
@Composable
private fun Compare(mine: (@Composable () -> Unit)?, right: (@Composable () -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val parts = listOfNotNull(mine, right)
        if (maxWidth >= 600.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                parts.forEach { Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { it() } }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                parts.forEach { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { it() } }
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })

@Composable
private fun ChoiceAnswers(exercise: Exercise, answer: Answer) {
    @Composable
    fun option(title: String, i: Int) {
        Heading(title)
        val o = exercise.options.getOrNull(i) ?: return Text("No answer")
        Text(rich(o.text), fontWeight = FontWeight.Bold)
        Text(rich(o.why))
    }
    Compare({ option("Your answer", answer.choice) }, { option("Correct answer", exercise.options.indexOfFirst { it.correct }) })
}

@Composable
private fun PickedAnswers(exercise: Exercise, answer: Answer, grade: Grade) {
    if (!grade.unanswered && !grade.correct) Text(rich(grade.message))
    Compare(
        {
            Heading("Your answer")
            if (answer.text.isBlank()) Text("No answer") else YourAnswer(exercise, answer.text)
        },
        {
            Heading("Correct answer")
            CorrectAnswer(exercise)
        },
    )
}

@Composable
private fun WrittenAnswers(exercise: Exercise, answer: Answer, checked: Checked) {
    val grade = checked.grade
    val number = exercise.type == ExerciseType.number
    val mine = if (exercise.type == ExerciseType.blank) {
        if (answer.blanks.any { it.isNotBlank() }) exercise.assemble(answer.blanks) else ""
    } else answer.text
    // Without a result there is nothing to compare: the message, such as the database's error, stands in its place.
    val failed = !number && grade.actual == null && !grade.unanswered
    if (!failed && !grade.unanswered && !grade.correct) {
        Text(rich(grade.message))
        grade.tip?.let { Text(rich("Tip: $it")) }
    }
    Compare(
        {
            Heading("Your answer")
            if (mine.isBlank()) Text("No answer") else Answered(exercise, mine)
        },
        {
            Heading("Correct answer")
            Answered(exercise, exercise.answerText)
        },
    )
    if (number) {
        Computation(exercise)
        return
    }
    val wanted = checked.expected
    val script = exercise.state.isNotEmpty() || !exercise.planQuery.isEmpty()
    val rows = exercise.state.isNotEmpty()
    val actual = grade.actual
    val (a, e) = if (actual != null && wanted != null && !script) {
        Grader.firstDifference(actual, wanted, exercise.ordered)
    } else null to null
    val changed = if (grade.code == Code.HARDCODED) " on changed data" else ""
    Compare(
        when {
            failed -> ({
                Heading("Your result")
                Text(rich(grade.message), color = MaterialTheme.colorScheme.error)
                grade.tip?.let { Text(rich("Tip: $it")) }
            })
            actual != null -> ({ Result(if (rows) "Rows that should not be there" else "Your result$changed", actual, a) })
            else -> null
        },
        wanted?.let { { Result(if (rows) "Rows that are missing" else "Expected result$changed", it, e) } },
    )
}

/** A result with its row count, and the row at [mark] pointed out in words and with a sign. */
@Composable
private fun Result(title: String, result: QueryResult, mark: Int?) {
    Heading(title)
    val count = "${result.rows.size} ${if (result.rows.size == 1) "row" else "rows"}"
    Text(if (result.truncated) "First $count" else count, style = MaterialTheme.typography.bodySmall)
    ResultTable(result, maxRows = maxOf(50, (mark ?: 0) + 1), mark = mark)
    if (mark != null) Text("Row ${mark + 1} is the first that differs (marked ≠).", style = MaterialTheme.typography.labelLarge)
}
