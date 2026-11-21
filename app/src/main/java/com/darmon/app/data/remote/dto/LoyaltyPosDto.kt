package com.darmon.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoyaltyCheckoutQuoteDto(
    @SerialName("customer_id") val customerId: String,
    @SerialName("first_name") val firstName: String,
    @SerialName("last_name") val lastName: String,
    @SerialName("phone_last4") val phoneLast4: String,
    @SerialName("card_scope") val cardScope: String,
    @SerialName("discount_basis_points") val discountBasisPoints: Int,
    @SerialName("policy_revision") val policyRevision: Long,
)

@Serializable
data class LoyaltyMonthlySummaryDto(
    @SerialName("month_start") val monthStart: String,
    @SerialName("purchase_count") val purchaseCount: Long,
    @SerialName("purchase_amount_minor") val purchaseAmountMinor: Long,
)
