package com.sqltip.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.content.Track
import com.sqltip.app.progress.Rules

private fun chapterOf(model: AppViewModel, unit: CourseUnit) =
    Rules.chapters(model.content, unit.track).firstOrNull { unit in it.units }?.exam?.id

@Composable
fun UnitScreen(model: AppViewModel, unit: CourseUnit) = Accented(chapterOf(model, unit)) {
    val progress by model.repository.progress.collectAsState()
    var index by rememberSaveable(unit.id) {
        mutableIntStateOf(unit.exercises.indexOfFirst { it.id !in progress.solved }.coerceAtLeast(0))
    }
    // As the lesson was entered, to know what happened during it.
    val startLevel = rememberSaveable(unit.id) { Rules.level(Rules.xp(progress)) }
    val wasComplete = rememberSaveable(unit.id) { Rules.complete(progress, unit) }
    var briefing by rememberSaveable(unit.id) { mutableStateOf(Rules.solvedCount(progress, unit) == 0) }
    var begun by rememberSaveable(unit.id) { mutableStateOf(!briefing) }
    var finished by rememberSaveable(unit.id) { mutableStateOf(false) }
    when {
        finished -> LevelComplete(model, unit, startLevel)
        briefing -> Briefing(model, unit, begun) { briefing = false; begun = true }
        else -> {
            val exercise = unit.exercises[index]
            val replay = exercise.id in model.attempts
            fun done(id: String) = model.attempts[id]?.solved ?: (id in progress.solved)
            fun unsolved(from: Int) = (unit.exercises.indices.drop(from) + unit.exercises.indices.take(from))
                .firstOrNull { !done(unit.exercises[it].id) }
            ExercisePage(
                model, "${index + 1}/${unit.exercises.size} · ${unit.title}", exercise, "unit:${exercise.id}", review = false,
                segments = unit.exercises.map { done(it.id) }, index = index,
                actions = { TextButton(onClick = { briefing = true }) { Text("Briefing") } },
                onPrevious = if (index > 0) ({ index-- }) else null,
                onNext = if (index < unit.exercises.lastIndex) ({ index++ }) else null,
                onContinue = {
                    val open = unsolved(index + 1)
                    val all = unit.exercises.all { done(it.id) }
                    when {
                        all && (replay || !wasComplete) -> finished = true
                        !all && open != null -> index = open
                        index < unit.exercises.lastIndex -> index++
                        else -> model.back()
                    }
                    model.feedback.remove("unit:${exercise.id}")
                },
            )
        }
    }
}

/** What to know before the first exercise; it can be reopened during the lesson. */
@Composable
private fun Briefing(model: AppViewModel, unit: CourseUnit, reopened: Boolean, done: () -> Unit) {
    if (reopened) androidx.activity.compose.BackHandler(onBack = done)
    Page(
        "Briefing", onClose = { if (reopened) done() else model.back() },
        bottom = { ActionBar { GameButton(if (reopened) "Back to exercise" else "Start", done, Modifier.fillMaxWidth().testTag("begin")) } },
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Mascot(Mood.IDLE, 80.dp) }
        Text(unit.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        GameCard {
            Text(rich(unit.card.text))
            if (unit.card.example.isNotEmpty()) CodeBlock(unit.card.example, dax = unit.track == Track.POWERBI)
            if (unit.card.note.isNotEmpty()) Text(rich(unit.card.note), style = MaterialTheme.typography.bodySmall)
        }
        if (unit.advice.isNotEmpty()) Text(unit.advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TryIt(unit)
    }
}

/** A bar for the main button, above the keyboard and the system bar. */
@Composable
fun ActionBar(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) { content() }

@Composable
private fun LevelComplete(model: AppViewModel, unit: CourseUnit, startLevel: Int) {
    val progress by model.repository.progress.collectAsState()
    val view = LocalView.current
    var buzzed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!buzzed) view.buzz(true)
        buzzed = true
    }
    val level = Rules.level(Rules.xp(progress))
    val streak = Rules.streak(progress.activeDays.keys, model.today())
    val next = Rules.current(progress, model.content, unit.track)
    Box(Modifier.fillMaxSize()) {
        Page(
            "Level complete", onClose = { model.back() },
            bottom = {
                ActionBar {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (next != null) GameButton(
                            if (model.content.exam(next) != null) "Face the boss" else "Next level",
                            { model.replace((if (model.content.exam(next) != null) "exam/" else "unit/") + next) },
                            Modifier.fillMaxWidth(),
                        )
                        GameButton("Back to map", { model.home() }, Modifier.fillMaxWidth(), secondary = true)
                    }
                }
            },
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Mascot(Mood.CELEBRATING, 96.dp)
                Text("Level complete", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(unit.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                val best = Rules.stars(progress, unit)
                val round = unit.exercises.mapNotNull { model.attempts[it.id] }
                val stars = if (round.isEmpty()) best else Rules.roundStars(round)
                Stars(stars, 52.dp, landing = true)
                if (stars < best) Text("Your best stays $best of 3 stars.", style = MaterialTheme.typography.bodySmall)
                Text("+${Rules.unitXp(progress, unit)} XP in this level", style = MaterialTheme.typography.titleLarge, color = LocalAccent.current.fill)
                if (level > startLevel) Text(
                    "Level up! You are level $level, ${Rules.rank(level)}.", style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center, color = LocalAccent.current.on,
                    modifier = Modifier.background(LocalAccent.current.fill, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 8.dp).testTag("level-up"),
                )
                Text("$streak-day streak", style = MaterialTheme.typography.titleMedium)
            }
            TryIt(unit)
        }
        Confetti(Modifier.fillMaxSize())
    }
}

