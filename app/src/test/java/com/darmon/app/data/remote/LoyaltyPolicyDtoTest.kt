package com.darmon.app.data.remote

import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.core.loyalty.DiscountRules
import com.darmon.app.data.remote.dto.LoyaltyPolicyDto
import com.darmon.app.data.remote.dto.LoyaltyPolicyTierDto
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class LoyaltyPolicyDtoTest {
    private val row = LoyaltyPolicyDto("branch", "org", "network", "tiered", 0,
        listOf(LoyaltyPolicyTierDto(5, 300), LoyaltyPolicyTierDto(10, 500)), 2)

    @Test fun validatesBranchAndConvertsTieredPolicy() {
        val policy = row.checkedPolicy("org", "branch")
        assertEquals(0, DiscountRules.rate(policy, 4))
        assertEquals(300, DiscountRules.rate(policy, 5))
        assertEquals(500, DiscountRules.rate(policy, 10))
    }

    @Test fun rejectsOtherOrganisationAndInvalidModesOrTiers() {
        mustFail { row.checkedPolicy("other", "branch") }
        mustFail { row.checkedPolicy("org", "other") }
        mustFail { row.copy(discountMode = "unknown").checkedPolicy("org", "branch") }
        mustFail { row.copy(tiers = listOf(LoyaltyPolicyTierDto(1, 10100))).checkedPolicy("org", "branch") }
        mustFail { row.copy(revision = 0).checkedPolicy("org", "branch") }
    }

    private fun mustFail(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
