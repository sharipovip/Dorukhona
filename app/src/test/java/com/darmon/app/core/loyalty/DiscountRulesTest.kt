package com.darmon.app.core.loyalty

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class DiscountRulesTest {
    @Test fun fixedAndTieredUseCompletedPreviousPurchases() {
        val policy = DiscountPolicy.Tiered(listOf(DiscountTier(10, 500), DiscountTier(5, 300)))
        assertEquals(0, DiscountRules.rate(policy, 4))
        assertEquals(300, DiscountRules.rate(policy, 5))
        assertEquals(500, DiscountRules.rate(policy, 10))
        assertEquals(225, DiscountRules.rate(DiscountPolicy.Fixed(225), 0))
    }

    @Test fun distributesRoundedDiscountAndExcludesIneligible() {
        val lines = listOf(EligibleLine("b", 101), EligibleLine("a", 101), EligibleLine("c", 200, false))
        // 3% × 202 = 6.06, rounded to 6; c never receives a discount.
        assertEquals(listOf(LineDiscount("b", 3), LineDiscount("a", 3), LineDiscount("c", 0)), DiscountRules.allocate(lines, 300))
        // 50% × 2 = 1, deterministic tie by id.
        assertEquals(listOf(LineDiscount("b", 0), LineDiscount("a", 1)), DiscountRules.allocate(lines.take(2).map { it.copy(amountMinor = 1) }, 5000))
    }

    @Test fun acceptsAllAndNoneButRejectsInvalidConfiguration() {
        assertEquals(listOf(LineDiscount("x", 100)), DiscountRules.allocate(listOf(EligibleLine("x", 100)), 10000))
        assertEquals(listOf(LineDiscount("x", 0)), DiscountRules.allocate(listOf(EligibleLine("x", 100)), 0))
        mustFail { DiscountRules.rate(DiscountPolicy.Fixed(10001), 0) }
        mustFail { DiscountRules.rate(DiscountPolicy.Tiered(listOf(DiscountTier(1, 20), DiscountTier(1, 30))), 1) }
        mustFail { DiscountRules.allocate(listOf(EligibleLine("x", 1), EligibleLine("x", 1)), 300) }
        mustFail { DiscountRules.allocate(listOf(EligibleLine("x", -1)), 300) }
    }

    private fun mustFail(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
