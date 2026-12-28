package com.sqltip.app

import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Grader
import com.sqltip.app.progress.Answer
import com.sqltip.app.progress.ExamRecord
import com.sqltip.app.progress.ExamScoring
import com.sqltip.app.progress.ExamSession
import com.sqltip.app.progress.KeyValueStore
import com.sqltip.app.progress.Mistaken
import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.Rules
import com.sqltip.app.progress.Solve
import com.sqltip.app.progress.StoredProgressRepository
import com.sqltip.app.progress.Tries
import com.sqltip.app.progress.merge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private class MemoryStore : KeyValueStore {
    val map = HashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

class ProgressTest {
    private val first = content.units[0].exercises[0]

    private fun solveUnits(p: Progress, count: Int): Progress =
        content.units.take(count).flatMap { it.exercises }.fold(p) { acc, e -> Rules.recordSolved(acc, e, 10, 1) }

    @Test fun xpIsNotFarmable() {
        var p = Rules.recordSolved(Progress(), first, 1, 100)
        val xp = Rules.xp(p)
        assertEquals(Rules.baseXp(first.type), xp)
        repeat(5) { p = Rules.recordSolved(p, first, 2L + it, 100) }
        assertEquals(xp, Rules.xp(p))
        p = Rules.recordWrong(p, first.id, 20, 100)
        p = Rules.recordReviewCorrect(p, first, 21, 100)
        p = Rules.recordWrong(p, first.id, 22, 100)
        p = Rules.recordReviewCorrect(p, first, 23, 100)
        assertEquals(xp + Rules.REVIEW_XP, Rules.xp(p))
    }

    @Test fun hintCostsXpAndSolutionGivesNone() {
        val hinted = Rules.recordSolved(Rules.recordHint(Progress(), first.id, 1), first, 2, 1)
        assertEquals(Rules.baseXp(ExerciseType.write) - Rules.HINT_COST, Rules.xp(hinted))
        val shown = Rules.recordSolved(Rules.recordReveal(Progress(), first.id, 1), first, 2, 1)
        assertEquals(0, Rules.xp(shown))
    }

    @Test fun levels() {
        assertEquals(1, Rules.level(0))
        assertEquals(1, Rules.level(49))
        assertEquals(2, Rules.level(50))
        assertEquals(3, Rules.level(150))
    }

    @Test fun streakAcrossDayBoundaries() {
        assertEquals(0, Rules.streak(emptySet(), 10))
        assertEquals(1, Rules.streak(setOf(10), 10))
        assertEquals(1, Rules.streak(setOf(10), 11))
        assertEquals(0, Rules.streak(setOf(10), 12))
        assertEquals(3, Rules.streak(setOf(8, 9, 10), 10))
        assertEquals(2, Rules.streak(setOf(5, 6, 9, 10), 10))
        assertEquals(3, Rules.longestStreak(setOf(1, 2, 3, 7, 8)))
    }

    @Test fun starsDependOnMistakes() {
        val unit = content.units[0]
        assertEquals(0, Rules.stars(Progress(), unit))
        assertEquals(3, Rules.stars(solveUnits(Progress(), 1), unit))
        var two = Progress()
        repeat(3) { two = Rules.recordWrong(two, first.id, 1, 1) }
        assertEquals(2, Rules.stars(solveUnits(two, 1), unit))
        repeat(10) { two = Rules.recordWrong(two, first.id, 1, 1) }
        assertEquals(1, Rules.stars(solveUnits(two, 1), unit))
    }

    @Test fun unlocking() {
        val units = content.units
        val bronze = content.exam("bronze")!!
        assertTrue(Rules.unitUnlocked(Progress(), content, "u01"))
        assertFalse(Rules.unitUnlocked(Progress(), content, "u02"))
        assertTrue(Rules.unitUnlocked(solveUnits(Progress(), 1), content, "u02"))
        val three = solveUnits(Progress(), 3)
        assertTrue(Rules.examUnlocked(three, content, bronze))
        assertFalse(Rules.unitUnlocked(three, content, units[3].id))
        assertFalse(Rules.examUnlocked(solveUnits(Progress(), 2), content, bronze))
        val failed = Rules.recordExam(three, bronze, 50, 20, 1)
        assertFalse(Rules.unitUnlocked(failed, content, "u04"))
        val passed = Rules.recordExam(failed, bronze, 83, 21, 1)
        assertTrue(Rules.unitUnlocked(passed, content, "u04"))
        assertFalse(Rules.examUnlocked(solveUnits(Progress(), 12), content, content.exam("pro")!!))
    }

    @Test fun examXpOnceAndBestScoreKept() {
        val bronze = content.exam("bronze")!!
        var p = Rules.recordExam(Progress(), bronze, 100, 1, 1)
        p = Rules.recordExam(p, bronze, 16, 2, 1)
        assertEquals(bronze.xp, Rules.xp(p))
        assertEquals(100, p.exams.getValue("bronze").best)
        assertTrue(Rules.passed(p, "bronze"))
    }

    @Test fun reviewQueueHoldsPastMistakes() {
        var p = Rules.recordWrong(Progress(), first.id, 5, 1)
        assertEquals(listOf(first.id), Rules.reviewQueue(p, content))
        p = Rules.recordReviewCorrect(p, first, 6, 1)
        assertTrue(Rules.reviewQueue(p, content).isEmpty())
    }

    @Test fun examScoringAndPassMark() {
        val exam = content.exam("bronze")!!
        val grader = Grader(content.datasets)
        val answers = exam.questions.associate { q ->
            q.id to if (q.type == ExerciseType.choice) Answer(choice = q.options.indexOfFirst { it.correct }) else Answer(text = q.solution)
        }
        val session = ExamSession.start(exam, 1000)
        val full = ExamScoring.grade(exam, session.copy(answers = answers), grader, false)
        assertEquals(100, full.percent)
        val five = ExamScoring.grade(exam, session.copy(answers = answers - exam.questions[0].id), grader, false)
        assertEquals(83, five.percent)
        assertTrue(five.passed)
        val four = ExamScoring.grade(exam, session.copy(answers = answers - exam.questions[0].id - exam.questions[1].id), grader, true)
        assertFalse(four.passed)
        assertTrue(four.timedOut)
    }

    @Test fun examTimerUsesTheDeadline() {
        val exam = content.exam("bronze")!!
        val s = ExamSession.start(exam, 1000)
        assertEquals(exam.minutes * 60_000L, s.remainingMs(1000))
        assertFalse(s.expired(s.deadline - 1))
        assertTrue(s.expired(s.deadline))
        assertEquals(0, s.remainingMs(s.deadline + 5000))
    }

    @Test fun persistenceRoundTrip() {
        val store = MemoryStore()
        val repo = StoredProgressRepository(store)
        repo.update { Rules.recordSolved(Rules.recordWrong(it, first.id, 1, 1), first, 2, 1) }
        repo.examSession = ExamSession("bronze", 99, 2, mapOf("q" to Answer("SELECT 1", listOf("a"), 1)))
        val again = StoredProgressRepository(store)
        assertEquals(repo.progress.value, again.progress.value)
        assertEquals(repo.examSession, again.examSession)
        again.reset(50)
        assertNull(again.examSession)
        assertEquals(Progress(resetAt = 50), StoredProgressRepository(store).progress.value)
    }

    @Test fun corruptStorageStartsClean() {
        val store = MemoryStore().apply { put("progress", "{oops") }
        assertEquals(Progress(), StoredProgressRepository(store).progress.value)
    }

    private fun random(seed: Int): Progress {
        val r = Random(seed)
        val ids = listOf("a", "b", "c", "d")
        fun <T> some(make: () -> T) = ids.filter { r.nextBoolean() }.associateWith { make() }
        fun time() = r.nextLong(1, 100)
        return Progress(
            resetAt = if (r.nextInt(4) == 0) time() else 0,
            solved = some { Solve(r.nextInt(20), r.nextInt(5), time()) },
            tries = some { Tries(r.nextInt(5), r.nextBoolean(), r.nextBoolean(), time()) },
            mistakes = some { Mistaken(time(), time()) },
            exams = some { ExamRecord(r.nextInt(101), if (r.nextBoolean()) time() else 0, r.nextInt(2) * 100, time()) },
            activeDays = some { time() }.mapKeys { it.key[0].code.toLong() },
            reviewed = some { time() },
        ).let { merge(it, it) } // normalise: a stored profile never holds pre-reset facts
    }

    @Test fun mergeIsIdempotentAndCommutative() {
        for (seed in 0 until 300) {
            val a = random(seed)
            val b = random(seed + 1000)
            assertEquals(a, merge(a, a))
            val ab = merge(a, b)
            assertEquals(ab, merge(b, a))
            assertEquals(ab, merge(ab, b))
            assertEquals(ab, merge(ab, a))
        }
    }

    @Test fun mergeNeverDoubleCounts() {
        val a = solveUnits(Progress(), 1)
        val b = solveUnits(Progress(), 2)
        assertEquals(Rules.xp(b), Rules.xp(merge(a, b)))
    }

    @Test fun resetBeatsOlderDataAndKeepsNewer() {
        val old = solveUnits(Progress(), 2) // recorded at time 10
        val reset = Progress(resetAt = 50)
        assertEquals(reset, merge(old, reset))
        val later = Rules.recordSolved(reset, first, 60, 2)
        assertEquals(1, merge(old, later).solved.size)
        // Work done by a never-reset guest after the reset survives.
        val guest = Rules.recordSolved(Progress(), content.units[0].exercises[1], 70, 2)
        assertEquals(2, merge(later, guest).solved.size)
    }

    /** Saved progress is one synced string of at most 200000 characters (firestore.rules). */
    @Test fun theLargestPossibleProfileStaysSmall() {
        val store = MemoryStore()
        val repo = StoredProgressRepository(store)
        val ids = (content.units.flatMap { it.exercises } + content.exams.flatMap { it.questions }).map { it.id }
        val at = 1_900_000_000_000
        repo.update {
            Progress(
                resetAt = at - 1,
                solved = ids.associateWith { Solve(20, 1000, at) },
                tries = ids.associateWith { Tries(1000, true, true, at) },
                mistakes = ids.associateWith { Mistaken(at, at) },
                exams = content.exams.associate { it.id to ExamRecord(100, at, 500, at) },
                activeDays = (0L until 1100).associate { 20000 + it to at },
                reviewed = ids.associateWith { at },
            )
        }
        val length = store.map.getValue("progress").length
        assertTrue("$length characters", length < 100_000)
    }

    /** The course switch is a choice of the device: kept across restart, reset and sign-out. */
    @Test fun theTrackIsRemembered() {
        val store = MemoryStore()
        val repo = StoredProgressRepository(store)
        assertEquals("sql", repo.track)
        repo.track = "analyst"
        repo.reset(1)
        repo.clear()
        assertEquals("analyst", StoredProgressRepository(store).track)
        assertFalse("analyst" in store.map.getValue("progress"))
    }

    @Test fun badgesFollowProgress() {
        assertTrue(Rules.badges(Progress(), content).none { it.earned })
        val p = solveUnits(Progress(), 1)
        val earned = Rules.badges(p, content).filter { it.earned }.map { it.id }
        assertEquals(listOf("first", "flawless"), earned)
    }
}
