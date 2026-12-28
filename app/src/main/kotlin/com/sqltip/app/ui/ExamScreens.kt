package com.sqltip.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exam
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.progress.ExamResult
import com.sqltip.app.progress.ExamSession
import com.sqltip.app.progress.QuestionResult
import kotlinx.coroutines.delay

@Composable
fun ExamScreen(model: AppViewModel, exam: Exam) {
    val session = model.session?.takeIf { it.examId == exam.id }
    if (session == null) ExamIntro(model, exam) else RunningExam(model, exam, session)
}

@Composable
private fun ExamIntro(model: AppViewModel, exam: Exam) {
    Page(exam.title, onBack = { model.back() }) {
        Text("${exam.questions.size} questions. ${exam.minutes} minutes. Pass mark ${exam.passPercent}%.", style = MaterialTheme.typography.titleMedium)
        Text("No hints and no feedback until you submit. The clock keeps running if you leave the app. Leaving the exam discards the attempt. You can retry as often as you like.")
        Text("Worth ${exam.xp} XP the first time you pass.")
        Button(onClick = { model.startExam(exam) }) { Text("Start exam") }
    }
}

@Composable
private fun RunningExam(model: AppViewModel, exam: Exam, session: ExamSession) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var confirmSubmit by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(session.deadline) {
        while (true) {
            now = System.currentTimeMillis()
            if (session.expired(now)) {
                model.submitExam(timedOut = true)
                break
            }
            delay(250)
        }
    }
    BackHandler { confirmLeave = true }

    val index = session.index.coerceIn(exam.questions.indices)
    val question = exam.questions[index]
    val input = rememberAnswer(
        "exam:${question.id}", question, model::draft, model::setDraft,
        initial = session.answers[question.id],
    ) { model.answer(question.id, it) }
    val focus = LocalFocusManager.current
    fun go(i: Int) {
        focus.clearFocus()
        model.session?.let { model.updateSession(it.copy(index = i)) }
    }

    val seconds = (session.remainingMs(now) + 999) / 1000
    val clock = "%d:%02d".format(seconds / 60, seconds % 60)
    Page(
        exam.title,
        onBack = { confirmLeave = true },
        actions = {
            Text(
                clock,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(end = 16.dp).testTag("timer").semantics { contentDescription = "Time left $clock" },
            )
        },
        bottom = { QuickInsert(input.focused) },
        scrollKey = question.id,
    ) {
        if (model.busy) {
            Text("Grading...", style = MaterialTheme.typography.titleMedium)
            return@Page
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            exam.questions.forEachIndexed { i, q ->
                val answered = session.answers[q.id]?.let { a -> a.text.isNotBlank() && a.text != q.starter || a.blanks.any(String::isNotBlank) || a.choice >= 0 } == true
                FilterChip(
                    selected = i == index,
                    onClick = { go(i) },
                    label = { Text(if (answered) "${i + 1} ✓" else "${i + 1}") },
                    modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = "Question ${i + 1}" + if (answered) ", answered" else "" },
                )
            }
        }
        Text("Question ${index + 1} of ${exam.questions.size}", style = MaterialTheme.typography.labelLarge)
        Question(question, model.content.dataset(question.dataset), input)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (index > 0) OutlinedButton(onClick = { go(index - 1) }) { Text("Previous") }
            if (index < exam.questions.lastIndex) OutlinedButton(onClick = { go(index + 1) }) { Text("Next") }
            SchemaButton(model.content.dataset(question.dataset))
        }
        Button(onClick = { focus.clearFocus(); confirmSubmit = true }) { Text("Submit exam") }
    }

    if (confirmLeave) Confirm(
        "Leave the exam?", "This attempt and its answers will be discarded.", "Leave", "Stay",
        onDismiss = { confirmLeave = false },
    ) {
        confirmLeave = false
        model.leaveExam()
    }
    if (confirmSubmit) Confirm(
        "Submit the exam?", "You cannot change your answers afterwards.", "Submit", "Keep working",
        onDismiss = { confirmSubmit = false },
    ) {
        confirmSubmit = false
        model.submitExam(timedOut = false)
    }
}

@Composable
fun Confirm(title: String, text: String, yes: String, no: String, onDismiss: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text(yes) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(no) } },
    )
}

@Composable
fun ResultScreen(model: AppViewModel, result: ExamResult) {
    val exam = model.content.exam(result.examId) ?: return
    Page("${exam.title} results", onBack = { model.home() }) {
        BackHandler { model.home() }
        Verdict(result.passed, if (result.passed) "Passed with ${result.percent}%" else "Not passed: ${result.percent}%")
        if (result.timedOut) Text("Time ran out, so your answers were submitted as they were.")
        Text(
            if (result.passed) "You earned the ${exam.title.removeSuffix(" exam")} medal."
            else "You need ${exam.passPercent}%. Read the review, then try again."
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { model.home() }) { Text("Home") }
            if (!result.passed) OutlinedButton(onClick = { model.replace("exam/${exam.id}") }) { Text("Retry") }
        }
        result.questions.forEachIndexed { i, q ->
            val exercise = model.content.exercise(q.id) ?: return@forEachIndexed
            Review(i + 1, exercise, model.content.dataset(exercise.dataset), q)
        }
    }
}

@Composable
private fun Verdict(good: Boolean, text: String) {
    val color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (good) Icons.Filled.CheckCircle else Icons.Filled.Warning, contentDescription = null, tint = color)
        Text(text, style = MaterialTheme.typography.titleLarge, color = color)
    }
}

@Composable
private fun Review(number: Int, exercise: Exercise, dataset: Dataset, result: QuestionResult) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Verdict(result.correct, "$number. " + if (result.correct) "Correct" else "Wrong")
            Text(rich(exercise.prompt))
            Figures(exercise, dataset)
            if (exercise.sql.isNotEmpty()) CodeBlock(exercise.sql)
            Text("Your answer", style = MaterialTheme.typography.labelLarge)
            val answer = result.answer
            val yours = when (exercise.type) {
                ExerciseType.choice -> exercise.options.getOrNull(answer.choice)?.text.orEmpty()
                ExerciseType.blank -> if (answer.blanks.all(String::isBlank)) "" else exercise.assemble(answer.blanks)
                else -> answer.text
            }
            if (yours.isBlank()) Text("No answer") else Answered(exercise, yours)
            if (!result.correct) Text(rich(result.message))
            Text("Expected answer", style = MaterialTheme.typography.labelLarge)
            Answered(exercise, exercise.answerText)
            if (exercise.type == ExerciseType.number) Computation(exercise)
            Text(rich(exercise.explain))
        }
    }
}

/** An answer as it is shown in solutions and reviews: SQL as code, everything else as text. */
@Composable
fun Answered(exercise: Exercise, text: String) {
    if (exercise.type == ExerciseType.choice || exercise.type == ExerciseType.number) Text(rich(text)) else CodeBlock(text)
}

/** One way to get a number answer from the data. */
@Composable
fun Computation(exercise: Exercise) {
    if (exercise.solution.isEmpty()) return
    Text("One way to compute it", style = MaterialTheme.typography.labelLarge)
    CodeBlock(exercise.solution)
}
