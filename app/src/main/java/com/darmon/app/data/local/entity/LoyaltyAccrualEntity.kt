package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Outbox for monthly loyalty aggregation, kept apart from SaleEntity and sale payloads. */
@Entity(tableName = "loyalty_accrual_outbox", indices = [Index(value = ["status", "next_attempt_at"])])
data class LoyaltyAccrualEntity(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "customer_id") val customerId: String,
    @ColumnInfo(name = "pharmacy_id") val pharmacyId: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "status", defaultValue = "'pending'") val status: String = SyncStatus.PENDING,
    @ColumnInfo(name = "next_attempt_at", defaultValue = "0") val nextAttemptAt: Long = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
)
