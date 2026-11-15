package com.darmon.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightScheme = lightColorScheme(
    primary = BrandGreen,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = BrandGreenLight,
    onPrimaryContainer = BrandGreenDark,
    secondary = AccentBlue,
    error = AccentRed,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
)

private val DarkScheme = darkColorScheme(
    primary = BrandGreenLight,
    onPrimary = BrandGreenDark,
    secondary = AccentBlue,
    error = AccentRed,
)

/**
 * Тема приложения. Динамические цвета (Material You) намеренно выключены:
 * аптечная сеть требует единого фирменного вида на всех устройствах.
 */
@Composable
fun DarmonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = DarmonTypography,
        content = content,
    )
}
