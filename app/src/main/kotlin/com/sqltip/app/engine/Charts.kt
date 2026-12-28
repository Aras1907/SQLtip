package com.sqltip.app.engine

import com.sqltip.app.content.ChartKind
import com.sqltip.app.content.ChartSpec
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

data class ChartPoint(val label: String, val x: Double, val y: Double)

/** What both platforms draw: the points, the axis values and a text version of the chart. */
data class ChartData(val points: List<ChartPoint>, val yTicks: List<Double>, val xTicks: List<Double>, val description: String)

object Charts {
    /** Round axis values covering [min]..[max]. With [fixed] the axis starts exactly at [min]. */
    fun ticks(min: Double, max: Double, fixed: Boolean): List<Double> {
        val top = if (max > min) max else min + 1
        val raw = (top - min) / 4
        val magnitude = 10.0.pow(floor(log10(raw)))
        val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * magnitude >= raw * (1 - 1e-9) } * magnitude
        val start = if (fixed) min else floor(min / step) * step
        val out = mutableListOf(start)
        while (out.last() < top - step * 1e-9) out.add(start + out.size * step)
        return out
    }

    fun build(spec: ChartSpec, result: QueryResult): ChartData {
        fun number(v: Any?) = (v as? Number)?.toDouble() ?: 0.0
        val scatter = spec.kind == ChartKind.scatter
        val points = result.rows.mapIndexed { i, row ->
            val label = row[0].let { if (it is Number) Numbers.format(it.toDouble()) else formatValue(it) }
            ChartPoint(label, if (scatter) number(row[0]) else i.toDouble(), number(row[1]))
        }
        val values = points.map { it.y }
        val low = values.minOrNull() ?: 0.0
        val high = values.maxOrNull() ?: 0.0
        val yTicks = when {
            spec.yMin != null -> ticks(spec.yMin, high, true)
            scatter -> ticks(low, high, false)
            else -> ticks(minOf(0.0, low), maxOf(0.0, high), false)
        }
        val xTicks = if (scatter) ticks(points.minOfOrNull { it.x } ?: 0.0, points.maxOfOrNull { it.x } ?: 0.0, false) else emptyList()
        val kind = when (spec.kind) {
            ChartKind.bar -> "Bar chart"
            ChartKind.line -> "Line chart"
            ChartKind.scatter -> "Scatter chart"
            ChartKind.histogram -> "Histogram"
        }
        val data = if (scatter) "Points: " + points.joinToString("; ") { "(${Numbers.format(it.x)}, ${Numbers.format(it.y)})" }
        else "Data: " + points.joinToString("; ") { "${it.label}: ${Numbers.format(it.y)}" }
        val description = "$kind: ${spec.title}. Horizontal axis: ${spec.x}. Vertical axis: ${spec.y}, " +
            "from ${Numbers.format(yTicks.first())} to ${Numbers.format(yTicks.last())}. $data."
        return ChartData(points, yTicks, xTicks, description)
    }
}
