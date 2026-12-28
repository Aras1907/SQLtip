package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.progress.Rules

@Composable
fun UnitScreen(model: AppViewModel, unit: CourseUnit) {
    val progress by model.repository.progress.collectAsState()
    var index by rememberSaveable(unit.id) {
        mutableIntStateOf(unit.exercises.indexOfFirst { it.id !in progress.solved }.coerceAtLeast(0))
    }
    val exercise = unit.exercises[index]
    ExercisePage(
        model, "${index + 1}/${unit.exercises.size} · ${unit.title}", unit, exercise, "unit:${exercise.id}", review = false,
        done = Rules.solvedCount(progress, unit), total = unit.exercises.size,
        onPrevious = if (index > 0) ({ index-- }) else null,
        onNext = if (index < unit.exercises.lastIndex) ({ index++ }) else null,
        onFinish = { model.back() },
    )
}

@Composable
fun ReviewScreen(model: AppViewModel, ids: List<String>) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val exercise = model.content.exercise(ids[index.coerceIn(ids.indices)])!!
    ExercisePage(
        model, "${index + 1}/${ids.size} · Daily review", null, exercise, "review:${exercise.id}", review = true,
        done = index, total = ids.size,
        onPrevious = null,
        onNext = if (index < ids.lastIndex) ({ index++ }) else null,
        onFinish = { model.back() },
    )
}

@Composable
private fun ExercisePage(
    model: AppViewModel,
    title: String,
    unit: CourseUnit?,
    exercise: Exercise,
    key: String,
    review: Boolean,
    done: Int,
    total: Int,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onFinish: () -> Unit,
) {
    val progress by model.repository.progress.collectAsState()
    val input = rememberAnswer(key, exercise, model::draft, model::setDraft)
    val focus = LocalFocusManager.current
    val tries = progress.tries[exercise.id]
    val grade = model.feedback[key]
    val solved = exercise.id in progress.solved
    var hintShown by rememberSaveable(key) { mutableStateOf(false) }
    var solutionShown by rememberSaveable(key) { mutableStateOf(false) }
    var cardOpen by rememberSaveable(unit?.id) { mutableStateOf(!solved) }

    fun check() {
        focus.clearFocus()
        model.submit(key, exercise, input.answer(), review)
    }

    Page(title, onBack = { model.back() }, bottom = { QuickInsert(input.focused, "Run check", ::check) }, scrollKey = key) {
        LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
        if (unit != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = { cardOpen = !cardOpen }) { Text(if (cardOpen) "Hide concept" else "Show concept") }
                    if (cardOpen) {
                        Text(rich(unit.card.text))
                        CodeBlock(unit.card.example)
                        if (unit.card.note.isNotEmpty()) Text(rich(unit.card.note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
            }
        }
        if (unit != null && unit.advice.isNotEmpty()) Text(unit.advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (solved && !review) Text("Solved. Practising again earns no XP.", style = MaterialTheme.typography.labelLarge)
        Question(exercise, model.content.dataset(exercise.dataset), input, ::check)

        val failures = maxOf(tries?.wrong ?: 0, model.failures[key] ?: 0)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !model.busy, onClick = ::check) { Text(if (model.busy) "Checking..." else "Check") }
            if (exercise.hint.isNotEmpty() && !hintShown) {
                OutlinedButton(onClick = { hintShown = true; if (!review) model.useHint(exercise.id) }) {
                    Text(if (solved || review) "Hint" else "Hint (-${Rules.HINT_COST} XP)")
                }
            }
            if (!solutionShown && (failures >= Rules.REVEAL_AFTER || tries?.revealed == true)) {
                OutlinedButton(onClick = { solutionShown = true; if (review) model.revealInReview(key) else model.reveal(exercise.id) }) { Text("Show solution (no XP)") }
            }
            SchemaButton(model.content.dataset(exercise.dataset))
        }
        if (hintShown) Text(rich("Hint: ${exercise.hint}"))
        if (solutionShown) {
            Text("Solution", style = MaterialTheme.typography.labelLarge)
            Answered(exercise, exercise.answerText)
            if (exercise.type == ExerciseType.number) Computation(exercise)
            Text(rich(exercise.explain))
            input.editor?.let { editor -> TextButton(onClick = { editor.set(exercise.solution) }) { Text("Copy into editor") } }
        }
        if (grade != null) Feedback(exercise, grade)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onPrevious != null) TextButton(onClick = onPrevious) { Text("Previous") }
            val passed = grade?.correct == true || (solved && !review)
            if (onNext != null) {
                if (passed) Button(onClick = onNext) { Text("Next") } else TextButton(onClick = onNext) { Text("Skip") }
            } else if (passed) {
                Button(onClick = onFinish) { Text("Finish") }
            }
        }
        if (unit != null && Rules.complete(progress, unit) && grade?.correct == true) {
            val stars = Rules.stars(progress, unit)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Unit complete", style = MaterialTheme.typography.titleMedium)
                    Stars(stars)
                }
            }
        }
    }
}
