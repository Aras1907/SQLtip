package com.sqltip.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sqltip.app.content.Dataset
import com.sqltip.app.content.Exercise
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.formatValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PREVIEW_ROWS = 50

/** [scroll] moves all rows of the table sideways together. It lives here, so that it always fits the loaded table. */
private class ModelTable(val name: String, val columns: List<String>, val rows: List<List<String>>) {
    val scroll = ScrollState(0)
}

/** The data model for Power BI, the schema otherwise. */
@Composable
fun ReferenceButton(dataset: Dataset, exercise: Exercise) {
    if (dataset.model.relationships.isEmpty()) SchemaButton(dataset) else DataModelButton(dataset, exercise)
}

/** Relationships, measures and every table, with all of its rows within reach: nothing a question rests on is cut off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DataModelButton(dataset: Dataset, exercise: Exercise) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Data model") }
    if (!open) return
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val tables by produceState(emptyList<ModelTable>(), dataset.id) {
        value = withContext(Dispatchers.Default) {
            Database(dataset).use { db ->
                db.tableNames().map { name ->
                    ModelTable(
                        name,
                        db.run("SELECT name FROM pragma_table_info('$name')")!!.rows.map { formatValue(it[0]) },
                        db.run("SELECT * FROM \"$name\"", maxRows = Int.MAX_VALUE)!!.rows.map { row -> row.map(::formatValue) },
                    )
                }
            }
        }
    }
    val scale = LocalDensity.current.fontScale
    ModalBottomSheet(onDismissRequest = { open = false }) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("datamodel")) {
            item {
                Column {
                    Text(dataset.description, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Relationships (many to one, filters flow from the one side)",
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp),
                    )
                    dataset.model.relationships.forEach { Text("${it.from} \u2192 ${it.to}", style = mono.copy(fontSize = 12.sp)) }
                    dataset.model.dateTable?.let { Text("Date table: ${it.substringBefore('[')}", style = MaterialTheme.typography.bodySmall) }
                    if (exercise.measures.isNotEmpty()) {
                        Text("Measures", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp))
                        exercise.measures.forEach { CodeBlock("${it.name} = ${it.dax}", dax = true) }
                    }
                }
            }
            tables.forEach { table ->
                val count = table.rows.size
                val all = table.name in expanded || count <= PREVIEW_ROWS
                val widths = table.columns.indices.map { i ->
                    val longest = maxOf(table.columns[i].length, table.rows.maxOfOrNull { it[i].length } ?: 4)
                    (longest.coerceIn(3, 26) * 8.6f * scale + 16f).dp
                }
                val scroll = table.scroll
                item(key = table.name) {
                    Column(Modifier.padding(top = 20.dp)) {
                        Text(table.name, style = MaterialTheme.typography.titleMedium)
                        Text(table.columns.joinToString(", "), style = mono.copy(fontSize = 12.sp))
                        Text(if (all) "$count rows" else "$count rows, the first $PREVIEW_ROWS shown", style = MaterialTheme.typography.bodySmall)
                        TableRow(table.columns, widths, scroll, header = true)
                    }
                }
                items(if (all) table.rows else table.rows.take(PREVIEW_ROWS)) { TableRow(it, widths, scroll) }
                if (!all) item { TextButton(onClick = { expanded = expanded + table.name }) { Text("Show all $count rows") } }
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, widths: List<Dp>, scroll: ScrollState, header: Boolean = false) {
    Row(Modifier.horizontalScroll(scroll)) {
        cells.forEachIndexed { i, text ->
            Text(
                text,
                style = mono.copy(fontSize = 13.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal),
                modifier = Modifier.width(widths[i]).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
