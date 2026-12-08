package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.SaleReturnEntity
import com.darmon.app.data.local.entity.SaleReturnItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReturnsDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReturn(item: SaleReturnEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<SaleReturnItemEntity>)

    /** Все возвраты аптеки — для списка в разделе «Возвраты». */
    @Query(
        """
        SELECT * FROM sale_returns
        WHERE pharmacy_id = :pharmacyId
        ORDER BY occurred_at DESC
        LIMIT :limit
        """
    )
    fun observeRecent(pharmacyId: String, limit: Int = 100): Flow<List<SaleReturnEntity>>

    @Query("SELECT * FROM sale_returns WHERE sale_id = :saleId ORDER BY occurred_at DESC")
    suspend fun bySaleId(saleId: String): List<SaleReturnEntity>

    @Query("SELECT * FROM sale_return_items WHERE return_id = :returnId")
    suspend fun items(returnId: String): List<SaleReturnItemEntity>

    @Query("SELECT * FROM sale_return_items WHERE return_id IN (:returnIds)")
    suspend fun itemsForReturns(returnIds: List<String>): List<SaleReturnItemEntity>

    /**
     * Сколько уже возвращено по каждой позиции конкретной продажи.
     * Нужно, чтобы нельзя было вернуть больше, чем продано:
     * при повторном открытии чека оставшееся число уже посчитано.
     */
    @Query(
        """
        SELECT COALESCE(SUM(i.quantity_milli), 0) FROM sale_return_items i
        JOIN sale_returns r ON r.id = i.return_id
        WHERE r.sale_id = :saleId AND i.medicine_id = :medicineId
        """
    )
    suspend fun returnedQtyFor(saleId: String, medicineId: String): Long

    @Query("SELECT COUNT(*) FROM sale_returns WHERE pharmacy_id = :pharmacyId")
    suspend fun countForPharmacy(pharmacyId: String): Int

    /**
     * Возвраты смены для Z-отчёта.
     *
     * Берём возвраты с этим shift_id; если у старой записи shift_id пуст —
     * добавляем возвраты этого кассира после открытия смены. Возврат уменьшает
     * кассу, поэтому без него отчёт не сойдётся.
     */
    @Query(
        """SELECT * FROM sale_returns
           WHERE shift_id = :shiftId
              OR (shift_id IS NULL AND cashier_id = :cashierId AND occurred_at >= :fromMillis)
           ORDER BY occurred_at ASC""",
    )
    suspend fun forShift(shiftId: String, cashierId: String, fromMillis: Long): List<SaleReturnEntity>

}
