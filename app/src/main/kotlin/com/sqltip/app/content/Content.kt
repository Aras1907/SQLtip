package com.sqltip.app.content

import com.sqltip.app.engine.Numbers
import com.sqltip.app.engine.Steps
import com.sqltip.app.engine.dax.MeasureSource
import com.sqltip.app.engine.dax.ModelSpec
import com.sqltip.app.engine.dax.VisualFilter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Mirrors the JSON files in the top-level content/ folder. See docs/CONTENT.md. */
@Serializable
data class Manifest(val version: Int, val datasets: String, val units: List<String>, val exams: String)

@Serializable
data class Variant(val id: String, val sql: String)

@Serializable
data class Dataset(
    val id: String,
    val description: String,
    val schema: String,
    val data: String,
    val variants: List<Variant> = emptyList(),
    /** Relationships and the date table, for measures. */
    val model: ModelSpec = ModelSpec(),
)

@Serializable
data class DatasetFile(val version: Int, val datasets: List<Dataset>)

@Serializable
data class Option(val text: String, val why: String, val correct: Boolean = false)

@Serializable
data class Mistake(val pattern: String, val feedback: String)

@Serializable
data class Require(val pattern: String, val message: String)

@Serializable
enum class ExerciseType { write, blank, fix, choice, number, dax, build, order }

/** A choice for one box of a "build" exercise. [sql] and [chart] feed the live preview. */
@Serializable
data class SlotOption(val text: String, val why: String, val sql: String? = null, val chart: ChartKind? = null)

@Serializable
data class Slot(val id: String, val label: String, val options: List<SlotOption>)

/** Which boxes of a "build" exercise name the chart type and axes, and which must have a drawable choice. */
@Serializable
data class Preview(val from: String, val kind: String, val x: String, val y: String, val need: List<String> = emptyList())

@Serializable
data class Step(val text: String, val why: String)

/** A typical wrong result of a "number" exercise, with what went wrong. */
@Serializable
data class Trap(val value: Double, val feedback: String, val tolerance: Double? = null)

@Serializable
enum class ChartKind { bar, line, scatter, histogram }

/** A chart drawn from a query on the exercise's dataset: label (or x) and value per row. [yMin] cuts the axis. */
@Serializable
data class ChartSpec(val kind: ChartKind, val title: String, val x: String, val y: String, val sql: String, val yMin: Double? = null)

/** The three courses. Unlocking works inside each one. */
object Track {
    const val SQL = "sql"
    const val ANALYST = "analyst"
    const val POWERBI = "powerbi"
}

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
    /** Number exercises: the expected value, how far off it may be and its unit ("%"). */
    val answer: Double? = null,
    val tolerance: Double? = null,
    val unit: String = "",
    val traps: List<Trap> = emptyList(),
    /** Query whose result is shown as a table of data to work with. */
    val data: String = "",
    val chart: ChartSpec? = null,
    /** "dax": the matrix's row field, the filters on the visual and the measures the model already has. */
    val rows: String = "",
    val filters: List<VisualFilter> = emptyList(),
    val measures: List<MeasureSource> = emptyList(),
    /** "build": the boxes, the accepted combinations (the first is shown as the solution) and an optional preview. */
    val slots: List<Slot> = emptyList(),
    val answers: List<List<Int>> = emptyList(),
    val preview: Preview? = null,
    /** "order": the steps in a right order, other right orders and the order shown at the start. */
    val steps: List<Step> = emptyList(),
    val orders: List<List<Int>> = emptyList(),
    val start: List<Int> = emptyList(),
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

    /** A "build" or "order" answer (indices joined by commas) in words. */
    fun describe(answer: String): String {
        val chosen = Steps.indices(answer)
        return if (type == ExerciseType.build) {
            slots.indices.joinToString("\n") { "${slots[it].label}: ${slots[it].options.getOrNull(chosen.getOrElse(it) { -1 })?.text ?: "-"}" }
        } else chosen.mapNotNull(steps::getOrNull).mapIndexed { i, step -> "${i + 1}. ${step.text}" }.joinToString("\n")
    }

    /** The reference answer as text, for "show solution" and exam review. */
    val answerText: String
        get() = when (type) {
            ExerciseType.choice -> options.first { it.correct }.text
            ExerciseType.build -> describe(answers[0].joinToString(","))
            ExerciseType.order -> describe(steps.indices.joinToString(","))
            ExerciseType.number -> Numbers.format(answer!!) + when (unit) {
                "" -> ""
                "%" -> "%"
                else -> " $unit"
            }
            else -> solution
        }
}

@Serializable
data class Card(val text: String, val example: String = "", val note: String = "")

@Serializable
data class CourseUnit(
    val version: Int,
    val id: String,
    val title: String,
    val card: Card,
    val exercises: List<Exercise>,
    val track: String = Track.SQL,
    /** Shown as a quiet note; never a lock. */
    val advice: String = "",
    /** Steps to try the same thing in Power BI Desktop. */
    val tryIt: List<String> = emptyList(),
)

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
    val track: String = Track.SQL,
)

@Serializable
data class ExamFile(val version: Int, val exams: List<Exam>)

class Content(val version: Int, val datasets: Map<String, Dataset>, val units: List<CourseUnit>, val exams: List<Exam>) {
    private val byId: Map<String, Exercise> =
        (units.flatMap { it.exercises } + exams.flatMap { it.questions }).associateBy { it.id }

    fun exercise(id: String): Exercise? = byId[id]
    fun unit(id: String): CourseUnit? = units.firstOrNull { it.id == id }
    fun units(track: String): List<CourseUnit> = units.filter { it.track == track }
    fun exams(track: String): List<Exam> = exams.filter { it.track == track }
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
