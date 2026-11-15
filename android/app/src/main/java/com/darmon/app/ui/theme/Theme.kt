package com.darmon.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightScheme = lightColorScheme(
    primary = BrandGreen,
    onPrimary = Color.White,
    primaryContainer = BrandGreenLight,
    onPrimaryContainer = BrandGreenDark,
    secondary = AccentBlue,
    onSecondary = Color.White,
    secondaryContainer = AccentBlueSoft,
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = BrandGreenVibrant,
    error = AccentRed,
    errorContainer = AccentRedSoft,
    background = SurfaceLight,
    onBackground = OnSurfaceLight,
    surface = CardSurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = Color(0xFFEDF2F0),
    onSurfaceVariant = MutedTextLight,
    outline = Color(0xFFD1DBD7),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF064E3B),
    primaryContainer = Color(0xFF065F46),
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = Color(0xFF60A5FA),
    error = Color(0xFFF87171),
    background = Color(0xFF0F1715),
    surface = Color(0xFF172320),
    surfaceVariant = Color(0xFF20302C),
)

private val DarmonShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun DarmonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = DarmonTypography,
        shapes = DarmonShapes,
        content = content,
    )
}
