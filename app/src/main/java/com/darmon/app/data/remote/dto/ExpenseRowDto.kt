package com.darmon.app.data.remote.dto

import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.core.expenses.ExpenseClassification
import com.darmon.app.core.expenses.ExpensePeriod
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

@Serializable
data class ExpenseRowDto(
    val id: String,
    @SerialName("org_id") val orgId: String,
    @SerialName("pharmacy_id") val pharmacyId: String,
    @SerialName("created_by") val createdBy: String,
    val category: String,
    val note: String,
    @SerialName("amount_minor") val amountMinor: Long,
    @SerialName("occurred_at") val occurredAt: String,
    @SerialName("kwh_text") val kwhText: String? = null,
    @SerialName("tariff_text") val tariffText: String? = null,
    @SerialName("cash_flow_kind") val cashFlowKind: String,
    @SerialName("period_month") val periodMonth: String?,
) {
    /** Невалидные или чужие строки не должны попадать в локальную базу. */
    fun toEntity(expectedOrg: String, expectedPharmacy: String): ExpenseEntity {
        require(orgId == expectedOrg && pharmacyId == expectedPharmacy)
        listOf(id, orgId, pharmacyId, createdBy).forEach { value ->
            require(UUID.fromString(value).toString() == value)
        }
        require(category.isNotBlank() && category.length <= 100 && note.length <= 500 && amountMinor > 0)
        require((kwhText == null) == (tariffText == null))
        require((kwhText?.length ?: 0) <= 32 && (tariffText?.length ?: 0) <= 32)
        require(cashFlowKind == "unclassified" || ExpenseClassification.fromCode(cashFlowKind) != null)
        require(periodMonth == null || ExpensePeriod.parseOrNull(periodMonth) == periodMonth)
        val millis = Instant.parse(occurredAt).toEpochMilli()
        return ExpenseEntity(id, orgId, pharmacyId, createdBy, category, note, amountMinor, millis, kwhText, tariffText, "synced", cashFlowKind, periodMonth)
    }
}
