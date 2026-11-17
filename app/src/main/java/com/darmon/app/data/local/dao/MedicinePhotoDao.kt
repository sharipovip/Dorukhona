package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.MedicinePhotoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicinePhotoDao {

    @Query("SELECT * FROM medicine_photos WHERE medicine_id = :medicineId LIMIT 1")
    suspend fun get(medicineId: String): MedicinePhotoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(photo: MedicinePhotoEntity)

    @Query("SELECT * FROM medicine_photos WHERE medicine_id = :medicineId LIMIT 1")
    fun observe(medicineId: String): Flow<MedicinePhotoEntity?>

    /** Фото, которые ещё не выгрузились в Storage (нет remote_url, но есть локальный файл). */
    @Query("SELECT * FROM medicine_photos WHERE remote_url IS NULL AND local_path IS NOT NULL")
    suspend fun pendingSync(): List<MedicinePhotoEntity>

    @Query("DELETE FROM medicine_photos WHERE medicine_id = :medicineId")
    suspend fun delete(medicineId: String)
}
