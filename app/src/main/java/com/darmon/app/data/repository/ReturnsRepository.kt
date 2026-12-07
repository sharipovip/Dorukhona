package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.ReturnsDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.entity.SaleReturnEntity
import com.darmon.app.data.local.entity.SaleReturnItemEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.data.sync.SyncSettings
import com.darmon.app.data.local.model.Money
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings
import com.darmon.app.core.returns.ReturnSafety

/**
 * Возвраты покупателей (сторно).
 *
 * Правила, которые держит этот класс:
 *  1. Нельзя вернуть больше, чем продано — проверка идёт по сумме уже
 *     сделанных возвратов по этому чеку.
 *  2. Товар возвращается на склад (остаток растёт), но не больше, чем было
 *     списано при продаже.
 *  3. Возврат пишется в очередь синхронизации — если нет интернета,
 *     он уйдёт в облако позже, как и продажа.
 *  4. Всё происходит в одной транзакции: чек, позиции, склад и очередь.
 */
@Singleton
class ReturnsRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val returnsDao: ReturnsDao,
    private val salesDao: SalesDao,
    private val inventoryDao: InventoryDao,
    private val syncScheduler: SyncScheduler,
    private val syncSettings: SyncSettings,
    private val json: Json,
) {

    /** Позиция чека с учётом того, сколько уже вернули. */
    data class ReturnableLine(
        val medicineId: String,
        val name: String,
        val soldMilli: Long,
        val alreadyReturnedMilli: Long,
        val priceMinor: Long,
    ) {
        val remainingMilli: Long get() = (soldMilli - alreadyReturnedMilli).coerceAtLeast(0)
        val canReturn: Boolean get() = remainingMilli > 0
    }

    /** Что можно вернуть по конкретному чеку. */
    suspend fun returnableLines(saleId: String): List<ReturnableLine> {
        val items = salesDao.items(saleId)
        return items.map { item ->
            val returned = returnsDao.returnedQtyFor(saleId, item.medicineId)
            ReturnableLine(
                medicineId = item.medicineId,
                name = item.medicineNameTg,
                soldMilli = item.quantityMilli,
                alreadyReturnedMilli = returned,
                priceMinor = item.priceMinor,
            )
        }
    }

    /**
     * Оформить возврат.
     *
     * @param lines medicineId → сколько вернуть (в милли-единицах)
     * @param reason причина: «не подошёл», «брак», «ошибка кассира»
     */
    suspend fun createReturn(
        saleId: String,
        pharmacyId: String,
        cashierId: String,
        shiftId: String?,
        lines: Map<String, Long>,
        reason: String?,
        paymentMethod: String,
        deviceId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): Result<SaleReturnEntity> = runCatching {
        require(lines.isNotEmpty()) { AppStrings.get(R.string.returns_error_no_lines) }
        require(lines.values.all { it > 0 }) { AppStrings.get(R.string.returns_error_qty_positive) }

        val head = appDatabase.withTransaction {
            val sale = salesDao.byId(saleId) ?: error(AppStrings.get(R.string.returns_error_receipt_not_found))
            require(ReturnSafety.samePharmacy(sale.pharmacyId, pharmacyId)) { AppStrings.get(R.string.returns_error_wrong_pharmacy) }
            val saleItems = salesDao.items(saleId)
            // Нельзя безопасно вернуть чек со скидкой, пока она не распределена
            // по строкам и не сохранена для частичных возвратов.
            require(ReturnSafety.undiscounted(sale.discountMinor, sale.subtotalMinor, sale.totalMinor,
                saleItems.map { it.discountMinor })) {
                AppStrings.get(R.string.returns_error_discount_unsupported)
            }
            require(ReturnSafety.uniqueMedicines(saleItems.map { it.medicineId })) {
                AppStrings.get(R.string.returns_error_duplicate_items)
            }
            val items = saleItems.associateBy { it.medicineId }

            // проверка «не больше, чем продано»
            val checked = mutableListOf<Triple<String, Long, Long>>() // medicineId, qty, price
            lines.forEach { (medicineId, qty) ->
                val item = items[medicineId]
                    ?: error(AppStrings.get(R.string.returns_error_item_not_in_receipt))
                val already = returnsDao.returnedQtyFor(saleId, medicineId)
                val remaining = item.quantityMilli - already
                require(qty <= remaining) {
                    AppStrings.get(
                        R.string.returns_error_exceeds_remaining,
                        item.medicineNameTg,
                        Money.formatQty(remaining),
                    )
                }
                checked += Triple(medicineId, qty, item.priceMinor)
            }

            val total = checked.sumOf { (_, qty, price) -> Money.lineTotal(price, qty) }
            val returnId = UUID.randomUUID().toString()

            val head = SaleReturnEntity(
                id = returnId,
                saleId = saleId,
                pharmacyId = pharmacyId,
                cashierId = cashierId,
                shiftId = shiftId,
                totalMinor = total,
                paymentMethod = paymentMethod,
                reason = reason?.trim()?.ifBlank { null },
                deviceUuid = deviceId,
                occurredAt = now,
                syncStatus = SyncStatus.PENDING,
            )

            val entries = checked.map { (medicineId, qty, price) ->
                SaleReturnItemEntity(
                    id = UUID.randomUUID().toString(),
                    returnId = returnId,
                    medicineId = medicineId,
                    medicineNameTg = items.getValue(medicineId).medicineNameTg,
                    quantityMilli = qty,
                    priceMinor = price,
                    totalMinor = Money.lineTotal(price, qty),
                )
            }

            run {
                returnsDao.insertReturn(head)
                returnsDao.insertItems(entries)

                entries.forEach { entry ->
                    val rows = inventoryDao.exists(pharmacyId, entry.medicineId)
                    if (rows > 0) {
                        inventoryDao.returnToStock(pharmacyId, entry.medicineId, entry.quantityMilli, now)
                    } else {
                        // позицию успели убрать со склада — возврат всё равно фиксируем,
                        // но остаток не выдумываем: пусть заведующий разберётся
                        Timber.w("Возврат по %s: позиции нет в inventory, остаток не изменён", entry.medicineId)
                    }
                }

                appDatabase.syncQueueDao().enqueue(
                    SyncQueueEntity(
                        clientUuid = returnId,
                        type = "sale_return",
                        payloadJson = buildJsonObject {
                            put("return_id", returnId)
                            put("sale_id", saleId)
                            put("pharmacy_id", pharmacyId)
                            put("cashier_id", cashierId)
                            shiftId?.let { put("shift_id", it) }
                            put("total_amount", Money.format(total))
                            put("payment_method", paymentMethod)
                            reason?.let { put("reason", it) }
                            put("occurred_at", java.time.Instant.ofEpochMilli(now).toString())
                            put(
                                "items",
                                buildJsonArray {
                                    entries.forEach { entry ->
                                        add(buildJsonObject {
                                            put("medicine_id", entry.medicineId)
                                            put("quantity", Money.qtyToUnits(entry.quantityMilli).toPlainString())
                                            put("price_at_sale", Money.format(entry.priceMinor))
                                        })
                                    }
                                }
                            )
                        }.toString(),
                        createdAt = now,
                        occurredAt = now,
                        status = SyncStatus.PENDING,
                        ownerStaffId = syncSettings.staffIdValue(),
                    )
                )
            }

            head
        }

        // Запись и очередь уже сохранены. Ошибка планировщика не должна
        // сообщать кассиру, что возврат не состоялся, и провоцировать повтор.
        runCatching { syncScheduler.syncNow() }
            .onFailure { Timber.w(it, "Не удалось запланировать синхронизацию возврата") }
        head
    }
}
