package com.darmon.app.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darmon.app.R
import kotlinx.coroutines.delay

/**
 * Фирменный экран запуска: иконка + надпись «ДОРУХОНА» по буквам + «SHARIPOV».
 *
 * Показывается один раз при старте приложения (верхний слой Compose).
 * Тап по экрану пропускает анимацию. Падает/висит никогда — через 2.4 с
 * всегда переходит дальше независимо ни от чего.
 */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    var started by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        started = true
        delay(2400)
        onFinished()
    }

    val brand = "ДОРУХОНА"
    val letterDelay = 110

    // Иконка: пружинный подъём + затухающий пульс свечения
    val iconScale by animateFloatAsState(
        targetValue = if (started) 1f else 0.45f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 260f),
        label = "iconScale",
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(450),
        label = "iconAlpha",
    )
    // Золотая линия под надписью: растёт от центра
    val lineWidth by animateDpAsState(
        targetValue = if (started) 176.dp else 0.dp,
        animationSpec = tween(700, delayMillis = letterDelay * brand.length + 120),
        label = "lineWidth",
    )
    val taglineAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(600, delayMillis = letterDelay * brand.length + 260),
        label = "taglineAlpha",
    )
    val taglineOffset by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (started) 0f else 26f,
        animationSpec = tween(600, delayMillis = letterDelay * brand.length + 260),
        label = "taglineOffset",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF104F4B),
                        Color(0xFF0B3B38),
                        Color(0xFF061F1E),
                    ),
                ),
            )
            .clickable { onFinished() },
        contentAlignment = Alignment.Center,
    ) {
        // Декоративные кольца на фоне
        Box(
            modifier = Modifier
                .size(340.dp)
                .alpha(0.16f)
                .background(Color(0xFF2DD4BF), CircleShape),
        )
        Box(
            modifier = Modifier
                .size(460.dp)
                .alpha(0.07f)
                .background(Color(0xFF2DD4BF), CircleShape),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.statusBarsPadding(),
        ) {
            // Иконка приложения (адаптивный вектор) в белом круге
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .scale(iconScale)
                    .alpha(iconAlpha)
                    .background(Color.White.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(76.dp),
                )
            }

            Spacer(Modifier.height(30.dp))

            // «ДОРУХОНА» по буквам
            Row {
                brand.forEachIndexed { index, char ->
                    AnimatedLetter(
                        letter = char,
                        delayMillis = 140 + index * letterDelay,
                        started = started,
                        isFirst = index == 0,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Золотая линия
            Box(
                modifier = Modifier
                    .size(width = lineWidth, height = 3.dp)
                    .background(Color(0xFFE7C46A)),
            )

            Spacer(Modifier.height(14.dp))

            // SHARIPOV
            Text(
                text = "S H A R I P O V",
                style = TextStyle(
                    color = Color(0xFFE7C46A),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 4.sp,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier
                    .alpha(taglineAlpha)
                    .graphicsLayer { translationY = taglineOffset },
            )
        }
    }
}

/** Одна буква надписи с появлением снизу вверх и пружиной. */
@Composable
private fun AnimatedLetter(
    letter: Char,
    delayMillis: Int,
    started: Boolean,
    isFirst: Boolean,
) {
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 320f),
        label = "letter_$letter",
    )
    val alpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(260, delayMillis = delayMillis),
        label = "letterAlpha_$letter",
    )
    Text(
        text = letter.toString(),
        style = TextStyle(
            color = Color(0xFFF6F1E7),
            fontSize = 34.sp,
            fontWeight = FontWeight.Black,
        ),
        modifier = Modifier
            .then(if (isFirst) Modifier else Modifier.padding(start = 4.dp))
            .alpha(alpha)
            .scale(0.55f + 0.45f * progress)
            .graphicsLayer {
                translationY = (1f - progress) * 46f
                rotationX = (1f - progress) * -55f
            },
    )
}

