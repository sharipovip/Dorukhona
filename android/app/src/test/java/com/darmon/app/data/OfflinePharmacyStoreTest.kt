package com.darmon.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflinePharmacyStoreTest {
    @Test
    fun cartTotalAddsEachProductPriceTimesQuantity() {
        val medicines = listOf(
            Medicine(id = "a", name = "Medicine A", category = "Test", price = 8, stock = 10),
            Medicine(id = "b", name = "Medicine B", category = "Test", price = 15, stock = 10),
        )

        assertEquals(46L, cartTotal(mapOf("a" to 2, "b" to 2), medicines))
    }

    @Test
    fun emptyCartHasZeroTotal() {
        assertEquals(0L, cartTotal(emptyMap(), emptyList()))
    }
}
