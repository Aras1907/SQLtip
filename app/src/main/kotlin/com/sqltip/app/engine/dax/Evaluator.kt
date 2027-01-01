package com.sqltip.app.engine.dax

import com.sqltip.app.engine.Code
import kotlin.math.abs
import kotlin.math.pow

/** A filter on one column, or on the rows of a table and everything related to it. */
sealed class Filter {
    data class Values(val col: Column, val keys: Set<String>) : Filter()
    data class Rows(val t: Int, val rows: Set<Int>, val without: List<Int> = emptyList()) : Filter()
}

class Context(val filters: List<Filter> = emptyList()) {
    internal val cache = HashMap<Int, List<Int>>()
}

/** Whole rows of a model table ([base] set), or distinct values of some columns. */
private class TableValue(
    val base: Int?,
    val columns: List<Column>,
    val rows: List<Int> = emptyList(),
    val tuples: List<List<Any?>> = emptyList(),
) {
    val size: Int get() = if (base == null) tuples.size else rows.size
}

private class RowContext(val table: TableValue, val i: Int)

/** A value is a Double, String, Boolean, Day, null or a table. */
private class Scope(val ctx: Context, val rows: List<RowContext> = emptyList(), val vars: Map<String, Any?> = emptyMap()) {
    fun row(table: TableValue, i: Int) = Scope(ctx, rows + RowContext(table, i), vars)
}

private class Added(val filter: Filter, val keep: Boolean = false)

private const val MAX_STEPS = 3_000_000
private const val MAX_DEPTH = 40

private val supported = listOf(
    "SUM", "AVERAGE", "MIN", "MAX", "COUNTROWS", "DISTINCTCOUNT", "DIVIDE", "CALCULATE", "FILTER", "ALL", "REMOVEFILTERS",
    "KEEPFILTERS", "VALUES", "SUMX", "AVERAGEX", "RELATED", "RANKX", "IF", "SWITCH", "BLANK", "ISBLANK", "HASONEVALUE", "SELECTEDVALUE",
    "TOTALYTD", "SAMEPERIODLASTYEAR", "DATEADD", "NOT", "TRUE", "FALSE",
)

/** Real DAX functions outside the subset, so they are never called mistakes. */
private val real = ("ABS ADDCOLUMNS ALLEXCEPT ALLNOBLANKROW ALLSELECTED AND APPROXIMATEDISTINCTCOUNT AVERAGEA CALCULATETABLE CALENDAR CALENDARAUTO CEILING " +
    "CLOSINGBALANCEMONTH COALESCE COMBINEVALUES CONCATENATE CONCATENATEX CONTAINS CONTAINSSTRING CONVERT COUNT COUNTA COUNTAX COUNTBLANK COUNTX " +
    "CROSSFILTER CROSSJOIN CURRENCY DATATABLE DATE DATEDIFF DATESBETWEEN DATESINPERIOD DATESMTD DATESQTD DATESYTD DATEVALUE DAY DISTINCT EARLIER " +
    "EARLIEST EDATE ENDOFMONTH ENDOFQUARTER ENDOFYEAR EOMONTH ERROR EVEN EXACT EXCEPT EXP FACT FIND FIRSTDATE FIRSTNONBLANK FIXED FLOOR FORMAT " +
    "GENERATE GENERATESERIES GEOMEAN GROUPBY HASONEFILTER HOUR IFERROR INDEX INT INTERSECT ISCROSSFILTERED ISEMPTY ISERROR ISFILTERED ISINSCOPE " +
    "ISNUMBER ISONORAFTER ISSELECTEDMEASURE ISTEXT LASTDATE LASTNONBLANK LEFT LEN LN LOG LOOKUPVALUE LOWER MAXA MAXX MEDIAN MEDIANX MID MINA MINX " +
    "MINUTE MOD MONTH MROUND NATURALINNERJOIN NATURALLEFTOUTERJOIN NEXTDAY NEXTMONTH NEXTQUARTER NEXTYEAR NOW ODD OFFSET OPENINGBALANCEMONTH OR " +
    "PARALLELPERIOD PATH PERCENTILE PERCENTILEX POWER PREVIOUSDAY PREVIOUSMONTH PREVIOUSQUARTER PREVIOUSYEAR PRODUCT PRODUCTX QUARTER QUOTIENT RAND " +
    "RANDBETWEEN RANK RELATEDTABLE REPLACE REPT RIGHT ROUND ROUNDDOWN ROUNDUP ROW ROWNUMBER SEARCH SECOND SELECTCOLUMNS SELECTEDMEASURE SIGN SQRT " +
    "STARTOFMONTH STARTOFQUARTER STARTOFYEAR STDEV.P STDEV.S STDEVX.P STDEVX.S SUBSTITUTE SUBSTITUTEWITHINDEX SUMMARIZE SUMMARIZECOLUMNS TIME " +
    "TODAY TOPN TOTALMTD TOTALQTD TREATAS TRIM TRUNC UNICHAR UNION UPPER USERELATIONSHIP USERNAME USERPRINCIPALNAME VALUE VAR.P VAR.S WEEKDAY " +
    "WEEKNUM WINDOW XIRR XNPV YEAR YEARFRAC").split(" ").toSet()

