package com.sqltip.app.progress

import com.sqltip.app.content.Content
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exam
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType

data class Badge(val id: String, val title: String, val description: String, val earned: Boolean)

/** A small goal for today, derived from [Progress]; it stores nothing and earns no XP. */
data class Quest(val id: String, val title: String, val done: Int, val target: Int) {
    val complete: Boolean get() = done >= target
}

/** Levels of the map that end in one exam. */
data class Chapter(val units: List<CourseUnit>, val exam: Exam?)

/** XP, levels, streaks, stars, unlocking and badges: all pure functions of [Progress]. */
object Rules {
    const val HINT_COST = 5
    const val REVIEW_XP = 5
    const val REVIEW_SIZE = 5
    const val REVEAL_AFTER = 3

    fun baseXp(type: ExerciseType) = when (type) {
        ExerciseType.write, ExerciseType.dax -> 20
        ExerciseType.fix, ExerciseType.number -> 15
        ExerciseType.blank, ExerciseType.build, ExerciseType.order -> 10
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

    /** One exercise in a round of a level that was already finished. Kept while the lesson is open, never synced. */
    data class Attempt(val wrong: Int = 0, val hint: Boolean = false, val revealed: Boolean = false, val solved: Boolean = false) : java.io.Serializable

    private fun earned(exercise: Exercise, hint: Boolean, revealed: Boolean) = when {
        revealed -> 0
        hint -> maxOf(0, baseXp(exercise.type) - HINT_COST)
        else -> baseXp(exercise.type)
    }

    private fun penaltyOf(wrong: Int, hint: Boolean, revealed: Boolean) = wrong + (if (hint) 1 else 0) + (if (revealed) 3 else 0)

    /** The first solve. Solving again in the same round changes nothing; a new round goes through [recordReplay]. */
    fun recordSolved(p: Progress, exercise: Exercise, now: Long, day: Long): Progress {
        val active = p.copy(activeDays = p.activeDays + (day to now))
        if (exercise.id in p.solved) return active
        val t = p.tries[exercise.id] ?: Tries()
        val solve = Solve(earned(exercise, t.hint, t.revealed), penaltyOf(t.wrong, t.hint, t.revealed), now)
        return active.copy(solved = active.solved + (exercise.id to solve))
    }

    /** Solved again in a new round: the better result counts, as in [merge], so a worse round loses nothing. */
    fun recordReplay(p: Progress, exercise: Exercise, attempt: Attempt, now: Long, day: Long): Progress {
        val old = p.solved[exercise.id] ?: return recordSolved(p, exercise, now, day)
        val best = Solve(
            maxOf(old.xp, earned(exercise, attempt.hint, attempt.revealed)),
            minOf(old.penalty, penaltyOf(attempt.wrong, attempt.hint, attempt.revealed)),
            old.at,
        )
        return p.copy(solved = p.solved + (exercise.id to best), activeDays = p.activeDays + (day to now))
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
        return starsFor(unit.exercises.sumOf { p.solved.getValue(it.id).penalty }, unit.exercises.size)
    }

    private fun starsFor(penalty: Int, size: Int) = when {
        penalty <= 1 -> 3
        penalty <= size -> 2
        else -> 1
    }

    /** The stars of one finished round, whatever the best result is. */
    fun roundStars(attempts: List<Attempt>) = starsFor(attempts.sumOf { penaltyOf(it.wrong, it.hint, it.revealed) }, attempts.size)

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
            Badge("bi", "Report builder", "Pass the Power BI I exam", passed(p, "bi-1")),
            Badge("bi_pro", "Power BI Pro", "Pass the Power BI Pro exam", passed(p, "bi-pro")),
        )
    }

    /** A track as the map shows it: runs of units, each closed by the exam that follows them. */
    fun chapters(content: Content, track: String): List<Chapter> {
        val exams = content.exams(track)
        val out = mutableListOf<Chapter>()
        var units = mutableListOf<CourseUnit>()
        for (unit in content.units(track)) {
            units.add(unit)
            val ending = exams.filter { it.units.last() == unit.id }
            ending.forEach { out.add(Chapter(units, it)); units = mutableListOf() }
        }
        if (units.isNotEmpty()) out.add(Chapter(units, null))
        return out
    }

    /** The unit or exam to play next on a track, or null when the track is done. */
    fun current(p: Progress, content: Content, track: String): String? {
        for (chapter in chapters(content, track)) {
            chapter.units.firstOrNull { !complete(p, it) && unitUnlocked(p, content, it.id) }?.let { return it.id }
            chapter.exam?.takeIf { !passed(p, it.id) && examUnlocked(p, content, it) }?.let { return it.id }
        }
        return null
    }

    private fun boss(exam: Exam) = "Beat the ${exam.title.removeSuffix(" exam")} boss to unlock."

    /** Why a unit or exam is locked, or null if it is open. */
    fun lockReason(p: Progress, content: Content, id: String): String? {
        content.unit(id)?.let { unit ->
            if (unitUnlocked(p, content, id)) return null
            val units = content.units(unit.track)
            val previous = units[units.indexOfFirst { it.id == id } - 1]
            if (!complete(p, previous)) return "Finish ${previous.title} to unlock."
            return boss(content.exams(unit.track).first { it.units.last() == previous.id && !passed(p, it.id) })
        }
        val exam = content.exam(id) ?: return null
        if (examUnlocked(p, content, exam)) return null
        val exams = content.exams(exam.track)
        exams.take(exams.indexOf(exam)).firstOrNull { !passed(p, it.id) }?.let { return boss(it) }
        val open = exam.units.mapNotNull(content::unit).first { !complete(p, it) }
        return "Finish ${open.title} to unlock."
    }

    /** XP earned by the solved exercises of a unit. */
    fun unitXp(p: Progress, unit: CourseUnit) = unit.exercises.sumOf { p.solved[it.id]?.xp ?: 0 }

    /** The smallest number of right answers that reaches the pass mark. */
    fun needed(exam: Exam) = (exam.passPercent * exam.questions.size + 99) / 100

    fun rank(level: Int) = when {
        level >= 12 -> "Grandmaster"
        level >= 10 -> "Data Sage"
        level >= 7 -> "Join Ranger"
        level >= 5 -> "Query Crafter"
        level >= 3 -> "Row Scout"
        else -> "Rookie"
    }

    /** Today's quests. [from] (inclusive) and [to] (exclusive) are the bounds of the local day in epoch ms. */
    fun quests(p: Progress, content: Content, from: Long, to: Long): List<Quest> {
        fun today(at: Long) = at >= from && at < to
        val solved = p.solved.values.filter { today(it.at) }
        val flawless = solved.count { it.penalty == 0 }
        val left = content.units.sumOf { u -> u.exercises.count { it.id !in p.solved } }
        val fixed = p.mistakes.values.count { today(it.clearedAt) }
        val earned = solved.sumOf { it.xp } + p.exams.values.filter { today(it.passedAt) }.sumOf { it.xp } +
            p.reviewed.values.count(::today) * REVIEW_XP
        val solve = minOf(5, left + solved.size)
        val clean = minOf(3, left + flawless)
        val third = when {
            fixed > 0 || (earned < 50 && reviewQueue(p, content).isNotEmpty()) ->
                Quest("fix", "Fix a past mistake in daily review", minOf(fixed, 1), 1)
            left > 0 || earned >= 50 -> Quest("xp", "Earn 50 XP", minOf(earned, 50), 50)
            else -> null
        }
        return listOfNotNull(
            Quest("solve", "Solve $solve ${if (solve == 1) "exercise" else "exercises"}", minOf(solved.size, solve), solve),
            Quest("clean", "Solve $clean without a mistake or hint", minOf(flawless, clean), clean),
            third,
        ).filter { it.target > 0 }
    }
}
