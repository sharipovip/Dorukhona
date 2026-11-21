package com.darmon.app.core.loyalty

import java.math.BigInteger

/**
 * Черновой расчёт возврата по реально оплаченной цене позиции, с учётом скидки.
 * До интеграционных тестов не используется в существующем оформлении возврата.
 * Все количества — в одинаковых целых единицах (например, тысячных упаковки).
 */
object RefundMath {
    /**
     * paidMinor — итог позиции после скидок, зафиксированный при продаже.
     * Возврат определяется как разность двух округлённых накопительных долей.
     * Это позволяет нескольким частичным возвратам сойтись с полным до дирама.
     * Метод корректен, если все предыдущие возвраты этой позиции рассчитывались
     * по той же формуле. Иначе необходима история реально выплаченных сумм.
     */
    fun incrementalRefundMinor(
        soldQty: Long,
        paidMinor: Long,
        previousReturnedQty: Long,
        returnQty: Long,
    ): Long {
        require(soldQty > 0 && paidMinor >= 0 && previousReturnedQty >= 0 && returnQty > 0)
        require(previousReturnedQty <= soldQty && returnQty <= soldQty - previousReturnedQty)
        val before = proportionalRounded(paidMinor, previousReturnedQty, soldQty)
        val after = proportionalRounded(paidMinor, previousReturnedQty + returnQty, soldQty)
        return after - before
    }

    private fun proportionalRounded(amount: Long, qty: Long, totalQty: Long): Long {
        val denominator = BigInteger.valueOf(totalQty)
        return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(qty))
            .add(denominator.divide(BigInteger.valueOf(2L)))
            .divide(denominator).longValueExact()
    }
}
