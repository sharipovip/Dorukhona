package com.darmon.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.darmon.app.core.AppLocale
import com.darmon.app.core.CrashGuard
import com.darmon.app.core.pin.AppLock
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch
import com.darmon.app.core.FallbackErrorView
import com.darmon.app.ui.navigation.DarmonNavHost
import com.darmon.app.ui.permissions.PermissionsGate
import com.darmon.app.ui.screens.CrashReportScreen
import com.darmon.app.ui.screens.SplashScreen
import com.darmon.app.ui.theme.DarmonTheme
import dagger.hilt.android.AndroidEntryPoint

/**
 * Единственная Activity приложения.
 *
 * Устройство старта продумано так, чтобы НИ ОДНА ошибка не осталась без
 * объяснения на экране. Раньше было наоборот: ошибка в построении экрана
 * приводила к системному «Приложение закрыто из-за ошибки», и причину
 * нельзя было узнать ни на телефоне, ни по логам.
 *
 * Порядок и защиты:
 *   1. attachBaseContext — только applyOverrideConfiguration (безопасно).
 *   2. super.onCreate — Hilt. Если упадёт, ловит обработчик из Application
 *      и при СЛЕДУЮЩЕМ запуске показывается отчёт.
 *   3. Каждый шаг дальше завёрнут в runCatching отдельно, а не одним блоком:
 *      иначе ошибка одного шага маскирует остальные.
 *   4. Любая ошибка → FallbackErrorView: обычные View, без Compose, без темы,
 *      без строковых ресурсов. Работает даже когда Compose сломан целиком.
 */
/**
 * Выход из аккаунта с экрана блокировки.
 *
 * Отдельная ViewModel: экран блокировки живёт вне NavHost, поэтому
 * SessionViewModel навигации ему недоступен.
 */
