package com.sqltip.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** The inputs for one question, plus the editor that currently has focus. */
class AnswerInput(
    val editor: EditorState?,
    val gaps: List<EditorState>,
    private val choiceValue: () -> Int,
    val choose: (Int) -> Unit,
    /** The field of a number question. It gets no SQL quick-insert row. */
    val number: EditorState? = null,
) {
    val choice: Int get() = choiceValue()
    val focused: EditorState? get() = editor?.takeIf { it.focused } ?: gaps.firstOrNull { it.focused }
    fun answer() = Answer((editor ?: number)?.value?.text.orEmpty(), gaps.map { it.value.text }, choice)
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
        val editor = if (exercise.type == ExerciseType.write || exercise.type == ExerciseType.fix) {
            EditorState(draft(key) ?: initial?.text ?: exercise.starter) { save(key, it); notifyChange() }
        } else null
        val gaps = (0 until gapCount).map { i ->
            EditorState(draft("$key:$i") ?: initial?.blanks?.getOrNull(i) ?: "") { save("$key:$i", it); notifyChange() }
        }
        val number = if (exercise.type == ExerciseType.number) {
            EditorState(draft(key) ?: initial?.text ?: "") { save(key, it); notifyChange() }
        } else null
        AnswerInput(editor, gaps, { choice }, { choice = it; save("$key:choice", it.toString()); notifyChange() }, number).also { input = it }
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

@Composable
fun Feedback(exercise: Exercise, grade: Grade) {
    val colors = MaterialTheme.colorScheme
    val accent = if (grade.correct) colors.primary else colors.error
    Column(
        Modifier.fillMaxWidth().border(2.dp, accent, RoundedCornerShape(12.dp)).padding(14.dp)
            .testTag("feedback").semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Icon and words, so the outcome never depends on colour.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (grade.correct) Icons.Filled.CheckCircle else Icons.Filled.Warning, contentDescription = null, tint = accent)
            Text(if (grade.correct) "Correct" else "Not quite", style = MaterialTheme.typography.titleMedium, color = accent)
        }
        if (!(grade.correct && grade.message == "Correct.")) Text(rich(grade.message))
        grade.tip?.let { Text(rich("Tip: $it")) }
        if (grade.correct && exercise.explain.isNotEmpty()) Text(rich(exercise.explain))
        if (grade.correct) {
            grade.actual?.let { ResultTable(it, "Your result", maxRows = 8) }
        } else {
            grade.actual?.let { ResultTable(it, "Your result", maxRows = 12) }
            grade.expected?.let { ResultTable(it, "Expected", maxRows = 12) }
        }
    }
}
