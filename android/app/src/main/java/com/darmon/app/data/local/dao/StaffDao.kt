package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.data.local.entity.StaffEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StaffDao {

    @Query("SELECT * FROM staff WHERE is_active = 1 LIMIT 1")
    suspend fun current(): StaffEntity?

    @Query("SELECT * FROM staff WHERE is_active = 1 LIMIT 1")
    fun observeCurrent(): Flow<StaffEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(staff: StaffEntity)

    @Query("DELETE FROM staff")
    suspend fun clear()

    // ---------------------------------------------------------------- смены
    @Query("SELECT * FROM shifts WHERE pharmacy_id = :pharmacyId AND cashier_id = :cashierId AND closed_at IS NULL ORDER BY opened_at DESC LIMIT 1")
    suspend fun openShift(pharmacyId: String, cashierId: String): ShiftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShift(shift: ShiftEntity)

    @Query("UPDATE shifts SET closed_at = :closedAt, closing_cash_actual_minor = :actualMinor WHERE id = :id")
    suspend fun closeShift(id: String, closedAt: Long, actualMinor: Long)
}
