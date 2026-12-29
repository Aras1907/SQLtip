package com.sqltip.app

import com.sqltip.app.engine.Database
import com.sqltip.app.engine.rowsLabel
import org.junit.Assert.assertEquals
import org.junit.Test

/** The schema viewer: every row of the base data, and a label that says when a table is cut. */
class SchemaTest {
    @Test fun showsTheFirstPageOfEveryTableAndCountsAllOfIt() = content.datasets.values.forEach { dataset ->
        Database(dataset).use { db ->
            db.schema().forEach { t ->
                val all = db.run("SELECT * FROM \"${t.name}\"", maxRows = 100_000)!!.rows
                assertEquals(t.name, all.size, t.total)
                assertEquals(t.name, all.take(Database.PAGE_ROWS), t.rows.rows)
                assertEquals(t.name, all, db.table(t.name).rows)
            }
        }
    }

    @Test fun givesAll400RowsOfTheLongestTable() = Database(content.dataset("product")).use { db ->
        val experiment = db.schema().first { it.name == "experiment" }
        assertEquals(listOf(50, 400, 400), listOf(experiment.rows.rows.size, experiment.total, db.table("experiment").rows.size))
    }

    @Test fun saysHowMuchOfATableIsShown() = assertEquals(
        listOf("9 rows", "1 row", "0 rows", "First 50 of 385 rows", "385 rows"),
        listOf(rowsLabel(9, 9), rowsLabel(1, 1), rowsLabel(0, 0), rowsLabel(50, 385), rowsLabel(385, 385)),
    )
}
