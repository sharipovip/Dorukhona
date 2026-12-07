package com.darmon.app.data.sync

import android.content.Context
import android.provider.Settings
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.MutablePreferences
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

/** Настройки сессии и синхронизации: активный сотрудник, филиал, токен, курсор дельт. */
@Singleton
class SyncSettings @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val pharmacyId = stringPreferencesKey("pharmacy_id")
        val orgId = stringPreferencesKey("org_id")
        val staffId = stringPreferencesKey("staff_id")
        val accessToken = stringPreferencesKey("access_token")
        val refreshToken = stringPreferencesKey("refresh_token")
        val accessTokenExpiresAt = longPreferencesKey("access_token_expires_at")
        val cursor = stringPreferencesKey("pull_cursor")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val lastError = stringPreferencesKey("last_error")
    }

    /** Cursor and confirmation timestamp are scoped to the active tenant/branch/session. */
    private fun resetConfirmationState(preferences: MutablePreferences) {
        preferences.remove(Keys.cursor)
        preferences.remove(Keys.lastSyncAt)
        preferences.remove(Keys.lastError)
    }

    val deviceId: String by lazy {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown-device"
    }

    val pharmacyId: Flow<String?> = context.dataStore.data.map { it[Keys.pharmacyId] }
    val orgId: Flow<String?> = context.dataStore.data.map { it[Keys.orgId] }
    val staffId: Flow<String?> = context.dataStore.data.map { it[Keys.staffId] }
    val accessToken: Flow<String?> = context.dataStore.data.map { it[Keys.accessToken] }
    val refreshToken: Flow<String?> = context.dataStore.data.map { it[Keys.refreshToken] }
    val accessTokenExpiresAt: Flow<Long> = context.dataStore.data.map { it[Keys.accessTokenExpiresAt] ?: 0L }
    val cursor: Flow<String?> = context.dataStore.data.map { it[Keys.cursor] }
    val lastSyncAt: Flow<Long> = context.dataStore.data.map { it[Keys.lastSyncAt] ?: 0L }
    val lastError: Flow<String?> = context.dataStore.data.map { it[Keys.lastError] }

    suspend fun pharmacyIdValue(): String? = pharmacyId.first()
    suspend fun orgIdValue(): String? = orgId.first()
    suspend fun staffIdValue(): String? = staffId.first()
    suspend fun accessTokenValue(): String? = accessToken.first()
    suspend fun refreshTokenValue(): String? = refreshToken.first()
    suspend fun accessTokenExpiresAtValue(): Long = accessTokenExpiresAt.first()
    suspend fun cursorValue(): String? = cursor.first()

    suspend fun setPharmacy(id: String) = context.dataStore.edit {
        if (it[Keys.pharmacyId] != id) resetConfirmationState(it)
        it[Keys.pharmacyId] = id
    }

    suspend fun setOrg(id: String) = context.dataStore.edit {
        if (it[Keys.orgId] != id) resetConfirmationState(it)
        it[Keys.orgId] = id
    }

    suspend fun setStaff(id: String) = context.dataStore.edit {
        if (it[Keys.staffId] != id) resetConfirmationState(it)
        it[Keys.staffId] = id
    }

    /**
     * Persist the complete authenticated scope in one DataStore transaction.
     * Sync must never observe a token belonging to one staff/pharmacy pair and
     * identifiers belonging to another pair during login or account switching.
     */
    suspend fun setActiveSession(
        orgId: String,
        staffId: String,
        pharmacyId: String,
        accessToken: String?,
        refreshToken: String?,
        expiresAt: Long = 0L,
    ) = context.dataStore.edit {
        val scopeChanged = it[Keys.orgId] != orgId ||
            it[Keys.staffId] != staffId ||
            it[Keys.pharmacyId] != pharmacyId
        if (scopeChanged) resetConfirmationState(it)
        it[Keys.orgId] = orgId
        it[Keys.staffId] = staffId
        it[Keys.pharmacyId] = pharmacyId
        if (accessToken.isNullOrBlank()) {
            it.remove(Keys.accessToken)
            it.remove(Keys.accessTokenExpiresAt)
        } else {
            it[Keys.accessToken] = accessToken
            if (expiresAt > 0L) it[Keys.accessTokenExpiresAt] = expiresAt
            else it.remove(Keys.accessTokenExpiresAt)
        }
        if (refreshToken.isNullOrBlank()) it.remove(Keys.refreshToken)
        else it[Keys.refreshToken] = refreshToken
    }

    suspend fun setAccessToken(token: String?) = context.dataStore.edit {
        if (token.isNullOrBlank()) {
            it.remove(Keys.accessToken)
            it.remove(Keys.accessTokenExpiresAt)
        } else {
            it[Keys.accessToken] = token
        }
    }

    suspend fun setSessionTokens(accessToken: String?, refreshToken: String?, expiresAt: Long = 0L) =
        context.dataStore.edit {
            if (accessToken.isNullOrBlank()) {
                it.remove(Keys.accessToken)
                it.remove(Keys.accessTokenExpiresAt)
            } else {
                it[Keys.accessToken] = accessToken
                if (expiresAt > 0L) it[Keys.accessTokenExpiresAt] = expiresAt
                else it.remove(Keys.accessTokenExpiresAt)
            }
            if (refreshToken.isNullOrBlank()) it.remove(Keys.refreshToken)
            else it[Keys.refreshToken] = refreshToken
        }
    suspend fun setCursor(value: String) = context.dataStore.edit { it[Keys.cursor] = value }
    suspend fun setLastSync(at: Long) = context.dataStore.edit { it[Keys.lastSyncAt] = at }
    suspend fun setLastError(message: String?) = context.dataStore.edit {
        if (message == null) it.remove(Keys.lastError) else it[Keys.lastError] = message
    }

    suspend fun clearSession() = context.dataStore.edit {
        it.remove(Keys.staffId)
        it.remove(Keys.accessToken)
        it.remove(Keys.refreshToken)
        it.remove(Keys.accessTokenExpiresAt)
        // A cursor or a green timestamp from the previous account/branch must
        // never be reused after logout. Pending outbox rows stay on disk for
        // the original account, but this session can no longer send them.
        resetConfirmationState(it)
    }

    /**
     * Полная чистка сессии — при удалении аккаунта.
     *
     * clearSession() оставляет организацию и филиал: для «вышел и зашёл снова»
     * это удобно. Но если аккаунта больше нет, настройки указывают в пустоту,
     * и приложение при следующем входе может показать «пустую» аптеку.
     */
    suspend fun clearAll() = context.dataStore.edit {
        it.remove(Keys.staffId)
        it.remove(Keys.accessToken)
        it.remove(Keys.refreshToken)
        it.remove(Keys.accessTokenExpiresAt)
        it.remove(Keys.orgId)
        it.remove(Keys.pharmacyId)
        it.remove(Keys.cursor)
        it.remove(Keys.lastSyncAt)
        it.remove(Keys.lastError)
    }
}
