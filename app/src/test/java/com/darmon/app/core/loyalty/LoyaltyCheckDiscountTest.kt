package com.darmon.app.core.loyalty

import org.junit.Assert.assertEquals
import org.junit.Test

class LoyaltyCheckDiscountTest {
    @Test fun fixedDiscountUsesMinorUnitsAndRoundsHalfUp() {
        assertEquals(50L, LoyaltyCheckDiscount.amountMinor(1_000, 500, false))
        assertEquals(1L, LoyaltyCheckDiscount.amountMinor(10, 500, false))
    }

    @Test fun manualDiscountPreventsStacking() {
        assertEquals(0L, LoyaltyCheckDiscount.amountMinor(10_000, 500, true))
    }

    @Test fun rateAndSubtotalAreBounded() {
        assertEquals(Long.MAX_VALUE / 1_000 + 1, LoyaltyCheckDiscount.amountMinor(Long.MAX_VALUE / 10, 100, false))
        try {
            LoyaltyCheckDiscount.amountMinor(10_000, 1_501, false)
            throw AssertionError("rate above director cap accepted")
        } catch (_: IllegalArgumentException) { }
    }
}
