package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.LowStockAlertEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.sync.SyncMappers
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.data.sync.SyncSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

data class WarehouseItem(
    val medicine: MedicineEntity,
    val inventory: InventoryEntity?,
    /** Суммарное количество, проданное за последние 60 дней (милли) — спрос для рекомендаций. */
    val demand60dMilli: Long = 0,
) {
    val availableMilli: Long get() = inventory?.availableMilli ?: 0L
    val minThresholdMilli: Long get() = inventory?.minThresholdMilli ?: 10_000L
    val purchasePriceMinor: Long get() = inventory?.purchasePriceMinor ?: 0L
    val retailPriceMinor: Long get() = inventory?.retailPriceMinor ?: 0L
    val nearestExpiry: Long? get() = inventory?.nearestExpiry
    val isOutOfStock: Boolean get() = availableMilli <= 0L
    val isLowStock: Boolean get() = !isOutOfStock && availableMilli <= minThresholdMilli

    fun daysToExpiry(nowMillis: Long = System.currentTimeMillis()): Int? {
        val exp = nearestExpiry ?: return null
        return ((exp - nowMillis) / 86_400_000L).toInt()
    }

    /**
     * Рекомендуемое количество для автосписка закупок.
     *
     * Спрос за 60 дней делим пополам (месяц) и стараемся держать на полке
     * хотя бы месячный спрос; всегда не ниже 3× мин. порога и 20 упаковок.
     */
    val suggestedOrderMilli: Long
        get() {
            val monthlyDemand = demand60dMilli / 2
            val enoughForMonth = availableMilli >= monthlyDemand
            if (availableMilli > minThresholdMilli && enoughForMonth) return 0L
            val target = maxOf(minThresholdMilli * 3, monthlyDemand, 20_000L)
            return (target - availableMilli).coerceAtLeast(10_000L)
        }
}

