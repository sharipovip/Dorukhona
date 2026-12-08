package com.darmon.app.ui.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darmon.app.R
import com.darmon.app.core.pin.AppLock
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight
import kotlinx.coroutines.delay

/**
 * Экран блокировки.
 *
 * Показывается ТОЛЬКО если владелец включил PIN в Настройках. Сверху — обычная
 * клавиатура цифр: на кассе руки заняты, попасть по мелким кнопкам сложнее.
 *
 * Что здесь важно для безопасности:
 *  - PIN не показывается (точки);
 *  - после 5 неверных попыток кнопки блокируются и идёт обратный отсчёт;
 *  - «Выйти из аккаунта» — единственный путь, если PIN забыт; данные не теряются,
 *    но войти придётся по паролю.
 */
@Composable
fun AppLockScreen(
    onUnlocked: () -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var blockedUntil by remember { mutableLongStateOf(AppLock.secondsLocked(context)) }
    var attemptsLeft by remember { mutableStateOf(AppLock.MAX_ATTEMPTS) }

    // Обратный отсчёт паузы: тикает, пока экран открыт.
    LaunchedEffect(blockedUntil) {
        while (blockedUntil > 0) {
            delay(1_000)
            blockedUntil -= 1
        }
    }

    fun submit() {
        if (blockedUntil > 0) return
        when (val result = AppLock.check(context, pin)) {
            is AppLock.CheckResult.Ok -> {
                pin = ""
                onUnlocked()
            }

            is AppLock.CheckResult.Wrong -> {
                attemptsLeft = result.attemptsLeft
                pin = ""
                message = null
            }

            is AppLock.CheckResult.Blocked -> {
                pin = ""
                blockedUntil = AppLock.secondsLocked(context)
            }

            AppLock.CheckResult.NotRequired -> onUnlocked()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .background(BrandGreenLight),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = BrandGreenDark,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.lock_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.lock_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            // Точки вместо цифр: код не видно даже через плечо.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(AppLock.allowedLengths.last.coerceAtMost(8)) { index ->
                    val filled = index < pin.length
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(
                                if (filled) BrandGreen else MaterialTheme.colorScheme.surfaceVariant,
                            ),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            when {
                blockedUntil > 0 -> Text(
                    text = stringResource(R.string.lock_blocked, blockedUntil),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )

                message != null -> Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                attemptsLeft < AppLock.MAX_ATTEMPTS -> Text(
                    text = stringResource(R.string.lock_attempts_left, attemptsLeft),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))

            NumericPad(
                enabled = blockedUntil == 0L,
                onDigit = { digit ->
                    if (pin.length < AppLock.allowedLengths.last) pin += digit
                    message = null
                },
                onBackspace = { pin = pin.dropLast(1) },
                onEnter = { submit() },
            )

            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onSignOut) {
                Text(stringResource(R.string.lock_forgot), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Цифровая клавиатура 3×4: удобно и без системной клавиатуры (она перекрывает экран). */
@Composable
private fun NumericPad(
    enabled: Boolean,
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { digit -> PadKey(digit, enabled) { onDigit(digit) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PadKey("", enabled = false) {}
            PadKey("0", enabled) { onDigit("0") }
            Surface(
                onClick = onBackspace,
                enabled = enabled,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.Backspace,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PadKey(text: String, enabled: Boolean, onClick: () -> Unit) {
    if (text.isEmpty()) {
        Spacer(Modifier.size(72.dp))
        return
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.size(72.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                fontSize = 26.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
