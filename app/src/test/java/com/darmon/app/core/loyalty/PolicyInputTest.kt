package com.darmon.app.core.loyalty

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class PolicyInputTest {
    @Test fun exactPercentageInputAndFormatting() {
        assertEquals(325, PolicyInput.percentToBasisPoints("3,25"))
        assertEquals(10000, PolicyInput.percentToBasisPoints("100"))
        assertEquals("3.25", PolicyInput.formatPercent(325))
    }
    @Test fun tiersSortedAndRoundTrip() {
        val tiers = PolicyInput.parseTiers("10:5\n5:3,25")
        assertEquals(listOf(DiscountTier(5, 325), DiscountTier(10, 500)), tiers)
        assertEquals("5:3.25\n10:5", PolicyInput.formatTiers(tiers))
    }
    @Test fun rejectsMalformedOutOfRangeAndDuplicateValues() {
        listOf("-1", "100.01", "1.005", "NaN", "1e2", "").forEach { value ->
            mustFail { PolicyInput.percentToBasisPoints(value) }
        }
        mustFail { PolicyInput.parseTiers("5:3\n5:4") }
        mustFail { PolicyInput.parseTiers("abc:3") }
        mustFail { PolicyInput.parseTiers("1:2:3") }
    }
    private fun mustFail(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
