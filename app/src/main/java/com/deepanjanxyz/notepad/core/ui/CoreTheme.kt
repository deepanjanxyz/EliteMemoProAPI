package com.deepanjanxyz.notepad.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CoreDarkScheme = darkColorScheme(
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
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val CoreLightScheme = lightColorScheme(
    primary = Color(0xFF2E5B9E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8E5FF),
    onPrimaryContainer = Color(0xFF0A2747),
    secondary = Color(0xFF555F71),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF9F9FC),
    onBackground = Color(0xFF1A1C1F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1F),
    surfaceVariant = Color(0xFFE1E2EC),
    onSurfaceVariant = Color(0xFF44474F),
    outline = Color(0xFF74777F),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

@Composable
fun CoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) CoreDarkScheme else CoreLightScheme,
        content = content
    )
}
