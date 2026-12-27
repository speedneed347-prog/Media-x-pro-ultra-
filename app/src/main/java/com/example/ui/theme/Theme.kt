package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

@Immutable
data class SemanticColors(
    val healthyFg: Color,
    val healthyBg: Color,
    val warningFg: Color,
    val warningBg: Color,
    val errorFg: Color,
    val errorBg: Color,
    val isDark: Boolean,
)

private val LightSemantic = SemanticColors(
    healthyFg = LightHealthyFg,
    healthyBg = LightHealthyBg,
    warningFg = LightWarningFg,
    warningBg = LightWarningBg,
    errorFg = LightErrorFg,
    errorBg = LightErrorBg,
    isDark = false,
)

private val DarkSemantic = SemanticColors(
    healthyFg = DarkHealthyFg,
    healthyBg = DarkHealthyBg,
    warningFg = DarkWarningFg,
    warningBg = DarkWarningBg,
    errorFg = DarkErrorFg,
    errorBg = DarkErrorBg,
    isDark = true,
)

val LocalSemanticColors = staticCompositionLocalOf { LightSemantic }

private val MediaXLightScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightHealthyFg,
    onSecondary = Color.White,
    secondaryContainer = LightHealthyBg,
    onSecondaryContainer = LightHealthyFg,
    tertiary = LightWarningFg,
    tertiaryContainer = LightWarningBg,
    onTertiaryContainer = LightWarningFg,
    error = LightErrorFg,
    onError = Color.White,
    errorContainer = LightErrorBg,
    onErrorContainer = LightErrorFg,
    background = LightBg,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLowest = LightSurfaceContainerLowest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

private val MediaXDarkScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkHealthyFg,
    onSecondary = DarkBg,
    secondaryContainer = DarkHealthyBg,
    onSecondaryContainer = DarkHealthyFg,
    tertiary = DarkWarningFg,
    tertiaryContainer = DarkWarningBg,
    onTertiaryContainer = DarkWarningFg,
    error = DarkErrorFg,
    onError = DarkBg,
    errorContainer = DarkErrorBg,
    onErrorContainer = DarkErrorFg,
    background = DarkBg,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceContainer,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkSurfaceContainerLowest,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
)

@Composable
fun MediaXTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = if (isDark) MediaXDarkScheme else MediaXLightScheme
    val semantics = if (isDark) DarkSemantic else LightSemantic

    CompositionLocalProvider(LocalSemanticColors provides semantics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MediaXTypography,
            shapes = MediaXShapes,
            content = content,
        )
    }
}
