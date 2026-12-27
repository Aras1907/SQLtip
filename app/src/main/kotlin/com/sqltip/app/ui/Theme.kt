package com.sqltip.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(
    primary = Color(0xFF00695C), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE9E3), onPrimaryContainer = Color(0xFF002019),
    secondaryContainer = Color(0xFFDCEBE7), onSecondaryContainer = Color(0xFF10201D),
    background = Color(0xFFFAFBFA), surface = Color(0xFFFAFBFA), surfaceVariant = Color(0xFFEBEFED),
    surfaceContainerHighest = Color(0xFFE6EAE8), surfaceContainer = Color(0xFFEFF2F0),
    surfaceContainerHigh = Color(0xFFEAEEEC), surfaceContainerLow = Color(0xFFF4F6F5),
    error = Color(0xFFB3261E),
)

private val dark = darkColorScheme(
    primary = Color(0xFF6FD6C3), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF00513F), onPrimaryContainer = Color(0xFFCDE9E3),
    secondaryContainer = Color(0xFF2B3D39), onSecondaryContainer = Color(0xFFDCEBE7),
    background = Color(0xFF101413), surface = Color(0xFF101413), surfaceVariant = Color(0xFF232927),
    surfaceContainerHighest = Color(0xFF2B312F), surfaceContainer = Color(0xFF1B201F),
    surfaceContainerHigh = Color(0xFF252B29), surfaceContainerLow = Color(0xFF171C1B),
    error = Color(0xFFFFB4AB),
)

@Composable
fun SqlTipTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
