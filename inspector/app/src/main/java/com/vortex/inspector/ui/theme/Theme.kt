package com.vortex.inspector.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VortexColors {
    val BgMain = Color(0xFF0F1115)
    val StreamBg = Color(0xFF090B0E)
    val CardBg = Color(0xFF181B20)
    val CardHover = Color(0xFF1E2229)
    val BorderSubtle = Color(0xFF2A2F3A)
    val AccentBlue = Color(0xFF8AB4F8)
    val AccentPurple = Color(0xFFC58AF9)
    val StatusGreen = Color(0xFF4ADE80)
    val StatusAmber = Color(0xFFFBBF24)
    val StatusRed = Color(0xFFF87171)
    val TextPrimary = Color(0xFFE2E8F0)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val DarkColors = darkColorScheme(
    primary = VortexColors.AccentBlue,
    onPrimary = VortexColors.BgMain,
    primaryContainer = VortexColors.CardBg,
    onPrimaryContainer = VortexColors.TextPrimary,
    secondary = VortexColors.AccentPurple,
    onSecondary = VortexColors.BgMain,
    secondaryContainer = VortexColors.CardBg,
    onSecondaryContainer = VortexColors.TextPrimary,
    tertiary = VortexColors.StatusGreen,
    error = VortexColors.StatusRed,
    background = VortexColors.BgMain,
    onBackground = VortexColors.TextPrimary,
    surface = VortexColors.CardBg,
    onSurface = VortexColors.TextPrimary,
    surfaceVariant = VortexColors.CardHover,
    onSurfaceVariant = VortexColors.TextSecondary,
    outline = VortexColors.BorderSubtle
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
