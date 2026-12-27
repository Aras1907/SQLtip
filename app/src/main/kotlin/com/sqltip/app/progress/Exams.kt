package com.sqltip.app.progress

import com.sqltip.app.content.Exam
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Grader
import kotlinx.serialization.Serializable

/** A running exam. The deadline is a wall-clock time, so it survives rotation and process death. */
@Serializable
data class ExamSession(
    val examId: String,
    val deadline: Long,
    val index: Int = 0,
    val answers: Map<String, Answer> = emptyMap(),
) {
    fun remainingMs(now: Long): Long = maxOf(0, deadline - now)
    fun expired(now: Long): Boolean = now >= deadline

    companion object {
        fun start(exam: Exam, now: Long) = ExamSession(exam.id, now + exam.minutes * 60_000L)
    }
}

/** What the user entered: SQL text, the gaps of a blank question, or a chosen option. */
@Serializable
data class Answer(val text: String = "", val blanks: List<String> = emptyList(), val choice: Int = -1)

@Serializable
data class QuestionResult(val id: String, val answer: Answer, val code: String, val message: String) {
    val correct: Boolean get() = code == Code.CORRECT.name
}

@Serializable
data class ExamResult(val examId: String, val percent: Int, val passed: Boolean, val timedOut: Boolean, val questions: List<QuestionResult>)

object ExamScoring {
    fun grade(exam: Exam, session: ExamSession, grader: Grader, timedOut: Boolean): ExamResult {
        val results = exam.questions.map { q ->
            val a = session.answers[q.id] ?: Answer()
            val grade = when (q.type) {
                ExerciseType.choice -> grader.gradeChoice(q, a.choice)
                ExerciseType.blank -> grader.gradeBlanks(q, a.blanks)
                else -> grader.grade(q, a.text)
            }
            QuestionResult(q.id, a, grade.code.name, grade.message)
        }
        val percent = percent(results.count { it.correct }, results.size)
        return ExamResult(exam.id, percent, percent >= exam.passPercent, timedOut, results)
    }

    fun percent(correct: Int, total: Int) = if (total == 0) 0 else correct * 100 / total
}
