package com.darmon.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.darmon.app.core.AppLocale
import com.darmon.app.core.CrashGuard
import com.darmon.app.ui.navigation.DarmonNavHost
import com.darmon.app.ui.screens.CrashReportScreen
import com.darmon.app.ui.screens.StartupErrorScreen
import com.darmon.app.ui.theme.DarmonTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var recoveryTokenState by mutableStateOf<String?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Порядок важен: сначала super.onCreate (там Hilt внедряет зависимости
        // и создаётся window), только потом настраиваем edge-to-edge.
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        extractRecoveryToken(intent)

        // Если прошлый запуск закончился падением — показываем причину,
        // а не молча падаем снова.
        //
        // ВАЖНО: состояние читаем ДО setContent и запоминаем как обычное
        // значение. Создавать mutableStateOf вне области композиции нельзя —
        // это ломает отслеживание изменений Compose и на части устройств
        // приводит к тому, что экран не появляется вовсе.
        val pendingCrash = rememberPendingCrash()

        // ── Защита от «тихого» закрытия ───────────────────────────────────
        // Если построение экрана упадёт, пользователь увидит текст ошибки,
        // а не чёрный экран и «Приложение закрыто из-за ошибки».
        // Такой отчёт можно скопировать и прислать — по нему видна причина.
        val startupFailure = runCatching {
            setContent {
            var crashReport by remember { mutableStateOf(pendingCrash) }
            val lang by AppLocale.localeFlow.collectAsState()
            val baseContext = LocalContext.current
            // ВАЖНО: именно composeContextFor, а не contextFor.
            //
            // contextFor() возвращает createConfigurationContext() — это
            // ContextImpl, а не ContextWrapper. Попадая в LocalContext, он
            // обрывает цепочку «ContextWrapper → Activity», по которой
            // hiltViewModel() ищет Activity. Результат: IllegalStateException
            // на первой отрисовке и «приложение закрыто из-за ошибки».
            //
            // composeContextFor() оборачивает исходную Activity в ContextWrapper
            // и подменяет только ресурсы — цепочка остаётся целой.
            val localizedContext = remember(baseContext, lang) {
                AppLocale.composeContextFor(baseContext, lang)
            }

            CompositionLocalProvider(LocalContext provides localizedContext) {
                DarmonTheme {
                    val report = crashReport
                    if (report != null) {
                        CrashReportScreen(
                            report = report,
                            onCopy = { /* текст уже в буфере обмена */ },
                            onDismiss = { crashReport = null },
                        )
                    } else {
                        DarmonNavHost(
                            recoveryAccessToken = recoveryTokenState,
                            onRecoveryHandled = { recoveryTokenState = null },
                        )
                    }
                }
            }
            }
        }.exceptionOrNull()

        if (startupFailure != null) {
            // Показываем причину вместо падения. Экрана ещё нет — рисуем простой.
            val text = buildString {
                append("Приложение не смогло открыться.\n\n")
                append(startupFailure.toString())
                append("\n\n")
                startupFailure.stackTraceToString().take(1500).lines().forEach { append(it).append('\n') }
            }
            CrashGuard.saveManual(this, startupFailure)
            runCatching {
                setContent { StartupErrorScreen(text) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractRecoveryToken(intent)
    }

    /** Извлечение токена сброса пароля из deep link com.darmon.app://auth/reset#access_token=... */
    private fun extractRecoveryToken(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "com.darmon.app") return
        val fragment = data.fragment.orEmpty()
        val tokenFromFragment = fragment.split("&")
            .firstOrNull { it.startsWith("access_token=") }
            ?.substringAfter("access_token=")
        val token = tokenFromFragment ?: data.getQueryParameter("access_token")
        if (!token.isNullOrBlank()) {
            recoveryTokenState = token
        }
    }

    /**
     * Читает запись о прошлом падении ровно один раз.
     *
     * CrashGuard.consumePending() удаляет запись из хранилища при чтении,
     * поэтому вызывать его внутри композиции нельзя: при любой рекомпозиции
     * отчёт исчезнет сам собой.
     */
    private fun rememberPendingCrash(): String? =
        runCatching { CrashGuard.consumePending(this) }.getOrNull()
}
