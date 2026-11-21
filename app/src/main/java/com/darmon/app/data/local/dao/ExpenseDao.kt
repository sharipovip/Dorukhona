package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.ExpenseEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM local_expenses WHERE org_id = :orgId AND pharmacy_id = :pharmacyId ORDER BY occurred_at DESC, id DESC")
    fun observe(orgId: String, pharmacyId: String): Flow<List<ExpenseEntity>>

    /** Отправлять только записи текущего директора и организации. */
    @Query("SELECT * FROM local_expenses WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND created_by = :staffId AND sync_status = 'pending' ORDER BY occurred_at, id LIMIT :limit")
    suspend fun pending(orgId: String, pharmacyId: String, staffId: String, limit: Int): List<ExpenseEntity>

    @Query("UPDATE local_expenses SET sync_status = 'synced' WHERE id = :id AND org_id = :orgId AND created_by = :staffId AND sync_status = 'pending'")
    suspend fun markSynced(id: String, orgId: String, staffId: String): Int

    @Query("SELECT * FROM local_expenses WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): ExpenseEntity?

    /** Не затирает локальную запись, даже если совпал UUID. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRemote(expense: ExpenseEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(expense: ExpenseEntity)
}
