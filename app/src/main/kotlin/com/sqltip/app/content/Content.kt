package com.sqltip.app.content

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Mirrors the JSON files in the top-level content/ folder. See docs/CONTENT.md. */
@Serializable
data class Manifest(val version: Int, val datasets: String, val units: List<String>, val exams: String)

@Serializable
data class Variant(val id: String, val sql: String)

@Serializable
data class Dataset(val id: String, val description: String, val schema: String, val data: String, val variants: List<Variant> = emptyList())

@Serializable
data class DatasetFile(val version: Int, val datasets: List<Dataset>)

@Serializable
data class Option(val text: String, val why: String, val correct: Boolean = false)

@Serializable
data class Mistake(val pattern: String, val feedback: String)

@Serializable
data class Require(val pattern: String, val message: String)

@Serializable
enum class ExerciseType { write, blank, fix, choice }

@Serializable
data class Exercise(
    val id: String,
    val type: ExerciseType,
    val prompt: String,
    val dataset: String = "shop",
    val solution: String = "",
    val ordered: Boolean = false,
    val checkNames: Boolean = false,
    /** Broken query for "fix" exercises. */
    val starter: String = "",
    /** Query with ___ gaps for "blank" exercises. */
    val template: String = "",
    val blanks: List<String> = emptyList(),
    /** Tables whose contents are compared after a data-changing script. */
    val state: List<String> = emptyList(),
    /** For index tasks: this query's plan must use an index after the user's script. */
    val planQuery: String = "",
    val require: Require? = null,
    val options: List<Option> = emptyList(),
    /** Choice questions: SQL shown to the user. */
    val sql: String = "",
    /** Choice questions: "rows" or "rowCount" checks the correct option against [sql]'s output. */
    val verify: String = "",
    val hint: String = "",
    val explain: String = "",
    val mistakes: List<Mistake> = emptyList(),
    val allowEmpty: Boolean = false,
) {
    fun assemble(filled: List<String>): String {
        val parts = template.split("___")
        return buildString {
            parts.forEachIndexed { i, p ->
                append(p)
                if (i < parts.lastIndex) append(filled.getOrElse(i) { "" })
            }
        }
    }

    /** The reference answer as text, for "show solution" and exam review. */
    val answerText: String
        get() = if (type == ExerciseType.choice) options.first { it.correct }.text else solution
}

@Serializable
data class Card(val text: String, val example: String, val note: String = "")

@Serializable
data class CourseUnit(val version: Int, val id: String, val title: String, val card: Card, val exercises: List<Exercise>)

@Serializable
data class Exam(
    val id: String,
    val title: String,
    val minutes: Int,
    val passPercent: Int,
    /** Units that must be complete before this exam opens. */
    val units: List<String>,
    val xp: Int,
    val questions: List<Exercise>,
)

@Serializable
data class ExamFile(val version: Int, val exams: List<Exam>)

class Content(val version: Int, val datasets: Map<String, Dataset>, val units: List<CourseUnit>, val exams: List<Exam>) {
    private val byId: Map<String, Exercise> =
        (units.flatMap { it.exercises } + exams.flatMap { it.questions }).associateBy { it.id }

    fun exercise(id: String): Exercise? = byId[id]
    fun unit(id: String): CourseUnit? = units.firstOrNull { it.id == id }
    fun exam(id: String): Exam? = exams.firstOrNull { it.id == id }
    fun dataset(id: String): Dataset = datasets.getValue(id)

    companion object {
        val json = Json { ignoreUnknownKeys = false }

        /** [read] returns the text of a file given its path relative to content/. */
        fun load(read: (String) -> String): Content {
            val manifest = json.decodeFromString<Manifest>(read("manifest.json"))
            val datasets = json.decodeFromString<DatasetFile>(read(manifest.datasets)).datasets.associateBy { it.id }
            val units = manifest.units.map { json.decodeFromString<CourseUnit>(read(it)) }
            val exams = json.decodeFromString<ExamFile>(read(manifest.exams)).exams
            return Content(manifest.version, datasets, units, exams)
        }
    }
}
