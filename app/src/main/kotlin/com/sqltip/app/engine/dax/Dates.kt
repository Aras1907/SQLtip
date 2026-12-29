package com.sqltip.app.engine.dax

import java.time.LocalDate

/** Calendar arithmetic on ISO dates, for DATEADD and friends. */
internal object Dates {
    fun dayNumber(iso: String): Long = LocalDate.parse(iso).toEpochDay()
    fun isoOf(n: Long): String = LocalDate.ofEpochDay(n).toString()

    /** Moves a date by whole months, keeping the day where the month has it. */
    fun addMonths(iso: String, months: Long): String = LocalDate.parse(iso).plusMonths(months).toString()

    fun monthStart(iso: String): String = LocalDate.parse(iso).withDayOfMonth(1).toString()
    fun monthEnd(iso: String): String = LocalDate.parse(iso).let { it.withDayOfMonth(it.lengthOfMonth()) }.toString()
    fun isMonthStart(iso: String) = iso.endsWith("-01")
    fun isMonthEnd(iso: String) = iso == monthEnd(iso)
}
