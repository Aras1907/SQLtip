package com.sqltip.app

import com.sqltip.app.content.Dataset
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.dax.DaxError
import com.sqltip.app.engine.dax.Day
import com.sqltip.app.engine.dax.Matrix
import com.sqltip.app.engine.dax.MeasureSource
import com.sqltip.app.engine.dax.VisualFilter
import com.sqltip.app.engine.dax.daxModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@Serializable
private data class Expected(val rows: List<List<JsonPrimitive>>, val total: JsonElement)

@Serializable
private data class DaxCase(
    val id: String,
    val dax: String,
    val dataset: String = "retail",
    val rows: String = "",
    val filters: List<VisualFilter> = emptyList(),
    val measures: List<MeasureSource> = emptyList(),
    /** Independent derivations of [expect] from the same data. */
    val sql: String? = null,
    val totalSql: String? = null,
    val note: String = "",
    val expect: Expected? = null,
    val error: String? = null,
    val includes: String? = null,
)

@Serializable
private data class DaxFile(val version: Int, val datasets: List<Dataset>, val cases: List<DaxCase>)

/** content/dax-cases.json is shared with the web app. Expected values come from SQL or hand calculation. */
class DaxCasesTest {
    private val file = Json.decodeFromString<DaxFile>(File(contentDir, "dax-cases.json").readText())
    private val datasets = content.datasets + file.datasets.associateBy { it.id }

    private fun same(expected: JsonElement, actual: Any?): Boolean {
        if (expected is JsonNull) return actual == null
        val want = expected as JsonPrimitive
        val number = want.doubleOrNull
        return when {
            want.isString && want.content == "Infinity" -> actual == Double.POSITIVE_INFINITY
            want.isString -> (if (actual is Day) actual.day else actual) == want.content
            want.booleanOrNull != null -> actual == want.booleanOrNull
            else -> actual is Double && Math.abs(actual - number!!) <= 1e-6 * maxOf(1.0, Math.abs(number))
        }
    }

    @Test fun allCases() {
        assertTrue(file.cases.size >= 80)
        assertEquals(file.cases.size, file.cases.map { it.id }.toSet().size)
        val failures = file.cases.mapNotNull { c ->
            val dataset = datasets.getValue(c.dataset)
            val model = Database(dataset).use { daxModel(it, dataset) }
            val result = runCatching { Matrix.evaluate(model, c.dax, c.rows, c.filters, c.measures) }
            val error = result.exceptionOrNull()
            if (c.error != null) {
                val ok = error is DaxError && error.code.name == c.error && c.includes?.let { it in error.message!! } != false
                return@mapNotNull if (ok) null else "${c.id}: expected ${c.error}, got ${(error as? DaxError)?.code} ${error?.message ?: result.getOrNull()}"
            }
            val got = result.getOrNull() ?: return@mapNotNull "${c.id}: ${error}"
            val want = c.expect!!
            val ok = got.rows.map { it.label } == want.rows.map { it[0].content } &&
                got.rows.indices.all { same(want.rows[it][1], got.rows[it].value) } && same(want.total, got.total)
            if (ok) null else "${c.id}: expected ${want.rows} total ${want.total}, got ${got.rows.map { "${it.label}=${it.value}" }} total ${got.total}"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun expectationsAreWhatSqlSays() {
        val failures = file.cases.flatMap { c ->
            Database(datasets.getValue(c.dataset)).use { db ->
                val out = mutableListOf<String>()
                c.sql?.let { sql ->
                    val rows = db.run(sql)!!.rows.filter { it[1] != null }
                    val ok = rows.size == c.expect!!.rows.size && rows.indices.all {
                        rows[it][0].toString() == c.expect.rows[it][0].content && same(c.expect.rows[it][1], rows[it][1].let { v -> if (v is Number) v.toDouble() else v })
                    }
                    if (!ok) out.add("${c.id}: rows differ from SQL")
                }
                c.totalSql?.let { sql ->
                    val total = db.run(sql)!!.rows[0][0].let { v -> if (v is Number) v.toDouble() else v }
                    if (!same(c.expect!!.total, total)) out.add("${c.id}: total ${c.expect.total} is $total in SQL")
                }
                out
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
