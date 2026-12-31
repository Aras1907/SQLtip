package com.sqltip.app

import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.Rules
import com.sqltip.app.progress.merge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

@Serializable
private data class MergeCase(val name: String, val a: Progress, val b: Progress, val expected: Progress)

@Serializable
private data class Expect(
    val xp: Int? = null,
    val level: Int? = null,
    val streak: Int? = null,
    val longestStreak: Int? = null,
    val stars: Map<String, Int>? = null,
    val unlockedUnits: List<String>? = null,
    val unlockedExams: List<String>? = null,
    val badges: List<String>? = null,
    val review: List<String>? = null,
    val rank: String? = null,
    val current: Map<String, String?>? = null,
    val locks: Map<String, String?>? = null,
    val chapters: Map<String, List<String>>? = null,
    val quests: List<String>? = null,
)

@Serializable
private data class RuleCase(val name: String, val progress: Progress, val today: Long, val expect: Expect, val from: Long = 0, val to: Long = 0)

@Serializable
private data class Step(val op: String, val id: String, val now: Long, val day: Long = 0, val percent: Int = 0, val wrong: Int = 0, val hint: Boolean = false, val revealed: Boolean = false)

@Serializable
private data class ActionCase(val name: String, val steps: List<Step>, val expected: Progress)

@Serializable
private data class Cases(val version: Int, val merge: List<MergeCase>, val rules: List<RuleCase>, val actions: List<ActionCase>)

/** content/progress-cases.json is shared with the web app, to keep progress behaviour identical. */
class ProgressCasesTest {
    private val cases = Json.decodeFromString<Cases>(File(contentDir, "progress-cases.json").readText())

    @Test fun mergeCases() = cases.merge.forEach {
        assertEquals(it.name, it.expected, merge(it.a, it.b))
        assertEquals(it.name, it.expected, merge(it.b, it.a))
    }

    @Test fun ruleCases() = cases.rules.forEach { c ->
        val p = c.progress
        val e = c.expect
        fun <T> check(expected: T?, actual: () -> T) {
            if (expected != null) assertEquals(c.name, expected, actual())
        }
        check(e.xp) { Rules.xp(p) }
        check(e.level) { Rules.level(Rules.xp(p)) }
        check(e.streak) { Rules.streak(p.activeDays.keys, c.today) }
        check(e.longestStreak) { Rules.longestStreak(p.activeDays.keys) }
        e.stars?.forEach { (unit, stars) -> assertEquals(c.name, stars, Rules.stars(p, content.unit(unit)!!)) }
        check(e.unlockedUnits) { content.units.map { it.id }.filter { Rules.unitUnlocked(p, content, it) } }
        check(e.unlockedExams) { content.exams.filter { Rules.examUnlocked(p, content, it) }.map { it.id } }
        check(e.badges) { Rules.badges(p, content).filter { it.earned }.map { it.id } }
        check(e.review) { Rules.reviewQueue(p, content) }
        check(e.rank) { Rules.rank(Rules.level(Rules.xp(p))) }
        e.current?.forEach { (track, id) -> assertEquals(c.name, id, Rules.current(p, content, track)) }
        e.locks?.forEach { (id, reason) -> assertEquals(c.name, reason, Rules.lockReason(p, content, id)) }
        e.chapters?.forEach { (track, expected) ->
            assertEquals(c.name, expected, Rules.chapters(content, track).map { ch -> ch.units.joinToString("+") { it.id } + " " + ch.exam?.id })
        }
        check(e.quests) { Rules.quests(p, content, c.from, c.to).map { "${it.title}: ${it.done}/${it.target}" } }
    }

    @Test fun actionCases() = cases.actions.forEach { c ->
        val result = c.steps.fold(Progress()) { p, s ->
            val exercise by lazy { content.exercise(s.id)!! }
            when (s.op) {
                "wrong" -> Rules.recordWrong(p, s.id, s.now, s.day)
                "hint" -> Rules.recordHint(p, s.id, s.now)
                "reveal" -> Rules.recordReveal(p, s.id, s.now)
                "solved" -> Rules.recordSolved(p, exercise, s.now, s.day)
                "replay" -> Rules.recordReplay(p, exercise, Rules.Attempt(s.wrong, s.hint, s.revealed), s.now, s.day)
                "reviewCorrect" -> Rules.recordReviewCorrect(p, exercise, s.now, s.day)
                "exam" -> Rules.recordExam(p, content.exam(s.id)!!, s.percent, s.now, s.day)
                else -> error("unknown op ${s.op}")
            }
        }
        assertEquals(c.name, c.expected, result)
    }
}