@HiltViewModel
class PinLockSignOutViewModel @Inject constructor(
    private val authRepository: com.darmon.app.data.repository.AuthRepository,
) : ViewModel() {
    fun signOut(onDone: () -> Unit) {
        viewModelScope.launch {
            authRepository.signOut()
            onDone()
        }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var recoveryTokenState by mutableStateOf<String?>(null)

    /**
     * Приложение ушло в фон — при возврате нужен PIN (если он включён).
     * Держим в состоянии Activity, чтобы Compose перерисовался сразу.
     */
    private var appLocked by mutableStateOf(false)

    /** Язык, с которым создана эта Activity. Нужен, чтобы не перезапускать её зря. */
    private var appliedLanguage: String = AppLocale.DEFAULT

    /**
     * Язык интерфейса через системный механизм Android.
     *
     * Базовая локаль Activity задаётся здесь. В Compose дополнительно
     * используется обёртка ContextWrapper с локализованными ресурсами;
     * её baseContext остаётся Activity для совместимости с Hilt.
     */
    override fun attachBaseContext(newBase: Context) {
        val locale = runCatching { AppLocale.current(newBase) }.getOrDefault(AppLocale.DEFAULT)
        appliedLanguage = locale
        val wrapped = runCatching { AppLocale.applyOverride(newBase, locale) }
            .getOrElse { newBase }
        super.attachBaseContext(wrapped)
    }

    /**
     * Не блокируем при первом запуске и при диалогах разрешений: экран
     * блокировки нужен только когда приложение вернулось из фона.
     */
    override fun onResume() {
        super.onResume()
        if (AppLock.hasPin(this)) appLocked = true
    }

    override fun onPause() {
        super.onPause()
        // Не гасим экран при открытии системных настроек/клавиатуры: блокировка
        // всё равно включится на возврате через onResume.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Шаг 1: Hilt и window — обязательны, отменить нельзя.
        super.onCreate(savedInstanceState)

        // Шаг 2: всё остальное — по отдельности, чтобы одна ошибка не прятала другие.
        val firstFailure = runCatching {
            enableEdgeToEdge()
            // Keep the manifest declaration and the runtime policy aligned.
            // Compose then consumes the IME insets instead of letting the
            // keyboard cover the focused field or the submit button.
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }.exceptionOrNull()
        runCatching { extractRecoveryToken(intent) }

        val pendingCrash = runCatching { CrashGuard.consumePending(this) }.getOrNull()

        // Шаг 3: строим интерфейс. Ошибка здесь — самая частая причина
        // «закрылось при запуске», поэтому у неё отдельный, максимально
        // надёжный путь показа.
        val composeFailure = runCatching {
            setContent {
                var crashReport by remember { mutableStateOf(pendingCrash) }
                var splashDone by remember { mutableStateOf(false) }
                var permissionsDone by remember { mutableStateOf(false) }
                // Тап по дозор-уведомлению склада → открыть склад после старта
                val openInventoryRequested = remember {
                    intent?.getBooleanExtra(com.darmon.app.core.alerts.ExpiryStockWorker.EXTRA_OPEN_INVENTORY, false) == true
                }

                // Язык: строки берутся через ресурсы (attachBaseContext), а
                // при смене языка Activity перезапускается — иначе уже
                // нарисованные надписи остались бы на старом языке.
                val language by AppLocale.localeFlow.collectAsState()
                androidx.compose.runtime.LaunchedEffect(language) {
                    if (language != appliedLanguage) recreate()
                }

                // Явно даём Compose ресурсы выбранного языка; обёртка сохраняет
                // цепочку ContextWrapper → Activity, необходимую hiltViewModel().
                val localizedContext = remember(language) {
                    AppLocale.composeContextFor(this@MainActivity, language)
                }
                CompositionLocalProvider(
                    LocalContext provides localizedContext,
                    LocalConfiguration provides localizedContext.resources.configuration,
                ) {
                DarmonTheme {
                    val report = crashReport
                    // hiltViewModel() — @Composable. Получаем ViewModel здесь,
                    // в composable-контексте: внутри onSignOut (обычная лямбда)
                    // такой вызов не компилируется.
                    val pinSignOut: PinLockSignOutViewModel = hiltViewModel()
                    when {
                        report != null -> CrashReportScreen(
                            report = report,
                            onCopy = { /* текст уже в буфере обмена */ },
                            onDismiss = { crashReport = null },
                        )
                        !splashDone -> SplashScreen(onFinished = { splashDone = true })
                        !permissionsDone -> PermissionsGate(onDone = { permissionsDone = true })
                        // PIN: экран блокировки стоит ПЕРЕД навигацией, поэтому ни один
                        // экран приложения не отрисуется, пока код не введён.
                        appLocked -> com.darmon.app.ui.lock.AppLockScreen(
                            onUnlocked = { appLocked = false },
                            onSignOut = {
                                // PIN забыт: единственный выход — снять сессию и войти по паролю.
                                // Данные (чеки, остатки) при этом не удаляются.
                                pinSignOut.signOut {
                                    appLocked = false
                                    recreate()
                                }
                            },
                        )
                        else -> DarmonNavHost(
                            recoveryAccessToken = recoveryTokenState,
                            onRecoveryHandled = { recoveryTokenState = null },
                            openInventoryOnStart = openInventoryRequested,
                        )
                    }
                }
                }
            }
        }.exceptionOrNull()

        val failure = composeFailure ?: firstFailure
        if (failure != null) showFallback(failure)
    }

    /**
     * Показать причину ошибки вместо интерфейса.
     *
     * Сначала пробуем Compose-вариант, и ЕСЛИ ОН ТОЖЕ ПАДАЕТ — переходим на
     * обычные View. Именно этого не хватало раньше: экран ошибки был на
     * Compose, поэтому падал вместе с ним, и человек видел системное
     * сообщение вместо причины.
     */
    private fun showFallback(failure: Throwable) {
        val summary = FallbackErrorView.summaryOf(failure)
        val details = FallbackErrorView.detailsOf(failure)

        Log.e("Дорухона", "Ошибка запуска: $summary", failure)
        runCatching { FallbackErrorView.persist(this, summary, details) }
        runCatching { CrashGuard.saveManual(this, failure) }

        val shown = runCatching {
            setContent {
                DarmonTheme {
                    com.darmon.app.ui.screens.StartupErrorScreen(
                        message = "$summary\n\n$details",
                    )
                }
            }
            true
        }.getOrDefault(false)

        if (shown) return

        // Compose не работает — рисуем обычными View.
        runCatching {
            val view = FallbackErrorView.build(this, summary, details)
            setContentView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }.onFailure {
            Log.e("Дорухона", "Не удалось показать даже аварийный экран", it)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        runCatching { extractRecoveryToken(intent) }
    }

    /** Извлечение токена сброса пароля из deep link com.darmon.app://auth/reset#access_token=... */
    private fun extractRecoveryToken(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "com.darmon.app") return
        val fragment = data.fragment.orEmpty()
        val flowType = data.getQueryParameter("type")
            ?: fragment.split("&").firstOrNull { it.startsWith("type=") }?.substringAfter("type=")
        // Confirm signup links also return access_token; do not treat those as password resets.
        if (flowType != "recovery") return
        val tokenFromFragment = fragment.split("&")
            .firstOrNull { it.startsWith("access_token=") }
            ?.substringAfter("access_token=")
        val token = tokenFromFragment ?: data.getQueryParameter("access_token")
        if (!token.isNullOrBlank()) {
            recoveryTokenState = token
        }
    }
}
