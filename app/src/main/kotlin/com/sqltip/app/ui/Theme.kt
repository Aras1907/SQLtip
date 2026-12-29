package com.sqltip.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// The same values as web/src/style.css.
private val light = lightColorScheme(
    primary = Color(0xFF00695C), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE9E3), onPrimaryContainer = Color(0xFF002019),
    secondaryContainer = Color(0xFFCDE9E3), onSecondaryContainer = Color(0xFF002019),
    background = Color(0xFFF7FAF9), surface = Color(0xFFF7FAF9), surfaceVariant = Color(0xFFE6ECEA),
    surfaceContainerHighest = Color(0xFFE4EAE8), surfaceContainer = Color(0xFFEDF2F0),
    surfaceContainerHigh = Color(0xFFE9EFED), surfaceContainerLow = Color(0xFFFFFFFF),
    onSurface = Color(0xFF15201D), onSurfaceVariant = Color(0xFF47524F),
    outline = Color(0xFF66736F), outlineVariant = Color(0xFFBAC6C2),
    error = Color(0xFFB3261E),
)

private val dark = darkColorScheme(
    primary = Color(0xFF6FD6C3), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF00513F), onPrimaryContainer = Color(0xFFCDE9E3),
    secondaryContainer = Color(0xFF1F453D), onSecondaryContainer = Color(0xFFCDE9E3),
    background = Color(0xFF0E1614), surface = Color(0xFF0E1614), surfaceVariant = Color(0xFF232E2B),
    surfaceContainerHighest = Color(0xFF2A3633), surfaceContainer = Color(0xFF17221F),
    surfaceContainerHigh = Color(0xFF202C29), surfaceContainerLow = Color(0xFF17221F),
    onSurface = Color(0xFFE2E9E6), onSurfaceVariant = Color(0xFFB2BFBB),
    outline = Color(0xFF8B9894), outlineVariant = Color(0xFF45524E),
    error = Color(0xFFFFB4AB),
)

/** A chapter's colour: [fill] for shapes and buttons, [on] for what sits on it, [edge] the darker bottom of a button. */
data class Accent(val fill: Color, val on: Color, val edge: Color, val soft: Color)

private fun lightAccent(fill: Long, edge: Long, soft: Long) = Accent(Color(fill), Color.White, Color(edge), Color(soft))
private fun darkAccent(fill: Long, edge: Long, soft: Long) = Accent(Color(fill), Color(0xFF0B1412), Color(edge), Color(soft))

/** Keyed by exam id; a chapter has the colour of the exam that ends it. */
object Accents {
    val names = listOf("bronze", "silver", "gold", "pro", "analyst-1", "analyst-2", "analyst-pro", "bi-1", "bi-2", "bi-pro")
    private val light = listOf(
        lightAccent(0xFF00695C, 0xFF00443B, 0xFFD5ECE7),
        lightAccent(0xFF1F5FA8, 0xFF133E70, 0xFFDCE8F7),
        lightAccent(0xFF855600, 0xFF573800, 0xFFF6E9CC),
        lightAccent(0xFF6A45A8, 0xFF472D73, 0xFFEBE2F8),
        lightAccent(0xFFA8325A, 0xFF71213C, 0xFFF9E0E7),
        lightAccent(0xFF3B6D1F, 0xFF264812, 0xFFE0EFD6),
        lightAccent(0xFF9A4318, 0xFF682C0F, 0xFFF8E3D9),
        lightAccent(0xFF00697F, 0xFF004656, 0xFFD6EDF2),
        lightAccent(0xFF4650B4, 0xFF2D347A, 0xFFE3E5F8),
        lightAccent(0xFF8C2F7C, 0xFF5F1F54, 0xFFF6E0F2),
    )
    private val dark = listOf(
        darkAccent(0xFF6FD6C3, 0xFF2F8C7D, 0xFF17352F),
        darkAccent(0xFF9CC4FF, 0xFF4F7FC4, 0xFF1A2C45),
        darkAccent(0xFFF0BE55, 0xFFA87C1F, 0xFF3A2F14),
        darkAccent(0xFFCBB2FF, 0xFF8A6DC7, 0xFF2D2545),
        darkAccent(0xFFFFB0C4, 0xFFC06A82, 0xFF44222D),
        darkAccent(0xFFA8D88A, 0xFF679650, 0xFF24361A),
        darkAccent(0xFFFFB693, 0xFFBD7352, 0xFF432719),
        darkAccent(0xFF7DD6EE, 0xFF3D8DA3, 0xFF12343D),
        darkAccent(0xFFB9C0FF, 0xFF7078C4, 0xFF262B4D),
        darkAccent(0xFFF2AAE3, 0xFFAF659F, 0xFF42203B),
    )

    fun of(exam: String?, isDark: Boolean): Accent = (if (isDark) dark else light)[names.indexOf(exam).coerceAtLeast(0)]
}

/** The colour of the chapter being shown. */
val LocalAccent = compositionLocalOf { Accents.of(null, false) }

@Composable
fun accentOf(exam: String?) = Accents.of(exam, isSystemInDarkTheme())

@Composable
fun Accented(exam: String?, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalAccent provides accentOf(exam), content = content)

private val base = Typography()
private val type = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.Bold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold),
)

@Composable
fun SqlTipTheme(content: @Composable () -> Unit) =
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dark else light,
        typography = type,
        shapes = Shapes(medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp)),
    ) { Accented(null, content) }
