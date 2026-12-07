package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.LowStockAlertEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryDao {

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND is_active = 1 ORDER BY updated_at DESC")
    fun observeInventory(pharmacyId: String): Flow<List<InventoryEntity>>

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND is_active = 1")
    suspend fun getAllForPharmacy(pharmacyId: String): List<InventoryEntity>

    @Query("SELECT * FROM inventory WHERE is_active = 1")
    suspend fun getAllNetwork(): List<InventoryEntity>

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId LIMIT 1")
    suspend fun get(pharmacyId: String, medicineId: String): InventoryEntity?

    /**
     * Оставляет одну строку остатка на пару «аптека + препарат».
     *
     * Сервер всегда выдаёт остатку свой id (gen_random_uuid), а клиент создаёт
     * локальный детерминированный. Из-за этого после pull рядом с локальной
     * строкой появлялась вторая на тот же товар: остаток «дёргался» туда-сюда,
     * а get(…) и приёмка/списание работали со случайной из двух строк.
     */
    @Query(
        """
        DELETE FROM inventory
        WHERE pharmacy_id = :pharmacyId
          AND medicine_id IN (:medicineIds)
          AND id NOT IN (:keepIds)
        """
    )
    suspend fun deleteStaleRows(
        pharmacyId: String,
        medicineIds: List<String>,
        keepIds: List<String>,
    )

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND medicine_id IN (:medicineIds)")
    suspend fun getMany(pharmacyId: String, medicineIds: List<String>): List<InventoryEntity>

    @Query(
        """
        SELECT * FROM inventory
        WHERE pharmacy_id = :pharmacyId
          AND is_active = 1
          AND (quantity_milli - reserved_milli) <= min_threshold_milli
        ORDER BY (quantity_milli - reserved_milli) ASC
        """
    )
    fun observeLowStock(pharmacyId: String): Flow<List<InventoryEntity>>

    @Query("SELECT COUNT(*) FROM inventory WHERE pharmacy_id = :pharmacyId AND is_active = 1 AND (quantity_milli - reserved_milli) <= min_threshold_milli")
    fun observeLowStockCount(pharmacyId: String): Flow<Int>

    @Query(
        """
        SELECT * FROM inventory
        WHERE pharmacy_id = :pharmacyId
          AND nearest_expiry IS NOT NULL
          AND nearest_expiry <= :beforeMillis
        ORDER BY nearest_expiry ASC
        """
    )
    fun observeExpiring(pharmacyId: String, beforeMillis: Long): Flow<List<InventoryEntity>>

    /** Для фонового дозора: сколько позиций в дефиците (в т.ч. ноль). */
    @Query(
        """
        SELECT COUNT(*) FROM inventory
        WHERE pharmacy_id = :pharmacyId AND is_active = 1
          AND (quantity_milli - reserved_milli) <= min_threshold_milli
        """
    )
    suspend fun countLowStock(pharmacyId: String): Int

    /** Для фонового дозора: сколько позиций с истекающим/истёкшим сроком. */
    @Query(
        """
        SELECT COUNT(*) FROM inventory
        WHERE pharmacy_id = :pharmacyId AND is_active = 1
          AND nearest_expiry IS NOT NULL
          AND nearest_expiry <= :beforeMillis
        """
    )
    suspend fun countExpiring(pharmacyId: String, beforeMillis: Long): Int

    /** Имена проблемных позиций (до 3) — чтобы уведомление было осмысленным. */
    @Query(
        """
        SELECT medicine_id FROM inventory
        WHERE pharmacy_id = :pharmacyId AND is_active = 1
          AND nearest_expiry IS NOT NULL
          AND nearest_expiry <= :beforeMillis
        ORDER BY nearest_expiry ASC
        LIMIT 3
        """
    )
    suspend fun expiringMedicineIds(pharmacyId: String, beforeMillis: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<InventoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: InventoryEntity)

    @Query("UPDATE inventory SET reserved_milli = :reservedMilli WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId")
    suspend fun setReserved(pharmacyId: String, medicineId: String, reservedMilli: Long)

    @Query(
        """
        UPDATE inventory
        SET quantity_milli = quantity_milli - :qtyMilli,
            version = version + 1,
            updated_at = :now
        WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId
          AND (:allowNegativeStock OR quantity_milli - reserved_milli >= :qtyMilli)
        """
    )
    suspend fun applySale(
        pharmacyId: String,
        medicineId: String,
        qtyMilli: Long,
        now: Long,
        allowNegativeStock: Boolean,
    ): Int

    /**
     * Возврат товара на склад (сторно). Остаток растёт, версия меняется,
     * дата обновления — текущая, чтобы синхронизация увидела изменение.
     */
    @Query(
        """
        UPDATE inventory
        SET quantity_milli = quantity_milli + :qtyMilli,
            version = version + 1,
            updated_at = :now
        WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId
        """
    )
    suspend fun returnToStock(pharmacyId: String, medicineId: String, qtyMilli: Long, now: Long)

    @Query("SELECT COUNT(*) FROM inventory WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId")
    suspend fun exists(pharmacyId: String, medicineId: String): Int

    @Query("DELETE FROM inventory WHERE pharmacy_id = :pharmacyId")
    suspend fun clearPharmacy(pharmacyId: String)

    @Query("SELECT COUNT(*) FROM inventory WHERE pharmacy_id = :pharmacyId")
    suspend fun countForPharmacy(pharmacyId: String): Int

    // --------------------------------------------------------------- партии
    @Query("SELECT * FROM inventory_batches WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId AND quantity_milli > 0 ORDER BY expiry_date ASC")
    suspend fun batchesFefo(pharmacyId: String, medicineId: String): List<InventoryBatchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBatches(items: List<InventoryBatchEntity>)

    // --------------------------------------------------------------- алерты
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlert(alert: LowStockAlertEntity)

    @Query("UPDATE low_stock_alerts SET is_resolved = 1 WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId")
    suspend fun resolveAlertsForMedicine(pharmacyId: String, medicineId: String)

    @Query("SELECT * FROM low_stock_alerts WHERE pharmacy_id = :pharmacyId AND is_resolved = 0 ORDER BY created_at DESC")
    fun observeAlerts(pharmacyId: String): Flow<List<LowStockAlertEntity>>
}
