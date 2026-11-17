package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Возврат покупателя (сторно).
 *
 * Схема повторяет таблицу public.sale_returns в Supabase:
 *   id            = client_uuid  (одно и то же, чтобы облако приняло строку без дубля)
 *   total_amount  = total_minor  (минорные единицы, как везде в приложении)
 *
 * Связь с продажей: sale_id. Он может быть пустым, если возврат оформлен
 * заведующим по бумажному чеку без номера в системе.
 */
@Entity(
    tableName = "sale_returns",
    indices = [
        Index(value = ["sale_id"]),
        Index(value = ["pharmacy_id", "occurred_at"]),
        Index(value = ["sync_status"]),
    ],
)
data class SaleReturnEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "sale_id") val saleId: String?,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "cashier_id") val cashierId: String,
    @ColumnInfo(name = "shift_id") val shiftId: String? = null,
    @ColumnInfo(name = "total_minor") val totalMinor: Long = 0,
    @ColumnInfo(name = "payment_method") val paymentMethod: String = "cash",
    /** причина: «не подошёл», «брак», «ошибка кассира» — свободный текст */
    @ColumnInfo(name = "reason") val reason: String? = null,
    @ColumnInfo(name = "device_uuid") val deviceUuid: String? = null,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String = SyncStatus.PENDING,
)

/**
 * Позиция возврата. Хранит снимок названия, как и SaleItemEntity:
 * справочник может обновиться, а чек в истории должен остаться прежним.
 */
@Entity(
    tableName = "sale_return_items",
    indices = [
        Index(value = ["return_id"]),
        Index(value = ["medicine_id"]),
    ],
)
data class SaleReturnItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "return_id") val returnId: String,
    @ColumnInfo(name = "medicine_id") val medicineId: String,
    @ColumnInfo(name = "medicine_name_tg") val medicineNameTg: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    @ColumnInfo(name = "price_minor") val priceMinor: Long,
    @ColumnInfo(name = "total_minor") val totalMinor: Long = 0,
)
