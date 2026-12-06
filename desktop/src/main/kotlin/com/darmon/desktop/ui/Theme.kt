package com.darmon.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** The desktop preference is deliberately small and persisted by AppState. */
enum class ThemeMode {
    LIGHT,
    DARK,
}

// Dorukhona green remains the brand anchor in both modes.
val BrandGreen = Color(0xFF1B7F5A)
val BrandGreenDark = Color(0xFF0F5138)
val BrandGreenLight = Color(0xFFE4F3EC)
val AccentRed = Color(0xFFDC2626)
val AccentAmber = Color(0xFFB45309)
val AccentBlue = Color(0xFF2563EB)
val SurfaceLight = Color(0xFFF6F8F7)
val CardLight = Color(0xFFFFFFFF)
val OnSurfaceLight = Color(0xFF11201A)
val MutedText = Color(0xFF5B6B64)
val OutlineSoft = Color(0xFFD1DBD7)

private val LightScheme = lightColorScheme(
    primary = BrandGreen,
    onPrimary = Color.White,
    primaryContainer = BrandGreenLight,
    onPrimaryContainer = BrandGreenDark,
    secondary = AccentBlue,
    onSecondary = Color.White,
    tertiary = Color(0xFF8B5CF6),
    error = AccentRed,
    background = SurfaceLight,
    onBackground = OnSurfaceLight,
    surface = CardLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = Color(0xFFEDF2F0),
    onSurfaceVariant = MutedText,
    outline = OutlineSoft,
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF63D6A1),
    onPrimary = Color(0xFF073522),
    primaryContainer = Color(0xFF14583E),
    onPrimaryContainer = Color(0xFFB8F2D3),
    secondary = Color(0xFF9CC4FF),
    onSecondary = Color(0xFF09203E),
    tertiary = Color(0xFFD0BCFF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    background = Color(0xFF0E1713),
    onBackground = Color(0xFFE0E9E2),
    surface = Color(0xFF14211B),
    onSurface = Color(0xFFE0E9E2),
    surfaceVariant = Color(0xFF26362E),
    onSurfaceVariant = Color(0xFFB7C9BD),
    outline = Color(0xFF52645A),
)

private val AppTypography = Typography()

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
)

@Composable
fun AppTheme(
    mode: ThemeMode = ThemeMode.LIGHT,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (mode == ThemeMode.DARK) DarkScheme else LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
