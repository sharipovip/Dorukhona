package com.darmon.app.core

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Локализация приложения.
 * Таджикский — основной язык, русский — второй. Выбор пользователя хранится
 * в SharedPreferences (синхронно, чтобы применить до создания Activity).
 */
object AppLocale {

    private const val PREFS = "darmon_settings"
    private const val KEY_LOCALE = "app_locale"

    const val TAJIK = "tg"
    const val RUSSIAN = "ru"
    const val DEFAULT = TAJIK

    val supported: List<String> = listOf(TAJIK, RUSSIAN)

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCALE, DEFAULT)
            ?.takeIf { it in supported }
            ?: DEFAULT

    fun set(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LOCALE, tag).apply()
    }

    /** Обернуть базовый контекст локалью приложения. */
    fun wrap(base: Context): Context {
        val tag = current(base)
        val locale = Locale(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
