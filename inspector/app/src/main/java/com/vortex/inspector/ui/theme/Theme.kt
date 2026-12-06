package com.vortex.inspector.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF381E72),
    onPrimaryContainer = Color(0xFFEADDFF),
    background = Color(0xFF090B0F),
    onBackground = Color(0xFFE6E0EC),
    surface = Color(0xFF141720),
    onSurface = Color(0xFFE6E0EC),
    surfaceVariant = Color(0xFF1E222E),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF242936)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF4F378B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    background = Color(0xFFFDFBFF),
    onBackground = Color(0xFF1C1B1F),
    surface = Color(0xFFF3EDF7),
    onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFEAE3F1),
    onSurfaceVariant = Color(0xFF49454F),
    outline = Color(0xFFE6E0EC)
)

@Composable
fun VortexInspectorTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
