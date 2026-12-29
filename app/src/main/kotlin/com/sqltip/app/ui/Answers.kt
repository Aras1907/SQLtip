package com.sqltip.app.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType

/*
 * How an answer to a "dax", "build" or "order" question is shown. Small and on their own, so that the
 * solution, the exam review and any other answer view can use them.
 */

val Exercise.isPowerBiTask get() = type == ExerciseType.dax || type == ExerciseType.build || type == ExerciseType.order

/** The learner's answer, [text] as it is stored. Shows nothing if there is none. */
@Composable
fun YourAnswer(exercise: Exercise, text: String) {
    if (text.isBlank()) return
    if (exercise.type == ExerciseType.dax) CodeBlock(text, dax = true) else Text(rich(exercise.describe(text)))
}

@Composable
fun CorrectAnswer(exercise: Exercise) {
    if (exercise.type == ExerciseType.dax) CodeBlock(exercise.answerText, dax = true) else Text(rich(exercise.answerText))
}
