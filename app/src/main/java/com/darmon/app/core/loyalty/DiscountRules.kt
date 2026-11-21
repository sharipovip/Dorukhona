package com.darmon.app.core.loyalty

import java.math.BigInteger

/** Скидка в базисных пунктах: 100 = 1%, 10 000 = 100%.
 * Чистая логика; к оплате, серверу и клиентским данным пока не подключена.
 */
data class DiscountTier(val minimumPurchases: Int, val basisPoints: Int)

sealed class DiscountPolicy {
    data class Fixed(val basisPoints: Int) : DiscountPolicy()
    data class Tiered(val tiers: List<DiscountTier>) : DiscountPolicy()
}

data class EligibleLine(val id: String, val amountMinor: Long, val eligible: Boolean = true)

data class LineDiscount(val id: String, val discountMinor: Long)

object DiscountRules {
    private val denominator = BigInteger.valueOf(10_000L)

    /** Считаются только завершённые предыдущие покупки; текущий чек ещё не учтён. */
    fun rate(policy: DiscountPolicy, previousPurchases: Int): Int {
        require(previousPurchases >= 0)
        return when (policy) {
            is DiscountPolicy.Fixed -> policy.basisPoints.also { validateRate(it) }
            is DiscountPolicy.Tiered -> {
                require(policy.tiers.map { it.minimumPurchases }.distinct().size == policy.tiers.size)
                policy.tiers.forEach { require(it.minimumPurchases >= 0); validateRate(it.basisPoints) }
                policy.tiers.filter { it.minimumPurchases <= previousPurchases }
                    .maxByOrNull { it.minimumPurchases }?.basisPoints ?: 0
            }
        }
    }

    /**
     * Рассчитывает общую скидку по допустимым строкам, округляя до дирамов,
     * затем распределяет её методом наибольшего остатка. Это обеспечивает сумму
     * скидок строк = скидке чека. Для частичных возвратов потребуется отдельно
     * сохранить рассчитанные суммы в чеке и определить пропорцию возврата.
     */
    fun allocate(lines: List<EligibleLine>, basisPoints: Int): List<LineDiscount> {
        validateRate(basisPoints)
        require(lines.all { it.id.isNotBlank() && it.amountMinor >= 0 })
        require(lines.map { it.id }.distinct().size == lines.size)
        val eligible = lines.filter { it.eligible && it.amountMinor > 0 }
        val subtotal = eligible.fold(BigInteger.ZERO) { acc, line -> acc + BigInteger.valueOf(line.amountMinor) }
        if (subtotal == BigInteger.ZERO || basisPoints == 0) return lines.map { LineDiscount(it.id, 0) }
        val target = subtotal.multiply(BigInteger.valueOf(basisPoints.toLong()))
            .add(denominator.divide(BigInteger.valueOf(2L))).divide(denominator)
        data class Share(val id: String, val floor: BigInteger, val remainder: BigInteger)
        val shares = eligible.map { line ->
            val parts = target.multiply(BigInteger.valueOf(line.amountMinor)).divideAndRemainder(subtotal)
            Share(line.id, parts[0], parts[1])
        }
        val used = shares.fold(BigInteger.ZERO) { acc, share -> acc + share.floor }
        val remaining = target.subtract(used).intValueExact()
        val extra = shares.sortedWith(compareByDescending<Share> { it.remainder }.thenBy { it.id })
            .take(remaining).map { it.id }.toSet()
        val byId = shares.associate { it.id to it.floor.add(if (it.id in extra) BigInteger.ONE else BigInteger.ZERO).longValueExact() }
        return lines.map { LineDiscount(it.id, byId[it.id] ?: 0L) }
    }

    private fun validateRate(basisPoints: Int) { require(basisPoints in 0..10_000) }
}
