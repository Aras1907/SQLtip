package com.sqltip.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.max
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Grade
import com.sqltip.app.progress.Answer
import kotlin.math.PI
import kotlin.math.sin

/** The inputs for one question, plus the editor that currently has focus. */
class AnswerInput(
    val editor: EditorState?,
    val gaps: List<EditorState>,
    private val choiceValue: () -> Int,
    val choose: (Int) -> Unit,
    /** The field of a number question. It gets no SQL quick-insert row. */
    val number: EditorState? = null,
    private val picked: () -> String = { "" },
    /** The choices of a "build" or "order" question, as indices joined by commas. */
    val pick: (String) -> Unit = {},
) {
    val picks: String get() = picked()
    val choice: Int get() = choiceValue()
    val focused: EditorState? get() = editor?.takeIf { it.focused } ?: gaps.firstOrNull { it.focused }
    fun answer() = Answer((editor ?: number)?.value?.text ?: picks, gaps.map { it.value.text }, choice)
}

@Composable
fun rememberAnswer(
    key: String,
    exercise: Exercise,
    draft: (String) -> String?,
    save: (String, String) -> Unit,
    initial: Answer? = null,
    changed: (Answer) -> Unit = {},
): AnswerInput {
    val gapCount = if (exercise.type == ExerciseType.blank) exercise.template.split("___").size - 1 else 0
    return remember(key) {
        var choice by mutableIntStateOf(draft("$key:choice")?.toIntOrNull() ?: initial?.choice ?: -1)
        var input: AnswerInput? = null
        fun notifyChange() = input?.let { changed(it.answer()) } ?: Unit
        val dax = exercise.type == ExerciseType.dax
        val editor = if (dax || exercise.type == ExerciseType.write || exercise.type == ExerciseType.fix) {
            EditorState(draft(key) ?: initial?.text ?: exercise.starter, dax) { save(key, it); notifyChange() }
        } else null
        val interactive = exercise.type == ExerciseType.build || exercise.type == ExerciseType.order
        var picks by mutableStateOf(if (interactive) draft(key) ?: initial?.text.orEmpty() else "")
        val gaps = (0 until gapCount).map { i ->
            EditorState(draft("$key:$i") ?: initial?.blanks?.getOrNull(i) ?: "") { save("$key:$i", it); notifyChange() }
        }
        val number = if (exercise.type == ExerciseType.number) {
            EditorState(draft(key) ?: initial?.text ?: "") { save(key, it); notifyChange() }
        } else null
        AnswerInput(
            editor, gaps, { choice }, { choice = it; save("$key:choice", it.toString()); notifyChange() }, number,
            { picks }, { picks = it; save(key, it); notifyChange() },
        ).also { input = it }
    }
}

@Composable
fun Question(exercise: Exercise, dataset: Dataset, input: AnswerInput, onDone: () -> Unit = {}) {
    Text(rich(exercise.prompt), style = MaterialTheme.typography.titleMedium)
    Figures(exercise, dataset)
    when (exercise.type) {
        ExerciseType.number -> {
            if (exercise.sql.isNotEmpty()) CodeBlock(exercise.sql)
            NumberField(input.number!!, exercise.unit, onDone)
        }
        ExerciseType.write, ExerciseType.fix -> SqlEditor(input.editor!!, label = if (exercise.type == ExerciseType.fix) "Fix this SQL" else "Your SQL")
        ExerciseType.dax -> {
            MeasureContext(exercise)
            SqlEditor(input.editor!!, label = "Your DAX measure")
        }
        ExerciseType.build -> BuildInput(exercise, dataset, input)
        ExerciseType.order -> OrderInput(exercise, input)
        ExerciseType.blank -> {
            CodeBlock(exercise.template)
            input.gaps.forEachIndexed { i, gap -> GapField(gap, i + 1) }
        }
        ExerciseType.choice -> {
            if (exercise.sql.isNotEmpty()) CodeBlock(exercise.sql)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                exercise.options.forEachIndexed { i, option ->
                    val selected = input.choice == i
                    Row(
                        Modifier.fillMaxWidth()
                            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .selectable(selected, role = Role.RadioButton) { input.choose(i) }
                            .heightIn(min = 48.dp).padding(12.dp).testTag("option$i"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(rich(option.text))
                    }
                }
            }
        }
    }
}

/**
 * The panel that rises after a check: the outcome, the whole explanation (it scrolls) and one button.
 * [xp] and [combo] are shown after a right answer only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackPanel(
    exercise: Exercise, grade: Grade, xp: Int, combo: Int, button: String,
    /** The label of the second button, which shows the answer, or null without it. */
    answer: String? = null, onAnswer: () -> Unit = {},
    onButton: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val good = grade.correct
    val ink = if (good) colors.primary else colors.error
    val face = Color(if (good) if (dark) 0xFF11332B else 0xFFE0F4EC else if (dark) 0xFF3A1F1D else 0xFFFDE9E6)
    val rise = once(grade, 220)
    val shake = once(grade, 320, 220)
    val pop = once(grade, 350, 150)
    val height = LocalConfiguration.current.screenHeightDp.dp
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        Modifier.fillMaxWidth().graphicsLayer {
            translationY = (1f - rise.value) * size.height
            // Three quick swings that die out.
            translationX = if (good) 0f else sin(shake.value * 6f * PI.toFloat()) * (1f - shake.value) * 10.dp.toPx()
        }.background(ink, shape).padding(top = 3.dp).background(face, shape)
            // Never more than about two thirds of the screen, so the question stays in sight.
            .heightIn(max = max(height * .62f, 240.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp).testTag("feedback").semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Mascot and words, so the outcome never depends on colour.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Mascot(if (good) Mood.HAPPY else Mood.THINKING, 48.dp)
            Column(Modifier.weight(1f)) {
                Text(if (good) "Correct" else "Not quite", style = MaterialTheme.typography.titleLarge, color = ink)
                if (good && combo >= 2) Text("combo x$combo", style = MaterialTheme.typography.labelLarge, color = colors.onSurface, modifier = Modifier.testTag("combo"))
            }
            if (good && xp > 0) Text(
                "+$xp XP", style = MaterialTheme.typography.headlineSmall, color = ink,
                modifier = Modifier.testTag("xp").graphicsLayer {
                    val s = .6f + .4f * pop.value + .25f * sin(pop.value * PI.toFloat())
                    scaleX = s
                    scaleY = s
                },
            )
        }
        // By identity: an equal grade from a second try must start at the top again.
        val scroll = remember(System.identityHashCode(grade)) { ScrollState(0) }
        // The line marks where scrolled text is cut.
        if (scroll.value > 0) HorizontalDivider(color = ink)
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).testTag("explanation"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!(good && grade.message == "Correct.")) Text(rich(grade.message))
            grade.tip?.let { Text(rich("Tip: $it")) }
            if (good && exercise.explain.isNotEmpty()) Text(rich(exercise.explain))
            if (good) {
                grade.actual?.let { ResultTable(it, "Your result", maxRows = 8) }
            } else {
                grade.actual?.let { ResultTable(it, "Your result", maxRows = 12) }
                grade.expected?.let { ResultTable(it, "Expected", maxRows = 12) }
            }
        }
        val accent = if (good) accentOf(null) else Accent(colors.error, colors.onError, Color(if (dark) 0xFFC4665C else 0xFF7C1913), face)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameButton(button, onButton, Modifier.weight(1f), accent = accent)
            if (answer != null) GameButton(answer, onAnswer, Modifier.weight(1f).testTag("show-answer"), secondary = true, accent = accent)
        }
    }
}
