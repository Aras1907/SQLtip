package com.sqltip.app.progress

import kotlinx.serialization.Serializable

/**
 * Everything worth syncing. Only facts are stored; XP, levels, streaks, stars,
 * badges and medals are all derived, so merging two copies never double-counts.
 */
@Serializable
data class Progress(
    val version: Int = VERSION,
    /** When the profile was last reset (epoch ms). Older facts are dropped on merge. */
    val resetAt: Long = 0,
    val solved: Map<String, Solve> = emptyMap(),
    /** Help used and wrong tries per exercise, whether or not it is solved yet. */
    val tries: Map<String, Tries> = emptyMap(),
    val mistakes: Map<String, Mistaken> = emptyMap(),
    val exams: Map<String, ExamRecord> = emptyMap(),
    /** Epoch day to the last activity time on that day. */
    val activeDays: Map<Long, Long> = emptyMap(),
    /** Exercises cleared in daily review (XP once each), with the time. */
    val reviewed: Map<String, Long> = emptyMap(),
) {
    companion object {
        const val VERSION = 1
    }
}

@Serializable
data class Solve(val xp: Int, val penalty: Int, val at: Long)

@Serializable
data class Tries(val wrong: Int = 0, val hint: Boolean = false, val revealed: Boolean = false, val at: Long = 0)

@Serializable
data class Mistaken(val wrongAt: Long = 0, val clearedAt: Long = 0) {
    val due: Boolean get() = wrongAt > clearedAt
}

@Serializable
data class ExamRecord(val best: Int = 0, val passedAt: Long = 0, val xp: Int = 0, val at: Long = 0) {
    val passed: Boolean get() = passedAt > 0
}

private fun <K, V> union(a: Map<K, V>, b: Map<K, V>, combine: (V, V) -> V): Map<K, V> {
    val out = HashMap<K, V>(a)
    for ((k, v) in b) out[k] = out[k]?.let { combine(it, v) } ?: v
    return out
}

/** Drops everything recorded at or before [resetAt]. */
private fun Progress.after(resetAt: Long): Progress = if (resetAt <= 0) this else copy(
    resetAt = resetAt,
    solved = solved.filterValues { it.at > resetAt },
    tries = tries.filterValues { it.at > resetAt },
    mistakes = mistakes.filterValues { maxOf(it.wrongAt, it.clearedAt) > resetAt },
    exams = exams.filterValues { it.at > resetAt },
    activeDays = activeDays.filterValues { it > resetAt },
    reviewed = reviewed.filterValues { it > resetAt },
)

/** Pure, commutative and idempotent. */
fun merge(a: Progress, b: Progress): Progress {
    val reset = maxOf(a.resetAt, b.resetAt)
    val x = a.after(reset)
    val y = b.after(reset)
    return Progress(
        version = maxOf(a.version, b.version),
        resetAt = reset,
        solved = union(x.solved, y.solved) { p, q -> Solve(maxOf(p.xp, q.xp), minOf(p.penalty, q.penalty), maxOf(p.at, q.at)) },
        tries = union(x.tries, y.tries) { p, q -> Tries(maxOf(p.wrong, q.wrong), p.hint || q.hint, p.revealed || q.revealed, maxOf(p.at, q.at)) },
        mistakes = union(x.mistakes, y.mistakes) { p, q -> Mistaken(maxOf(p.wrongAt, q.wrongAt), maxOf(p.clearedAt, q.clearedAt)) },
        exams = union(x.exams, y.exams) { p, q ->
            ExamRecord(
                best = maxOf(p.best, q.best),
                passedAt = listOf(p.passedAt, q.passedAt).filter { it > 0 }.minOrNull() ?: 0,
                xp = maxOf(p.xp, q.xp),
                at = maxOf(p.at, q.at),
            )
        },
        activeDays = union(x.activeDays, y.activeDays, ::maxOf),
        reviewed = union(x.reviewed, y.reviewed, ::maxOf),
    )
}