private fun naked(name: String) = DaxError(
    Code.NAKED_COLUMN,
    "`$name` has many values here, and a measure must return one. Combine them into one, for example with `SUM`, `MIN` or `COUNTROWS`.",
)

private fun general(message: String) = DaxError(Code.DAX_ERROR, message)

/** Evaluates a measure in a filter context, following DAX where the course relies on it. */
class Evaluator(private val model: Model, measures: List<Measure> = emptyList()) {
    private var steps = 0
    private var depth = 0
    private val byName = measures.associateBy { it.name.lowercase() }

    private fun step(n: Int = 1) {
        steps += n
        if (steps > MAX_STEPS) throw DaxError(Code.TIMEOUT, "Stopped: this measure takes too long. Check for a function such as SUMX inside another one, both going through a large table.")
    }

    /** Reports unknown names anywhere in a measure, as DAX does before anything is calculated. */
    fun validate(node: Node, vars: Set<String> = emptySet()) {
        if (++depth > 200) throw unsupported("nesting this deep")
        fun all(nodes: List<Node?>) = nodes.forEach { n -> n?.let { validate(it, vars) } }
        when (node) {
            is Node.Column -> if (!isMeasure(node)) columnNamed(node.table, node.name)
            is Node.Name -> if (node.name.lowercase() !in byName && model.tables.indices.none { model.column(it, node.name) >= 0 }) throw unknownMeasure(node.name)
            is Node.Ref -> if (node.name.lowercase() !in vars && model.table(node.name) < 0) value(node, Scope(Context()))
            is Node.Unary -> validate(node.value, vars)
            is Node.Binary -> all(listOf(node.left, node.right))
            is Node.In -> all(listOf(node.value) + (node.list ?: listOf(node.table)))
            is Node.Vars -> {
                val inner = vars.toMutableSet()
                for ((name, value) in node.vars) {
                    validate(value, inner)
                    inner.add(name)
                }
                validate(node.body, inner)
            }
            is Node.Call -> {
                if (node.fn !in supported) unknownFunction(node.fn)
                // The last words of these name a period or an order, not a table.
                all(if (node.fn == "DATEADD") node.args.take(2) else if (node.fn == "RANKX") node.args.take(3) else node.args)
            }
            is Node.Num, is Node.Text, is Node.Bool -> Unit
        }
        depth--
    }

    /** The value of a measure in a filter context. */
    fun measure(body: Node, ctx: Context): Any? = scalar(body, Scope(ctx))

    /* Visibility: which rows of a table a filter context leaves. */

    private fun restricted(ctx: Context, t: Int): Boolean =
        ctx.filters.any {
            when (it) {
                is Filter.Values -> it.col.t == t
                is Filter.Rows -> it.t == t || (t !in it.without && t in model.expanded(it.t))
            }
        } || model.relationships.any { it.from.t == t && restricted(ctx, it.to.t) }

    fun visible(ctx: Context, t: Int): List<Int> {
        ctx.cache[t]?.let { return it }
        val table = model.tables[t]
        val own = ctx.filters.filterIsInstance<Filter.Values>().filter { it.col.t == t }
        val whole = ctx.filters.filterIsInstance<Filter.Rows>()
        // Start from the narrowest filter, so that a single row is found without reading the table.
        var best: List<Int>? = null
        var size = table.rows.size
        for (f in own) {
            val index = model.index(f.col)
            var n = 0
            for (k in f.keys) n += index[k]?.size ?: 0
            if (n < size) {
                size = n
                best = f.keys.flatMap { index[it].orEmpty() }.sorted()
            }
        }
        var rows = best ?: table.rows.indices.toList()
        step(rows.size + 1)
        rows = rows.filter { i -> own.all { key(table.rows[i][it.col.c]) in it.keys } && whole.all { it.t != t || i in it.rows } }
        for (r in model.relationships) {
            if (r.from.t != t || !restricted(ctx, r.to.t)) continue
            val allowed = visible(ctx, r.to.t).mapTo(HashSet()) { key(model.tables[r.to.t].rows[it][r.to.c]) }
            rows = rows.filter { key(table.rows[it][r.from.c]) in allowed }
        }
        // A filter on whole fact rows also narrows the tables they point to.
        for (f in whole) {
            if (f.t == t || t in f.without || t !in model.expanded(f.t)) continue
            step(f.rows.size)
            val reached = f.rows.mapNotNullTo(HashSet()) { model.related(f.t, it, t) }
            rows = rows.filter { it in reached }
        }
        ctx.cache[t] = rows
        return rows
    }

    private fun cell(col: Column, row: Int): Any? = model.tables[col.t].rows[row][col.c]

    /** The distinct combinations of some columns of one table among [rows]. */
    private fun distinct(columns: List<Column>, rows: List<Int>): TableValue {
        val seen = HashSet<String>()
        val tuples = mutableListOf<List<Any?>>()
        step(rows.size)
        for (i in rows) {
            val tuple = columns.map { cell(it, i) }
            if (seen.add(tuple.joinToString("\u0001") { key(it) })) tuples.add(tuple)
        }
        return TableValue(null, columns, tuples = tuples)
    }

