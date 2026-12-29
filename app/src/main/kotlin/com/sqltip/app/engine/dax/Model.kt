package com.sqltip.app.engine.dax

import kotlinx.serialization.Serializable

/** A date, kept apart from text. */
data class Day(val day: String)

@Serializable
data class RelationshipSpec(val from: String, val to: String)

/** How a dataset's tables relate, as written in the content. */
@Serializable
data class ModelSpec(
    val relationships: List<RelationshipSpec> = emptyList(),
    val dateTable: String? = null,
    val dateColumns: List<String> = emptyList(),
    val sortBy: Map<String, String> = emptyMap(),
)

enum class ColumnType { NUMBER, TEXT, DATE }

/** [rows] hold Double, String, Day, Boolean or null. */
class Table(val name: String, val columns: List<String>, val rows: List<MutableList<Any?>>) {
    var types: List<ColumnType> = emptyList()
        internal set
}

data class Column(val t: Int, val c: Int)

data class Relationship(val from: Column, val to: Column)

/** Text compares without case, as in DAX. */
internal fun key(v: Any?): String = when (v) {
    null -> "~"
    is String -> "s" + v.lowercase()
    is Day -> "d" + v.day
    is Double -> if (v == 0.0) "0" else v.toString()
    else -> v.toString()
}

/** The data model a measure is evaluated on: tables and many-to-one, single-direction relationships. */
class Model(val tables: List<Table>, spec: ModelSpec) {
    val relationships: List<Relationship>
    val date: Column?
    private val indexes = HashMap<Column, Map<String, List<Int>>>()
    private val sorts = HashMap<Column, Column>()

    init {
        val dates = spec.dateColumns.toSet()
        for (table in tables) {
            table.types = table.columns.mapIndexed { c, name ->
                if ("${table.name}[$name]" in dates) {
                    for (row in table.rows) (row[c] as? String)?.let { row[c] = Day(it) }
                    ColumnType.DATE
                } else if (table.rows.firstOrNull { it[c] != null }?.get(c) is String) ColumnType.TEXT
                else ColumnType.NUMBER
            }
        }
        relationships = spec.relationships.map { Relationship(named(it.from), named(it.to)) }
        date = spec.dateTable?.let(::named)
        spec.sortBy.forEach { (column, by) -> sorts[named(column)] = named(by) }
    }

    fun table(name: String): Int = tables.indexOfFirst { it.name.equals(name, ignoreCase = true) }

    fun column(t: Int, name: String): Int = tables[t].columns.indexOfFirst { it.equals(name, ignoreCase = true) }

    /** `Table[Column]` from the content, which must exist. */
    fun named(text: String): Column {
        val match = columnName.matchEntire(text)
        val t = match?.let { table(it.groupValues[1]) } ?: -1
        val c = if (t < 0) -1 else column(t, match!!.groupValues[2])
        require(c >= 0) { "no column $text" }
        return Column(t, c)
    }

    fun title(col: Column) = "${tables[col.t].name}[${tables[col.t].columns[col.c]}]"

    fun sortColumn(col: Column): Column = sorts[col] ?: col

    /** Row numbers by value of one column. */
    fun index(col: Column): Map<String, List<Int>> = synchronized(indexes) {
        indexes.getOrPut(col) {
            val index = LinkedHashMap<String, MutableList<Int>>()
            tables[col.t].rows.forEachIndexed { i, row -> index.getOrPut(key(row[col.c])) { mutableListOf() }.add(i) }
            index
        }
    }

    /** The table and every table on the one side of its relationships, directly or through others. */
    fun expanded(t: Int): List<Int> {
        val out = mutableListOf(t)
        var i = 0
        while (i < out.size) {
            for (r in relationships) if (r.from.t == out[i] && r.to.t !in out) out.add(r.to.t)
            i++
        }
        return out
    }

    /** The row of a one-side table that belongs to [row] of [t], following relationships. */
    fun related(t: Int, row: Int, target: Int): Int? {
        if (t == target) return row
        for (r in relationships) {
            if (r.from.t != t || target !in expanded(r.to.t)) continue
            val match = index(r.to)[key(tables[t].rows[row][r.from.c])]?.firstOrNull()
            return match?.let { related(r.to.t, it, target) }
        }
        return null
    }

    private companion object {
        val columnName = Regex("([^\\[\\]]+)\\[([^\\[\\]]+)]")
    }
}
