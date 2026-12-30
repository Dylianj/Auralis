package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.ui.util.bestOnColor

private val AuralisDarkColorScheme = darkColorScheme(
    primary = AuralisPrimary,
    onPrimary = bestOnColor(AuralisPrimary),
    primaryContainer = AuralisSurfaceVariant,
    onPrimaryContainer = AuralisTextPrimary,
    secondary = AuralisSecondary,
    onSecondary = Color.White,
    secondaryContainer = AuralisSurfaceVariantBerry,
    onSecondaryContainer = AuralisTextPrimary,
    tertiary = AuralisPrimaryBright,
    onTertiary = AuralisBase,
    background = AuralisNightDeep,
    onBackground = AuralisTextPrimary,
    surface = AuralisBase,
    onSurface = AuralisTextPrimary,
    surfaceVariant = AuralisSurfaceVariant,
    onSurfaceVariant = AuralisTextSecondary,
    surfaceContainerLowest = AuralisNightDeep,
    surfaceContainerLow = AuralisBase,
    surfaceContainer = AuralisSurfaceCard,
    surfaceContainerHigh = AuralisSurfaceBerry,
    surfaceContainerHighest = AuralisSurfaceVariant,
    outline = AuralisOutline,
    outlineVariant = AuralisOutlineSubtle,
    error = AuralisError,
    onError = AuralisOnError,
)

private val AuralisLightColorScheme = lightColorScheme(
    primary = AuralisLightPrimary,
    onPrimary = Color.White,
    primaryContainer = AuralisLightSurfaceVariant,
    onPrimaryContainer = AuralisLightTextPrimary,
    secondary = AuralisLightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF7E4EF),
    onSecondaryContainer = AuralisLightTextPrimary,
    tertiary = AuralisPrimary,
    onTertiary = Color.White,
    background = AuralisLightBackground,
    onBackground = AuralisLightTextPrimary,
    surface = AuralisLightSurface,
    onSurface = AuralisLightTextPrimary,
    surfaceVariant = AuralisLightSurfaceVariant,
    onSurfaceVariant = AuralisLightTextSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = AuralisLightBackground,
    surfaceContainer = AuralisLightSurface,
    surfaceContainerHigh = AuralisLightSurfaceVariant,
    surfaceContainerHighest = Color(0xFFE3D3F8),
    outline = AuralisLightOutline,
    outlineVariant = Color(0xFFE6DAF5),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

@Composable
fun AuralisTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) AuralisDarkColorScheme else AuralisLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AuralisTypography,
        shapes = AuralisShapes,
        content = content,
    )
}
