package com.darmon.app.data

import com.darmon.app.core.AppLocale
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.core.primaryName
import com.darmon.app.core.secondaryName
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.repository.WarehouseItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionAndWarehouseTest {

    @Test
    fun `ролевая модель разделяет права кассира заведующего и директора`() {
        // Продавать могут все активные роли
        assertTrue(PermissionMatrix.canSell("cashier"))
        assertTrue(PermissionMatrix.canSell("pharmacist"))
        assertTrue(PermissionMatrix.canSell("manager"))
        assertTrue(PermissionMatrix.canSell("director"))

        // Менять склад могут только заведующий и директор
        assertFalse(PermissionMatrix.canManageInventory("cashier"))
        assertFalse(PermissionMatrix.canManageInventory("pharmacist"))
        assertTrue(PermissionMatrix.canManageInventory("manager"))
        assertTrue(PermissionMatrix.canManageInventory("director"))

        // Финансовая аналитика сети и сотрудники — только директор
        assertFalse(PermissionMatrix.canViewDirectorDashboard("manager"))
        assertFalse(PermissionMatrix.canViewDirectorDashboard("cashier"))
        assertTrue(PermissionMatrix.canViewDirectorDashboard("director"))
        assertTrue(PermissionMatrix.canManageStaffAndBranches("director"))
    }

    @Test
    fun `автосписок закупок считает рекомендуемый дозаказ при дефиците`() {
        val med = MedicineEntity(
            id = "m1",
            nameTg = "Парасетамол 500 мг",
            nameRu = "Парацетамол 500 мг",
        )
        val deficitInv = InventoryEntity(
            id = "inv1",
            pharmacyId = "p1",
            medicineId = "m1",
            quantityMilli = 4_000L,       // осталось 4 упаковки
            minThresholdMilli = 10_000L,  // порог 10 упаковок
        )
        val item = WarehouseItem(med, deficitInv)
        assertTrue(item.isLowStock)
        // Цель 3 * 10 = 30 уп. -> дозаказать 26 уп. (26_000)
        assertEquals(26_000L, item.suggestedOrderMilli)

        // При достаточном остатке (50 уп.) заказ = 0
        val plenty = WarehouseItem(med, deficitInv.copy(quantityMilli = 50_000L))
        assertEquals(0L, plenty.suggestedOrderMilli)
    }

    @Test
    fun `двуязычное отображение выбирает язык интерфейса`() {
        val med = MedicineEntity(
            id = "m2",
            nameTg = "Кислотаи аскорбинӣ 100 мг",
            nameRu = "Аскорбиновая кислота 100 мг",
        )
        assertEquals("Кислотаи аскорбинӣ 100 мг", med.primaryName(AppLocale.TAJIK))
        assertEquals("Аскорбиновая кислота 100 мг", med.secondaryName(AppLocale.TAJIK))

        assertEquals("Аскорбиновая кислота 100 мг", med.primaryName(AppLocale.RUSSIAN))
        assertEquals("Кислотаи аскорбинӣ 100 мг", med.secondaryName(AppLocale.RUSSIAN))
    }
}
