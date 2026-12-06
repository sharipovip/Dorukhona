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

    @Query("SELECT * FROM staff WHERE is_active = 1 ORDER BY created_at ASC LIMIT 1")
    suspend fun current(): StaffEntity?

    @Query("SELECT * FROM staff WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): StaffEntity?

    @Query("SELECT * FROM staff WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun byEmail(email: String): StaffEntity?

    @Query("SELECT * FROM staff ORDER BY created_at ASC, full_name ASC")
    fun observeAll(): Flow<List<StaffEntity>>

    @Query("SELECT * FROM staff ORDER BY created_at ASC, full_name ASC")
    suspend fun getAll(): List<StaffEntity>

    @Query("SELECT * FROM staff WHERE is_active = 1 LIMIT 1")
    fun observeCurrent(): Flow<StaffEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(staff: StaffEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<StaffEntity>)

    @Query("UPDATE staff SET is_active = :isActive WHERE id = :id")
    suspend fun setActive(id: String, isActive: Boolean)

    @Query("DELETE FROM staff")
    suspend fun clear()

    /** Локальная чистка после удаления сотрудника на сервере. */
    @Query("DELETE FROM staff WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM shifts WHERE cashier_id = :staffId")
    suspend fun deleteShiftsOf(staffId: String)

    // ---------------------------------------------------------------- смены
    @Query("SELECT * FROM shifts WHERE id = :shiftId LIMIT 1")
    suspend fun shiftById(shiftId: String): ShiftEntity?

    @Query("SELECT * FROM shifts WHERE pharmacy_id = :pharmacyId AND cashier_id = :cashierId AND closed_at IS NULL ORDER BY opened_at DESC LIMIT 1")
    suspend fun openShift(pharmacyId: String, cashierId: String): ShiftEntity?

    @Query("SELECT * FROM shifts WHERE pharmacy_id = :pharmacyId AND cashier_id = :cashierId AND closed_at IS NULL ORDER BY opened_at DESC LIMIT 1")
    fun observeOpenShift(pharmacyId: String, cashierId: String): Flow<ShiftEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShift(shift: ShiftEntity)

    @Query("UPDATE shifts SET closed_at = :closedAt, closing_cash_actual_minor = :actualMinor WHERE id = :id")
    suspend fun closeShift(id: String, closedAt: Long, actualMinor: Long)
}
