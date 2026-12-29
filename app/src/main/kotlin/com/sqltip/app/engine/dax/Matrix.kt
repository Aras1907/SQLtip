package com.sqltip.app.engine.dax

import java.math.BigDecimal
import kotlin.math.floor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class MeasureSource(val name: String, val dax: String)

/** A filter on the visual: the column keeps only these values (texts or numbers). */
@Serializable
data class VisualFilter(val column: String, val values: List<JsonPrimitive>)

data class MatrixRow(val label: String, val value: Any?)

/** A measure shown as a matrix: one row per value of a column, then the total. */
data class Matrix(val rows: List<MatrixRow>, val total: Any?) {
    companion object {
        /** A value as the app shows it. */
        fun format(v: Any?): String = when (v) {
            null -> "(Blank)"
            is Boolean -> if (v) "TRUE" else "FALSE"
            is Day -> v.day
            is Double -> when {
                v.isNaN() -> "NaN"
                v.isInfinite() -> if (v > 0) "Infinity" else "-Infinity"
                else -> {
                    val rounded = floor(v * 1e4 + 0.5) / 1e4
                    if (rounded == 0.0) "0" else BigDecimal.valueOf(rounded).stripTrailingZeros().toPlainString()
                }
            }
            else -> v.toString()
        }

        private fun filterKey(value: JsonPrimitive) = key(if (value.isString) value.content else value.content.toDouble())

        /** Throws a [DaxError]. [source] is what the learner wrote: a whole measure. */
        fun evaluate(
            model: Model,
            source: String,
            rows: String = "",
            filters: List<VisualFilter> = emptyList(),
            measures: List<MeasureSource> = emptyList(),
        ): Matrix {
            val (name, body) = DaxParser.parse(source)
            val all = measures.map { Measure(it.name, DaxParser.parse(it.dax).body) }.toMutableList()
            // A measure may not be defined in terms of itself; a new one with an existing name replaces it.
            if (name.isNotEmpty()) all.add(Measure(name, body))
            val evaluator = Evaluator(model, all)
            evaluator.validate(body)
            val outer: List<Filter> = filters.map { f -> Filter.Values(model.named(f.column), f.values.mapTo(HashSet(), ::filterKey)) }
            val context = Context(outer)
            val out = mutableListOf<MatrixRow>()
            if (rows.isNotEmpty()) {
                val col = model.named(rows)
                val by = model.sortColumn(col)
                val table = model.tables[col.t]
                val seen = LinkedHashMap<String, Pair<Any?, Any?>>()
                for (i in evaluator.visible(context, col.t)) {
                    val value = table.rows[i][col.c]
                    seen.getOrPut(key(value)) { value to table.rows[i][by.c] }
                }
                fun text(v: Any?) = if (v is Day) v.day else v.toString().lowercase()
                val sorted = seen.values.sortedWith { a, b ->
                    val x = a.second
                    val y = b.second
                    if (x is Double) x.compareTo(y as? Double ?: 0.0) else text(x).compareTo(text(y))
                }
                for ((value, _) in sorted) {
                    val result = evaluator.measure(body, Context(outer + Filter.Values(col, setOf(key(value)))))
                    // As in a matrix, rows where the measure is BLANK are left out.
                    if (result != null) out.add(MatrixRow(format(value), result))
                }
            }
            return Matrix(out, evaluator.measure(body, context))
        }
    }
}
