package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.PharmacyEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PharmacyDao {

    @Query("SELECT * FROM pharmacies WHERE is_active = 1 ORDER BY created_at ASC, name ASC")
    fun observeAll(): Flow<List<PharmacyEntity>>

    @Query("SELECT * FROM pharmacies WHERE is_active = 1 ORDER BY created_at ASC, name ASC")
    suspend fun getAll(): List<PharmacyEntity>

    @Query("SELECT * FROM pharmacies WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): PharmacyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pharmacy: PharmacyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PharmacyEntity>)

    @Query("SELECT COUNT(*) FROM pharmacies")
    suspend fun count(): Int
}
