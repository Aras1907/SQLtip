package com.sqltip.app.engine

import com.sqltip.app.content.Dataset
import org.sqlite.JDBC
import org.sqlite.ProgressHandler
import org.sqlite.SQLiteConnection
import org.sqlite.SQLiteLimits
import java.sql.SQLException
import java.util.Properties

data class QueryResult(val columns: List<String>, val rows: List<List<Any?>>, val truncated: Boolean = false)

class SqlTimeout : Exception("The query ran too long and was stopped.")

/** [rows] holds the first rows only when [total] is larger than a page. */
data class TableInfo(val name: String, val columns: List<String>, val total: Int, val rows: QueryResult)

/** How many rows of a table are on screen, so that a cut table never looks complete. */
fun rowsLabel(shown: Int, total: Int): String =
    if (shown < total) "First $shown of $total rows" else "$total ${if (total == 1) "row" else "rows"}"

/**
 * A fresh in-memory SQLite database. Every attempt gets its own instance, so user
 * statements can never damage anything that outlives the attempt.
 */
class Database(dataset: Dataset, variantId: String? = null) : AutoCloseable {
    private val connection = JDBC.createConnection("jdbc:sqlite::memory:", Properties()) as SQLiteConnection
    private var deadline = Long.MAX_VALUE
    private var timedOut = false

    init {
        exec("PRAGMA foreign_keys = ON")
        Sql.split(dataset.schema).forEach(::exec)
        Sql.split(dataset.data).forEach(::exec)
        if (variantId != null) Sql.split(dataset.variants.first { it.id == variantId }.sql).forEach(::exec)
        // Guards against memory bombs and file access from the sandbox.
        connection.setLimit(SQLiteLimits.SQLITE_LIMIT_LENGTH, 100_000)
        connection.setLimit(SQLiteLimits.SQLITE_LIMIT_ATTACHED, 0)
        exec("PRAGMA max_page_count = 4096")
        // Stops sort or join bombs from exhausting memory; SQLite only allows lowering this.
        exec("PRAGMA hard_heap_limit = 134217728")
        ProgressHandler.setHandler(connection, 1000, object : ProgressHandler() {
            override fun progress(): Int {
                if (System.nanoTime() > deadline) {
                    timedOut = true
                    return 1
                }
                return 0
            }
        })
    }

    private fun exec(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** Runs one statement. Returns null for statements that produce no result set. */
    fun run(statement: String, timeoutMs: Long = TIMEOUT_MS, maxRows: Int = MAX_ROWS): QueryResult? {
        // The driver itself, not SQLite, handles these two, and they read and write files.
        val first = Sql.firstWord(statement)
        if (first == "backup" || first == "restore") throw SQLException("near \"$first\": syntax error")
        deadline = System.nanoTime() + timeoutMs * 1_000_000
        timedOut = false
        try {
            connection.createStatement().use { st ->
                if (!st.execute(statement)) return null
                st.resultSet.use { rs ->
                    val meta = rs.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = ArrayList<List<Any?>>()
                    var truncated = false
                    while (rs.next()) {
                        if (rows.size == maxRows) {
                            truncated = true
                            break
                        }
                        rows.add(columns.indices.map { rs.getObject(it + 1) })
                    }
                    return QueryResult(columns, rows, truncated)
                }
            }
        } catch (e: SQLException) {
            if (timedOut) throw SqlTimeout()
            throw e
        } finally {
            deadline = Long.MAX_VALUE
        }
    }

    /** Rolls back a transaction the script left open. Returns true if there was one. */
    fun rollbackIfOpen(): Boolean = try {
        exec("ROLLBACK")
        true
    } catch (e: SQLException) {
        false
    }

    fun tableNames(): List<String> = run(
        "SELECT name FROM sqlite_schema WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name"
    )!!.rows.map { it[0] as String }

    fun columns(table: String): List<String> =
        run("SELECT name FROM pragma_table_info('${table.replace("'", "''")}')")!!.rows.map { it[0] as String }

    /** The first [limit] rows of a table, or all of them. */
    fun table(name: String, limit: Int = Int.MAX_VALUE): QueryResult = run("SELECT * FROM \"$name\" LIMIT $limit", maxRows = limit)!!

    fun schema(pageRows: Int = PAGE_ROWS): List<TableInfo> = tableNames().map { t ->
        val types = run("SELECT name, type FROM pragma_table_info('$t')")!!.rows.map { "${it[0]} ${it[1]}".trim() }
        val total = (run("SELECT COUNT(*) FROM \"$t\"")!!.rows[0][0] as Number).toInt()
        TableInfo(t, types, total, table(t, pageRows))
    }

    override fun close() = connection.close()

    companion object {
        const val TIMEOUT_MS = 2500L
        const val MAX_ROWS = 500
        /** How many rows of a table the schema shows before "Show all". */
        const val PAGE_ROWS = 50
    }
}

fun formatValue(v: Any?): String = when (v) {
    null -> "NULL"
    is Double -> (Math.round(v * 1e6) / 1e6).toString()
    is ByteArray -> "<${v.size} bytes>"
    else -> v.toString()
}
