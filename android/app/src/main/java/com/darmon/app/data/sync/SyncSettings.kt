package com.darmon.app.data.sync

import android.content.Context
import android.provider.Settings
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "darmon_sync")

/** Настройки синхронизации: где мы остановились и к какому филиалу привязаны. */
@Singleton
class SyncSettings @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val pharmacyId = stringPreferencesKey("pharmacy_id")
        val staffId = stringPreferencesKey("staff_id")
        val cursor = stringPreferencesKey("pull_cursor")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val lastError = stringPreferencesKey("last_error")
    }

    /**
     * Идентификатор устройства. Нужен, чтобы сервер видел, с какой кассы
     * пришёл чек, и чтобы разбирать конфликты «кто продал последнюю упаковку».
     */
    val deviceId: String by lazy {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown-device"
    }

    val pharmacyId: Flow<String?> = context.dataStore.data.map { it[Keys.pharmacyId] }
    val cursor: Flow<String?> = context.dataStore.data.map { it[Keys.cursor] }
    val lastSyncAt: Flow<Long> = context.dataStore.data.map { it[Keys.lastSyncAt] ?: 0L }
    val lastError: Flow<String?> = context.dataStore.data.map { it[Keys.lastError] }

    suspend fun pharmacyIdValue(): String? = pharmacyId.first()
    suspend fun cursorValue(): String? = cursor.first()

    suspend fun setPharmacy(id: String) = context.dataStore.edit { it[Keys.pharmacyId] = id }
    suspend fun setStaff(id: String) = context.dataStore.edit { it[Keys.staffId] = id }
    suspend fun setCursor(value: String) = context.dataStore.edit { it[Keys.cursor] = value }
    suspend fun setLastSync(at: Long) = context.dataStore.edit { it[Keys.lastSyncAt] = at }
    suspend fun setLastError(message: String?) = context.dataStore.edit {
        if (message == null) it.remove(Keys.lastError) else it[Keys.lastError] = message
    }
}