@Composable
fun ReviewScreen(model: AppViewModel, ids: List<String>) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val exercise = model.content.exercise(ids[index.coerceIn(ids.indices)])!!
    ExercisePage(
        model, "${index + 1}/${ids.size} · Daily review", exercise, "review:${exercise.id}", review = true,
        segments = ids.indices.map { it < index }, index = index,
        actions = {},
        onPrevious = null,
        onNext = if (index < ids.lastIndex) ({ index++ }) else null,
        onContinue = { if (index < ids.lastIndex) index++ else model.back() },
    )
}

@Composable
private fun ExercisePage(
    model: AppViewModel,
    title: String,
    exercise: Exercise,
    key: String,
    review: Boolean,
    segments: List<Boolean>,
    index: Int,
    actions: @Composable () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onContinue: () -> Unit,
) {
    val progress by model.repository.progress.collectAsState()
    val grade = model.feedback[key]
    // The panel steps aside as soon as the answer is being changed.
    var dismissed by remember(key) { mutableStateOf<Any?>(null) }
    val input = rememberAnswer(key, exercise, model::draft, model::setDraft) { dismissed = model.feedback[key] }
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val tries = progress.tries[exercise.id]
    val attempt = if (review) null else model.attempts[exercise.id]
    val solved = attempt?.solved ?: (exercise.id in progress.solved)
    val revealed = attempt?.revealed ?: (tries?.revealed == true)
    var hintShown by rememberSaveable(key) { mutableStateOf(false) }
    var sheet by rememberSaveable(key) { mutableStateOf(false) }
    // Seeing the answer gives up the XP, or in the review the chance to clear the mistake.
    val showLabel = when {
        review || solved || revealed -> "Show answer"
        attempt != null -> "Show answer (costs stars)"
        else -> "Show answer (no XP)"
    }
    fun showAnswer() {
        focus.clearFocus()
        if (review) model.revealInReview(key) else model.reveal(exercise.id)
        sheet = true
    }
    val typing = input.focused != null || input.number?.focused == true
    LaunchedEffect(typing) { if (typing) dismissed = model.feedback[key] }
    val open = grade != null && grade !== dismissed

    fun check() {
        focus.clearFocus()
        dismissed = null
        model.submit(key, exercise, input.answer(), review) { if (!it.unanswered) view.buzz(it.correct) }
    }

    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Page(
        title, onClose = { model.back() }, actions = actions, scrollKey = key,
        bottom = {
            QuickInsert(input.focused, "Run check", ::check)
            if (open) {
                FeedbackPanel(
                    exercise, grade!!, model.gained[key] ?: 0, model.combo,
                    button = if (grade.correct) "Continue" else "Try again",
                    answer = if (grade.correct || grade.unanswered) null else showLabel,
                    onAnswer = ::showAnswer,
                ) { if (grade.correct) onContinue() else dismissed = grade }
            } else if (!cramped() && (!keyboard || input.focused == null)) {
                // With the keyboard open the run button of the quick-insert row takes over.
                ActionBar {
                    GameButton(if (model.busy) "Checking..." else "Check", ::check, Modifier.fillMaxWidth(), enabled = !model.busy)
                }
            }
        },
    ) {
        Segments(segments, index)
        val note = when {
            attempt == null -> "Solved. Practising again earns no XP.".takeIf { solved && !review }
            solved -> "Solved in this round."
            else -> "New round: a better result replaces your old one."
        }
        if (note != null && grade?.correct != true) Text(note, style = MaterialTheme.typography.labelLarge)
        Question(exercise, model.content.dataset(exercise.dataset), input, ::check)

        val failures = maxOf(attempt?.wrong ?: tries?.wrong ?: 0, model.failures[key] ?: 0)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (exercise.hint.isNotEmpty() && !hintShown) {
                OutlinedButton(onClick = { hintShown = true; if (!review) model.useHint(exercise.id) }) {
                    Text(if (attempt != null || solved || review) "Hint" else "Hint (-${Rules.HINT_COST} XP)")
                }
            }
            // The way back to the answer once the panel is gone, as after a restart.
            if (!open && (failures >= Rules.REVEAL_AFTER || revealed || review && model.revealed(key))) {
                OutlinedButton(onClick = ::showAnswer) { Text(showLabel) }
            }
            ReferenceButton(model.content.dataset(exercise.dataset), exercise)
            if (grade != null && !open) TextButton(onClick = { focus.clearFocus(); dismissed = null }) { Text("Show feedback") }
            // In the same row as the hints, so that Skip never stands alone.
            if (onPrevious != null) TextButton(onClick = onPrevious) { Text("Previous") }
            if (onNext != null) TextButton(onClick = onNext) { Text(if (solved && !review) "Next" else "Skip") }
            // The way on when the feedback panel is gone, as after a restart.
            else if (solved && !review && !open) TextButton(onClick = onContinue) { Text("Finish") }
        }
        if (hintShown) Text(rich("Hint: ${exercise.hint}"))
    }
    if (sheet) {
        val checked = model.feedback[key]
        AnswerDialog(
            model, exercise, checked?.let { model.submitted[key] } ?: input.answer(), checked,
            copy = when {
                input.editor != null -> "Copy into editor" to { input.editor.set(exercise.solution); sheet = false }
                exercise.type == ExerciseType.build -> "Fill in the answer" to { input.pick(exercise.answers[0].joinToString(",")); sheet = false }
                exercise.type == ExerciseType.order -> "Show in this order" to { input.pick(exercise.steps.indices.joinToString(",")); sheet = false }
                else -> null
            },
        ) { sheet = false }
    }
}
