package com.sqltip.app

import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.content.Track
import com.sqltip.app.engine.Grade
import com.sqltip.app.engine.Grader
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** An answer is a query, or the list of fills of a "blank" exercise. */
@Serializable
private data class Answers(val exercise: String, val right: List<JsonElement>, val wrong: List<JsonElement>)

@Serializable
private data class AnswerFile(val version: Int, val exercises: List<Answers>)

/** content/answer-cases.json: other right answers and plausible wrong ones for every SQL task, shared with the web app. */
class AnswerCasesTest {
    private val entries = Json.decodeFromString<AnswerFile>(File(contentDir, "answer-cases.json").readText()).exercises
    private val grader = Grader(content.datasets)

    private fun grade(e: Exercise, answer: JsonElement): Grade =
        if (answer is JsonArray) grader.gradeBlanks(e, answer.map { it.jsonPrimitive.content })
        else grader.grade(e, answer.jsonPrimitive.content)

    @Test fun rightAnswersPassAndWrongOnesDoNot() {
        val failures = entries.flatMap { entry ->
            val e = content.exercise(entry.exercise)!!
            entry.right.mapNotNull { a ->
                val g = grade(e, a)
                if (g.correct) null else "${e.id} rejected (${g.code}): $a"
            } + entry.wrong.filter { grade(e, it).correct }.map { "${e.id} accepted: $it" }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun everySqlTaskIsCovered() {
        val tasks = (content.units(Track.SQL).flatMap { it.exercises } + content.exams(Track.SQL).flatMap { it.questions })
            .filter { it.type != ExerciseType.choice && it.type != ExerciseType.number }
        assertEquals(tasks.map { it.id }.sorted(), entries.map { it.exercise }.sorted())
    }
}
