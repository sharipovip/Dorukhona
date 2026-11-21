package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.ElectricitySettingsEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ElectricitySettingsDao {
    @Query("SELECT * FROM local_electricity_settings WHERE org_id = :orgId AND pharmacy_id = :pharmacyId LIMIT 1")
    fun observe(orgId: String, pharmacyId: String): Flow<ElectricitySettingsEntity?>

    @Query("SELECT * FROM local_electricity_settings WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'pending' LIMIT 1")
    suspend fun pending(orgId: String, pharmacyId: String): ElectricitySettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(settings: ElectricitySettingsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRemote(settings: ElectricitySettingsEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPulledIfMissing(settings: ElectricitySettingsEntity): Long

    @Query("UPDATE local_electricity_settings SET tariff_text = :tariffText, updated_by = :updatedBy, updated_at = :updatedAt, sync_status = 'synced' WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'synced'")
    suspend fun updatePulledIfAlreadySynced(orgId: String, pharmacyId: String, tariffText: String, updatedBy: String, updatedAt: Long): Int

    @Query("UPDATE local_electricity_settings SET sync_status = 'synced' WHERE org_id = :orgId AND pharmacy_id = :pharmacyId AND sync_status = 'pending' AND updated_at = :localUpdatedAt")
    suspend fun markSynced(orgId: String, pharmacyId: String, localUpdatedAt: Long): Int
}
