package com.sqltip.app.ui

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Set by tests; null follows the system's animator scale. */
var motionOverride by mutableStateOf<Boolean?>(null)

/** True when the system asks for no animations: end states are then shown directly. */
@Composable
fun reducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val system = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    return motionOverride ?: system
}

/** A value that runs from 0 to 1 once, or is 1 at once with reduced motion. */
@Composable
fun once(key: Any?, millis: Int, delay: Int = 0): Animatable<Float, *> {
    val still = reducedMotion()
    val value = remember(key, still) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(value) { value.animateTo(1f, tween(millis, delay, LinearEasing)) }
    return value
}

/** Feedback through the view, so the system's touch-feedback setting is respected. */
fun View.buzz(good: Boolean) {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) if (good) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
        else if (good) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.LONG_PRESS
    )
}

/** A chunky button: a solid darker bottom edge that it sinks into while pressed. */
@Composable
fun GameButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secondary: Boolean = false,
    accent: Accent = LocalAccent.current,
) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(16.dp)
    val face = if (!enabled) colors.surfaceVariant else if (secondary) colors.surfaceContainerLow else accent.fill
    val edge = if (!enabled) colors.outlineVariant else if (secondary) colors.outlineVariant else accent.edge
    val ink = if (!enabled) colors.onSurfaceVariant else if (secondary) accent.fill else accent.on
    Box(
        modifier.clip(shape).clickable(source, ripple(), enabled, role = Role.Button, onClick = onClick)
            .padding(top = if (pressed) 3.dp else 0.dp)
            .background(edge, shape)
            .padding(bottom = if (pressed) 1.dp else 4.dp)
            .background(face, shape)
            .then(if (secondary) Modifier.border(2.dp, edge, shape) else Modifier)
            .heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = ink, textAlign = TextAlign.Center)
    }
}

/** A rounded panel with the same solid bottom edge as the buttons. */
@Composable
fun GameCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    edge: Color = MaterialTheme.colorScheme.outlineVariant,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .background(edge, shape).padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 5.dp)
            .background(color, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** A thick bar; [progress] is between 0 and 1. It is decorative: put the numbers in text. */
@Composable
fun Bar(progress: Float, color: Color, modifier: Modifier = Modifier, track: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Canvas(modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {}) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        if (progress > 0f) drawRoundRect(color, size = Size((size.width * progress.coerceAtMost(1f)).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
}

/** One segment per exercise of a lesson. */
@Composable
fun Segments(done: List<Boolean>, current: Int, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val solved = done.count { it }
    Canvas(
        modifier.fillMaxWidth().height(14.dp).testTag("segments")
            .semantics { contentDescription = "Exercise ${current + 1} of ${done.size}, $solved solved" }
    ) {
        val gap = 4.dp.toPx()
        val width = (size.width - gap * (done.size - 1)) / done.size
        done.forEachIndexed { i, solvedIt ->
            val here = i == current
            val h = if (here) size.height else size.height - 4.dp.toPx()
            drawRoundRect(
                if (solvedIt) accent.fill else if (here) accent.fill.copy(alpha = .4f) else colors.surfaceContainerHighest,
                Offset(i * (width + gap), (size.height - h) / 2), Size(width, h), CornerRadius(h / 2),
            )
        }
    }
}

/** Stars that drop in one after the other on the level-complete screen, or sit still under a node. */
@Composable
fun Stars(count: Int, size: androidx.compose.ui.unit.Dp = 24.dp, landing: Boolean = false, accent: Accent = LocalAccent.current) {
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "$count of 3 stars" }, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(3) { i ->
            val earned = i < count
            val tint = if (earned) accent.fill else MaterialTheme.colorScheme.outlineVariant
            val drop = if (landing) once(i, 300, 200 + i * 250).value else 1f
            Box(Modifier.size(size)) {
                if (drop < 1f) Glyph(Glyphs.STAR, MaterialTheme.colorScheme.outlineVariant, size)
                if (drop > 0f) Box(
                    Modifier.scale(1f + (1f - drop) * 1.2f).alpha(drop)
                        .then(if (landing && earned && drop == 1f) Modifier.testTag("star-landed") else Modifier)
                ) { Glyph(Glyphs.STAR, tint, size) }
            }
        }
    }
}

/** One short burst, drawn over the level-complete screen. Nothing with reduced motion. */
@Composable
fun Confetti(modifier: Modifier = Modifier) {
    if (reducedMotion()) return
    val t = once(Unit, 1300)
    val colors = listOf(Color(0xFF12A38C), Color(0xFFF0B33A), Color(0xFF5B93E0), Color(0xFFE0668A), Color(0xFF8D6AD0))
    Canvas(modifier.clearAndSetSemantics {}) {
        val at = t.value
        if (at >= 1f) return@Canvas
        repeat(44) { i ->
            val x = size.width * ((i * 0.6180339f) % 1f)
            val speed = 0.6f + (i % 5) * 0.12f
            val y = -20f + size.height * speed * at + (i % 7) * 9f
            rotate(at * 540f + i * 40f, Offset(x, y)) {
                drawRect(colors[i % colors.size].copy(alpha = 1f - at * at), Offset(x, y), Size(7.dp.toPx(), 11.dp.toPx()))
            }
        }
    }
}
