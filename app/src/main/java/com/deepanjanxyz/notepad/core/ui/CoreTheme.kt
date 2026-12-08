package com.deepanjanxyz.notepad.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CoreColorScheme = darkColorScheme(
    primary = Color(0xFF9ABEFF),
    onPrimary = Color(0xFF102F57),
    primaryContainer = Color(0xFF244875),
    onPrimaryContainer = Color(0xFFD8E5FF),
    secondary = Color(0xFFBFC8DA),
    onSecondary = Color(0xFF29313E),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF191B21),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF292C34),
    onSurfaceVariant = Color(0xFFC3C6D0),
    outline = Color(0xFF8D909A),
    error = Color(0xFFFFB4AB)
)

@Composable
fun CoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CoreColorScheme,
        content = content
    )
}
