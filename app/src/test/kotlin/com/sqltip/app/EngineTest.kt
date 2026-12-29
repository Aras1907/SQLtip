package com.sqltip.app

import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.ErrorExplainer
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.engine.Sql
import com.sqltip.app.engine.SqlTimeout
import com.sqltip.app.engine.TokenKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.SQLException

class EngineTest {
    private fun db() = Database(content.dataset("shop"))
    private val grader = Grader(content.datasets)
    private fun grade(id: String, sql: String) = grader.grade(content.exercise(id)!!, sql)

    @Test fun splitsStatementsAroundStringsAndComments() {
        assertEquals(listOf("SELECT 'a;b'", "SELECT 2 -- x;y"), Sql.split("SELECT 'a;b'; SELECT 2 -- x;y\n;;"))
        assertEquals(emptyList<String>(), Sql.split(" ; -- nothing\n /* here */ ;"))
        assertEquals(1, Sql.split("CREATE TRIGGER t AFTER INSERT ON a BEGIN DELETE FROM b; END;").size)
    }

    @Test fun tokenizerKeepsTheTextIntact() {
        val sql = "SELECT \"a b\", 'it''s', 1.5 /* open"
        assertEquals(sql, Sql.tokenize(sql).joinToString("") { it.text })
        assertEquals(TokenKind.COMMENT, Sql.tokenize(sql).last().kind)
    }

    @Test fun modernSqliteFeaturesWork() = db().use {
        assertEquals(1, it.run("SELECT * FROM (SELECT 1) a FULL JOIN (SELECT 2) b ON 0 LIMIT 1")!!.rows.size)
        assertEquals(2, it.run("SELECT ROW_NUMBER() OVER () FROM (SELECT 1 UNION ALL SELECT 2) a RIGHT JOIN (SELECT 1) b ON 1")!!.rows.size)
    }

    @Test fun runawayQueriesStopAndTheDatabaseStaysUsable() = db().use {
        val start = System.currentTimeMillis()
        assertThrows(SqlTimeout::class.java) {
            it.run("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) SELECT count(*) FROM n", timeoutMs = 300)
        }
        assertTrue(System.currentTimeMillis() - start < 3000)
        assertEquals(9, it.run("SELECT * FROM products")!!.rows.size)
    }

    @Test fun rowCapTruncates() = db().use {
        val r = it.run("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) SELECT i FROM n")!!
        assertTrue(r.truncated)
        assertEquals(Database.MAX_ROWS, r.rows.size)
    }

    @Test fun sandboxCannotReachFilesOrAllocateHugeValues() = db().use {
        assertThrows(SQLException::class.java) { it.run("ATTACH DATABASE '/tmp/x.db' AS x") }
        assertThrows(SQLException::class.java) { it.run("SELECT length(zeroblob(1000000000))") }
        Unit
    }

    @Test fun memoryBombsFailInsteadOfExhaustingTheDevice() = db().use {
        it.run("PRAGMA hard_heap_limit = 999999999999")
        assertEquals(134217728, (it.run("PRAGMA hard_heap_limit")!!.rows[0][0] as Number).toLong().toInt())
        val bomb = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n) SELECT zeroblob(90000) || i FROM n ORDER BY random()"
        assertTrue(runCatching { it.run(bomb, timeoutMs = 5000) }.isFailure)
        assertEquals(9, it.run("SELECT * FROM products")!!.rows.size)
    }

    @Test fun eachDatabaseIsFresh() {
        db().use { it.run("DELETE FROM visits") }
        db().use { assertEquals(14, it.run("SELECT * FROM visits")!!.rows.size) }
    }

    @Test fun errorsSuggestTheRightName() {
        assertTrue(grade("u01-1", "SELECT name, price FROM prodcts").message.contains("Did you mean `products`"))
        assertTrue(grade("u05-1", "SELECT o.id, c.name FROM orders o JOIN customers c ON c.id = o.custmer_id").message.contains("`customer_id`"))
        assertTrue(grade("u01-1", "SELECT name, price FORM products").message.contains("typo for FROM"))
        assertTrue(grade("u01-1", "SELECT name, price, FROM products").message.contains("extra comma"))
        assertTrue(grade("u01-1", "SELECT name, 'x FROM products").message.contains("quote"))
        assertEquals("customer_id", ErrorExplainer.closest("custmer_id", listOf("id", "customer_id")))
        assertNull(ErrorExplainer.closest("zzz", listOf("id", "name")))
    }

    @Test fun mistakeTipsAndResultsAreAttached() {
        val g = grade("u03-3", "SELECT name, price FROM products ORDER BY price LIMIT 3")
        assertTrue(g.message.contains("from high to low: DESC"))
        assertNull(g.tip)
        assertTrue(grade("u03-1", "SELECT name FROM customers WHERE city = NULL").tip!!.contains("IS NULL"))
        assertEquals(3, g.actual!!.rows.size)
        assertEquals(3, g.expected!!.rows.size)
    }

    @Test fun theAnswerSheetPointsAtTheFirstDifferingRow() {
        fun rows(vararg v: Int) = QueryResult(listOf("a"), v.map { listOf<Any?>(it) })
        assertEquals(1 to 1, Grader.firstDifference(rows(1, 3, 2), rows(1, 2, 3), true))
        assertEquals(null to 2, Grader.firstDifference(rows(1, 2), rows(1, 2, 3), true))
        assertEquals(2 to 1, Grader.firstDifference(rows(3, 1, 1), rows(1, 2, 3), false))
        assertEquals(null to null, Grader.firstDifference(rows(2, 1), rows(1, 2), false))
    }

    @Test fun numbersCompareByValue() {
        assertTrue(Grader.sameValue(5, 5.0))
        assertTrue(Grader.sameValue(0.1 + 0.2, 0.3))
        assertTrue(!Grader.sameValue("5", 5) && !Grader.sameValue(null, 0))
        assertEquals(1, Grader.subtract(listOf(listOf<Any?>(1), listOf<Any?>(1)), listOf(listOf<Any?>(1))).size)
    }

    @Test fun multipleChoiceExplainsTheChosenOption() {
        val e = content.exercise("u01-4")!!
        assertEquals(e.options[0].why, grader.gradeChoice(e, 0).message)
        assertEquals(Code.WRONG_CHOICE, grader.gradeChoice(e, 0).code)
    }

    @Test fun driverFileCommandsAreRefused() {
        val file = java.io.File.createTempFile("sqltip", ".db").apply { delete() }
        try {
            for (sql in listOf("backup to '${file.path}'", "BACKUP main TO '${file.path}'", "/* x */ restore from '${file.path}'")) {
                db().use { d -> assertThrows(sql, SQLException::class.java) { d.run(sql) } }
            }
            assertTrue("the sandbox wrote a file", !file.exists())
        } finally {
            file.delete()
        }
    }
}
