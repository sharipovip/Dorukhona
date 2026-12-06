package com.darmon.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Crash-safe retry record for a card registration whose HTTP response was
 * ambiguous. The opaque QR and customer UUID are bearer-like values, so they
 * are kept in the app-private DataStore and never logged or put in sale data.
 */
data class PendingLoyaltyRegistration(
    val orgId: String,
    val staffId: String,
    val pharmacyId: String,
    val customerId: String,
    val qrCode: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val scope: String,
) {
    override fun toString(): String = "PendingLoyaltyRegistration([REDACTED])"
}

private val Context.loyaltyPendingDataStore by preferencesDataStore(name = "loyalty_pending")

@Singleton
class LoyaltyPendingRegistrationStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val orgId = stringPreferencesKey("org_id")
        val staffId = stringPreferencesKey("staff_id")
        val pharmacyId = stringPreferencesKey("pharmacy_id")
        val customerId = stringPreferencesKey("customer_id")
        val qrCode = stringPreferencesKey("qr_code")
        val firstName = stringPreferencesKey("first_name")
        val lastName = stringPreferencesKey("last_name")
        val phone = stringPreferencesKey("phone")
        val scope = stringPreferencesKey("scope")
    }

    suspend fun loadAny(): PendingLoyaltyRegistration? {
        val values = context.loyaltyPendingDataStore.data.first()
        val orgId = values[Keys.orgId] ?: return null
        val staffId = values[Keys.staffId] ?: return null
        val pharmacyId = values[Keys.pharmacyId] ?: return null
        val customerId = values[Keys.customerId] ?: return null
        val qrCode = values[Keys.qrCode] ?: return null
        val firstName = values[Keys.firstName] ?: return null
        val lastName = values[Keys.lastName] ?: return null
        val phone = values[Keys.phone] ?: return null
        val scope = values[Keys.scope] ?: return null
        return PendingLoyaltyRegistration(orgId, staffId, pharmacyId, customerId, qrCode, firstName, lastName, phone, scope)
    }

    suspend fun save(value: PendingLoyaltyRegistration) {
        context.loyaltyPendingDataStore.edit {
            it[Keys.orgId] = value.orgId
            it[Keys.staffId] = value.staffId
            it[Keys.pharmacyId] = value.pharmacyId
            it[Keys.customerId] = value.customerId
            it[Keys.qrCode] = value.qrCode
            it[Keys.firstName] = value.firstName
            it[Keys.lastName] = value.lastName
            it[Keys.phone] = value.phone
            it[Keys.scope] = value.scope
        }
    }

    suspend fun clear(customerId: String) {
        context.loyaltyPendingDataStore.edit {
            if (it[Keys.customerId] == customerId) {
                it.remove(Keys.orgId)
                it.remove(Keys.staffId)
                it.remove(Keys.pharmacyId)
                it.remove(Keys.customerId)
                it.remove(Keys.qrCode)
                it.remove(Keys.firstName)
                it.remove(Keys.lastName)
                it.remove(Keys.phone)
                it.remove(Keys.scope)
            }
        }
    }
}
