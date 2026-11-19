package com.darmon.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Карточка-диалог по центру экрана с анимацией появления (проявление + рост
 * от 90 % к 100 %).
 *
 * Почему не выдвижная шторка снизу: шторка прижимается к самому низу, где
 * находится нижняя навигация, и перекрывает её. Центральная карточка выглядит
 * аккуратно на любом размере экрана и не спорит с панелью разделов.
 *
 * Ширина — 94 % экрана, содержимое задаёт высоту; если контента много,
 * внутри работает прокрутка (её добавляет вызывающая сторона).
 */
@Composable
fun CenterCardDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
        ),
    ) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }

        AnimatedVisibility(
            visible = shown,
            enter = fadeIn(animationSpec = tween(durationMillis = 160)) +
                scaleIn(
                    animationSpec = tween(durationMillis = 200),
                    initialScale = 0.90f,
                ),
            exit = fadeOut(animationSpec = tween(durationMillis = 120)) +
                scaleOut(
                    animationSpec = tween(durationMillis = 140),
                    targetScale = 0.94f,
                ),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.94f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.Start,
                    content = content,
                )
            }
        }
    }
}
