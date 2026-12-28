package com.sqltip.app.progress

import com.sqltip.app.content.Content
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exam
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType

data class Badge(val id: String, val title: String, val description: String, val earned: Boolean)

/** XP, levels, streaks, stars, unlocking and badges: all pure functions of [Progress]. */
object Rules {
    const val HINT_COST = 5
    const val REVIEW_XP = 5
    const val REVIEW_SIZE = 5
    const val REVEAL_AFTER = 3

    fun baseXp(type: ExerciseType) = when (type) {
        ExerciseType.write -> 20
        ExerciseType.fix, ExerciseType.number -> 15
        ExerciseType.blank -> 10
        ExerciseType.choice -> 5
    }

    fun recordWrong(p: Progress, id: String, now: Long, day: Long): Progress {
        val t = p.tries[id] ?: Tries()
        val m = p.mistakes[id] ?: Mistaken()
        // Wrong tries after solving do not change the stored result.
        val tries = if (id in p.solved) p.tries else p.tries + (id to t.copy(wrong = t.wrong + 1, at = now))
        return p.copy(
            tries = tries,
            mistakes = p.mistakes + (id to m.copy(wrongAt = now)),
            activeDays = p.activeDays + (day to now),
        )
    }

    fun recordHint(p: Progress, id: String, now: Long): Progress =
        p.copy(tries = p.tries + (id to (p.tries[id] ?: Tries()).copy(hint = true, at = now)))

    fun recordReveal(p: Progress, id: String, now: Long): Progress =
        p.copy(
            tries = p.tries + (id to (p.tries[id] ?: Tries()).copy(revealed = true, at = now)),
            mistakes = p.mistakes + (id to (p.mistakes[id] ?: Mistaken()).copy(wrongAt = now)),
        )

    /** XP is fixed by the first solve; solving again earns nothing. */
    fun recordSolved(p: Progress, exercise: Exercise, now: Long, day: Long): Progress {
        val active = p.copy(activeDays = p.activeDays + (day to now))
        if (exercise.id in p.solved) return active
        val t = p.tries[exercise.id] ?: Tries()
        val xp = when {
            t.revealed -> 0
            t.hint -> maxOf(0, baseXp(exercise.type) - HINT_COST)
            else -> baseXp(exercise.type)
        }
        val penalty = t.wrong + (if (t.hint) 1 else 0) + (if (t.revealed) 3 else 0)
        return active.copy(solved = active.solved + (exercise.id to Solve(xp, penalty, now)))
    }

    fun recordReviewCorrect(p: Progress, exercise: Exercise, now: Long, day: Long): Progress {
        val m = p.mistakes[exercise.id] ?: Mistaken()
        return p.copy(
            mistakes = p.mistakes + (exercise.id to m.copy(clearedAt = maxOf(now, m.wrongAt))),
            reviewed = if (exercise.id in p.reviewed) p.reviewed else p.reviewed + (exercise.id to now),
            activeDays = p.activeDays + (day to now),
        )
    }

    fun recordExam(p: Progress, exam: Exam, percent: Int, now: Long, day: Long): Progress {
        val old = p.exams[exam.id] ?: ExamRecord()
        val pass = percent >= exam.passPercent
        val record = ExamRecord(
            best = maxOf(old.best, percent),
            passedAt = if (old.passed) old.passedAt else if (pass) now else 0,
            xp = if (old.passed || pass) exam.xp else 0,
            at = now,
        )
        return p.copy(exams = p.exams + (exam.id to record), activeDays = p.activeDays + (day to now))
    }

    fun reviewQueue(p: Progress, content: Content): List<String> =
        p.mistakes.entries.filter { it.value.due && content.exercise(it.key) != null }
            .sortedWith(compareBy({ it.value.wrongAt }, { it.key }))
            .take(REVIEW_SIZE).map { it.key }

    fun xp(p: Progress): Int = p.solved.values.sumOf { it.xp } + p.exams.values.sumOf { it.xp } + p.reviewed.size * REVIEW_XP

    /** Level n starts at 25·n·(n−1) XP: 0, 50, 150, 300, ... */
    fun levelStart(level: Int) = 25 * level * (level - 1)

    fun level(xp: Int): Int {
        var level = 1
        while (levelStart(level + 1) <= xp) level++
        return level
    }

    /** Days in a row ending today, or yesterday if nothing has been done yet today. */
    fun streak(days: Set<Long>, today: Long): Int {
        var d = if (today in days) today else today - 1
        var n = 0
        while (d in days) {
            n++
            d--
        }
        return n
    }

    fun longestStreak(days: Set<Long>): Int {
        var best = 0
        for (d in days) {
            if (d - 1 in days) continue
            var n = 1
            while (d + n in days) n++
            best = maxOf(best, n)
        }
        return best
    }

    fun solvedCount(p: Progress, unit: CourseUnit) = unit.exercises.count { it.id in p.solved }

    fun complete(p: Progress, unit: CourseUnit) = unit.exercises.all { it.id in p.solved }

    /** 0 until complete, then 1 to 3 depending on wrong tries and help used. */
    fun stars(p: Progress, unit: CourseUnit): Int {
        if (!complete(p, unit)) return 0
        val penalty = unit.exercises.sumOf { p.solved.getValue(it.id).penalty }
        return when {
            penalty <= 1 -> 3
            penalty <= unit.exercises.size -> 2
            else -> 1
        }
    }

    fun passed(p: Progress, examId: String) = p.exams[examId]?.passed == true

    /** Each track unlocks on its own: its first unit is always open. */
    fun unitUnlocked(p: Progress, content: Content, unitId: String): Boolean {
        val units = content.units(content.unit(unitId)?.track ?: return false)
        val index = units.indexOfFirst { it.id == unitId }
        if (index == 0) return true
        val previous = units[index - 1]
        if (!complete(p, previous)) return false
        // An exam that ends with the previous unit gates this one.
        return content.exams.filter { it.units.last() == previous.id }.all { passed(p, it.id) }
    }

    fun examUnlocked(p: Progress, content: Content, exam: Exam): Boolean {
        val exams = content.exams(exam.track)
        return exams.take(exams.indexOf(exam)).all { passed(p, it.id) } &&
            exam.units.all { id -> content.unit(id)?.let { complete(p, it) } == true }
    }

    fun badges(p: Progress, content: Content): List<Badge> {
        val solved = p.solved.size
        val streak = longestStreak(p.activeDays.keys)
        return listOf(
            Badge("first", "First query", "Solve your first exercise", solved >= 1),
            Badge("twenty_five", "Warming up", "Solve 25 exercises", solved >= 25),
            Badge("sixty", "Query machine", "Solve 60 exercises", solved >= 60),
            Badge("flawless", "Flawless", "Earn 3 stars on a unit", content.units.any { stars(p, it) == 3 }),
            Badge("streak3", "Habit", "Practise 3 days in a row", streak >= 3),
            Badge("streak7", "Dedicated", "Practise 7 days in a row", streak >= 7),
            Badge("comeback", "Comeback", "Fix a past mistake in daily review", p.reviewed.isNotEmpty()),
            Badge("pro", "SQL Pro", "Pass the Pro exam", passed(p, "pro")),
            Badge("analyst", "Analyst", "Pass the Analyst I exam", passed(p, "analyst-1")),
            Badge("analyst_pro", "Analyst Pro", "Pass the Analyst Pro exam", passed(p, "analyst-pro")),
        )
    }
}
