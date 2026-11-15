package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SalesDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSale(sale: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSale(sale: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<SaleItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<SaleItemEntity>)

    @Query("SELECT * FROM sales WHERE pharmacy_id = :pharmacyId ORDER BY occurred_at DESC LIMIT :limit")
    fun observeRecent(pharmacyId: String, limit: Int): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sales ORDER BY occurred_at DESC LIMIT :limit")
    fun observeRecentAll(limit: Int): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sales WHERE pharmacy_id = :pharmacyId AND occurred_at >= :fromMillis ORDER BY occurred_at DESC")
    suspend fun salesForPharmacySince(pharmacyId: String, fromMillis: Long): List<SaleEntity>

    @Query("SELECT * FROM sales WHERE occurred_at >= :fromMillis ORDER BY occurred_at DESC")
    suspend fun salesAllSince(fromMillis: Long): List<SaleEntity>

    @Query("SELECT * FROM sales WHERE client_uuid = :clientUuid LIMIT 1")
    suspend fun byClientUuid(clientUuid: String): SaleEntity?

    @Query("SELECT * FROM sale_items WHERE sale_id = :saleId")
    suspend fun items(saleId: String): List<SaleItemEntity>

    @Query("SELECT * FROM sale_items WHERE sale_id IN (:saleIds)")
    suspend fun itemsForSales(saleIds: List<String>): List<SaleItemEntity>

    @Query("UPDATE sales SET sync_status = :status WHERE client_uuid = :clientUuid")
    suspend fun setSyncStatus(clientUuid: String, status: String)

    @Query("UPDATE sales SET needs_review = 1, review_reason = :reason WHERE client_uuid = :clientUuid")
    suspend fun markNeedsReview(clientUuid: String, reason: String)

    @Query("SELECT COALESCE(SUM(total_minor), 0) FROM sales WHERE pharmacy_id = :pharmacyId AND occurred_at >= :fromMillis")
    suspend fun revenueSince(pharmacyId: String, fromMillis: Long): Long

    @Query("SELECT COUNT(*) FROM sales WHERE pharmacy_id = :pharmacyId AND occurred_at >= :fromMillis")
    suspend fun salesCountSince(pharmacyId: String, fromMillis: Long): Int

    @Query("SELECT COUNT(*) FROM sales")
    suspend fun totalCount(): Int

    @Query("SELECT * FROM sales WHERE pharmacy_id = :pharmacyId AND needs_review = 1 ORDER BY occurred_at DESC")
    fun observeNeedsReview(pharmacyId: String): Flow<List<SaleEntity>>
}
