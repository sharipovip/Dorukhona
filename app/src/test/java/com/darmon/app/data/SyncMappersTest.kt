package com.darmon.app.data

import com.darmon.app.data.remote.dto.InventoryBatchRowDto
import com.darmon.app.data.remote.dto.InventoryRowDto
import com.darmon.app.data.remote.dto.MedicineRowDto
import com.darmon.app.data.sync.SyncMappers
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncMappersTest {

    @Test
    fun `количество и цена читаются и числом и строкой`() {
        // PostgREST присылает numeric по-разному: то числом (15.5), то строкой ("15.50").
        // Значение обязано быть ОДНИМ И ТЕМ ЖЕ, поэтому сравниваем числа, а не текст:
        // "15.5" и "15.50" — это одно и то же количество денег.
        fun check(expected: String, actual: BigDecimal) =
            assertEquals("ожидалось $expected, получено ${actual.toPlainString()}", 0, BigDecimal(expected).compareTo(actual))

        check("15.50", SyncMappers.decimalOrZero(JsonPrimitive(15.5)))     // число
        check("15.50", SyncMappers.decimalOrZero(JsonPrimitive("15.50")))  // строка
        check("15.50", SyncMappers.decimalOrZero(JsonPrimitive("15,50")))  // запятая из Excel
        check("100", SyncMappers.decimalOrZero(JsonPrimitive(100)))        // целое
        check("100", SyncMappers.decimalOrZero(JsonPrimitive("100")))
        check("0", SyncMappers.decimalOrZero(null))                        // пусто
        check("0", SyncMappers.decimalOrZero(JsonPrimitive("не число")))    // мусор
    }

    @Test
    fun `id препарата совпадает с SQL и pipeline`() {
        // это значение уже проверено на реальной базе Supabase
        val expected = "9e306a76-42a9-adfa-f593-1aa0e6c24a7a"
        val external = SyncMappers.externalKeyFromRegistry("TJ-0001-2024")
        assertEquals(expected, SyncMappers.catalogId("med:", external))
    }

    @Test
    fun `строка остатка превращается в запись склада`() {
        val row = InventoryRowDto(
            id = "0b000000-0000-0000-0000-000000000001",
            medicineId = "9e306a76-42a9-adfa-f593-1aa0e6c24a7a",
            quantity = JsonPrimitive(100),
            retailPrice = JsonPrimitive(15.0),
            minThreshold = JsonPrimitive(20),
            serverUpdatedAt = "2026-11-14T06:00:00+00:00",
        )
        val entity = SyncMappers.toInventoryEntity(row, "pharm-1", updatedAtFallback = 0L)

        assertNotNull(entity)
        entity!!
        assertEquals(100_000L, entity.quantityMilli)      // 100 упаковок в тысячных
        assertEquals(1500L, entity.retailPriceMinor)      // 15.00 сомони в тийинах
        assertEquals(20_000L, entity.minThresholdMilli)
        assertEquals("pharm-1", entity.pharmacyId)
        assertEquals(false, entity.isLowStock)            // 100 > 20
    }

    @Test
    fun `pull preserves expiry batch and custom medicine fields`() {
        val inventory = SyncMappers.toInventoryEntity(
            InventoryRowDto(
                id = "inv-1",
                medicineId = "med-1",
                quantity = JsonPrimitive("7"),
                retailPrice = JsonPrimitive("5.50"),
                purchasePrice = JsonPrimitive("3.25"),
                minThreshold = JsonPrimitive("2"),
                nearestExpiry = "2031-04-05",
            ),
            pharmacyId = "pharm-1",
            updatedAtFallback = 0L,
        )
        assertEquals(7_000L, inventory?.quantityMilli)
        assertEquals(550L, inventory?.retailPriceMinor)
        assertEquals(3_250L, inventory?.purchasePriceMinor)
        assertEquals(2_000L, inventory?.minThresholdMilli)
        assertNotNull(inventory?.nearestExpiry)

        val batch = SyncMappers.toInventoryBatchEntity(
            InventoryBatchRowDto(
                id = "batch-1",
                medicineId = "med-1",
                batchNumber = "B-1",
                expiryDate = "2031-04-05",
                quantity = JsonPrimitive(7),
                purchasePrice = JsonPrimitive(3.25),
                retailPrice = JsonPrimitive(5.50),
            ),
            pharmacyId = "pharm-1",
            updatedAtFallback = 0L,
        )
        assertEquals("batch-1", batch?.id)
        assertEquals(7_000L, batch?.quantityMilli)
        assertEquals(3_250L, batch?.purchasePriceMinor)
        assertEquals(550L, batch?.retailPriceMinor)
        assertNotNull(batch?.expiryDate)

        val medicine = SyncMappers.toMedicineEntity(
            MedicineRowDto(
                id = "med-1",
                externalKey = "custom-med-1",
                nameTg = "Доруи санҷишӣ",
                nameRu = "Тестовое лекарство",
                categoryKey = "other",
                isOtc = true,
                doseMg = JsonPrimitive("250"),
            ),
        )
        assertEquals("custom-med-1", medicine?.externalKey)
        assertEquals("Тестовое лекарство", medicine?.nameRu)
        assertEquals(250.0, medicine?.doseMg ?: 0.0, 0.0)
    }

    @Test
    fun `препарат определяется по номеру регистрации, если сервер не дал medicine_id`() {
        val row = InventoryRowDto(
            medicineKey = "TJ-0001-2024",
            quantity = JsonPrimitive(3),
            retailPrice = JsonPrimitive(15),
        )
        val entity = SyncMappers.toInventoryEntity(row, "pharm-1", 0L)
        assertEquals("9e306a76-42a9-adfa-f593-1aa0e6c24a7a", entity?.medicineId)
        // порог не задан (0) — значит «мало» не считаем: 3 упаковки > порога
        assertEquals(false, entity!!.isLowStock)
        assertEquals(false, entity.isOutOfStock)
    }

    @Test
    fun `строку без препарата пропускаем, не роняя всю синхронизацию`() {
        val row = InventoryRowDto(quantity = JsonPrimitive(5))
        assertNull(SyncMappers.toInventoryEntity(row, "pharm-1", 0L))
    }

    @Test
    fun `задержка повторов растёт но не больше часа`() {
        assertEquals(60_000L, SyncMappers.backoffMillis(1))
        assertEquals(120_000L, SyncMappers.backoffMillis(2))
        assertEquals(3_600_000L, SyncMappers.backoffMillis(10))
        assertEquals(3_600_000L, SyncMappers.backoffMillis(50))
        assertEquals(30_000L, SyncMappers.backoffMillis(0))
    }

    @Test
    fun `время сервера разбирается в любом формате ISO`() {
        assertNotNull(SyncMappers.parseIsoMillis("2026-11-14T06:00:00+00:00"))
        assertNotNull(SyncMappers.parseIsoMillis("2026-11-14T06:00:00Z"))
        assertNull(SyncMappers.parseIsoMillis("вчера"))
        assertNull(SyncMappers.parseIsoMillis(null))
    }
}
