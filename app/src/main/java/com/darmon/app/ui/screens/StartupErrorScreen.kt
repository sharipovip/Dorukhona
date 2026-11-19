package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.darmon.app.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Экран на случай, если приложение не смогло построить основной интерфейс.
 *
 * Зачем он нужен: раньше любая ошибка при старте означала чёрный экран и
 * системное «Приложение закрыто из-за ошибки». Ни пользователь, ни я не могли
 * понять причину. Теперь текст виден на экране — его можно сфотографировать
 * или скопировать.
 *
 * Оформление намеренно простое: никаких зависимостей от темы и ресурсов,
 * потому что именно они могли не загрузиться.
 */
@Composable
fun StartupErrorScreen(message: String) {
    Surface(color = androidx.compose.ui.graphics.Color.White) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.startup_error_title),
                fontSize = 20.sp,
                color = androidx.compose.ui.graphics.Color(0xFF0F5138),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.startup_error_body),
                fontSize = 14.sp,
                color = androidx.compose.ui.graphics.Color.DarkGray,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = message,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = androidx.compose.ui.graphics.Color.Black,
            )
        }
    }
}
