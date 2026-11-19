package com.darmon.app.core

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes

/**
 * Доступ к строкам интерфейса ИЗ ЛЮБОГО МЕСТА ПРИЛОЖЕНИЯ — включая слои
 * данных, синхронизации и фоновых задач, где нет Context и нет Compose.
 *
 * Зачем это нужно
 * ---------------
 * До этого сообщения об ошибках («Корзина пуста», «Чек не найден»,
 * «Филиал не выбран», «Оплата не прошла» и ещё ~70 подобных) были зашиты
 * по-русски прямо в коде. При переключении на таджикский интерфейс
 * переводился, а эти тексты оставались русскими — именно это и замечал
 * владелец аптеки.
 *
 * Здесь мы не тащим Context в слой данных и не ломаем сигнатуры функций:
 * достаточно заменить литерал на
 *
 *     AppStrings.get(R.string.pos_error_cart_empty)
 *
 * Строка при этом берётся из ресурсов НА ТЕКУЩЕМ ЯЗЫКЕ приложения
 * (AppLocale), а не на системном.
 *
 * Почему не context.getString() напрямую
 * --------------------------------------
 * Язык приложения хранится в наших настройках (AppLocale) и может не
 * совпадать с системным. Ресурсы с нужной локалью берём через
 * AppLocale.contextFor(...), результат кэшируем до смены языка.
 *
 * Ограничение: строка фиксируется в момент вызова. Для мгновенных
 * сообщений (баннеры, ошибки операции) это правильно. Для долго живущих
 * данных (история операций в базе) тексты не сохранять — хранить коды.
 */
object AppStrings {

    @Volatile
    private var appContext: Context? = null

    /** Язык, для которого построен кэш ресурсов. */
    @Volatile
    private var cachedLanguage: String? = null

    @Volatile
    private var cachedResources: Resources? = null

    /** Вызывается один раз из DarmonApplication.onCreate(). */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Сбросить кэш ресурсов. Вызывается при смене языка (AppLocale.set),
     * чтобы следующие сообщения были уже на новом языке.
     */
    fun invalidate() {
        cachedResources = null
        cachedLanguage = null
    }

    private fun resources(): Resources? {
        val context = appContext ?: return null
        val language = runCatching { AppLocale.current(context) }.getOrDefault(AppLocale.DEFAULT)
        val cached = cachedResources
        if (cached != null && cachedLanguage == language) return cached
        return runCatching {
            AppLocale.contextFor(context, language).resources
        }.getOrNull()?.also {
            cachedResources = it
            cachedLanguage = language
        } ?: context.resources
    }

    /** Строка без подстановок. При любой проблеме вернёт пустую строку, но не упадёт. */
    fun get(@StringRes resId: Int): String {
        val res = resources() ?: return ""
        return runCatching { res.getString(resId) }.getOrElse { "" }
    }

    /** Строка с подстановками (%1$s, %2$d …). */
    fun get(@StringRes resId: Int, vararg args: Any): String {
        val res = resources() ?: return ""
        return runCatching {
            if (args.isEmpty()) res.getString(resId) else res.getString(resId, *args)
        }.getOrElse { "" }
    }
}
