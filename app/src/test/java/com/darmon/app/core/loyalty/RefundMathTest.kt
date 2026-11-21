package com.darmon.app.core.loyalty

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class RefundMathTest {
    @Test fun fullReturnUsesPaidAmountAfterDiscount() {
        assertEquals(900L, RefundMath.incrementalRefundMinor(1000, 900, 0, 1000))
    }

    @Test fun thirdsAddUpExactlyToPaidAmount() {
        val first = RefundMath.incrementalRefundMinor(3, 100, 0, 1)
        val second = RefundMath.incrementalRefundMinor(3, 100, 1, 1)
        val third = RefundMath.incrementalRefundMinor(3, 100, 2, 1)
        assertEquals(33L, first)
        assertEquals(34L, second)
        assertEquals(33L, third)
        assertEquals(100L, first + second + third)
    }

    @Test fun integerBoundariesAndOverflowAreHandled() {
        assertEquals(Long.MAX_VALUE, RefundMath.incrementalRefundMinor(Long.MAX_VALUE, Long.MAX_VALUE, 0, Long.MAX_VALUE))
        assertEquals(0L, RefundMath.incrementalRefundMinor(2, 0, 0, 1))
    }

    @Test fun invalidAmountsAndExcessReturnsRejected() {
        mustFail { RefundMath.incrementalRefundMinor(0, 100, 0, 1) }
        mustFail { RefundMath.incrementalRefundMinor(3, -1, 0, 1) }
        mustFail { RefundMath.incrementalRefundMinor(3, 100, 2, 2) }
        mustFail { RefundMath.incrementalRefundMinor(3, 100, -1, 1) }
        mustFail { RefundMath.incrementalRefundMinor(3, 100, 0, 0) }
    }

    private fun mustFail(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
