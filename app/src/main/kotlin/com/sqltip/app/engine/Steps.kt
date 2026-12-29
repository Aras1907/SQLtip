package com.sqltip.app.engine

import com.sqltip.app.content.ChartSpec
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.SlotOption

/** Grading of "build" (pick a value per box) and "order" (put steps in order) exercises. Answers are index lists. */
object Steps {
    private val whole = Regex("-?\\d+")

    fun indices(text: String): List<Int> =
        if (text.isBlank()) emptyList() else text.split(',').map { x -> x.trim().takeIf(whole::matches)?.toIntOrNull() ?: -1 }

    /** The chart that the choices made so far would draw, or null if they cannot be drawn. */
    fun preview(exercise: Exercise, text: String): ChartSpec? {
        val spec = exercise.preview ?: return null
        val chosen = indices(text)
        fun option(id: String): SlotOption? {
            val i = exercise.slots.indexOfFirst { it.id == id }
            return exercise.slots.getOrNull(i)?.options?.getOrNull(chosen.getOrElse(i) { -1 })
        }
        if (spec.need.any { option(it)?.sql == null }) return null
        val x = option(spec.x) ?: return null
        val y = option(spec.y) ?: return null
        val kind = option(spec.kind)?.chart ?: return null
        if (x.sql == null || y.sql == null) return null
        return ChartSpec(kind, "Preview", x.text, y.text, "SELECT ${x.sql}, ${y.sql} FROM ${spec.from} GROUP BY 1 ORDER BY 1")
    }

    fun gradeBuild(exercise: Exercise, text: String): Grade {
        val slots = exercise.slots
        val chosen = indices(text)
        if (slots.indices.any { slots[it].options.getOrNull(chosen.getOrElse(it) { -1 }) == null }) return Grade(Code.EMPTY_INPUT, "Choose a value in every box first.")
        fun misses(answer: List<Int>) = slots.indices.filter { answer[it] != chosen[it] }
        val best = exercise.answers.map(::misses).reduce { a, b -> if (b.size < a.size) b else a }
        if (best.isEmpty()) return Grade(Code.CORRECT, "Correct.")
        val slot = slots[best[0]]
        val more = if (best.size > 1) " (${best.size} boxes need another choice.)" else ""
        return Grade(Code.WRONG_SLOT, "Change “${slot.label}”. ${slot.options[chosen[best[0]]].why}$more")
    }

    /** The order given in the content, and any other that is as good. */
    fun acceptedOrders(exercise: Exercise): List<List<Int>> = listOf(exercise.steps.indices.toList()) + exercise.orders

    fun gradeOrder(exercise: Exercise, text: String): Grade {
        val steps = exercise.steps
        val chosen = indices(text)
        if (chosen.size != steps.size || chosen.filter { it in steps.indices }.toSet().size != steps.size) {
            return Grade(Code.EMPTY_INPUT, "Move the steps into order first.")
        }
        val at = acceptedOrders(exercise).maxOf { order ->
            var n = 0
            while (n < order.size && order[n] == chosen[n]) n++
            n
        }
        if (at == steps.size) return Grade(Code.CORRECT, "Correct.")
        val step = steps[chosen[at]]
        return Grade(Code.WRONG_ORDER, "Step ${at + 1} is the first one out of place: “${step.text}” cannot go there yet. ${step.why}")
    }
}
