package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Локальный журнал. Отправка на сервер экспериментальная и доступна только в debug-сборке. */
@Entity(tableName = "local_expenses", indices = [Index(value = ["org_id", "pharmacy_id", "occurred_at"])])
data class ExpenseEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "org_id") val orgId: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "created_by") val createdBy: String,
    val category: String,
    val note: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "kwh_text") val kwhText: String?,
    @ColumnInfo(name = "tariff_text") val tariffText: String?,
    @ColumnInfo(name = "sync_status", defaultValue = "'pending'") val syncStatus: String = "pending",
    @ColumnInfo(name = "cash_flow_kind", defaultValue = "'unclassified'") val cashFlowKind: String = "unclassified",
    @ColumnInfo(name = "period_month") val periodMonth: String? = null,
)