    private fun baseTable(t: Int, rows: List<Int>) = TableValue(t, model.tables[t].columns.indices.map { Column(t, it) }, rows)

    /* Names. */

    private fun tableNamed(name: String): Int {
        val t = model.table(name)
        if (t >= 0) return t
        val guess = closestName(name, model.tables.map { it.name })
        throw DaxError(Code.UNKNOWN_TABLE, "There is no table called `$name`." + (guess?.let { " Did you mean `$it`?" } ?: ""))
    }

    private fun columnNamed(table: String, name: String): Column {
        val t = tableNamed(table)
        val c = model.column(t, name)
        if (c >= 0) return Column(t, c)
        val guess = closestName(name, model.tables[t].columns)
        val owners = model.tables.filterIndexed { i, _ -> model.column(i, name) >= 0 }.map { "`${it.name}`" }
        throw DaxError(
            Code.UNKNOWN_COLUMN,
            "`${model.tables[t].name}` has no column `$name`." +
                (guess?.let { " Did you mean `$it`?" } ?: if (owners.isNotEmpty()) " It is in ${owners.joinToString()}." else ""),
        )
    }

    private fun column(node: Node?, fn: String): Column {
        if (node is Node.Column) {
            val t = model.table(node.table)
            if (t >= 0 && node.name.lowercase() in byName && model.column(t, node.name) < 0) throw general("`$fn` needs a column, and `${node.name}` is a measure.")
            return columnNamed(node.table, node.name)
        }
        if (node is Node.Name) throw general("`$fn` needs a column written with its table, as in `Sales[Amount]`.")
        val hint = if (fn == "SUM" || fn == "AVERAGE") " To calculate row by row, use `${fn}X`." else ""
        throw general("`$fn` needs one column, such as `Sales[Amount]`.$hint")
    }

    /** The value of a column in the innermost row context that has it, wrapped so that BLANK is told apart. */
    private fun current(col: Column, scope: Scope): Pair<Boolean, Any?> {
        for (n in scope.rows.indices.reversed()) {
            val table = scope.rows[n].table
            val i = scope.rows[n].i
            if (table.base == col.t) return true to cell(col, table.rows[i])
            val at = if (table.base == null) table.columns.indexOf(col) else -1
            if (at >= 0) return true to table.tuples[i][at]
        }
        return false to null
    }

    private fun columnValue(col: Column, scope: Scope): Any? {
        val (found, value) = current(col, scope)
        if (found) return value
        if (scope.rows.any { r -> r.table.base?.let { col.t in model.expanded(it) } == true }) {
            throw DaxError(Code.NAKED_COLUMN, "`${model.title(col)}` is in a related table. When you work row by row, get it with `RELATED(${model.title(col)})`.")
        }
        throw naked(model.title(col))
    }

    private fun call(name: String, scope: Scope): Any? {
        val measure = byName.getValue(name.lowercase())
        if (++depth > MAX_DEPTH) throw general("This measure refers to itself, directly or through another measure.")
        // A measure used inside an iterator filters by the current row: context transition.
        val ctx = if (scope.rows.isEmpty()) scope.ctx else transition(scope)
        val value = measure(measure.body, ctx)
        depth--
        return value
    }

    private fun unknownMeasure(name: String): DaxError {
        model.tables.forEachIndexed { t, table ->
            val c = model.column(t, name)
            if (c >= 0) return naked("${table.name}[${table.columns[c]}]")
        }
        val guess = closestName(name, byName.values.map { it.name })
        return DaxError(Code.UNKNOWN_MEASURE, "There is no measure called `[$name]` in this model." + (guess?.let { " Did you mean `[$it]`?" } ?: ""))
    }

    /* Filter changes. */

    /** Adds [added] to a context, each replacing what filtered the same columns unless it is to be kept. */
    private fun apply(ctx: Context, added: List<Added>): Context {
        var filters = ctx.filters
        for (a in added) {
            if (a.keep) continue
            when (val filter = a.filter) {
                is Filter.Values -> {
                    val date = model.date
                    // Filtering the date column of a date table clears the table's other filters.
                    val clearsDates = date != null && filter.col == date
                    filters = filters.filter { it !is Filter.Values || !(it.col == filter.col || (clearsDates && it.col.t == date!!.t)) }
                    if (clearsDates) filters = without(filters, date!!.t)
                }
                is Filter.Rows -> filters = without(filters, filter.t)
            }
        }
        return Context(filters + added.map { it.filter })
    }

    /** Removes every filter from a table and the tables it points to. */
    private fun without(filters: List<Filter>, t: Int): List<Filter> {
        val gone = model.expanded(t)
        return filters.mapNotNull {
            when (it) {
                is Filter.Values -> it.takeIf { _ -> it.col.t !in gone }
                is Filter.Rows -> if (it.t == t) null else it.copy(without = it.without + gone)
            }
        }
    }

