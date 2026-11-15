package com.darmon.app.data.repository

import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.entity.MedicineEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Набор для кассы: препарат из каталога + остаток и цена из локального склада.
 *
 * Почему это два разных источника: каталог и остатки лежат в разных БД
 * (catalog.db и app.db), поэтому «join» делается в памяти по medicine_id.
 * Так каталог можно обновлять снапшотом, не рискуя чеками.
 */
data class PosItem(
    val medicine: MedicineEntity,
    val stockMilli: Long,
    val priceMinor: Long,
    val isOutOfStock: Boolean,
    val isLowStock: Boolean,
    val packaging: String?,
)

@Singleton
class CatalogRepository @Inject constructor(
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
) {

    /** Поиск на двух языках (таджикский + русский) и по штрихкоду. */
    suspend fun search(query: String, pharmacyId: String, limit: Int = 50): List<PosItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()

        val normalized = normalize(q)
        val found = catalogDao.search(normalized, limit)
        return decorate(found, pharmacyId)
    }

    suspend fun findByBarcode(barcode: String, pharmacyId: String): PosItem? {
        val medicine = catalogDao.byBarcode(barcode.trim()) ?: return null
        return decorate(listOf(medicine), pharmacyId).firstOrNull()
    }

    suspend fun byId(medicineId: String, pharmacyId: String): PosItem? {
        val medicine = catalogDao.byId(medicineId) ?: return null
        return decorate(listOf(medicine), pharmacyId).firstOrNull()
    }

    /**
     * Аналоги, которые ПРЯМО СЕЙЧАС есть на складе (остаток > 0).
     * Именно этот список показывается кассиру, когда нужного препарата нет —
     * чтобы не потерять продажу.
     */
    suspend fun analogsInStock(
        medicine: MedicineEntity,
        pharmacyId: String,
        limit: Int = 20,
    ): List<PosItem> {
        val groupId = medicine.analogGroupId ?: return emptyList()
        val candidates = catalogDao.analogsByGroup(
            groupId = groupId,
            excludeId = medicine.id,
            ingredient = medicine.activeIngredientTg ?: medicine.activeIngredientRu,
            dosage = medicine.dosage,
            limit = limit * 3,
        )
        val stocks = inventoryDao.getMany(pharmacyId, candidates.map { it.id })
            .associateBy { it.medicineId }

        return candidates
            .mapNotNull { candidate ->
                val stock = stocks[candidate.id] ?: return@mapNotNull null
                if (stock.availableMilli <= 0) return@mapNotNull null      // показываем только то, что есть
                PosItem(
                    medicine = candidate,
                    stockMilli = stock.availableMilli,
                    priceMinor = stock.retailPriceMinor,
                    isOutOfStock = false,
                    isLowStock = stock.isLowStock,
                    packaging = candidate.dosageFormTg,
                )
            }
            .sortedWith(compareBy({ it.medicine.dosage != medicine.dosage }, { it.priceMinor }))
            .take(limit)
    }

    /** То же, но когда на руках только id (например, из корзины или после сканера). */
    suspend fun analogsInStock(
        medicineId: String,
        pharmacyId: String,
        limit: Int = 20,
    ): List<PosItem> {
        val medicine = catalogDao.byId(medicineId) ?: return emptyList()
        return analogsInStock(medicine, pharmacyId, limit)
    }

    suspend fun catalogSize(): Int = catalogDao.count()

    // ---------------------------------------------------------------- helpers
    private suspend fun decorate(medicines: List<MedicineEntity>, pharmacyId: String): List<PosItem> {
        if (medicines.isEmpty()) return emptyList()
        val stocks = inventoryDao.getMany(pharmacyId, medicines.map { it.id }).associateBy { it.medicineId }
        return medicines.map { medicine ->
            val stock = stocks[medicine.id]
            PosItem(
                medicine = medicine,
                stockMilli = stock?.availableMilli ?: 0,
                priceMinor = stock?.retailPriceMinor ?: 0,
                isOutOfStock = stock == null || stock.availableMilli <= 0,
                isLowStock = stock?.isLowStock ?: false,
                packaging = medicine.dosageFormTg,
            )
        }
    }

    /** Та же нормализация, что и при сборке каталога: нижний регистр, ё→е, ё/ӣ/ӯ/қ/ҳ/ҷ→е/и/у/к/х/ч. */
    internal fun normalize(text: String): String =
        text.lowercase()
            .replace('ё', 'е')
            .replace('ӣ', 'и')
            .replace('ӯ', 'у')
            .replace('қ', 'к')
            .replace('ҳ', 'х')
            .replace('ҷ', 'ч')
            .replace('ғ', 'г')
            .replace(Regex("\\s+"), " ")
            .trim()
}
