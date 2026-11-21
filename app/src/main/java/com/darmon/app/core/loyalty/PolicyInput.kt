package com.darmon.app.core.loyalty

import java.math.BigDecimal
import java.math.RoundingMode

/** Разбор введённых директором процентов; без Double и молчаливого округления. */
object PolicyInput {
    private val percentPattern = Regex("^[0-9]{1,3}(?:[.,][0-9]{1,2})?$")

    fun percentToBasisPoints(raw: String): Int {
        val text = raw.trim()
        require(percentPattern.matches(text))
        val result = BigDecimal(text.replace(',', '.')).multiply(BigDecimal.valueOf(100)).intValueExact()
        require(result in 0..10_000)
        return result
    }

    fun formatPercent(basisPoints: Int): String {
        require(basisPoints in 0..10_000)
        return BigDecimal.valueOf(basisPoints.toLong()).divide(BigDecimal.valueOf(100))
            .setScale(2, RoundingMode.UNNECESSARY).stripTrailingZeros().toPlainString()
    }

    /** Один порог на строку: количество предыдущих покупок : процент. */
    fun parseTiers(raw: String): List<DiscountTier> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        require(lines.size <= 30)
        val tiers = lines.map { line ->
            val parts = line.split(':')
            require(parts.size == 2)
            val countText = parts[0].trim()
            require(countText.matches(Regex("^(0|[1-9][0-9]{0,6})$")))
            DiscountTier(countText.toInt(), percentToBasisPoints(parts[1]))
        }
        require(tiers.map { it.minimumPurchases }.distinct().size == tiers.size)
        return tiers.sortedBy { it.minimumPurchases }
    }

    fun formatTiers(tiers: List<DiscountTier>): String = tiers.sortedBy { it.minimumPurchases }
        .joinToString("\n") { "${it.minimumPurchases}:${formatPercent(it.basisPoints)}" }
}
