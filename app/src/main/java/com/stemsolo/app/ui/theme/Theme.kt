package com.stemsolo.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val StemSoloColorScheme = darkColorScheme(
    primary = CyanInstrument,
    onPrimary = Color(0xFF042F38),
    primaryContainer = CyanInstrumentDim,
    onPrimaryContainer = CyanInstrument,
    secondary = CoralVocal,
    onSecondary = Color(0xFF3E0815),
    secondaryContainer = CoralVocalDim,
    onSecondaryContainer = CoralVocal,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = StudioOutline
)

@Composable
fun StemSoloTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StemSoloColorScheme,
        typography = StemSoloTypography,
        content = content
    )
}
