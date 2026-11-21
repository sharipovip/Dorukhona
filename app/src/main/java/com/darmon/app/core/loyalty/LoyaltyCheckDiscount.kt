package com.darmon.app.core.loyalty

import java.math.BigInteger

/** Fixed card discount on the check subtotal. Other discounts win; there is no stacking. */
object LoyaltyCheckDiscount {
    private val divisor = BigInteger.valueOf(10_000)

    fun amountMinor(subtotalMinor: Long, basisPoints: Int, hasOtherDiscount: Boolean): Long {
        require(subtotalMinor >= 0)
        require(basisPoints in 0..1_500)
        if (hasOtherDiscount || subtotalMinor == 0L || basisPoints == 0) return 0L
        val result = BigInteger.valueOf(subtotalMinor)
            .multiply(BigInteger.valueOf(basisPoints.toLong()))
            .add(BigInteger.valueOf(5_000))
            .divide(divisor)
            .longValueExact()
        return result.coerceAtMost(subtotalMinor)
    }
}
