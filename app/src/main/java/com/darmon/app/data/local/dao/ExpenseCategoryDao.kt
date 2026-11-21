package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseCategoryDao {
    @Query("""
        SELECT name FROM local_expense_categories
        WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND is_active = 1
        ORDER BY created_at DESC, normalized_name ASC
    """)
    fun observeActiveNames(orgId: String, pharmacyId: String): Flow<List<String>>

    @Query("""
        SELECT * FROM local_expense_categories
        WHERE org_id = :orgId AND pharmacy_id = :pharmacyId
        ORDER BY is_active DESC, created_at DESC, normalized_name ASC
    """)
    fun observeAll(orgId: String, pharmacyId: String): Flow<List<ExpenseCategoryEntity>>

    @Query("SELECT * FROM local_expense_categories WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'pending' ORDER BY updated_at, id")
    suspend fun pending(orgId: String, pharmacyId: String): List<ExpenseCategoryEntity>

    /** Idempotent for the same normalized label within this pharmacy. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(category: ExpenseCategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRemote(category: ExpenseCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPulledIfMissing(category: ExpenseCategoryEntity): Long

    @Query("UPDATE local_expense_categories SET name = :name, normalized_name = :normalizedName, is_active = :isActive, created_by = :createdBy, created_at = :createdAt, updated_at = :updatedAt, sync_status = 'synced' WHERE id = :id AND org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'synced'")
    suspend fun updatePulledIfAlreadySynced(id: String, orgId: String, pharmacyId: String, name: String, normalizedName: String, isActive: Boolean, createdBy: String, createdAt: Long, updatedAt: Long): Int

    @Query("UPDATE local_expense_categories SET sync_status = 'synced' WHERE id = :id AND org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'pending' AND updated_at = :localUpdatedAt")
    suspend fun markSynced(id: String, orgId: String, pharmacyId: String, localUpdatedAt: Long): Int

    @Query("""
        UPDATE local_expense_categories
        SET name = :name, normalized_name = :normalizedName, updated_at = :updatedAt, sync_status = 'pending'
        WHERE id = :id AND org_id = :orgId AND pharmacy_id = :pharmacyId AND is_active = 1
    """)
    suspend fun rename(id: String, orgId: String, pharmacyId: String, name: String, normalizedName: String, updatedAt: Long): Int

    /** Archive instead of deleting: existing expenses keep their historical label. */
    @Query("UPDATE local_expense_categories SET is_active = 0, updated_at = :updatedAt, sync_status = 'pending' WHERE id = :id AND org_id = :orgId AND pharmacy_id = :pharmacyId AND is_active = 1")
    suspend fun archive(id: String, orgId: String, pharmacyId: String, updatedAt: Long): Int

    @Query("UPDATE local_expense_categories SET is_active = 1, updated_at = :updatedAt, sync_status = 'pending' WHERE id = :id AND org_id = :orgId AND pharmacy_id = :pharmacyId AND is_active = 0")
    suspend fun restore(id: String, orgId: String, pharmacyId: String, updatedAt: Long): Int

    @Query("UPDATE local_expense_categories SET is_active = 1, updated_at = :updatedAt, sync_status = 'pending' WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND normalized_name = :normalizedName AND is_active = 0")
    suspend fun restoreByName(orgId: String, pharmacyId: String, normalizedName: String, updatedAt: Long): Int
}