    /** Turns the current rows into filters on all their columns, related tables included. */
    private fun transition(scope: Scope): Context {
        val added = LinkedHashMap<Column, Set<String>>()
        fun set(col: Column, value: Any?) {
            added.remove(col)
            added[col] = setOf(key(value))
        }
        for (row in scope.rows) {
            val table = row.table
            val base = table.base
            if (base == null) table.columns.forEachIndexed { n, col -> set(col, table.tuples[row.i][n]) }
            else for (t in model.expanded(base)) {
                val at = model.related(base, table.rows[row.i], t) ?: continue
                model.tables[t].columns.indices.forEach { set(Column(t, it), cell(Column(t, it), at)) }
            }
        }
        step(added.size)
        // Each replaces what filtered its own column; the date table rule must not undo the row's other columns.
        val date = model.date
        val byDate = date != null && date in added
        var filters = scope.ctx.filters.filter { it !is Filter.Values || !(it.col in added || (byDate && it.col.t == date!!.t)) }
        if (byDate) filters = without(filters, date!!.t)
        return Context(filters + added.map { Filter.Values(it.key, it.value) })
    }

    private fun calculate(expression: Node, args: List<Node?>, scope: Scope): Any? {
        val added = mutableListOf<Added>()
        val cleared = mutableListOf<Node.Call>()
        // Filter arguments are evaluated first, in the context outside.
        for (given in args) {
            var arg = given ?: throw general("`CALCULATE` has an empty filter argument: check the commas.")
            if (arg is Node.Call && (arg.fn == "ALL" || arg.fn == "REMOVEFILTERS")) {
                cleared.add(arg)
                continue
            }
            var keep = false
            if (arg is Node.Call && arg.fn == "KEEPFILTERS") {
                if (arg.args.size != 1) throw general("`KEEPFILTERS` takes one filter.")
                keep = true
                arg = arg.args[0] ?: throw general("`KEEPFILTERS` takes one filter.")
            }
            added.add(Added(filterArgument(arg, scope), keep))
        }
        var ctx = if (scope.rows.isEmpty()) scope.ctx else transition(scope)
        for (node in cleared) ctx = clear(ctx, node)
        if (added.isNotEmpty()) ctx = apply(ctx, added)
        return scalar(expression, Scope(ctx, vars = scope.vars))
    }

    private fun clear(ctx: Context, node: Node.Call): Context {
        if (node.args.isEmpty()) return Context()
        var filters = ctx.filters
        for (arg in node.args) {
            if (arg is Node.Ref) filters = without(filters, tableNamed(arg.name))
            else {
                val col = column(arg, node.fn)
                filters = filters.filter { it !is Filter.Values || it.col != col }
            }
        }
        return Context(filters)
    }

    private fun filterArgument(node: Node, scope: Scope): Filter {
        val boolean = node is Node.Binary || node is Node.In || node is Node.Bool || (node is Node.Unary && node.op == "NOT") ||
            (node is Node.Call && (node.fn == "NOT" || node.fn == "ISBLANK"))
        if (boolean) {
            val columns = mutableListOf<Column>()
            filterColumns(node, columns)
            if (columns.isEmpty()) throw general("A filter in `CALCULATE` must test a column, as in `Product[Category] = \"Audio\"`.")
            if (columns.any { it.t != columns[0].t }) throw general("One true/false filter cannot test columns of two tables. Use two filters, or `FILTER`.")
            if (columns.size > 1) throw unsupported("one true/false filter on several columns (write one filter per column)")
            val col = columns[0]
            val keys = HashSet<String>()
            for ((k, rows) in model.index(col)) {
                val table = TableValue(null, listOf(col), tuples = listOf(listOf(cell(col, rows[0]))))
                step()
                if (truth(scalar(node, scope.row(table, 0)))) keys.add(k)
            }
            return Filter.Values(col, keys)
        }
        val value = value(node, scope) as? TableValue ?: throw general("A filter in `CALCULATE` must be a condition or a table, not a single value.")
        if (value.base != null) return Filter.Rows(value.base, value.rows.toHashSet())
        if (value.columns.size != 1) throw unsupported("a filter table with several columns")
        return Filter.Values(value.columns[0], value.tuples.mapTo(HashSet()) { key(it[0]) })
    }

    /** The columns a true/false filter tests. An aggregation in it is worked out in the filters around `CALCULATE`; a measure is not allowed. */
    private fun filterColumns(node: Node, out: MutableList<Column>) {
        fun measure() = general("A true/false filter in `CALCULATE` cannot use a measure. Put it in a `VAR` first, or use `FILTER`.")
        when (node) {
            is Node.Column -> {
                if (isMeasure(node)) throw measure()
                val col = columnNamed(node.table, node.name)
                if (col !in out) out.add(col)
            }
            is Node.Name -> throw if (node.name.lowercase() in byName) measure() else unknownMeasure(node.name)
            is Node.Binary -> {
                filterColumns(node.left, out)
                filterColumns(node.right, out)
            }
            is Node.Unary -> filterColumns(node.value, out)
            is Node.In -> {
                filterColumns(node.value, out)
                node.list?.forEach { filterColumns(it, out) }
            }
            is Node.Call -> {
                if (node.fn !in listOf("NOT", "ISBLANK", "BLANK", "TRUE", "FALSE", "IF", "SWITCH", "DIVIDE")) {
                    val arg = node.args.firstOrNull()
                    if (node.fn in listOf("SUM", "AVERAGE", "MIN", "MAX", "DISTINCTCOUNT", "COUNTROWS") &&
                        (arg is Node.Name || arg is Node.Column && !isMeasure(arg))
                    ) return
                    if (node.fn in supported) throw unsupported("`${node.fn}` inside a true/false filter (put it in a `VAR` first)")
                    unknownFunction(node.fn)
                }
                node.args.forEach { a -> a?.let { filterColumns(it, out) } }
            }
            is Node.Vars -> throw unsupported("`VAR` inside a `CALCULATE` filter")
            is Node.Num, is Node.Text, is Node.Bool, is Node.Ref -> Unit
        }
    }

