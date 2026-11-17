package com.darmon.app.data

import com.darmon.app.data.local.model.Money
import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyTest {

    @Test
    fun `цена из строки переводится в тийины без потерь`() {
        assertEquals(1550L, Money.fromAmountText("15.50"))
        assertEquals(1550L, Money.fromAmountText("15,50"))
        assertEquals(3200L, Money.fromAmountText("32"))
    }

    @Test
    fun `тийины возвращаются в сомони с двумя знаками`() {
        assertEquals("15.50", Money.format(1550L))
        assertEquals("0.07", Money.format(7L))
    }

    @Test
    fun `итог строки чека - цена умножить на количество`() {
        // 2 упаковки по 15.50 = 31.00
        assertEquals(3100L, Money.lineTotal(priceMinor = 1550, qtyMilli = 2000))
        // 1.5 упаковки по 20.00 = 30.00
        assertEquals(3000L, Money.lineTotal(priceMinor = 2000, qtyMilli = 1500))
        // со скидкой 5.00
        assertEquals(2600L, Money.lineTotal(priceMinor = 1550, qtyMilli = 2000, discountMinor = 500))
    }

    @Test
    fun `количество хранится в тысячных`() {
        assertEquals(2000L, Money.qtyFromUnits(2.0))
        assertEquals("2", Money.formatQty(2000L))
        assertEquals("0.5", Money.formatQty(500L))
        assertEquals("1.25", Money.formatQty(1250L))
    }

    @Test
    fun `дробные деньги не теряются`() {
        // 0.1 + 0.2 в Double дало бы 0.30000000000000004
        val a = Money.fromAmountText("0.10")
        val b = Money.fromAmountText("0.20")
        assertEquals("0.30", Money.format(a + b))
    }
}
