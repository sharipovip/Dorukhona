package com.darmon.app.data.repository

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.darmon.app.DarmonApplication
import com.darmon.app.core.AppLocale
import com.darmon.app.R
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.dao.LoyaltyAccrualDao
import com.darmon.app.data.local.entity.LowStockAlertEntity
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.data.sync.SyncSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.core.AppStrings

/** Строка корзины на кассе. */
data class CartLine(
    val medicineId: String,
    val nameTg: String,
    val qtyMilli: Long,
    val priceMinor: Long,
    val purchasePriceMinor: Long = 0,
    val discountMinor: Long = 0,
    val nameRu: String? = null,
) {
    val totalMinor: Long get() = Money.lineTotal(priceMinor, qtyMilli, discountMinor)
}

data class CheckoutResult(
    val saleId: String,
    val clientUuid: String,
    val receiptNo: String,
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
    /** id строки продаж на сервере (uuid) — нужен для FK sale_items; генерируется при постановке в очередь. */
    val id: String? = null,
    val total_amount: String,
    val discount_amount: String,
    /** промежуточный итог (до скидки); если null — сервер посчитает total + discount */
    val subtotal: String? = null,
    val payment_method: String,
    val occurred_at: String,
    val device_id: String? = null,
)

@Serializable
internal data class SalePayloadItem(
    /** стабильный uuid строки — повторная отправка не задваивает sale_items */
    val id: String? = null,
    val medicine_id: String,
    val quantity: String,
    val price_at_sale: String,
    val purchase_price: String,
    val discount: String,
    /** снимок названия для sale_items.medicine_name (NOT NULL на сервере) */
    val medicine_name: String? = null,
)