    private fun isMeasure(node: Node.Column): Boolean {
        val t = model.table(node.table)
        return t >= 0 && model.column(t, node.name) < 0 && node.name.lowercase() in byName
    }

    /* Time intelligence. */

    private fun dateColumn(node: Node?, fn: String): Column {
        val col = column(node, fn)
        if (col != model.date) throw unsupported("`$fn` on anything but the date table column `${model.date?.let(model::title) ?: "Dates[Date]"}`")
        return col
    }

    private fun visibleDays(col: Column, ctx: Context): List<String> = visible(ctx, col.t).map { (cell(col, it) as Day).day }.sorted()

    private fun dateSet(col: Column, days: List<String>): TableValue {
        val index = model.index(col)
        return TableValue(null, listOf(col), tuples = days.filter { "d$it" in index }.map { listOf(Day(it)) })
    }

    private fun shift(col: Column, amount: Long, unit: String, scope: Scope): TableValue {
        if (scope.rows.isNotEmpty()) throw unsupported("moving dates inside a row context")
        val days = visibleDays(col, scope.ctx)
        if (days.isEmpty()) return dateSet(col, emptyList())
        if (unit == "DAY") return dateSet(col, days.map { Dates.isoOf(Dates.dayNumber(it) + amount) })
        val months = amount * when (unit) {
            "MONTH" -> 1
            "QUARTER" -> 3
            else -> 12
        }
        val first = days.first()
        val last = days.last()
        if (Dates.dayNumber(last) - Dates.dayNumber(first) != days.size - 1L) throw unsupported("time intelligence over dates with gaps between them")
        val from: String
        val to: String
        if (Dates.isMonthStart(first) && Dates.isMonthEnd(last)) {
            // Whole months move to whole months, so February gets all its days.
            from = Dates.monthStart(Dates.addMonths(first, months))
            to = Dates.monthEnd(Dates.addMonths(Dates.monthStart(last), months))
        } else {
            if (Dates.isMonthEnd(last) || Dates.isMonthEnd(first)) throw unsupported("moving a part of a month that touches its last day")
            from = Dates.addMonths(first, months)
            to = Dates.addMonths(last, months)
        }
        val out = (Dates.dayNumber(from)..Dates.dayNumber(to)).map(Dates::isoOf)
        step(out.size)
        return dateSet(col, out)
    }

    private fun yearToDate(col: Column, ctx: Context): TableValue {
        val last = visibleDays(col, ctx).lastOrNull() ?: return dateSet(col, emptyList())
        return dateSet(col, (Dates.dayNumber(last.take(4) + "-01-01")..Dates.dayNumber(last)).map(Dates::isoOf))
    }

    /* Expressions. */

    private fun scalar(node: Node, scope: Scope): Any? = single(value(node, scope))

    /** A table of one column and one row stands for its value; anything larger does not. */
    private fun single(value: Any?): Any? {
        if (value !is TableValue) return value
        val oneColumn = value.base == null && value.columns.size == 1
        if (oneColumn && value.size <= 1) return value.tuples.firstOrNull()?.get(0)
        if (oneColumn) throw general("`${model.title(value.columns[0])}` has several values here, but one value is needed. `SELECTEDVALUE` returns it only when there is one.")
        throw general("This returns a table where one value is needed. Count it with `COUNTROWS` or add it up with `SUMX`.")
    }

    private fun table(node: Node?, scope: Scope, fn: String): TableValue =
        node?.let { value(it, scope) } as? TableValue ?: throw general("`$fn` needs a table, such as `Sales` or `VALUES(Product[Category])`.")

    private fun truth(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Double -> v != 0.0
        else -> throw general("A condition must be true or false, not text or a date.")
    }

    private fun number(v: Any?): Double = when (v) {
        null -> 0.0
        is Double -> v
        is String -> throw unsupported("arithmetic with text")
        is Day -> throw unsupported("arithmetic with dates")
        else -> throw unsupported("arithmetic with TRUE and FALSE")
    }

    private fun compare(a: Any?, b: Any?): Int {
        fun blank(other: Any?): Any? = when (other) {
            is Double -> 0.0
            is String -> ""
            is Boolean -> false
            null -> null
            else -> throw unsupported("comparing a date with BLANK")
        }
        val x = a ?: blank(b)
        val y = b ?: blank(a)
        if (x == null || y == null) return 0
        if (x is Double && y is Double) return if (x == y || abs(x - y) <= 1e-9 * maxOf(1.0, abs(x))) 0 else if (x < y) -1 else 1
        if (x is String && y is String) return x.lowercase().compareTo(y.lowercase()).coerceIn(-1, 1)
        if (x is Boolean && y is Boolean) return x.compareTo(y)
        if (x is Day && y is Day) return x.day.compareTo(y.day).coerceIn(-1, 1)
        fun kind(v: Any) = when (v) {
            is Double -> "a number"
            is String -> "text"
            is Boolean -> "TRUE/FALSE"
            else -> "a date"
        }
        throw general("Cannot compare ${kind(x)} with ${kind(y)}.")
    }

