package com.sqltip.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.sqltip.app.content.ChartKind
import com.sqltip.app.content.ChartSpec
import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.engine.ChartData
import com.sqltip.app.engine.Charts
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.Numbers
import com.sqltip.app.engine.QueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

@Composable
internal fun rememberQuery(dataset: Dataset, sql: String): QueryResult? {
    val result by produceState<QueryResult?>(null, dataset.id, sql) {
        value = withContext(Dispatchers.Default) { runCatching { Database(dataset).use { it.run(sql) } }.getOrNull() }
    }
    return result
}

/** The data table and chart that belong to a question. */
@Composable
fun Figures(exercise: Exercise, dataset: Dataset) = key(exercise.id) {
    if (exercise.data.isNotEmpty()) rememberQuery(dataset, exercise.data)?.let { ResultTable(it, "Data") }
    exercise.chart?.let { spec ->
        val result = rememberQuery(dataset, spec.sql)
        if (result == null) Text("Loading chart...") else Chart(spec, Charts.build(spec, result))
    }
}

private const val MAX_VALUED_BARS = 10

/** Title and axis names are ordinary text, so they follow the font size; the canvas holds the marks and values. */
@Composable
internal fun Chart(spec: ChartSpec, data: ChartData) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val scale = LocalDensity.current.fontScale
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("chart").clearAndSetSemantics { contentDescription = data.description },
    ) {
        Text(spec.title, style = MaterialTheme.typography.titleSmall)
        Text("\u2191 ${spec.y}", style = style)
        Canvas(Modifier.fillMaxWidth().height((190 + 40 * scale).dp)) {
            fun measure(text: String) = measurer.measure(text, style)
            val yLabels = data.yTicks.map { measure(Numbers.format(it)) }
            val line = measure("0").size.height.toFloat()
            val gap = 4.dp.toPx()
            val left = yLabels.maxOf { it.size.width } + gap * 2
            val right = size.width - gap * 3
            // Bars carry their values, so that they can be read exactly; values too wide for a bar are turned upright.
            val valued = spec.kind != ChartKind.line && spec.kind != ChartKind.scatter && data.points.size <= MAX_VALUED_BARS
            val values = if (valued) data.points.map { measure(Numbers.format(it.y)) } else emptyList()
            val widest = values.maxOfOrNull { it.size.width } ?: 0
            val upright = widest > (right - left) / data.points.size.coerceAtLeast(1)
            // Room for a value above the tallest bar, and for two rows of labels below the axis.
            val top = if (upright) widest + gap * 2 else line + gap
            val bottom = size.height - line * 2 - gap
            val low = data.yTicks.first()
            val span = data.yTicks.last() - low
            fun y(v: Double) = (bottom - (v - low) / span * (bottom - top)).toFloat()
            data.yTicks.forEachIndexed { i, tick ->
                drawLine(colors.outlineVariant, Offset(left, y(tick)), Offset(right, y(tick)), 1.dp.toPx())
                drawText(yLabels[i], topLeft = Offset(left - gap - yLabels[i].size.width, y(tick) - line / 2))
            }
            drawLine(colors.outline, Offset(left, top), Offset(left, bottom), 1.dp.toPx())
            val zero = y(maxOf(low, 0.0))
            if (spec.kind == ChartKind.scatter) {
                val first = data.xTicks.first()
                val width = data.xTicks.last() - first
                fun x(v: Double) = (left + gap * 2 + (v - first) / width * (right - left - gap * 2)).toFloat()
                data.xTicks.forEach { tick ->
                    val label = measure(Numbers.format(tick))
                    drawText(label, topLeft = Offset((x(tick) - label.size.width / 2).coerceIn(0f, size.width - label.size.width), bottom + gap))
                }
                data.points.forEach { drawCircle(colors.primary, 3.5.dp.toPx(), Offset(x(it.x), y(it.y)), alpha = 0.75f) }
                return@Canvas
            }
            val slot = (right - left) / data.points.size.coerceAtLeast(1)
            fun centre(i: Int) = left + slot * (i + 0.5f)
            labels(measurer, data, style, bottom + gap, slot, line) { centre(it) }
            if (spec.kind == ChartKind.line) {
                data.points.zipWithNext().forEachIndexed { i, (a, b) ->
                    drawLine(colors.primary, Offset(centre(i), y(a.y)), Offset(centre(i + 1), y(b.y)), 2.dp.toPx())
                }
                data.points.forEachIndexed { i, p -> drawCircle(colors.primary, 3.dp.toPx(), Offset(centre(i), y(p.y))) }
                return@Canvas
            }
            val width = if (spec.kind == ChartKind.histogram) slot - 1.dp.toPx() else slot * 0.65f
            data.points.forEachIndexed { i, p ->
                val end = y(p.y)
                drawRect(colors.primary, Offset(centre(i) - width / 2, minOf(end, zero)), Size(width, kotlin.math.abs(zero - end)))
                if (valued) {
                    val value = values[i]
                    val above = minOf(end, zero)
                    if (upright) rotate(-90f, Offset(centre(i), above)) {
                        drawText(value, topLeft = Offset(centre(i) + gap / 2, above - line / 2))
                    } else drawText(value, topLeft = Offset(centre(i) - value.size.width / 2, above - line))
                }
            }
        }
        Text("${spec.x} \u2192", style = style, modifier = Modifier.align(androidx.compose.ui.Alignment.End))
    }
}

/** Labels under the axis: on two rows when they are wide, and only every few when that is not enough. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.labels(
    measurer: TextMeasurer,
    data: ChartData,
    style: androidx.compose.ui.text.TextStyle,
    top: Float,
    slot: Float,
    line: Float,
    centre: (Int) -> Float,
) {
    val measured = data.points.map { measurer.measure(it.label, style) }
    val widest = (measured.maxOfOrNull { it.size.width } ?: return) + 4.dp.toPx()
    val needed = ceil(widest / slot).toInt().coerceAtLeast(1)
    val rows = if (needed > 1) 2 else 1
    val every = ceil(needed / rows.toFloat()).toInt().coerceAtLeast(1)
    measured.forEachIndexed { i, label ->
        if (i % every != 0) return@forEachIndexed
        val x = (centre(i) - label.size.width / 2).coerceIn(0f, size.width - label.size.width)
        drawText(label, topLeft = Offset(x, top + (i / every % rows) * line))
    }
}
