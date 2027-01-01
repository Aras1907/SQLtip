package com.sqltip.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.material3.Card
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
import com.sqltip.app.progress.Rules
import kotlinx.coroutines.delay

@Composable
fun ExamScreen(model: AppViewModel, exam: Exam) = Accented(exam.id) {
    val session = model.session?.takeIf { it.examId == exam.id }
    if (session == null) ExamIntro(model, exam) else RunningExam(model, exam, session)
}

@Composable
private fun ExamIntro(model: AppViewModel, exam: Exam) {
    Page(
        exam.title, onClose = { model.back() },
        bottom = { ActionBar { GameButton("Start exam", { model.startExam(exam) }, Modifier.fillMaxWidth()) } },
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Mascot(Mood.IDLE, 140.dp, boss = LocalAccent.current) }
        Text("${exam.questions.size} questions. ${exam.minutes} minutes. Pass mark ${exam.passPercent}%.", style = MaterialTheme.typography.titleMedium)
        Text("No hints and no feedback until you submit. The clock keeps running if you leave the app. If you leave the exam, this attempt is deleted. You can try again as often as you like.")
        Text("Worth ${exam.xp} XP the first time you pass.")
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
        onClose = { confirmLeave = true },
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            exam.questions.forEachIndexed { i, q ->
                val answered = session.answers[q.id]?.let { a -> a.text.isNotBlank() && a.text != q.starter || a.blanks.any(String::isNotBlank) || a.choice >= 0 } == true
                QuestionChip(i + 1, answered, i == index) { go(i) }
            }
        }
        Text("Question ${index + 1} of ${exam.questions.size}", style = MaterialTheme.typography.labelLarge)
        Question(question, model.content.dataset(question.dataset), input)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (index > 0) OutlinedButton(onClick = { go(index - 1) }) { Text("Previous") }
            if (index < exam.questions.lastIndex) OutlinedButton(onClick = { go(index + 1) }) { Text("Next") }
            ReferenceButton(model.content.dataset(question.dataset), question)
        }
        GameButton("Submit exam", { focus.clearFocus(); confirmSubmit = true }, Modifier.fillMaxWidth())
    }

    if (confirmLeave) Confirm(
        "Leave the exam?", "This attempt and its answers will be deleted.", "Leave", "Stay",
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
private fun QuestionChip(number: Int, answered: Boolean, selected: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.clip(shape).selectable(selected, role = Role.Tab, onClick = onClick)
            .background(if (selected) accent.fill else if (answered) accent.soft else colors.surfaceContainerLow, shape)
            .border(2.dp, if (selected || answered) accent.fill else colors.outlineVariant, shape)
            .heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 6.dp)
            .semantics { contentDescription = "Question $number" + if (answered) ", answered" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (answered) "$number ✓" else "$number", style = MaterialTheme.typography.titleSmall, color = if (selected) accent.on else colors.onSurface)
    }
}

/** The boss's health after the attempt: it drains by the score, and the mark shows what defeats it. */
@Composable
private fun HealthBar(percent: Int, passPercent: Int) {
    val drain = once(Unit, 900, 200).value
    val accent = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val left = 100 - (percent * drain)
    Canvas(Modifier.fillMaxWidth().height(22.dp).testTag("health").semantics { contentDescription = "Boss health ${100 - percent}%" }) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(colors.surfaceContainerHighest, cornerRadius = r)
        if (left > 0f) drawRoundRect(accent.fill, size = Size((size.width * left / 100f).coerceAtLeast(size.height), size.height), cornerRadius = r)
        val mark = size.width * (100 - passPercent) / 100f
        drawRect(colors.onSurface, Offset(mark - 1.5.dp.toPx(), -3.dp.toPx()), Size(3.dp.toPx(), size.height + 6.dp.toPx()))
    }
}

@Composable
fun ResultScreen(model: AppViewModel, result: ExamResult) {
    val exam = model.content.exam(result.examId) ?: return
    Accented(exam.id) {
        val view = LocalView.current
        var buzzed by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!buzzed) view.buzz(result.passed)
            buzzed = true
        }
        Page("${exam.title} results", onClose = { model.home() }) {
            BackHandler { model.home() }
            val right = result.questions.count { it.correct }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Mascot(if (result.passed) Mood.DEFEATED else Mood.IDLE, 120.dp, boss = LocalAccent.current)
            }
            HealthBar(result.percent, exam.passPercent)
            Text(
                if (result.passed) "Boss defeated!" else "The boss still stands: ${Rules.needed(exam) - right} more right answer(s) would beat it.",
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Verdict(result.passed, if (result.passed) "Passed with ${result.percent}%" else "Not passed: ${result.percent}%")
            if (result.timedOut) Text("Time ran out, so your answers were submitted as they were.")
            Text(
                if (result.passed) "You earned the ${exam.title.removeSuffix(" exam")} medal."
                else "You need ${exam.passPercent}%. Read the review, then try again."
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GameButton("Home", { model.home() })
                if (!result.passed) GameButton("Retry", { model.replace("exam/${exam.id}") }, secondary = true)
            }
            result.questions.forEachIndexed { i, q ->
                val exercise = model.content.exercise(q.id) ?: return@forEachIndexed
                Review(model, i + 1, exercise, model.content.dataset(exercise.dataset), q)
            }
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
private fun Review(model: AppViewModel, number: Int, exercise: Exercise, dataset: Dataset, result: QuestionResult) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Verdict(result.correct, "$number. " + if (result.correct) "Correct" else "Wrong")
            Text(rich(exercise.prompt))
            Figures(exercise, dataset)
            if (exercise.sql.isNotEmpty()) CodeBlock(exercise.sql)
            // A right answer needs no comparison; every other one gets the same sheet as in a lesson.
            if (result.correct) {
                val answer = result.answer
                Text("Your answer", style = MaterialTheme.typography.labelLarge)
                if (exercise.isPowerBiTask) YourAnswer(exercise, answer.text) else Answered(
                    exercise,
                    when (exercise.type) {
                        ExerciseType.choice -> exercise.options.getOrNull(answer.choice)?.text.orEmpty()
                        ExerciseType.blank -> exercise.assemble(answer.blanks)
                        else -> answer.text
                    },
                )
                Text(rich(exercise.explain))
            } else {
                AnswerSheet(model, exercise, result.answer, null)
            }
        }
    }
}

/** An answer as it is shown in solutions and reviews: SQL as code, everything else as text. */
@Composable
fun Answered(exercise: Exercise, text: String) {
    if (exercise.type == ExerciseType.choice || exercise.type == ExerciseType.number) Text(rich(text))
    else CodeBlock(text, dax = exercise.type == ExerciseType.dax)
}

/** One way to get a number answer from the data. */
@Composable
fun Computation(exercise: Exercise) {
    if (exercise.solution.isEmpty()) return
    Text("One way to compute it", style = MaterialTheme.typography.labelLarge)
    CodeBlock(exercise.solution)
}