@Singleton
class SalesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appDatabase: AppDatabase,
    private val salesDao: SalesDao,
    private val inventoryDao: InventoryDao,
    private val syncQueueDao: SyncQueueDao,
    private val loyaltyAccrualDao: LoyaltyAccrualDao,
    private val shiftSyncRepository: ShiftSyncRepository,
    private val syncScheduler: SyncScheduler,
    private val syncSettings: SyncSettings,
    private val json: Json,
) {

    /**
     * Товары, которые уже встречались в чеках вместе с выбранным препаратом.
     * Это коммерческая подсказка по фактическим продажам, не медицинская рекомендация.
     */
    suspend fun frequentlyBoughtWith(pharmacyId: String, medicineId: String, limit: Int = 5): List<String> =
        salesDao.frequentlyBoughtWith(pharmacyId, medicineId, limit)

    suspend fun checkout(
        pharmacyId: String,
        cashierId: String,
        shiftId: String?,
        lines: List<CartLine>,
        paymentMethod: String,
        allowNegativeStock: Boolean,
        extraDiscountMinor: Long = 0,
        deviceId: String? = null,
        customerName: String? = null,
        hasPrescription: Boolean = false,
        /** Ссылка на безналичную оплату: банк и телефон клиента (только локально). */
        paymentRef: String? = null,
        /** Kept only in the separate aggregate outbox, never on SaleEntity or sale payload. */
        loyaltyCustomerIdForAggregate: String? = null,
        now: Long = System.currentTimeMillis(),
    ): CheckoutResult {
        require(lines.isNotEmpty()) { AppStrings.get(R.string.pos_error_cart_empty) }

        val stocksBefore = inventoryDao.getMany(pharmacyId, lines.map { it.medicineId })
            .associateBy { it.medicineId }

        if (!allowNegativeStock) {
            lines.forEach { line ->
                val available = stocksBefore[line.medicineId]?.availableMilli ?: 0
                require(available >= line.qtyMilli) {
                    AppStrings.get(
                        R.string.pos_error_not_enough_stock,
                        line.nameTg,
                        Money.formatQty(available),
                    )
                }
            }
        }

        val subtotal = lines.sumOf { Money.lineTotal(it.priceMinor, it.qtyMilli) }
        val discount = (lines.sumOf { it.discountMinor } + extraDiscountMinor).coerceAtMost(subtotal)
        val total = (subtotal - discount).coerceAtLeast(0L)
        val needsReview = lines.any { line ->
            (stocksBefore[line.medicineId]?.availableMilli ?: 0) < line.qtyMilli
        }

        val saleId = UUID.randomUUID().toString()
        val clientUuid = UUID.randomUUID().toString()
        val receiptNo = receiptNumber(now, saleId)
        val sale = SaleEntity(
            id = saleId,
            clientUuid = clientUuid,
            pharmacyId = pharmacyId,
            cashierId = cashierId,
            shiftId = shiftId,
            receiptNo = receiptNo,
            subtotalMinor = subtotal,
            discountMinor = discount,
            totalMinor = total,
            paymentMethod = paymentMethod,
            needsReview = needsReview,
            reviewReason = if (needsReview) "продажа при недостатке остатка" else null,
            occurredAt = now,
            syncStatus = SyncStatus.PENDING,
            customerName = customerName,
            hasPrescription = hasPrescription,
            paymentRef = paymentRef,
        )

        val items = lines.map { line ->
            val purchaseCost = if (line.purchasePriceMinor > 0) {
                line.purchasePriceMinor
            } else {
                stocksBefore[line.medicineId]?.purchasePriceMinor ?: 0L
            }
            SaleItemEntity(
                id = UUID.randomUUID().toString(),
                saleId = saleId,
                medicineId = line.medicineId,
                medicineNameTg = line.nameTg,
                quantityMilli = line.qtyMilli,
                priceMinor = line.priceMinor,
                purchasePriceMinor = purchaseCost,
                discountMinor = line.discountMinor,
                totalMinor = line.totalMinor,
            )
        }

        val newLowStockNames = mutableListOf<String>()
        val language = AppLocale.current(context)

        appDatabase.withTransaction {
            // A shift created by an older APK may exist locally without an
            // outbox row. Repair that prerequisite before enqueuing the sale;
            // the server sale has a foreign key to shifts.
            shiftId?.let { shiftSyncRepository.enqueueOpenIfMissing(it) }
            salesDao.insertSale(sale)
            salesDao.insertItems(items)
            loyaltyCustomerIdForAggregate?.let { customerId ->
                require(java.util.UUID.fromString(customerId).toString() == customerId)
                loyaltyAccrualDao.insert(
                    com.darmon.app.data.local.entity.LoyaltyAccrualEntity(
                        operationId = saleId,
                        customerId = customerId,
                        pharmacyId = pharmacyId,
                        occurredAt = now,
                        amountMinor = total,
                    ),
                )
            }

            lines.forEach { line ->
                val changed = inventoryDao.applySale(
                    pharmacyId = pharmacyId,
                    medicineId = line.medicineId,
                    qtyMilli = line.qtyMilli,
                    now = now,
                    allowNegativeStock = allowNegativeStock,
                )
                if (!allowNegativeStock && changed == 0) {
                    val availableNow = inventoryDao.get(pharmacyId, line.medicineId)?.availableMilli ?: 0L
                    error(
                        AppStrings.get(
                            R.string.pos_error_not_enough_stock,
                            line.nameTg,
                            Money.formatQty(availableNow),
                        ),
                    )
                }
                val before = stocksBefore[line.medicineId]
                if (before != null) {
                    val remaining = before.availableMilli - line.qtyMilli
                    if (remaining <= before.minThresholdMilli) {
                        inventoryDao.upsertAlert(
                            LowStockAlertEntity(
                                id = UUID.nameUUIDFromBytes("alert:$pharmacyId:${line.medicineId}".toByteArray()).toString(),
                                pharmacyId = pharmacyId,
                                medicineId = line.medicineId,
                                alertType = if (remaining <= 0L) "out_of_stock" else "low_stock",
                                quantityMilli = remaining.coerceAtLeast(0L),
                                thresholdMilli = before.minThresholdMilli,
                                isResolved = false,
                                createdAt = now,
                            )
                        )
                        if (before.availableMilli > before.minThresholdMilli || remaining <= 0L) {
                            val localizedName = if (language == AppLocale.RUSSIAN) {
                                line.nameRu?.takeIf { it.isNotBlank() } ?: line.nameTg
                            } else {
                                line.nameTg
                            }
                            newLowStockNames += "$localizedName (${Money.formatQty(remaining.coerceAtLeast(0L))})"
                        }
                    }
                }
            }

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
                                receipt_no = receiptNo,
                                id = saleId,
                                total_amount = Money.format(total),
                                discount_amount = Money.format(discount),
                                subtotal = Money.format(subtotal),
                                payment_method = paymentMethod,
                                occurred_at = java.time.Instant.ofEpochMilli(now).toString(),
                                device_id = deviceId,
                            ),
                            items = items.map {
                                SalePayloadItem(
                                    id = UUID.randomUUID().toString(),
                                    medicine_id = it.medicineId,
                                    quantity = Money.formatQty(it.quantityMilli),
                                    price_at_sale = Money.format(it.priceMinor),
                                    purchase_price = Money.format(it.purchasePriceMinor),
                                    discount = Money.format(it.discountMinor),
                                    medicine_name = it.medicineNameTg.takeIf { n -> n.isNotBlank() },
                                )
                            },
                        )
                    ),
                    createdAt = now,
                    occurredAt = now,
                    status = SyncStatus.PENDING,
                    nextAttemptAt = 0,
                    ownerStaffId = syncSettings.staffIdValue(),
                )
            )
        }

        if (newLowStockNames.isNotEmpty()) {
            notifyLowStock(newLowStockNames)
        }

        // The sale is already committed locally. A WorkManager scheduling
        // failure must not make the cashier retry the payment and create a
        // second local sale; the periodic worker can pick up the durable outbox.
        runCatching { syncScheduler.syncNow() }
            .onFailure { Timber.w(it, "Не удалось запланировать синхронизацию продажи") }

        return CheckoutResult(saleId, clientUuid, receiptNo, total, needsReview)
    }

    private fun notifyLowStock(names: List<String>) {
        runCatching {
            val hasPerm = android.os.Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!hasPerm) return

            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val language = AppLocale.current(context)
            val texts = AppLocale.contextFor(context, language)
            val notification = NotificationCompat.Builder(context, DarmonApplication.CHANNEL_LOW_STOCK)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(texts.getString(R.string.inventory_low_stock))
                .setContentText(names.joinToString(", "))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            manager.notify((System.currentTimeMillis() % 10000).toInt(), notification)
        }
    }

    private fun receiptNumber(now: Long, saleId: String): String =
        "${(now / 1000L) % 10000}-${saleId.take(4).uppercase()}"
}
