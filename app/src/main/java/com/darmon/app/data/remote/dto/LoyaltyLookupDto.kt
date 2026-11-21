package com.darmon.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Данные для ручной проверки личности, не подтверждение личности по QR. */
@Serializable
data class LoyaltyLookupDto(
    @SerialName("customer_id") val customerId: String,
    @SerialName("first_name") val firstName: String,
    @SerialName("last_name") val lastName: String,
    @SerialName("phone_last4") val phoneLast4: String,
    @SerialName("verification_required") val verificationRequired: Boolean,
) {
    override fun toString(): String = "LoyaltyLookupDto([REDACTED])"
}
