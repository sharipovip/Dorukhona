package com.darmon.app.ui.pos

import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.CartLine
import com.darmon.app.R
import com.darmon.app.core.AppStrings

/**
 * Корзина кассы. Чистая логика без Android — её проверяют JVM-тесты.
 *
 * Правила:
 *  * один препарат = одна строка (повторное добавление увеличивает количество);
 *  * количество не может быть меньше 1 (чтобы убрать — есть «Нест кардан»);
 *  * количество не может быть больше остатка (кассир не продаст то, чего нет).
 */
data class Cart(val lines: List<CartLine> = emptyList()) {

    val totalMinor: Long get() = lines.fold(0L) { acc, line -> acc + line.totalMinor }
    val itemsCount: Int get() = lines.size
    val isEmpty: Boolean get() = lines.isEmpty()

    fun quantityOf(medicineId: String): Long =
        lines.firstOrNull { it.medicineId == medicineId }?.qtyMilli ?: 0

    fun add(line: CartLine, stockMilli: Long): Cart {
        require(line.qtyMilli > 0) { AppStrings.get(R.string.pos_error_qty_positive) }

        val existing = lines.firstOrNull { it.medicineId == line.medicineId }
        return if (existing == null) {
            copy(lines = lines + line.copy(qtyMilli = minOf(line.qtyMilli, stockMilli)))
        } else {
            val newQty = minOf(existing.qtyMilli + line.qtyMilli, stockMilli)
            copy(lines = lines.map { if (it.medicineId == line.medicineId) it.copy(qtyMilli = newQty) else it })
        }
    }

    /** +1 упаковка / −1 упаковка. */
    fun changeQty(medicineId: String, deltaMilli: Long, stockMilli: Long): Cart {
        val updated = lines.map { line ->
            if (line.medicineId != medicineId) line
            else {
                val qty = (line.qtyMilli + deltaMilli).coerceIn(MIN_QTY_MILLI, maxOf(stockMilli, MIN_QTY_MILLI))
                line.copy(qtyMilli = qty)
            }
        }
        return copy(lines = updated)
    }

    fun remove(medicineId: String): Cart = copy(lines = lines.filterNot { it.medicineId == medicineId })

    fun clear(): Cart = Cart()

    /** Строки в том виде, в котором их ждёт репозиторий продаж. */
    fun toCheckoutLines(): List<CartLine> = lines.filter { it.qtyMilli > 0 }

    fun totalText(): String = Money.format(totalMinor)

    companion object {
        const val ONE_PACK_MILLI = 1_000L
        const val MIN_QTY_MILLI = 1_000L
    }
}
