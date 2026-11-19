package com.darmon.app.core.customers

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Локальный журнал покупателей на кассе.
 *
 * По умолчанию каждый чек отпускается «Покупателю №N» (сквозной номер
 * анонимных продаж на этом устройстве) — без регистрации и телефона.
 * По желанию продавец одним нажатием подставляет имя из последних 15
 * или заводит нового («+ Новый покупатель»). Всё хранится только локально,
 * синхронизируется вместе с чеком (имя покупателя уходит в колонку sales,
 * но НЕ в серверный sync-payload — контракт с сервером не меняется).
 */
@Singleton
class CustomerJournal @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("dorukhona_customers", Context.MODE_PRIVATE)

    /** Порядковый номер следующего анонимного покупателя; отображаемый текст локализует экран кассы. */
    fun nextAnonymousNumber(): Int = prefs.getInt("anon_seq", 0) + 1

    /** Вызывается после анонимной продажи — следующий покупатель получит №+1. */
    fun saleClosedAnonymously() {
        prefs.edit().putInt("anon_seq", prefs.getInt("anon_seq", 0) + 1).apply()
    }

    /** Последние именованные покупатели (свежие первыми), максимум 15. */
    fun recentNamed(): List<String> =
        prefs.getString("named", "")
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
            .take(15)

    /** Запоминает имя (MRU-порядок, без дублей без учёта регистра). */
    fun rememberNamed(rawName: String) {
        val name = rawName.trim().replace('\n', ' ')
        if (name.isEmpty()) return
        val rest = recentNamed().filterNot { it.equals(name, ignoreCase = true) }
        val next = (listOf(name) + rest).take(15)
        prefs.edit().putString("named", next.joinToString("\n")).apply()
    }

    /** Сколько анонимных продаж уже закрыто на этом устройстве. */
    fun anonymousSalesCount(): Int = prefs.getInt("anon_seq", 0)
}
