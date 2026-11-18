package com.darmon.app

import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.ReturnsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверки логики возвратов без базы.
 *
 * Здесь нельзя поднять Room (это androidTest), зато можно проверить
 * арифметику, на которой держится главное правило:
 * нельзя вернуть больше, чем продано.
 */
class ReturnsLogicTest {

    private fun line(sold: Long, returned: Long = 0, price: Long = 1_000) =
        ReturnsRepository.ReturnableLine(
            medicineId = "med-1",
            name = "Парасетамол",
            soldMilli = sold,
            alreadyReturnedMilli = returned,
            priceMinor = price,
        )

    @Test
    fun `полный возврат доступен когда ничего не возвращено`() {
        val l = line(sold = 5_000)
        assertEquals(5_000, l.remainingMilli)
        assertTrue(l.canReturn)
    }

    @Test
    fun `после частичного возврата остаётся меньше`() {
        val l = line(sold = 5_000, returned = 2_000)
        assertEquals(3_000, l.remainingMilli)
        assertTrue(l.canReturn)
    }

    @Test
    fun `после полного возврата вернуть нечего`() {
        val l = line(sold = 5_000, returned = 5_000)
        assertEquals(0, l.remainingMilli)
        assertFalse(l.canReturn)
    }

    @Test
    fun `защита от возврата больше проданного не уходит в минус`() {
        // такое возможно только при битых данных, но остаток не должен стать отрицательным
        val l = line(sold = 5_000, returned = 7_000)
        assertEquals(0, l.remainingMilli)
        assertFalse(l.canReturn)
    }

    @Test
    fun `сумма возврата считается по цене продажи`() {
        // цена 12.50 сомони = 1250 тийинов; 3 упаковки = 3000 тысячных
        val total = Money.lineTotal(priceMinor = 1_250, qtyMilli = 3_000)
        assertEquals(3_750, total)          // 37.50 сомони
        assertEquals("37.50", Money.format(total))
    }

    @Test
    fun `дробное количество считается верно`() {
        // 0.5 упаковки по 10.00 = 5.00
        val total = Money.lineTotal(priceMinor = 1_000, qtyMilli = 500)
        assertEquals(500, total)            // 5.00 сомони
        assertEquals("5.00", Money.format(total))
    }

    @Test
    fun `пересчёт цены и количества в обе стороны симметричен`() {
        val price = Money.fromAmountText("12,50")
        assertEquals(1_250, price)
        val qty = Money.qtyFromUnits(2.0)
        assertEquals(2_000, qty)
        assertEquals(2_500, Money.lineTotal(price, qty))
    }
}