    private fun binary(node: Node.Binary, scope: Scope): Any? {
        val op = node.op
        if (op == "&&" || op == "||") {
            val left = truth(scalar(node.left, scope))
            if (if (op == "&&") !left else left) return left
            return truth(scalar(node.right, scope))
        }
        val a = scalar(node.left, scope)
        val b = scalar(node.right, scope)
        when (op) {
            "=" -> return compare(a, b) == 0
            "==" -> return if (a == null || b == null) a == null && b == null else compare(a, b) == 0
            "<>" -> return compare(a, b) != 0
            "<" -> return compare(a, b) < 0
            ">" -> return compare(a, b) > 0
            "<=" -> return compare(a, b) <= 0
            ">=" -> return compare(a, b) >= 0
        }
        val x = number(a)
        val y = number(b)
        // BLANK counts as zero when added, and makes a product or quotient BLANK when it is the thing multiplied.
        return when (op) {
            "+" -> if (a == null && b == null) null else x + y
            "-" -> if (a == null && b == null) null else x - y
            "*" -> if (a == null || b == null) null else x * y
            "/" -> if (a == null) null else x / y
            else -> if (a == null) null else x.pow(y)
        }
    }

    private fun value(node: Node, scope: Scope): Any? {
        step()
        return when (node) {
            is Node.Num -> node.value
            is Node.Text -> node.value
            is Node.Bool -> node.value
            is Node.Column -> if (isMeasure(node)) call(node.name, scope) else columnValue(columnNamed(node.table, node.name), scope)
            is Node.Name -> nameValue(node, scope)
            is Node.Ref -> refValue(node, scope)
            is Node.Unary -> {
                val v = scalar(node.value, scope)
                if (node.op == "NOT") !truth(v) else if (v == null) null else -number(v)
            }
            is Node.Binary -> binary(node, scope)
            is Node.In -> {
                val v = scalar(node.value, scope)
                if (node.list != null) node.list.any { compare(v, scalar(it, scope)) == 0 }
                else {
                    val table = table(node.table, scope, "IN")
                    if (table.base != null || table.columns.size != 1) throw general("`IN` needs a list in `{ }` or a table with one column.")
                    table.tuples.any { compare(v, it[0]) == 0 }
                }
            }
            is Node.Vars -> {
                val vars = scope.vars.toMutableMap()
                for ((name, expression) in node.vars) {
                    if (model.table(name) >= 0) throw general("`$name` is a table name and cannot be a variable.")
                    vars[name] = value(expression, Scope(scope.ctx, scope.rows, vars.toMap()))
                }
                value(node.body, Scope(scope.ctx, scope.rows, vars))
            }
            is Node.Call -> invoke(node.fn, node.args, scope)
        }
    }

    private fun nameValue(node: Node.Name, scope: Scope): Any? {
        if (node.name.lowercase() in byName) return call(node.name, scope)
        // [Column] alone means the column of the current row.
        for (n in scope.rows.indices.reversed()) {
            val t = scope.rows[n].table.base ?: continue
            if (model.column(t, node.name) >= 0) return columnValue(Column(t, model.column(t, node.name)), scope)
        }
        throw unknownMeasure(node.name)
    }

    private fun refValue(node: Node.Ref, scope: Scope): Any? {
        val variable = node.name.lowercase()
        if (variable in scope.vars) return scope.vars[variable]
        val t = model.table(node.name)
        if (t >= 0) return baseTable(t, visible(scope.ctx, t))
        if (variable in byName) throw DaxError(Code.SYNTAX_ERROR, "Write the measure in square brackets: `[${node.name}]`.")
        val owner = model.tables.indices.firstOrNull { model.column(it, node.name) >= 0 }
        if (owner != null) throw DaxError(Code.SYNTAX_ERROR, "Write a column with its table and square brackets: `${model.tables[owner].name}[${node.name}]`.")
        val guess = closestName(node.name, model.tables.map { it.name })
        throw DaxError(Code.UNKNOWN_TABLE, "`${node.name}` is not a table or a variable here." + (guess?.let { " Did you mean `$it`?" } ?: " Text goes in double quotes, like \"Audio\"."))
    }

    private fun unknownFunction(fn: String): Nothing {
        if (fn in real) throw unsupported("`$fn`")
        closestName(fn, supported)?.let { throw DaxError(Code.UNKNOWN_FUNCTION, "There is no function called `$fn`. Did you mean `$it`?") }
        throw DaxError(Code.UNSUPPORTED, "SQLtip does not support a function called `$fn` here. Check the spelling.")
    }

