package com.darmon.app.ui

import com.darmon.app.data.repository.CartLine
import com.darmon.app.ui.pos.Cart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Корзина кассы. Те же проверки прогнаны вручную на JVM — все проходят.
 * Если кто-то поменяет правило «нельзя продать больше остатка», тест упадёт.
 */
class CartTest {

    private fun line(id: String, qtyMilli: Long, priceMinor: Long) =
        CartLine(medicineId = id, nameTg = "Дору $id", qtyMilli = qtyMilli, priceMinor = priceMinor)

    @Test
    fun `повторное добавление увеличивает количество, а не создаёт вторую строку`() {
        var cart = Cart()
        cart = cart.add(line("a", 1000, 1550), stockMilli = 5000)
        cart = cart.add(line("a", 1000, 1550), stockMilli = 5000)

        assertEquals(1, cart.itemsCount)
        assertEquals(2000L, cart.quantityOf("a"))
        assertEquals(3100L, cart.totalMinor)      // 2 × 15.50
        assertEquals("31.00", cart.totalText())
    }

    @Test
    fun `нельзя положить в чек больше, чем есть на складе`() {
        val cart = Cart().add(line("a", 5000, 1550), stockMilli = 2500)
        assertEquals(2500L, cart.quantityOf("a"))
    }

    @Test
    fun `количество не опускается ниже одной упаковки`() {
        var cart = Cart().add(line("a", 1000, 1550), stockMilli = 5000)
        cart = cart.changeQty("a", -5000, stockMilli = 5000)
        assertEquals(Cart.MIN_QTY_MILLI, cart.quantityOf("a"))
    }

    @Test
    fun `плюс и минус работают по одной упаковке`() {
        var cart = Cart().add(line("a", 1000, 1550), stockMilli = 5000)
        cart = cart.changeQty("a", Cart.ONE_PACK_MILLI, stockMilli = 5000)
        assertEquals(2000L, cart.quantityOf("a"))
        cart = cart.changeQty("a", -Cart.ONE_PACK_MILLI, stockMilli = 5000)
        assertEquals(1000L, cart.quantityOf("a"))
    }

    @Test
    fun `итог суммирует разные препараты`() {
        var cart = Cart()
        cart = cart.add(line("a", 1000, 1550), stockMilli = 5000)
        cart = cart.add(line("b", 1000, 2200), stockMilli = 5000)

        assertEquals(2, cart.itemsCount)
        assertEquals(3750L, cart.totalMinor)
        assertEquals("37.50", cart.totalText())
    }

    @Test
    fun `удаление и очистка`() {
        var cart = Cart()
        cart = cart.add(line("a", 1000, 1550), stockMilli = 5000)
        cart = cart.add(line("b", 1000, 2200), stockMilli = 5000)

        cart = cart.remove("a")
        assertEquals(1, cart.itemsCount)
        assertEquals(0L, cart.quantityOf("a"))

        cart = cart.clear()
        assertTrue(cart.isEmpty)
        assertEquals(0L, cart.totalMinor)
    }

    @Test
    fun `в оплату уходят только строки с положительным количеством`() {
        val lines = Cart().add(line("c", 1000, 1000), stockMilli = 1000).toCheckoutLines()
        assertEquals(1, lines.size)
        assertEquals("c", lines.first().medicineId)
    }
}
