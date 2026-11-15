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

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId LIMIT 1")
    suspend fun get(pharmacyId: String, medicineId: String): InventoryEntity?

    @Query("SELECT * FROM inventory WHERE pharmacy_id = :pharmacyId AND medicine_id IN (:medicineIds)")
    suspend fun getMany(pharmacyId: String, medicineIds: List<String>): List<InventoryEntity>

    /** Дефицит: остаток доступен (за вычетом резерва) и уже на пороге или ниже. */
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

    /** Срок годности: что истекает раньше указанной даты (epoch millis). */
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<InventoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: InventoryEntity)

    /** Резерв в корзине: чтобы два кассира не продали последнюю упаковку. */
    @Query("UPDATE inventory SET reserved_milli = :reservedMilli WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId")
    suspend fun setReserved(pharmacyId: String, medicineId: String, reservedMilli: Long)

    /**
     * Локальное списание после продажи. Сервер всё равно пересчитает остаток
     * из журнала движений (stock_movements), это лишь мгновенная реакция UI,
     * чтобы кассир сразу увидел новое количество.
     */
    @Query(
        """
        UPDATE inventory
        SET quantity_milli = quantity_milli - :qtyMilli,
            version = version + 1,
            updated_at = :now
        WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId
        """
    )
    suspend fun applySale(pharmacyId: String, medicineId: String, qtyMilli: Long, now: Long)

    @Query("DELETE FROM inventory WHERE pharmacy_id = :pharmacyId")
    suspend fun clearPharmacy(pharmacyId: String)

    // --------------------------------------------------------------- партии
    @Query("SELECT * FROM inventory_batches WHERE pharmacy_id = :pharmacyId AND medicine_id = :medicineId AND quantity_milli > 0 ORDER BY expiry_date ASC")
    suspend fun batchesFefo(pharmacyId: String, medicineId: String): List<InventoryBatchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBatches(items: List<InventoryBatchEntity>)

    // --------------------------------------------------------------- алерты
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlert(alert: LowStockAlertEntity)

    @Query("SELECT * FROM low_stock_alerts WHERE pharmacy_id = :pharmacyId AND is_resolved = 0 ORDER BY created_at DESC")
    fun observeAlerts(pharmacyId: String): Flow<List<LowStockAlertEntity>>
}
