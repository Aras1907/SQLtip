package com.sqltip.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Icon outlines on a 24x24 grid, the same as web/src/ui/art.ts. */
object Glyphs {
    const val LEARN = "M9 3 3 5.5V21l6-2.5 6 2.5 6-2.5V3l-6 2.5L9 3Zm.5 2.3 5 2.1v11.3l-5-2.1V5.3Z"
    const val PRACTICE = "M2 10h2V7h4v4h8V7h4v3h2v4h-2v3h-4v-4H8v4H4v-3H2v-4Z"
    const val TROPHY = "M7 3h10v2h4v3a4 4 0 0 1-4.2 4A5 5 0 0 1 13 14.9V18h3v3H8v-3h3v-3.1A5 5 0 0 1 7.2 12 4 4 0 0 1 3 8V5h4V3Zm0 4H5v1a2 2 0 0 0 2 2V7Zm10 0v3a2 2 0 0 0 2-2V7h-2Z"
    const val PERSON = "M12 12a5 5 0 1 0 0-10 5 5 0 0 0 0 10Zm0 2c-5 0-9 2.500-9 6v2h18v-2c0-3.500-4-6-9-6Z"
    const val FLAME = "M13 2c1 4-3 5.500-3 9 0 1 .5 2 1.500 2.500C11 11 13 9.500 14 8c3 2.500 5 5 5 8a7 7 0 0 1-14 0c0-3 1.500-4.500 3-6 0 1.500.5 2.500 1 3C8 8 11 6 13 2Z"
    const val STAR = "M12 17.300 18.200 21l-1.600-7L22 9.200l-7.200-.6L12 2 9.200 8.600 2 9.200 7.500 14l-1.700 7 6.200-3.700Z"
    const val LOCK = "M18 8h-1V6A5 5 0 0 0 7 6v2H6a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V10a2 2 0 0 0-2-2ZM9 6a3 3 0 0 1 6 0v2H9V6Z"
    const val CHECK = "M9.500 19 3 12.500 5.800 9.700l3.700 3.700L18.200 4.700 21 7.500Z"
    const val PLAY = "M8 5v14l11-7L8 5Z"
}

@Composable
fun Glyph(path: String, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    val outline = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(modifier.size(size).clearAndSetSemantics {}) {
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(outline, tint) }
    }
}

enum class Mood { IDLE, HAPPY, THINKING, CELEBRATING, DEFEATED }

private fun path(data: String) = PathParser().parsePathString(data).toPath()

/** Outlines on a 100x100 grid, the same as web/src/ui/art.ts. */
private object Shape {
    val body by lazy { path("M18 27V76C18 84 32 90 50 90S82 84 82 76V27Z") }
    val lid by lazy { path("M18 27C18 19 32 14 50 14S82 19 82 27S68 40 50 40S18 35 18 27Z") }
    val band by lazy { path("M18 70C22 77 35 80 50 80S78 77 82 70") }
    val arms by lazy { path("M18 56 6 40M82 56 94 40") }
    val sparks by lazy { path("M8 16v10M3 21h10M91 8v10M86 13h10") }
    val horns by lazy { path("M22 22 14 3 36 16ZM78 22 86 3 64 16Z") }
    val brows by lazy { path("M29 39 45 45M71 39 55 45") }
    val raised by lazy { path("M30 40 44 39M56 36 70 38") }
    val happyEyes by lazy { path("M31 54Q38 44 45 54M55 54Q62 44 69 54") }
    val crossEyes by lazy { path("M33 46 43 56M43 46 33 56M57 46 67 56M67 46 57 56") }
    val smile by lazy { path("M41 64Q50 71 59 64") }
    val grin by lazy { path("M38 61H62Q60 74 50 74T38 61Z") }
    val hmm by lazy { path("M41 68Q46 63 50 67T59 65") }
    val fangs by lazy { path("M36 62H64L60 71 55 65 50 72 45 65 40 71Z") }
    val question by lazy { path("M86 12q0-7 6-7t5 7q-1 3-5 5v3M92 27v1") }
}

private val ink = Color(0xFF0B1F1B)

/**
 * The mascot: a database with a face. A [boss] is the same shape with horns and a scowl, in the exam's colour.
 * Decorative, so screen readers skip it.
 */
@Composable
fun Mascot(mood: Mood, size: Dp, modifier: Modifier = Modifier, boss: Accent? = null) {
    val isDark = MaterialTheme.colorScheme.background.red < 0.5f
    val body = boss?.fill ?: Color(if (isDark) 0xFF2FA892 else 0xFF0E8573)
    val lid = boss?.edge ?: Color(if (isDark) 0xFF8CE3D2 else 0xFF52BFAE)
    val limb = boss?.edge ?: Color(if (isDark) 0xFF6FD6C3 else 0xFF0E8573)
    val spark = Color(if (isDark) 0xFFF0BE55 else 0xFFB07800)
    Canvas(modifier.size(size).clearAndSetSemantics {}) {
        scale(this.size.width / 100f, pivot = androidx.compose.ui.geometry.Offset.Zero) { mascot(mood, boss != null, body, lid, limb, spark) }
    }
}

private fun DrawScope.line(path: Path, color: Color, width: Float) =
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))

private fun DrawScope.mascot(mood: Mood, boss: Boolean, body: Color, lid: Color, limb: Color, spark: Color) {
    fun eye(x: Float, dx: Float, dy: Float) {
        drawCircle(Color.White, 9f, androidx.compose.ui.geometry.Offset(x, 51f))
        drawCircle(ink, 4.5f, androidx.compose.ui.geometry.Offset(x + dx, 51f + dy))
    }
    if (mood == Mood.CELEBRATING) {
        line(Shape.arms, limb, 7f)
        line(Shape.sparks, spark, 3.5f)
    }
    if (boss) drawPath(Shape.horns, lid)
    drawPath(Shape.body, body)
    drawPath(Shape.lid, lid)
    line(Shape.band, lid, 4f)
    // A dark mask behind the face keeps it readable on every accent colour.
    drawRoundRect(ink.copy(alpha = .72f), androidx.compose.ui.geometry.Offset(25f, 39f), androidx.compose.ui.geometry.Size(50f, 37f), androidx.compose.ui.geometry.CornerRadius(16f))
    when (mood) {
        Mood.HAPPY, Mood.CELEBRATING -> {
            line(Shape.happyEyes, Color.White, 4.5f)
            drawPath(Shape.grin, Color.White)
        }
        Mood.THINKING -> {
            eye(38f, -2f, -3f)
            eye(62f, -2f, -3f)
            line(Shape.raised, Color.White, 3f)
            line(Shape.hmm, Color.White, 3.5f)
            line(Shape.question, spark, 3.5f)
        }
        Mood.DEFEATED -> {
            line(Shape.crossEyes, Color.White, 4f)
            line(Shape.hmm, Color.White, 3.5f)
        }
        Mood.IDLE -> {
            eye(38f, 0f, 1f)
            eye(62f, 0f, 1f)
            if (boss) {
                line(Shape.brows, Color.White, 4f)
                drawPath(Shape.fangs, Color.White)
            } else line(Shape.smile, Color.White, 4f)
        }
    }
}
