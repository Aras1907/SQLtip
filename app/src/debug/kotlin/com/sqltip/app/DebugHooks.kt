package com.sqltip.app

import android.content.Intent
import com.sqltip.app.progress.Rules

/**
 * Debug builds only, for testing exams from adb:
 * `--es debug_unlock bronze|silver|gold|pro` completes everything needed to open that exam.
 * `--ei debug_exam_seconds 20` shortens the running exam's remaining time.
 */
fun applyDebugHooks(intent: Intent, model: AppViewModel) {
    intent.getStringExtra("debug_unlock")?.let { target ->
        val exam = model.content.exam(target) ?: return@let
        val now = System.currentTimeMillis()
        model.repository.update { start ->
            var p = start
            val index = model.content.exams.indexOf(exam)
            model.content.exams.take(index).forEach { p = Rules.recordExam(p, it, 100, now, model.today()) }
            exam.units.mapNotNull(model.content::unit)
                .plus(model.content.units.take(model.content.units.indexOfFirst { it.id == exam.units.first() }))
                .flatMap { it.exercises }
                .forEach { p = Rules.recordSolved(p, it, now, model.today()) }
            p
        }
        intent.removeExtra("debug_unlock")
    }
    val seconds = intent.getIntExtra("debug_exam_seconds", 0)
    if (seconds > 0) {
        model.session?.let { model.updateSession(it.copy(deadline = System.currentTimeMillis() + seconds * 1000L)) }
        intent.removeExtra("debug_exam_seconds")
    }
}
