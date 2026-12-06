package com.darmon.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.darmon.desktop.ui.AppTheme
import com.darmon.desktop.ui.RootScreen

/**
 * Дорухона — ПК-версия для директора.
 *
 * Онлайн-кабинет: обзор, продажи, склад, сотрудники, настройки. Данные берутся
 * прямо с сервера Supabase, права проверяет RLS и SECURITY DEFINER-функции —
 * приложение не может сделать больше, чем разрешено роли вошедшего.
 *
 * Запуск из исходников:  gradle -p desktop run
 * Сборка установщика:    gradle -p desktop packageExe   (Windows, нужен JDK 17)
 */
fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Дорухона — кабинети директор",
        state = rememberWindowState(width = 1360.dp, height = 860.dp),
    ) {
        val scope = rememberCoroutineScope()
        val state = remember { AppState(scope) }
        AppTheme(state.themeMode) {
            Surface(color = MaterialTheme.colorScheme.background) {
                RootScreen(state)
            }
        }
    }
}
