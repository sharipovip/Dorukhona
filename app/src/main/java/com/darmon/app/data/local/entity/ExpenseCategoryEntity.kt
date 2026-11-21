package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Custom category scoped to one pharmacy; never implicitly shared across branches. */
@Entity(
    tableName = "local_expense_categories",
    indices = [
        Index(value = ["org_id", "pharmacy_id", "normalized_name"], unique = true),
        Index(value = ["org_id", "pharmacy_id", "created_at"]),
    ],
)
data class ExpenseCategoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "org_id") val orgId: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    val name: String,
    @ColumnInfo(name = "normalized_name") val normalizedName: String,
    @ColumnInfo(name = "created_by") val createdBy: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "is_active", defaultValue = "1") val isActive: Boolean = true,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = createdAt,
    @ColumnInfo(name = "sync_status", defaultValue = "'pending'") val syncStatus: String = "pending",
)
