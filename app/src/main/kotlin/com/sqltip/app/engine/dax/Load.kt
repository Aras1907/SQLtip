package com.sqltip.app.engine.dax

import com.sqltip.app.content.Dataset
import com.sqltip.app.engine.Database

/** Reads a dataset's tables out of SQLite into the model measures are evaluated on. */
fun daxModel(db: Database, dataset: Dataset): Model {
    val tables = db.tableNames().map { name ->
        val rows = db.run("SELECT * FROM \"$name\"", 10_000, 20_000)!!.rows
        Table(name, db.columns(name), rows.map { row -> row.mapTo(ArrayList()) { if (it is Number) it.toDouble() else it } })
    }
    return Model(tables, dataset.model)
}
