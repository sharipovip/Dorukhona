package com.dorukhona.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DorukhonaPrimary = Color(0xFF0E7C7B)
val DorukhonaPrimaryDark = Color(0xFF095E5D)
val DorukhonaSecondary = Color(0xFF2FA84F)
val DorukhonaBackground = Color(0xFFF7FAFA)
val DorukhonaSurface = Color(0xFFFFFFFF)
val DorukhonaError = Color(0xFFC62828)

private val LightColors = lightColorScheme(
    primary = DorukhonaPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9F0EF),
    secondary = DorukhonaSecondary,
    background = DorukhonaBackground,
    surface = DorukhonaSurface,
    error = DorukhonaError
)

@Composable
fun DorukhonaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, content = content)
}
