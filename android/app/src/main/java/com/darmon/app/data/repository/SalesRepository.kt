package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.sync.SyncScheduler
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Строка корзины на кассе. */
data class CartLine(
    val medicineId: String,
    val nameTg: String,
    val qtyMilli: Long,
    val priceMinor: Long,
    val purchasePriceMinor: Long = 0,
    val discountMinor: Long = 0,
) {
    val totalMinor: Long get() = Money.lineTotal(priceMinor, qtyMilli, discountMinor)
}

data class CheckoutResult(
    val saleId: String,
    val clientUuid: String,
    val totalMinor: Long,
    val needsReview: Boolean,
)

@Serializable
internal data class SalePayload(
    val sale: SalePayloadHead,
    val items: List<SalePayloadItem>,
)

@Serializable
internal data class SalePayloadHead(
    val client_uuid: String,
    val pharmacy_id: String,
    val cashier_id: String,
    val shift_id: String? = null,
    val receipt_no: String? = null,
    val total_amount: String,
    val discount_amount: String,
    val payment_method: String,
    val occurred_at: String,
    val device_id: String? = null,
)

@Serializable
internal data class SalePayloadItem(
    val medicine_id: String,
    val quantity: String,
    val price_at_sale: String,
    val purchase_price: String,
    val discount: String,
)

/**
 * Продажа оформляется ЦЕЛИКОМ ЛОКАЛЬНО, одной транзакцией:
 *   чек + позиции + списание остатка + запись в очередь синхронизации.
 *
 * Если телефон выключится в этот момент — транзакция откатится целиком,
 * получека не будет. Если сеть недоступна — чек остаётся в очереди
 * со статусом PENDING и уйдёт сам при появлении интернета.
 */
@Singleton
class SalesRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val salesDao: SalesDao,
    private val inventoryDao: InventoryDao,
    private val syncQueueDao: SyncQueueDao,
    private val syncScheduler: SyncScheduler,
    private val json: Json,
) {

    suspend fun checkout(
        pharmacyId: String,
        cashierId: String,
        shiftId: String?,
        lines: List<CartLine>,
        paymentMethod: String,
        allowNegativeStock: Boolean,
        deviceId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): CheckoutResult {
        require(lines.isNotEmpty()) { "Корзина пуста" }

        // проверка остатков (если политика запрещает продажу в минус)
        if (!allowNegativeStock) {
            lines.forEach { line ->
                val stock = inventoryDao.get(pharmacyId, line.medicineId)
                val available = stock?.availableMilli ?: 0
                require(available >= line.qtyMilli) {
                    "Недостаточно товара: ${line.nameTg} (есть ${Money.formatQty(available)})"
                }
            }
        }

        val subtotal = lines.sumOf { Money.lineTotal(it.priceMinor, it.qtyMilli) }
        val discount = lines.sumOf { it.discountMinor }
        val total = subtotal - discount
        val needsReview = lines.any { line ->
            (inventoryDao.get(pharmacyId, line.medicineId)?.availableMilli ?: 0) < line.qtyMilli
        }

        val saleId = UUID.randomUUID().toString()
        val clientUuid = UUID.randomUUID().toString()
        val sale = SaleEntity(
            id = saleId,
            clientUuid = clientUuid,
            pharmacyId = pharmacyId,
            cashierId = cashierId,
            shiftId = shiftId,
            receiptNo = receiptNumber(now, saleId),
            subtotalMinor = subtotal,
            discountMinor = discount,
            totalMinor = total,
            paymentMethod = paymentMethod,
            needsReview = needsReview,
            reviewReason = if (needsReview) "продажа при недостатке остатка" else null,
            occurredAt = now,
            syncStatus = SyncStatus.PENDING,
        )

        val items = lines.map { line ->
            SaleItemEntity(
                id = UUID.randomUUID().toString(),
                saleId = saleId,
                medicineId = line.medicineId,
                medicineNameTg = line.nameTg,
                quantityMilli = line.qtyMilli,
                priceMinor = line.priceMinor,
                purchasePriceMinor = line.purchasePriceMinor,
                discountMinor = line.discountMinor,
                totalMinor = line.totalMinor,
            )
        }

        appDatabase.withTransaction {
            salesDao.insertSale(sale)
            salesDao.insertItems(items)

            // мгновенное локальное списание — UI сразу видит новый остаток
            lines.forEach { line ->
                inventoryDao.applySale(pharmacyId, line.medicineId, line.qtyMilli, now)
            }

            // очередь отправки: переживёт закрытие приложения
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = clientUuid,
                    type = "sale",
                    payloadJson = json.encodeToString(
                        SalePayload(
                            sale = SalePayloadHead(
                                client_uuid = clientUuid,
                                pharmacy_id = pharmacyId,
                                cashier_id = cashierId,
                                shift_id = shiftId,
                                receipt_no = sale.receiptNo,
                                total_amount = Money.format(total),
                                discount_amount = Money.format(discount),
                                payment_method = paymentMethod,
                                occurred_at = java.time.Instant.ofEpochMilli(now).toString(),
                                device_id = deviceId,
                            ),
                            items = lines.map {
                                SalePayloadItem(
                                    medicine_id = it.medicineId,
                                    quantity = Money.formatQty(it.qtyMilli),
                                    price_at_sale = Money.format(it.priceMinor),
                                    purchase_price = Money.format(it.purchasePriceMinor),
                                    discount = Money.format(it.discountMinor),
                                )
                            },
                        )
                    ),
                    createdAt = now,
                    occurredAt = now,
                    status = SyncStatus.PENDING,
                    nextAttemptAt = 0,
                )
            )
        }

        // чек уже на диске и в очереди; просим отправить его при первой возможности
        syncScheduler.syncNow()

        return CheckoutResult(saleId, clientUuid, total, needsReview)
    }

    /**
     * Номер чека, который не столкнётся с номером на другой кассе:
     * {последние 4 цифры времени}-{4 символа из uuid}. Сервер сверит и при
     * необходимости присвоит сквозной номер.
     */
    private fun receiptNumber(now: Long, saleId: String): String =
        "${(now / 1000L) % 10000}-${saleId.take(4).uppercase()}"
}
