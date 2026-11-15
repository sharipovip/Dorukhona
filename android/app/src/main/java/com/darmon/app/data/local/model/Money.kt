package com.darmon.app.data.local.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Деньги и количества в локальной БД хранятся ЦЕЛЫМИ числами:
 *   деньги  — в тийинах (1 сомони = 100 тийинов), Long
 *   остатки — в тысячных долях упаковки, Long
 *
 * Почему не Double: 0.1 + 0.2 != 0.3. В кассе это расхождение в чеке
 * и претензия покупателя. На сервере колонки numeric(14,2)/(14,3),
 * на устройстве — Long, конвертация только на границах.
 */
object Money {

    private val HUNDRED = BigDecimal(100)
    private val THOUSAND = BigDecimal(1000)

    /** 15.50 -> 1550L */
    fun fromAmount(amount: BigDecimal): Long =
        amount.setScale(2, RoundingMode.HALF_UP).multiply(HUNDRED).toLong()

    fun fromAmount(amount: Double): Long = fromAmount(BigDecimal.valueOf(amount))

    fun fromAmountText(text: String): Long = fromAmount(BigDecimal(text.trim().replace(',', '.')))

    /** 1550L -> BigDecimal("15.50") */
    fun toAmount(minor: Long): BigDecimal =
        BigDecimal(minor).divide(HUNDRED).setScale(2, RoundingMode.HALF_UP)

    fun format(minor: Long): String =
        toAmount(minor).setScale(2, RoundingMode.HALF_UP).toPlainString()

    /** 2 упаковки -> 2000L (тысячные) */
    fun qtyFromUnits(units: BigDecimal): Long =
        units.setScale(3, RoundingMode.HALF_UP).multiply(THOUSAND).toLong()

    fun qtyFromUnits(units: Double): Long = qtyFromUnits(BigDecimal.valueOf(units))

    fun qtyToUnits(milli: Long): BigDecimal =
        BigDecimal(milli).divide(THOUSAND).setScale(3, RoundingMode.HALF_UP)

    fun formatQty(milli: Long): String {
        val units = qtyToUnits(milli)
        return units.stripTrailingZeros().toPlainString()
    }

    /** Итог по строке чека: цена × количество − скидка */
    fun lineTotal(priceMinor: Long, qtyMilli: Long, discountMinor: Long = 0): Long =
        BigDecimal(priceMinor)
            .multiply(BigDecimal(qtyMilli))
            .divide(THOUSAND)
            .setScale(0, RoundingMode.HALF_UP)
            .toLong() - discountMinor
}
