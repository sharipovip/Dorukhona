package com.darmon.app.data.remote.dto

import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.core.loyalty.DiscountRules
import com.darmon.app.core.loyalty.DiscountTier
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoyaltyPolicyTierDto(
    @SerialName("minimum_purchases") val minimumPurchases: Int,
    @SerialName("basis_points") val basisPoints: Int,
)

@Serializable
data class LoyaltyPolicyDto(
    @SerialName("pharmacy_id") val pharmacyId: String,
    @SerialName("org_id") val orgId: String,
    @SerialName("default_scope") val defaultScope: String,
    @SerialName("discount_mode") val discountMode: String,
    @SerialName("fixed_basis_points") val fixedBasisPoints: Int,
    val tiers: List<LoyaltyPolicyTierDto>,
    val revision: Long,
) {
    /** Отвергаем чужую или повреждённую настройку, не превращаем её в скидку 0. */
    fun checkedPolicy(expectedOrg: String, expectedPharmacy: String): DiscountPolicy {
        require(orgId == expectedOrg && pharmacyId == expectedPharmacy)
        require(defaultScope in setOf("branch", "network") && revision > 0 && tiers.size <= 30)
        val policy = when (discountMode) {
            "fixed" -> { require(tiers.isEmpty()); DiscountPolicy.Fixed(fixedBasisPoints) }
            "tiered" -> {
                require(fixedBasisPoints == 0 && tiers.all { it.minimumPurchases <= 9_999_999 })
                DiscountPolicy.Tiered(tiers.map { DiscountTier(it.minimumPurchases, it.basisPoints) })
            }
            else -> throw IllegalArgumentException("Unknown loyalty policy")
        }
        DiscountRules.rate(policy, 0)
        return policy
    }
}
