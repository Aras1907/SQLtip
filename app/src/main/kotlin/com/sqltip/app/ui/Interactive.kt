package com.sqltip.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.engine.Charts
import com.sqltip.app.engine.Steps

/** What a measure is shown with: the matrix's rows, the filters on it and the measures already there. */
@Composable
fun MeasureContext(exercise: Exercise) {
    val rows = if (exercise.rows.isEmpty()) "One value, as in a card visual." else "Shown in a matrix with `${exercise.rows}` as rows."
    Text(rich(rows), style = MaterialTheme.typography.bodyMedium)
    exercise.filters.forEach { f ->
        Text(rich("Filter on this visual: `${f.column}` is ${f.values.joinToString(" or ") { it.content }}."), style = MaterialTheme.typography.bodyMedium)
    }
    if (exercise.measures.isNotEmpty()) {
        Text("Measures in the model", style = MaterialTheme.typography.labelLarge)
        CodeBlock(exercise.measures.joinToString("\n") { "${it.name} = ${it.dax}" }, dax = true)
    }
}

/** One picker per box, and a preview of the visual when the choices can be drawn. */
@Composable
fun BuildInput(exercise: Exercise, dataset: Dataset, input: AnswerInput) {
    val chosen = Steps.indices(input.picks)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        exercise.slots.forEachIndexed { i, slot ->
            var open by remember(exercise.id, i) { mutableStateOf(false) }
            val value = slot.options.getOrNull(chosen.getOrElse(i) { -1 })
            Column {
                Text(slot.label, style = MaterialTheme.typography.labelLarge)
                Box(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { open = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("slot$i")
                            .semantics { contentDescription = "${slot.label}: ${value?.text ?: "nothing chosen"}" },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(value?.text ?: "Choose...", Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        slot.options.forEachIndexed { n, option ->
                            DropdownMenuItem(
                                text = { Text(option.text) },
                                modifier = Modifier.testTag("pick$n"),
                                onClick = {
                                    open = false
                                    input.pick(exercise.slots.indices.joinToString(",") { s -> (if (s == i) n else chosen.getOrElse(s) { -1 }).toString() })
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    Steps.preview(exercise, input.picks)?.let { spec ->
        key(spec.sql, spec.kind) {
            rememberQuery(dataset, spec.sql)?.let { if (it.rows.isNotEmpty()) Chart(spec, Charts.build(spec, it)) }
        }
    }
}

/** Steps that are moved up and down with buttons. */
@Composable
fun OrderInput(exercise: Exercise, input: AnswerInput) {
    val order = Steps.indices(input.picks).ifEmpty { exercise.start }
    fun move(from: Int, to: Int) {
        val next = order.toMutableList()
        next.add(to, next.removeAt(from))
        input.pick(next.joinToString(","))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        order.forEachIndexed { at, step ->
            key(step) {
                val text = exercise.steps[step].text
                Row(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .padding(start = 12.dp).testTag("step$at"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${at + 1}.", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleSmall)
                    Text(rich(text), Modifier.weight(1f).padding(vertical = 8.dp))
                    IconButton(onClick = { move(at, at - 1) }, enabled = at > 0) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up: $text")
                    }
                    IconButton(onClick = { move(at, at + 1) }, enabled = at < order.lastIndex) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down: $text")
                    }
                }
            }
        }
    }
}

private val csvTables = listOf("Sales", "Product", "Store", "Customer", "Dates")

/** How to do the same in the real tool, with the course data to load into it. */
@Composable
fun TryIt(unit: CourseUnit) {
    if (unit.tryIt.isEmpty()) return
    val browser = LocalUriHandler.current
    GameCard(Modifier.testTag("tryit")) {
        Text("Try it in Power BI Desktop", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        unit.tryIt.forEachIndexed { i, step -> Text(rich("${i + 1}. $step")) }
        Text("Course data as CSV files:", style = MaterialTheme.typography.labelLarge)
        csvTables.forEach { table ->
            TextButton(onClick = { runCatching { browser.openUri("https://sqltip.web.app/data/$table.csv") } }) { Text("$table.csv") }
        }
    }
}
