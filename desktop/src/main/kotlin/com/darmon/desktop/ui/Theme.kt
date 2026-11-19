package com.darmon.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Цвета те же, что в APK — ПК-версия не должна выглядеть «другим продуктом».
val BrandGreen = Color(0xFF1B7F5A)
val BrandGreenDark = Color(0xFF0F5138)
val BrandGreenLight = Color(0xFFE4F3EC)
val AccentRed = Color(0xFFDC2626)
val AccentAmber = Color(0xFFB45309)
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
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    error = AccentRed,
    background = SurfaceLight,
    onBackground = OnSurfaceLight,
    surface = CardLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = Color(0xFFEDF2F0),
    onSurfaceVariant = MutedText,
    outline = OutlineSoft,
)

private val AppTypography = Typography()

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