    private fun arity(fn: String, args: List<Node?>, min: Int, max: Int, shape: String) {
        if (args.size < min || args.size > max || args.take(min).any { it == null }) throw general("`$fn` is written `$fn($shape)`.")
    }

    private fun invoke(fn: String, args: List<Node?>, scope: Scope): Any? {
        when (fn) {
            "SUM", "AVERAGE", "MIN", "MAX" -> {
                if ((fn == "MIN" || fn == "MAX") && args.size == 2) throw unsupported("`$fn` with two values")
                arity(fn, args, 1, 1, "Table[Column]")
                val col = column(args[0], fn)
                val type = model.tables[col.t].types[col.c]
                if (type == ColumnType.TEXT) {
                    if (fn == "MIN" || fn == "MAX") throw unsupported("`$fn` of text")
                    throw general("`$fn` needs numbers, but `${model.title(col)}` holds text.")
                }
                if (type == ColumnType.DATE && (fn == "SUM" || fn == "AVERAGE")) throw unsupported("`$fn` of dates")
                val rows = visible(scope.ctx, col.t)
                step(rows.size)
                val values = rows.mapNotNull { cell(col, it) }
                if (values.isEmpty()) return null
                if (fn == "MIN") return values.reduce { a, b -> if (compare(b, a) < 0) b else a }
                if (fn == "MAX") return values.reduce { a, b -> if (compare(b, a) > 0) b else a }
                val sum = values.sumOf { it as Double }
                return if (fn == "SUM") sum else sum / values.size
            }
            "COUNTROWS" -> {
                arity(fn, args, 1, 1, "Table")
                return table(args[0], scope, fn).size.takeIf { it > 0 }?.toDouble()
            }
            "DISTINCTCOUNT" -> {
                arity(fn, args, 1, 1, "Table[Column]")
                val col = column(args[0], fn)
                return distinct(listOf(col), visible(scope.ctx, col.t)).size.takeIf { it > 0 }?.toDouble()
            }
            "VALUES" -> {
                arity(fn, args, 1, 1, "Table[Column]")
                val arg = args[0]
                if (arg is Node.Ref) {
                    val t = tableNamed(arg.name)
                    return baseTable(t, visible(scope.ctx, t))
                }
                val col = column(arg, fn)
                return distinct(listOf(col), visible(scope.ctx, col.t))
            }
            "ALL" -> {
                if (args.isEmpty()) throw general("`ALL()` with nothing inside only works as a filter in `CALCULATE`.")
                val first = args[0]
                if (first is Node.Ref) {
                    if (args.size > 1) throw unsupported("`ALL` with several tables")
                    val t = tableNamed(first.name)
                    return baseTable(t, model.tables[t].rows.indices.toList())
                }
                val columns = args.map { column(it, fn) }
                if (columns.any { it.t != columns[0].t }) throw general("The columns in `ALL` must be from one table.")
                return distinct(columns, model.tables[columns[0].t].rows.indices.toList())
            }
            "FILTER" -> {
                arity(fn, args, 2, 2, "Table, condition")
                val table = table(args[0], scope, fn)
                val rows = mutableListOf<Int>()
                val tuples = mutableListOf<List<Any?>>()
                for (i in 0 until table.size) {
                    step()
                    if (!truth(scalar(args[1]!!, scope.row(table, i)))) continue
                    if (table.base == null) tuples.add(table.tuples[i]) else rows.add(table.rows[i])
                }
                return TableValue(table.base, table.columns, rows, tuples)
            }
            "SUMX", "AVERAGEX" -> {
                arity(fn, args, 2, 2, "Table, expression")
                val table = table(args[0], scope, fn)
                var sum = 0.0
                var n = 0
                for (i in 0 until table.size) {
                    step()
                    val v = scalar(args[1]!!, scope.row(table, i)) ?: continue
                    sum += number(v)
                    n++
                }
                if (n == 0) return null
                return if (fn == "SUMX") sum else sum / n
            }
            "RANKX" -> return rank(args, scope)
            "RELATED" -> {
                arity(fn, args, 1, 1, "Table[Column]")
                val col = column(args[0], fn)
                for (n in scope.rows.indices.reversed()) {
                    val table = scope.rows[n].table
                    val base = table.base ?: continue
                    if (base == col.t || col.t !in model.expanded(base)) continue
                    val row = model.related(base, table.rows[scope.rows[n].i], col.t)
                    return row?.let { cell(col, it) }
                }
                throw general("`RELATED` needs to work row by row on a table that has a many-to-one relationship to `${model.tables[col.t].name}`, for example inside SUMX over `Sales`.")
            }
            "CALCULATE" -> {
                val expression = args.firstOrNull() ?: throw general("`CALCULATE` is written `CALCULATE(expression, filter, ...)`.")
                return calculate(expression, args.drop(1), scope)
            }
            "DIVIDE" -> {
                arity(fn, args, 2, 3, "numerator, denominator, alternate")
                val a = scalar(args[0]!!, scope)
                val b = scalar(args[1]!!, scope)
                val y = number(b)
                if (y == 0.0) return args.getOrNull(2)?.let { scalar(it, scope) }
                return if (a == null) null else number(a) / y
            }
            "IF" -> {
                arity(fn, args, 2, 3, "condition, then, else")
                if (truth(scalar(args[0]!!, scope))) return scalar(args[1]!!, scope)
                return args.getOrNull(2)?.let { scalar(it, scope) }
            }
            "SWITCH" -> {
                arity(fn, args, 3, 60, "expression, value, result, ..., else")
                val subject = scalar(args[0]!!, scope)
                var i = 1
                while (i + 1 < args.size) {
                    val test = args[i]
                    val result = args[i + 1]
                    if (test == null || result == null) throw general("`SWITCH` has an empty argument: check the commas.")
                    val value = scalar(test, scope)
                    val other = subject ?: value
                    if ((subject == null) != (value == null) && (other == 0.0 || other == "" || other == false)) throw unsupported("`SWITCH` between BLANK and zero")
                    val matches = if (subject == null || value == null) subject == null && value == null else compare(subject, value) == 0
                    if (matches) return scalar(result, scope)
                    i += 2
                }
                return args.getOrNull(i)?.let { scalar(it, scope) }
            }
            "BLANK" -> {
                arity(fn, args, 0, 0, "")
                return null
            }
            "TRUE", "FALSE" -> {
                arity(fn, args, 0, 0, "")
                return fn == "TRUE"
            }
            "ISBLANK" -> {
                arity(fn, args, 1, 1, "value")
                return scalar(args[0]!!, scope) == null
            }
            "NOT" -> {
                arity(fn, args, 1, 1, "condition")
                return !truth(scalar(args[0]!!, scope))
            }
            "HASONEVALUE", "SELECTEDVALUE" -> {
                val one = fn == "HASONEVALUE"
                arity(fn, args, 1, if (one) 1 else 2, if (one) "Table[Column]" else "Table[Column], alternate")
                val col = column(args[0], fn)
                val values = distinct(listOf(col), visible(scope.ctx, col.t)).tuples
                if (one) return values.size == 1
                if (values.size == 1) return values[0][0]
                return args.getOrNull(1)?.let { scalar(it, scope) }
            }
            "TOTALYTD" -> {
                if (args.size > 2) throw unsupported("a filter or year end in `TOTALYTD`")
                arity(fn, args, 2, 2, "expression, Dates[Date]")
                val col = dateColumn(args[1], fn)
                val ctx = if (scope.rows.isEmpty()) scope.ctx else transition(scope)
                val filter = Filter.Values(col, yearToDate(col, ctx).tuples.mapTo(HashSet()) { key(it[0]) })
                return scalar(args[0]!!, Scope(apply(ctx, listOf(Added(filter))), vars = scope.vars))
            }
            "SAMEPERIODLASTYEAR" -> {
                arity(fn, args, 1, 1, "Dates[Date]")
                return shift(dateColumn(args[0], fn), -1, "YEAR", scope)
            }
            "DATEADD" -> {
                arity(fn, args, 3, 3, "Dates[Date], number, DAY/MONTH/QUARTER/YEAR")
                val col = dateColumn(args[0], fn)
                val amount = number(scalar(args[1]!!, scope))
                if (amount % 1.0 != 0.0 || abs(amount) > 4000) throw general("`DATEADD` moves by a whole number of periods.")
                val unit = (args[2] as? Node.Ref)?.name?.uppercase().orEmpty()
                if (unit !in listOf("DAY", "MONTH", "QUARTER", "YEAR")) throw general("The third argument of `DATEADD` is `DAY`, `MONTH`, `QUARTER` or `YEAR`.")
                return shift(col, amount.toLong(), unit, scope)
            }
            "REMOVEFILTERS" -> throw general("`REMOVEFILTERS` only works as a filter in `CALCULATE`.")
            "KEEPFILTERS" -> throw unsupported("`KEEPFILTERS` outside a `CALCULATE` filter")
            else -> unknownFunction(fn)
        }
    }

