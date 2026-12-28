package com.sqltip.app.engine

import java.math.BigDecimal
import java.math.RoundingMode

/** Reading and writing the numbers of "number" exercises and charts. */
object Numbers {
    sealed interface Parsed {
        data class Value(val value: Double) : Parsed
        data object NotANumber : Parsed
        /** `1,250`: a thousands separator or a decimal comma? */
        data class Ambiguous(val whole: String, val fraction: String) : Parsed
    }

    private val shape = Regex("([+-])? *([0-9]*)(?:([.,])([0-9]+))?(?: *%)?")

    /** Accepts `12.5`, `12,5`, a sign, spaces around and a trailing `%`. */
    fun parse(text: String): Parsed {
        val match = shape.matchEntire(text.trim().replace('\u2212', '-')) ?: return Parsed.NotANumber
        val (sign, whole, separator, fraction) = match.destructured
        if (whole.isEmpty() && fraction.isEmpty()) return Parsed.NotANumber
        if (separator == "," && fraction.length == 3 && Regex("[1-9][0-9]{0,2}").matches(whole)) {
            return Parsed.Ambiguous(sign + whole, fraction)
        }
        val value = "${whole.ifEmpty { "0" }}.${fraction.ifEmpty { "0" }}".toDouble()
        return Parsed.Value(if (sign == "-") -value else value)
    }

    /** Up to six decimals, no trailing zeros, no exponent. */
    fun format(value: Double): String =
        BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}
