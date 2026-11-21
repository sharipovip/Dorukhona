package com.darmon.app.core.returns

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReturnSafetyTest {
    @Test fun discountedSalesAreBlockedEvenIfOnlyOneSourceShowsDiscount() {
        assertTrue(ReturnSafety.undiscounted(0, 100, 100, listOf(0, 0)))
        assertFalse(ReturnSafety.undiscounted(1, 100, 99, listOf(0)))
        assertFalse(ReturnSafety.undiscounted(0, 100, 99, listOf(0)))
        assertFalse(ReturnSafety.undiscounted(0, 100, 100, listOf(1)))
    }

    @Test fun duplicateDrugsAndWrongPharmacyAreBlocked() {
        assertTrue(ReturnSafety.uniqueMedicines(listOf("a", "b")))
        assertFalse(ReturnSafety.uniqueMedicines(listOf("a", "a")))
        assertTrue(ReturnSafety.samePharmacy("one", "one"))
        assertFalse(ReturnSafety.samePharmacy("one", "two"))
        assertFalse(ReturnSafety.samePharmacy("", ""))
    }
}
