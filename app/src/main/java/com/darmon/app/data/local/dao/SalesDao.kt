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

    @Query("SELECT * FROM sales WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): SaleEntity?

    /** Поиск чека по номеру — кассир диктует номер с бумажного чека. */
    @Query("SELECT * FROM sales WHERE pharmacy_id = :pharmacyId AND receipt_no = :receiptNo LIMIT 1")
    suspend fun byReceiptNo(pharmacyId: String, receiptNo: String): SaleEntity?

    /** Последние чеки для экрана возврата: свежие сверху. */
    @Query(
        """
        SELECT * FROM sales
        WHERE pharmacy_id = :pharmacyId
        ORDER BY occurred_at DESC
        LIMIT :limit
        """
    )
    suspend fun recent(pharmacyId: String, limit: Int = 50): List<SaleEntity>

    @Query("SELECT * FROM sale_items WHERE sale_id = :saleId")
    suspend fun items(saleId: String): List<SaleItemEntity>

    @Query("SELECT * FROM sale_items WHERE sale_id IN (:saleIds)")
    suspend fun itemsForSales(saleIds: List<String>): List<SaleItemEntity>

    /** Популярные товары из одного чека с указанным препаратом (только локальные продажи этой аптеки). */
    @Query(
        """
        SELECT other.medicine_id
        FROM sale_items AS target
        JOIN sale_items AS other
          ON other.sale_id = target.sale_id AND other.medicine_id != target.medicine_id
        JOIN sales AS sale ON sale.id = target.sale_id
        WHERE sale.pharmacy_id = :pharmacyId
          AND target.medicine_id = :medicineId
        GROUP BY other.medicine_id
        ORDER BY COUNT(DISTINCT sale.id) DESC, MAX(sale.occurred_at) DESC
        LIMIT :limit
        """
    )
    suspend fun frequentlyBoughtWith(pharmacyId: String, medicineId: String, limit: Int): List<String>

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

    /** Локальная чистка чеков сотрудника после его удаления на сервере. */
    @Query("DELETE FROM sale_items WHERE sale_id IN (SELECT id FROM sales WHERE cashier_id = :cashierId)")
    suspend fun deleteItemsOfCashier(cashierId: String)

    @Query("DELETE FROM sales WHERE cashier_id = :cashierId")
    suspend fun deleteOfCashier(cashierId: String)

    @Query("SELECT * FROM sales WHERE pharmacy_id = :pharmacyId AND needs_review = 1 ORDER BY occurred_at DESC")
    fun observeNeedsReview(pharmacyId: String): Flow<List<SaleEntity>>

    /**
     * Все чеки смены — для Z/X-отчёта. Только чтение, порядок по времени:
     * так отчёт совпадает с бумажной лентой.
     */
    @Query("SELECT * FROM sales WHERE shift_id = :shiftId ORDER BY occurred_at ASC")
    suspend fun salesForShift(shiftId: String): List<SaleEntity>

    /**
     * Чеки кассира за период — запасной путь для чеков, созданных старым APK,
     * когда shift_id ещё не писался. Время открытия смены отсекает прошлые смены.
     */
    @Query(
        """SELECT * FROM sales
           WHERE cashier_id = :cashierId AND occurred_at >= :fromMillis
           ORDER BY occurred_at ASC""",
    )
    suspend fun salesForCashierSince(cashierId: String, fromMillis: Long): List<SaleEntity>



}
