package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Рабочая БД устройства (app.db): филиалы, остатки, чеки, сотрудники, очередь синхронизации.
 * Ничего общего с обновлением каталога — каталог живёт в catalog.db.
 */
@Entity(
    tableName = "pharmacies",
    indices = [Index(value = ["org_id"])],
)
data class PharmacyEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "org_id") val orgId: String,
    val name: String,
    val address: String? = null,
    val phone: String? = null,
    @ColumnInfo(name = "is_active") val isActive: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

@Entity(
    tableName = "inventory",
    indices = [Index(value = ["pharmacy_id", "medicine_id"], unique = true)],
)
data class InventoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "medicine_id") val medicineId: String,
    /** остаток в тысячных долях упаковки */
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long = 0,
    @ColumnInfo(name = "reserved_milli") val reservedMilli: Long = 0,
    @ColumnInfo(name = "min_threshold_milli") val minThresholdMilli: Long = 0,
    @ColumnInfo(name = "purchase_price_minor") val purchasePriceMinor: Long = 0,
    @ColumnInfo(name = "retail_price_minor") val retailPriceMinor: Long = 0,
    @ColumnInfo(name = "nearest_expiry") val nearestExpiry: Long? = null,
    @ColumnInfo(name = "is_active") val isActive: Boolean = true,
    val version: Long = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0,
) {
    val availableMilli: Long get() = quantityMilli - reservedMilli
    val isOutOfStock: Boolean get() = availableMilli <= 0
    val isLowStock: Boolean get() = !isOutOfStock && availableMilli <= minThresholdMilli
}

@Entity(
    tableName = "inventory_batches",
    indices = [Index(value = ["pharmacy_id", "medicine_id"]), Index(value = ["expiry_date"])],
)
data class InventoryBatchEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "medicine_id") val medicineId: String,
    @ColumnInfo(name = "batch_number") val batchNumber: String? = null,
    @ColumnInfo(name = "expiry_date") val expiryDate: Long? = null,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long = 0,
    @ColumnInfo(name = "purchase_price_minor") val purchasePriceMinor: Long = 0,
    @ColumnInfo(name = "retail_price_minor") val retailPriceMinor: Long = 0,
)

/** Чек. clientUuid генерируется на устройстве и делает отправку идемпотентной. */
@Entity(
    tableName = "sales",
    indices = [
        Index(value = ["client_uuid"], unique = true),
        Index(value = ["pharmacy_id", "occurred_at"]),
        Index(value = ["sync_status"]),
    ],
)
data class SaleEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "client_uuid") val clientUuid: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "cashier_id") val cashierId: String,
    @ColumnInfo(name = "shift_id") val shiftId: String? = null,
    @ColumnInfo(name = "receipt_no") val receiptNo: String? = null,
    @ColumnInfo(name = "subtotal_minor") val subtotalMinor: Long = 0,
    @ColumnInfo(name = "discount_minor") val discountMinor: Long = 0,
    @ColumnInfo(name = "total_minor") val totalMinor: Long = 0,
    @ColumnInfo(name = "payment_method") val paymentMethod: String = "cash",
    @ColumnInfo(name = "needs_review") val needsReview: Boolean = false,
    @ColumnInfo(name = "review_reason") val reviewReason: String? = null,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String = SyncStatus.PENDING,
    /** Имя покупателя или «Покупатель №N» — для журнала отпусков (рецептурные продажи). */
    @ColumnInfo(name = "customer_name") val customerName: String? = null,
    /** В чеке была хотя бы одна рецептурная позиция → отпуск фиксируется по закону. */
    @ColumnInfo(name = "has_prescription") val hasPrescription: Boolean = false,
)

@Entity(
    tableName = "sale_items",
    indices = [Index(value = ["sale_id"]), Index(value = ["medicine_id"])],
)
data class SaleItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "sale_id") val saleId: String,
    @ColumnInfo(name = "medicine_id") val medicineId: String,
    /** снимок названия на момент продажи: каталог может измениться */
    @ColumnInfo(name = "medicine_name_tg") val medicineNameTg: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    @ColumnInfo(name = "price_minor") val priceMinor: Long,
    @ColumnInfo(name = "purchase_price_minor") val purchasePriceMinor: Long = 0,
    @ColumnInfo(name = "discount_minor") val discountMinor: Long = 0,
    @ColumnInfo(name = "total_minor") val totalMinor: Long = 0,
    @ColumnInfo(name = "batch_id") val batchId: String? = null,
)

/**
 * Очередь синхронизации (outbox). Всё, что не ушло на сервер, лежит здесь.
 * Status: PENDING -> IN_FLIGHT -> DONE | CONFLICT | ERROR
 */
@Entity(
    tableName = "sync_queue",
    indices = [
        Index(value = ["client_uuid"], unique = true),
        Index(value = ["status", "created_at"]),
    ],
)
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "local_id") val localId: Long = 0,
    @ColumnInfo(name = "client_uuid") val clientUuid: String,
    val type: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    val status: String = SyncStatus.PENDING,
    val attempts: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long = 0,
)

/** Профиль сотрудника — для ролевого доступа и офлайн-авторизации. */
@Entity(
    tableName = "staff",
    indices = [Index(value = ["email"])],
)
data class StaffEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "org_id") val orgId: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String? = null,
    @ColumnInfo(name = "full_name") val fullName: String,
    val email: String = "",
    val role: String,
    @ColumnInfo(name = "pin_hash") val pinHash: String? = null,
    @ColumnInfo(name = "password_hash") val passwordHash: String? = null,
    @ColumnInfo(name = "is_active") val isActive: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** Смена кассира. */
@Entity(tableName = "shifts", indices = [Index(value = ["pharmacy_id", "cashier_id"])])
data class ShiftEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "client_uuid") val clientUuid: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "cashier_id") val cashierId: String,
    @ColumnInfo(name = "opened_at") val openedAt: Long,
    @ColumnInfo(name = "closed_at") val closedAt: Long? = null,
    @ColumnInfo(name = "opening_cash_minor") val openingCashMinor: Long = 0,
    @ColumnInfo(name = "closing_cash_actual_minor") val closingCashActualMinor: Long? = null,
)

/** Дефицит на устройстве: виден офлайн, уходит заведующему при появлении сети. */
@Entity(
    tableName = "low_stock_alerts",
    indices = [Index(value = ["pharmacy_id", "is_resolved"])],
)
data class LowStockAlertEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "medicine_id") val medicineId: String,
    @ColumnInfo(name = "alert_type") val alertType: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long = 0,
    @ColumnInfo(name = "threshold_milli") val thresholdMilli: Long = 0,
    @ColumnInfo(name = "is_resolved") val isResolved: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0,
)

/** Статусы синхронизации — те же строки, что и ENUM на сервере. */
object SyncStatus {
    const val PENDING = "pending"
    const val IN_FLIGHT = "in_flight"
    const val DONE = "synced"
    const val CONFLICT = "conflict"
    const val ERROR = "error"
}

/**
 * Локальный кэш фото упаковки препарата.
 *
 * Само изображение лежит в Supabase Storage (bucket `media`, путь
 * {org_id}/medicine-images/{medicine_id}.jpg) и доступно по публичной ссылке —
 * поэтому в таблице нужна только карта «какой препарат → какой файл / какая ссылка».
 */
@Entity(tableName = "medicine_photos")
data class MedicinePhotoEntity(
    @PrimaryKey @ColumnInfo(name = "medicine_id") val medicineId: String,
    @ColumnInfo(name = "local_path") val localPath: String? = null,
    @ColumnInfo(name = "remote_url") val remoteUrl: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0,
)
