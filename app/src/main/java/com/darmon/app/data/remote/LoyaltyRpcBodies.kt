package com.darmon.app.data.remote

import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.core.loyalty.DiscountRules
import com.darmon.app.core.loyalty.LoyaltyCardCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** Данные доступны только в памяти вызывающего кода, в лог не выводятся. */
class LoyaltyRegistration(
    val customerId: String,
    val pharmacyId: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val birthYear: Int,
    val gender: String,
    val scope: String,
    val qrCode: String,
    val consent: Boolean,
) {
    override fun toString(): String = "LoyaltyRegistration([REDACTED])"
}

private fun validateUuid(value: String) {
    require(UUID.fromString(value).toString() == value) { "Invalid identifier" }
}

/**
 * Без паспортных данных и фотографии: эти поля не реализованы. Повторную
 * отправку выполнять с тем же customerId и qrCode, пока не получен ответ.
 */
internal fun loyaltyRegisterBody(value: LoyaltyRegistration): JsonObject {
    validateUuid(value.customerId)
    validateUuid(value.pharmacyId)
    require(value.firstName.trim().length in 1..100 && value.lastName.trim().length in 1..100)
    require(value.phone.trim().matches(Regex("^\\+?[0-9]{7,15}$")))
    require(value.birthYear in 1900..2200) // текущий год дополнительно проверит сервер
    require(value.gender in setOf("female", "male", "other", "unspecified"))
    require(value.scope in setOf("branch", "network") && value.consent)
    require(LoyaltyCardCode.parse(value.qrCode) != null)
    return buildJsonObject {
        put("p_id", value.customerId)
        put("p_home_pharmacy_id", value.pharmacyId)
        put("p_first_name", value.firstName.trim())
        put("p_last_name", value.lastName.trim())
        put("p_phone", value.phone.trim())
        put("p_birth_year", value.birthYear)
        put("p_gender", value.gender)
        put("p_scope", value.scope)
        put("p_qr_code", value.qrCode)
        put("p_consent", true)
    }
}

internal fun loyaltyLookupBody(pharmacyId: String, qrCode: String): JsonObject {
    validateUuid(pharmacyId)
    require(LoyaltyCardCode.parse(qrCode) != null)
    return buildJsonObject { put("p_pharmacy_id", pharmacyId); put("p_qr_code", qrCode) }
}

internal fun loyaltyPolicyBody(pharmacyId: String, scope: String, policy: DiscountPolicy, revision: Long): JsonObject {
    validateUuid(pharmacyId)
    require(scope in setOf("branch", "network") && revision >= 0)
    // Общая валидация процентов и уникальности порогов до отправки.
    DiscountRules.rate(policy, 0)
    if (policy is DiscountPolicy.Tiered) {
        require(policy.tiers.size <= 30 && policy.tiers.all { it.minimumPurchases <= 9_999_999 })
    }
    return buildJsonObject {
        put("p_pharmacy_id", pharmacyId)
        put("p_default_scope", scope)
        put("p_mode", if (policy is DiscountPolicy.Fixed) "fixed" else "tiered")
        put("p_fixed_basis_points", if (policy is DiscountPolicy.Fixed) policy.basisPoints else 0)
        put("p_expected_revision", revision)
        put("p_tiers", buildJsonArray {
            if (policy is DiscountPolicy.Tiered) policy.tiers.forEach { tier ->
                add(buildJsonObject { put("minimum_purchases", tier.minimumPurchases); put("basis_points", tier.basisPoints) })
            }
        })
    }
}

/** Вызывать только после ручной проверки личности и с сохранённым requestId/QR для повторов. */
internal fun loyaltyReissueBody(customerId: String, requestId: String, expectedVersion: Long,
    newQr: String, identityChecked: Boolean): JsonObject {
    validateUuid(customerId)
    validateUuid(requestId)
    require(expectedVersion in 1 until Long.MAX_VALUE && identityChecked)
    require(LoyaltyCardCode.parse(newQr) != null)
    return buildJsonObject {
        put("p_customer_id", customerId)
        put("p_request_id", requestId)
        put("p_expected_version", expectedVersion)
        put("p_new_qr", newQr)
        put("p_identity_checked", true)
    }
}