@Singleton
class InventoryRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
    private val syncQueueDao: SyncQueueDao,
    private val syncScheduler: SyncScheduler,
    private val syncSettings: SyncSettings,
    private val salesDao: SalesDao,
) {

    fun observeWarehouse(pharmacyId: String): Flow<List<WarehouseItem>> =
        combine(
            inventoryDao.observeInventory(pharmacyId),
            flow {
                // Спрос за 60 дней считаем на подписку (данные мелкие, офлайн).
                val from = System.currentTimeMillis() - 60L * 86_400_000L
                val sales = runCatching { salesDao.salesForPharmacySince(pharmacyId, from) }
                    .getOrDefault(emptyList())
                val demand: Map<String, Long> = if (sales.isEmpty()) {
                    emptyMap()
                } else {
                    val ids = sales.map { it.id }
                    val items = runCatching { salesDao.itemsForSales(ids) }.getOrDefault(emptyList())
                    items.groupBy { it.medicineId }
                        .mapValues { (_, rows) -> rows.sumOf { it.quantityMilli } }
                }
                emit(demand)
            },
        ) { invRows, demand ->
            // Раньше здесь стоял browseAll(limit = 500). В справочнике 1201
            // препарат, поэтому склад показывал только первую половину по
            // алфавиту: добавленный товар (например «Парацетамол» — 507-й)
            // исчезал из списка сразу после приёмки, хотя лежал на складе.
            val catalog = catalogDao.browseAll(limit = WAREHOUSE_CATALOG_LIMIT)
            val byMedId = invRows.associateBy { it.medicineId }

            // Всё, что реально есть на складе, показываем всегда — даже если
            // каталог когда-нибудь перерастёт лимит страницы.
            val catalogIds = catalog.mapTo(HashSet(catalog.size)) { it.id }
            val missingIds = byMedId.keys.filter { it !in catalogIds }
            val inStockOnly = missingIds
                .chunked(500)                      // лимит параметров SQLite — 999
                .flatMap { chunk -> catalogDao.byIds(chunk) }
                .filter { !it.deleted }
                .sortedBy { it.nameTg.lowercase() }

            (catalog + inStockOnly).map { med ->
                WarehouseItem(
                    medicine = med,
                    inventory = byMedId[med.id],
                    demand60dMilli = demand[med.id] ?: 0L,
                )
            }
        }

    /** Приёмка товара (Приход партии на склад). */
    suspend fun receiveStock(
        pharmacyId: String,
        medicineId: String,
        quantityMilli: Long,
        purchasePriceMinor: Long,
        retailPriceMinor: Long,
        minThresholdMilli: Long,
        batchNumber: String,
        expiryDaysFromNow: Int,
    ) {
        require(quantityMilli > 0) { AppStrings.get(R.string.inventory_error_qty_positive) }
        // Данные препарата уходят вместе с приходом: если на сервере его ещё нет
        // (каталог не опубликован), RPC создаст запись из этих полей, а не отклонит
        // операцию. Без этого приёмка ломала всю синхронизацию.
        val medicine = catalogDao.byId(medicineId)
        val now = System.currentTimeMillis()
        val expiryMillis = now + expiryDaysFromNow.coerceAtLeast(1) * 86_400_000L
        val effectiveBatchNumber = batchNumber.trim().ifBlank { "B-${now % 10000}" }
        val expiryDateUtc = Instant.ofEpochMilli(expiryMillis)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
            .toString()

        appDatabase.withTransaction {
            val current = inventoryDao.get(pharmacyId, medicineId)
            val newQty = (current?.quantityMilli ?: 0L) + quantityMilli
            val nearestExp = listOfNotNull(current?.nearestExpiry?.takeIf { (current.quantityMilli) > 0 }, expiryMillis).minOrNull()

            val updated = InventoryEntity(
                id = current?.id ?: UUID.nameUUIDFromBytes("inv:$pharmacyId:$medicineId".toByteArray()).toString(),
                pharmacyId = pharmacyId,
                medicineId = medicineId,
                quantityMilli = newQty,
                reservedMilli = current?.reservedMilli ?: 0L,
                minThresholdMilli = if (minThresholdMilli > 0) minThresholdMilli else (current?.minThresholdMilli ?: 10_000L),
                purchasePriceMinor = if (purchasePriceMinor > 0) purchasePriceMinor else (current?.purchasePriceMinor ?: 0L),
                retailPriceMinor = if (retailPriceMinor > 0) retailPriceMinor else (current?.retailPriceMinor ?: 0L),
                nearestExpiry = nearestExp,
                isActive = true,
                version = (current?.version ?: 0L) + 1L,
                updatedAt = now,
            )
            inventoryDao.upsert(updated)
            val batchId = UUID.randomUUID().toString()
            inventoryDao.upsertBatches(
                listOf(
                    InventoryBatchEntity(
                        id = batchId,
                        pharmacyId = pharmacyId,
                        medicineId = medicineId,
                        batchNumber = effectiveBatchNumber,
                        expiryDate = expiryMillis,
                        quantityMilli = quantityMilli,
                        purchasePriceMinor = updated.purchasePriceMinor,
                        retailPriceMinor = updated.retailPriceMinor,
                    )
                )
            )
            if (newQty > updated.minThresholdMilli) {
                inventoryDao.resolveAlertsForMedicine(pharmacyId, medicineId)
            }

            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "stock_receipt",
                    payloadJson = buildJsonObject {
                        put("pharmacy_id", pharmacyId)
                        put("medicine_id", medicineId)
                        put("quantity_delta", Money.formatQty(quantityMilli))
                        put("purchase_price", Money.format(updated.purchasePriceMinor))
                        put("retail_price", Money.format(updated.retailPriceMinor))
                        put("min_threshold", Money.formatQty(updated.minThresholdMilli))
                        put("batch_id", batchId)
                        put("batch_number", effectiveBatchNumber)
                        put("expiry_date", expiryDateUtc)
                        putMedicineDetails(medicine)
                    }.toString(),
                    createdAt = now,
                    occurredAt = now,
                    status = SyncStatus.PENDING,
                    ownerStaffId = syncSettings.staffIdValue(),
                )
            )
        }
        syncScheduler.syncNow()
    }

    /** Списание брака / истёкшего срока. */
    suspend fun writeOff(
        pharmacyId: String,
        medicineId: String,
        quantityMilli: Long,
        reason: String,
    ) {
        require(quantityMilli > 0) { AppStrings.get(R.string.inventory_error_qty_positive) }
        val medicine = catalogDao.byId(medicineId)
        val now = System.currentTimeMillis()

        appDatabase.withTransaction {
            val current = inventoryDao.get(pharmacyId, medicineId)
                ?: error(AppStrings.get(R.string.inventory_error_not_on_stock))
            val deduct = minOf(quantityMilli, current.quantityMilli)
            val newQty = (current.quantityMilli - deduct).coerceAtLeast(0L)

            val updated = current.copy(
                quantityMilli = newQty,
                version = current.version + 1L,
                updatedAt = now,
            )
            inventoryDao.upsert(updated)

            if (newQty <= updated.minThresholdMilli) {
                inventoryDao.upsertAlert(
                    LowStockAlertEntity(
                        id = UUID.nameUUIDFromBytes("alert:$pharmacyId:$medicineId".toByteArray()).toString(),
                        pharmacyId = pharmacyId,
                        medicineId = medicineId,
                        alertType = if (newQty == 0L) "out_of_stock" else "low_stock",
                        quantityMilli = newQty,
                        thresholdMilli = updated.minThresholdMilli,
                        isResolved = false,
                        createdAt = now,
                    )
                )
            }

            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "write_off",
                    payloadJson = buildJsonObject {
                        put("pharmacy_id", pharmacyId)
                        put("medicine_id", medicineId)
                        put("quantity_delta", "-${Money.formatQty(deduct)}")
                        put("reason", reason.ifBlank { "списание" })
                        putMedicineDetails(medicine)
                    }.toString(),
                    createdAt = now,
                    occurredAt = now,
                    status = SyncStatus.PENDING,
                    ownerStaffId = syncSettings.staffIdValue(),
                )
            )
        }
        syncScheduler.syncNow()
    }

    /** Ревизия (инвентаризация): фиксируем фактический остаток на полке и дельту. */
    suspend fun applyStocktake(
        pharmacyId: String,
        medicineId: String,
        countedMilli: Long,
        minThresholdMilli: Long? = null,
        retailPriceMinor: Long? = null,
    ) {
        require(countedMilli >= 0) { AppStrings.get(R.string.inventory_error_negative_stock) }
        val medicine = catalogDao.byId(medicineId)
        val now = System.currentTimeMillis()

        appDatabase.withTransaction {
            val current = inventoryDao.get(pharmacyId, medicineId)
            val prevQty = current?.quantityMilli ?: 0L
            val deltaMilli = countedMilli - prevQty
            val threshold = minThresholdMilli ?: current?.minThresholdMilli ?: 10_000L

            val updated = InventoryEntity(
                id = current?.id ?: UUID.nameUUIDFromBytes("inv:$pharmacyId:$medicineId".toByteArray()).toString(),
                pharmacyId = pharmacyId,
                medicineId = medicineId,
                quantityMilli = countedMilli,
                reservedMilli = current?.reservedMilli ?: 0L,
                minThresholdMilli = threshold,
                purchasePriceMinor = current?.purchasePriceMinor ?: 0L,
                retailPriceMinor = retailPriceMinor ?: current?.retailPriceMinor ?: 0L,
                nearestExpiry = current?.nearestExpiry,
                isActive = true,
                version = (current?.version ?: 0L) + 1L,
                updatedAt = now,
            )
            inventoryDao.upsert(updated)

            if (countedMilli <= threshold) {
                inventoryDao.upsertAlert(
                    LowStockAlertEntity(
                        id = UUID.nameUUIDFromBytes("alert:$pharmacyId:$medicineId".toByteArray()).toString(),
                        pharmacyId = pharmacyId,
                        medicineId = medicineId,
                        alertType = if (countedMilli == 0L) "out_of_stock" else "low_stock",
                        quantityMilli = countedMilli,
                        thresholdMilli = threshold,
                        isResolved = false,
                        createdAt = now,
                    )
                )
            } else {
                inventoryDao.resolveAlertsForMedicine(pharmacyId, medicineId)
            }

            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "stocktake",
                    payloadJson = buildJsonObject {
                        put("pharmacy_id", pharmacyId)
                        put("medicine_id", medicineId)
                        put("counted_qty", Money.formatQty(countedMilli))
                        put("quantity_delta", Money.formatQty(deltaMilli))
                        put("min_threshold", Money.formatQty(threshold))
                        retailPriceMinor?.let { put("retail_price", Money.format(it)) }
                        current?.purchasePriceMinor?.let { put("purchase_price", Money.format(it)) }
                        put("reason", "ревизия")
                        putMedicineDetails(medicine)
                    }.toString(),
                    createdAt = now,
                    occurredAt = now,
                    status = SyncStatus.PENDING,
                    ownerStaffId = syncSettings.staffIdValue(),
                )
            )
        }
        syncScheduler.syncNow()
    }

    private companion object {
        /**
         * Сколько строк каталога поднимает склад за один цикл.
         *
         * Значение с запасом больше текущего справочника (1201), чтобы список
         * никогда не обрезался молча. Позиции с остатком добавляются отдельно
         * и не зависят от этого лимита.
         */
        const val WAREHOUSE_CATALOG_LIMIT = 5000
    }

    /**
     * Поля препарата для складских операций.
     *
     * Сервер умеет создавать препарат по этим данным, если каталог ещё не
     * опубликован. Раньше приёмка товара, которого нет в серверной таблице
     * medicines, возвращала 403 и валила всю пачку синхронизации.
     */
    private fun kotlinx.serialization.json.JsonObjectBuilder.putMedicineDetails(medicine: MedicineEntity?) {
        if (medicine == null) return
        put("medicine_name", medicine.nameTg)
        put("name_ru", medicine.nameRu ?: medicine.nameTg)
        put("external_key", medicine.externalKey ?: "custom-${medicine.id}")
        put("category_key", medicine.categoryKey ?: "other")
        put("is_otc", medicine.isOtc)
        put("dose_mg", medicine.doseMg.toString())
        put("unit", medicine.unit)
    }

    /** Добавление нового препарата в локальный справочник + первичный приход. */
    suspend fun addCustomMedicine(
        pharmacyId: String,
        nameTg: String,
        nameRu: String,
        ingredient: String,
        dosage: String,
        barcode: String,
        initialQtyMilli: Long,
        purchasePriceMinor: Long,
        retailPriceMinor: Long,
        minThresholdMilli: Long,
        categoryKey: String = "other",
    ): MedicineEntity {
        val cleanTg = nameTg.trim()
        val cleanRu = nameRu.trim().ifBlank { cleanTg }
        val cleanIng = ingredient.trim()
        val medId = UUID.randomUUID().toString()
        val groupId = if (cleanIng.isNotBlank()) {
            SyncMappers.catalogId("ing:", cleanIng.lowercase())
        } else null

        val searchRaw = "$cleanTg $cleanRu $cleanIng $dosage $barcode".lowercase()
            .replace('ё', 'е')
            .replace('ӣ', 'и')
            .replace('ӯ', 'у')
            .replace('қ', 'к')
            .replace('ҳ', 'х')
            .replace('ҷ', 'ч')
            .replace('ғ', 'г')

        val entity = MedicineEntity(
            id = medId,
            externalKey = "custom-$medId",
            nameTg = cleanTg,
            nameRu = cleanRu,
            searchName = searchRaw,
            activeIngredientTg = cleanIng.ifBlank { null },
            activeIngredientRu = cleanIng.ifBlank { null },
            dosage = dosage.trim().ifBlank { null },
            dosageFormTg = "ҳабҳо",
            dosageFormRu = "таблетки",
            // категория выбирается при добавлении — иначе новый препарат
            // не попадёт в раздел «бе ретсепт» на кассе
            categoryKey = categoryKey.ifBlank { "other" },
            isOtc = true,
            doseMg = parseDoseMg(dosage),
            barcode = barcode.trim().ifBlank { null },
            analogGroupId = groupId,
            updatedAt = System.currentTimeMillis(),
        )
        catalogDao.upsertMedicines(listOf(entity))

        // catalog.db and app.db are separate Room databases. Put the catalog
        // change into the durable outbox explicitly before enqueueing the
        // dependent stock receipt; the queue order is part of the server
        // contract, so a new medicine always exists before its movement arrives.
        appDatabase.withTransaction {
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "medicine_upsert",
                    payloadJson = buildJsonObject {
                        put("medicine_id", entity.id)
                        put("external_key", entity.externalKey ?: "custom-${entity.id}")
                        put("name_tg", entity.nameTg)
                        put("name_ru", entity.nameRu ?: entity.nameTg)
                        put("active_ingredient_tg", entity.activeIngredientTg ?: "")
                        put("active_ingredient_ru", entity.activeIngredientRu ?: "")
                        put("dosage", entity.dosage ?: "")
                        put("dosage_form_tg", entity.dosageFormTg ?: "")
                        put("dosage_form_ru", entity.dosageFormRu ?: "")
                        put("barcode", entity.barcode ?: "")
                        entity.analogGroupId?.let { put("analog_group_id", it) }
                        put("category_key", entity.categoryKey ?: "other")
                        put("is_otc", entity.isOtc)
                        put("dose_mg", entity.doseMg.toString())
                        put("unit", entity.unit)
                    }.toString(),
                    createdAt = entity.updatedAt,
                    occurredAt = entity.updatedAt,
                    status = SyncStatus.PENDING,
                    ownerStaffId = syncSettings.staffIdValue(),
                )
            )
        }

        if (initialQtyMilli > 0 || retailPriceMinor > 0) {
            receiveStock(
                pharmacyId = pharmacyId,
                medicineId = medId,
                quantityMilli = initialQtyMilli.coerceAtLeast(1_000L),
                purchasePriceMinor = purchasePriceMinor,
                retailPriceMinor = retailPriceMinor,
                minThresholdMilli = minThresholdMilli.coerceAtLeast(5_000L),
                batchNumber = "NEW-1",
                expiryDaysFromNow = 365,
            )
        } else {
            // A catalog-only medicine is still a server change and must not
            // wait for a later stock operation to wake the worker.
            syncScheduler.syncNow()
        }
        return entity
    }

    /**
     * Наибольшая доза в миллиграммах из строки дозировки.
     * «Ҳабҳо 500 мг» → 500.0, «Маҳлул 2,5 г» → 2500.0.
     * Нужна, чтобы в категории на кассе можно было отсортировать
     * «сначала самое сильное». Непонятные единицы (ВБ, МЕ, %) → 0.
     */
    private fun parseDoseMg(dosage: String): Double {
        val regex = Regex("(\\d+(?:[.,]\\d+)?)\\s*(мкг|мг|г)\\b", RegexOption.IGNORE_CASE)
        var best = 0.0
        regex.findAll(dosage).forEach { match ->
            val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@forEach
            val factor = when (match.groupValues[2].lowercase()) {
                "мкг" -> 0.001
                "г" -> 1000.0
                else -> 1.0
            }
            best = maxOf(best, value * factor)
        }
        return best
    }
}
