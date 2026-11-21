package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

/** Branch-local tariff defaults with a pending state for offline-safe server sync. */
@Entity(
    tableName = "local_electricity_settings",
    primaryKeys = ["org_id", "pharmacy_id"],
)
data class ElectricitySettingsEntity(
    @ColumnInfo(name = "org_id") val orgId: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "tariff_text") val tariffText: String,
    @ColumnInfo(name = "updated_by") val updatedBy: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "sync_status", defaultValue = "'pending'") val syncStatus: String = "pending",
)
