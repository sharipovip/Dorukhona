package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.LoyaltyAccrualEntity

@Dao
interface LoyaltyAccrualDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: LoyaltyAccrualEntity)

    @Query("SELECT * FROM loyalty_accrual_outbox WHERE pharmacy_id=:pharmacyId AND status IN ('pending','error') AND next_attempt_at <= :now ORDER BY occurred_at LIMIT :limit")
    suspend fun pending(pharmacyId: String, now: Long, limit: Int): List<LoyaltyAccrualEntity>

    @Query("DELETE FROM loyalty_accrual_outbox WHERE operation_id=:id")
    suspend fun markSynced(id: String)

    @Query("UPDATE loyalty_accrual_outbox SET status='error',last_error=:error,next_attempt_at=:retryAt WHERE operation_id=:id")
    suspend fun markError(id: String,error: String,retryAt: Long)

    @Query("SELECT COUNT(*) FROM loyalty_accrual_outbox WHERE pharmacy_id=:pharmacyId AND status IN ('pending','error')")
    suspend fun pendingCount(pharmacyId: String): Int

    @Query("UPDATE loyalty_accrual_outbox SET status='pending' WHERE status='in_flight'")
    suspend fun resetInFlight()

    @Query("UPDATE loyalty_accrual_outbox SET status='in_flight' WHERE operation_id=:id")
    suspend fun markInFlight(id: String)
}
