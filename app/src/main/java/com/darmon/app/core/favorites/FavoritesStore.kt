package com.darmon.app.core.favorites

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Единственное место, где хранится список «избранных» препаратов.
 *
 * Использует те же SharedPreferences, что и универсальный справочник
 * («dorukhona_reference» / «favorites»), чтобы ★, поставленная на кассе,
 * была видна в справочнике — и наоборот. Схемы БД не трогаем.
 */
@Singleton
class FavoritesStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("dorukhona_reference", Context.MODE_PRIVATE)

    fun ids(): Set<String> = prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()

    fun isFavorite(id: String): Boolean = ids().contains(id)

    /** Переключает избранное и возвращает новое множество id. */
    fun toggle(id: String): Set<String> {
        val next = ids().toMutableSet()
        if (!next.add(id)) next.remove(id)
        prefs.edit().putStringSet("favorites", next).apply()
        return next
    }
}
