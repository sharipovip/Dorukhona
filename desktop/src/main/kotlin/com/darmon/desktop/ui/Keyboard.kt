package com.darmon.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.darmon.desktop.Tab

/**
 * Горячие клавиши ПК-версии.
 *
 * В документации они были заявлены, но в коде отсутствовали. Здесь — только
 * чистая логика: разбор нажатия без привязки к окну. Окно передаёт сюда событие,
 * а тесты могут проверять комбинации без запуска интерфейса.
 *
 * Комбинации:
 *  - `F5` — обновить данные;
 *  - `Ctrl+1…5` — разделы в порядке левого меню;
 *  - `Ctrl+F` — фокус в строку поиска текущего раздела;
 *  - `Ctrl+L` — переключить язык ТҶ/РУ;
 *  - `Ctrl+D` — светлая/тёмная тема.
 *
 * Важно: реагируем только на нажатие (`KeyDown`), иначе действие выполнится дважды.
 */
class ShortcutHandler(
    private val onRefresh: () -> Unit,
    private val onFocusSearch: () -> Unit,
    private val onSelectTab: (Tab) -> Unit,
    private val onToggleLanguage: () -> Unit,
    private val onToggleTheme: () -> Unit,
) {

    /** @return true — событие обработано, дальше его передавать не нужно. */
    fun handle(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false

        val key = event.key
        val ctrl = event.isCtrlPressed
        val alt = event.isAltPressed
        val shift = event.isShiftPressed

        if (ctrl && !alt && !shift) {
            return when (key) {
                Key.One -> selectTab(0)
                Key.Two -> selectTab(1)
                Key.Three -> selectTab(2)
                Key.Four -> selectTab(3)
                Key.Five -> selectTab(4)
                Key.F -> { onFocusSearch(); true }
                Key.L -> { onToggleLanguage(); true }
                Key.D -> { onToggleTheme(); true }
                else -> false
            }
        }

        return when (key) {
            Key.F5 -> { onRefresh(); true }
            else -> false
        }
    }

    private fun selectTab(index: Int): Boolean {
        val tab = Tab.entries.getOrNull(index) ?: return false
        onSelectTab(tab)
        return true
    }

    /** Текст подсказки об активных комбинациях — для экрана «О программе». */
    fun hint(lang: Lang): String = Texts.t(lang, "app.shortcuts_hint")
}
