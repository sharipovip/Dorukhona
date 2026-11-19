package com.darmon.app.data.repository

import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.entity.MedicineEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Набор для кассы и склада: препарат из каталога + остаток, цена и сроки из локального склада.
 */
data class PosItem(
    val medicine: MedicineEntity,
    val stockMilli: Long,
    val priceMinor: Long,
    val purchasePriceMinor: Long = 0,
    val minThresholdMilli: Long = 0,
    val nearestExpiry: Long? = null,
    val isOutOfStock: Boolean,
    val isLowStock: Boolean,
    val packaging: String?,
)

@Singleton
class CatalogRepository @Inject constructor(
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
) {

    /** Витрина каталога для кассы, когда строка поиска пуста. */
    suspend fun browse(pharmacyId: String, limit: Int = 60): List<PosItem> {
        val all = catalogDao.browseAll(limit)
        return decorate(all, pharmacyId)
    }

    /** Поиск на двух языках (таджикский + русский) и по штрихкоду. */
    suspend fun search(query: String, pharmacyId: String, limit: Int = 50): List<PosItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()

        val normalized = normalize(q)
        val found = catalogDao.search(normalized, limit)
        return decorate(found, pharmacyId)
    }

    /**
     * Локальная подсказка для запроса с опечаткой. Используется только тогда,
     * когда обычный поиск ничего не нашёл, поэтому каталог сканируется редко.
     */
    suspend fun closestMatch(query: String, pharmacyId: String): PosItem? {
        val q = normalize(query).filter { it.isLetterOrDigit() }
        if (q.length < 3) return null
        val threshold = (q.length / 3).coerceAtLeast(1).coerceAtMost(4)

        val best = catalogDao.fuzzyCandidates(limit = 5000)
            .asSequence()
            .mapNotNull { medicine ->
                val variants = sequenceOf(
                    medicine.nameTg,
                    medicine.nameRu.orEmpty(),
                    medicine.activeIngredientTg.orEmpty(),
                    medicine.activeIngredientRu.orEmpty(),
                    medicine.searchName,
                ).flatMap { text ->
                    normalize(text).split(Regex("[^\\p{L}\\p{N}]+")).asSequence()
                }.filter { it.length >= 3 }.distinct()
                val distance = variants.map { levenshteinWithin(q, it, threshold) }
                    .filter { it <= threshold }
                    .minOrNull() ?: return@mapNotNull null
                Triple(medicine, distance, variants.minOfOrNull { kotlin.math.abs(it.length - q.length) } ?: Int.MAX_VALUE)
            }
            .minWithOrNull(compareBy<Triple<com.darmon.app.data.local.entity.MedicineEntity, Int, Int>>({ it.second }, { it.third }))
            ?.first ?: return null

        return decorate(listOf(best), pharmacyId).firstOrNull()
    }

    private fun levenshteinWithin(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            var rowMin = current[0]
            for (j in b.indices) {
                current[j + 1] = minOf(
                    previous[j + 1] + 1,
                    current[j] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1,
                )
                rowMin = minOf(rowMin, current[j + 1])
            }
            if (rowMin > limit) return limit + 1
            previous = current
        }
        return previous[b.length]
    }

    /**
     * Препараты одной категории для раздела «бе ретсепт».
     * categoryKey = null → все категории; otcOnly = true → только без рецепта.
     */
    suspend fun byCategory(
        categoryKey: String?,
        pharmacyId: String,
        otcOnly: Boolean = true,
        limit: Int = 120,
    ): List<PosItem> {
        val found = catalogDao.byCategory(
            category = categoryKey.orEmpty(),
            otcOnly = if (otcOnly) 1 else 0,
            limit = limit,
        )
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
     * Сортировка: то же действующее вещество -> та же дозировка -> дешевле.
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
                if (stock.availableMilli <= 0) return@mapNotNull null
                PosItem(
                    medicine = candidate,
                    stockMilli = stock.availableMilli,
                    priceMinor = stock.retailPriceMinor,
                    purchasePriceMinor = stock.purchasePriceMinor,
                    minThresholdMilli = stock.minThresholdMilli,
                    nearestExpiry = stock.nearestExpiry,
                    isOutOfStock = false,
                    isLowStock = stock.isLowStock,
                    packaging = candidate.dosageFormTg,
                )
            }
            .sortedWith(compareBy({ it.medicine.dosage != medicine.dosage }, { it.priceMinor }))
            .take(limit)
    }

    suspend fun analogsInStock(
        medicineId: String,
        pharmacyId: String,
        limit: Int = 20,
    ): List<PosItem> {
        val medicine = catalogDao.byId(medicineId) ?: return emptyList()
        return analogsInStock(medicine, pharmacyId, limit)
    }

    suspend fun catalogSize(): Int = catalogDao.count()

    private suspend fun decorate(medicines: List<MedicineEntity>, pharmacyId: String): List<PosItem> {
        if (medicines.isEmpty()) return emptyList()
        val stocks = inventoryDao.getMany(pharmacyId, medicines.map { it.id }).associateBy { it.medicineId }
        return medicines.map { medicine ->
            val stock = stocks[medicine.id]
            PosItem(
                medicine = medicine,
                stockMilli = stock?.availableMilli ?: 0,
                priceMinor = stock?.retailPriceMinor ?: 0,
                purchasePriceMinor = stock?.purchasePriceMinor ?: 0,
                minThresholdMilli = stock?.minThresholdMilli ?: 0,
                nearestExpiry = stock?.nearestExpiry,
                isOutOfStock = stock == null || stock.availableMilli <= 0,
                isLowStock = stock?.isLowStock ?: false,
                packaging = medicine.dosageFormTg,
            )
        }
    }

    internal fun normalize(text: String): String =
        text.lowercase()
            .replace('ё', 'е')
            .replace('ӣ', 'и')
            .replace('ӯ', 'у')
            .replace('қ', 'к')
            .replace('ҳ', 'х')
            .replace('ҷ', 'ч')
            .replace('ғ', 'г')
            .replace('ы', 'и')
            .replace("ь", "")
            .replace("ъ", "")
            // таджикское «тс»/«си» против русского «ц» (гентамитсин=гентамицин)
            .replace("тс", "ц")
            .replace("си", "ци")
            .replace(Regex("\\s+"), " ")
            .trim()
}
