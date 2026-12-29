package com.sqltip.app.engine.dax

import com.sqltip.app.engine.Code

/** A problem with a measure, with the feedback category it belongs to. */
class DaxError(val code: Code, message: String) : Exception(message)

internal fun unsupported(what: String) = DaxError(Code.UNSUPPORTED, "SQLtip does not support $what here.")

/** The closest of [options] to [name] if it is near enough to be a typo. */
internal fun closestName(name: String, options: Iterable<String>): String? {
    val a = name.lowercase()
    var best: String? = null
    var score = 3
    for (option in options) {
        val b = option.lowercase()
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        val d = row[b.length]
        if (d < score && d < maxOf(a.length, b.length)) {
            best = option
            score = d
        }
    }
    return best
}