    private fun rank(args: List<Node?>, scope: Scope): Any {
        arity("RANKX", args, 2, 5, "Table, expression, , order, ties")
        if (args.getOrNull(2) != null) throw unsupported("a value argument in `RANKX`")
        fun word(n: Node?) = when (n) {
            null -> ""
            is Node.Ref -> n.name.uppercase()
            is Node.Num -> if (n.value == 0.0) "0" else if (n.value == 1.0) "1" else "?"
            is Node.Bool -> if (n.value) "1" else "0"
            else -> "?"
        }
        val order = word(args.getOrNull(3))
        val ties = word(args.getOrNull(4))
        if (order !in listOf("", "ASC", "DESC", "0", "1") || ties !in listOf("", "SKIP", "DENSE")) throw general("`RANKX` takes `ASC` or `DESC`, then `Skip` or `Dense`.")
        val table = table(args[0], scope, "RANKX")
        val values = (0 until table.size).map {
            step()
            number(scalar(args[1]!!, scope.row(table, it)))
        }
        val own = number(scalar(args[1]!!, scope))
        val ascending = order == "ASC" || order == "1"
        var better = values.filter { (if (ascending) it < own else it > own) && compare(it, own) != 0 }
        if (ties == "DENSE") better = better.filterIndexed { i, v -> better.indexOfFirst { compare(v, it) == 0 } == i }
        return better.size + 1.0
    }
}
