package com.darmon.app.data.remote

import com.darmon.app.data.remote.dto.ExpenseRowDto
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class ExpenseRowDtoTest {
    private val row = ExpenseRowDto(
        id = "00000000-0000-0000-0000-000000000001",
        orgId = "00000000-0000-0000-0000-000000000002",
        pharmacyId = "00000000-0000-0000-0000-000000000003",
        createdBy = "00000000-0000-0000-0000-000000000004",
        category = "Барқ", note = "", amountMinor = 1690,
        occurredAt = "2026-01-01T00:00:00Z", kwhText = "100", tariffText = "0.169",
        cashFlowKind = "operating", periodMonth = "2026-01",
    )

    @Test fun validServerRowIsScopedAndAcknowledged() {
        val entity = row.toEntity(row.orgId, row.pharmacyId)
        assertEquals("synced", entity.syncStatus)
        assertEquals(1690L, entity.amountMinor)
        assertEquals("operating", entity.cashFlowKind)
        assertEquals("2026-01", entity.periodMonth)
        assertEquals(1767225600000L, entity.occurredAt)
    }

    @Test fun foreignAndInvalidRowsAreRejected() {
        expectFailure { row.toEntity("other-org", row.pharmacyId) }
        expectFailure { row.toEntity(row.orgId, "other-pharmacy") }
        expectFailure { row.copy(id = "bad-id").toEntity(row.orgId, row.pharmacyId) }
        expectFailure { row.copy(amountMinor = -1).toEntity(row.orgId, row.pharmacyId) }
        expectFailure { row.copy(tariffText = null).toEntity(row.orgId, row.pharmacyId) }
        expectFailure { row.copy(cashFlowKind = "wrong").toEntity(row.orgId, row.pharmacyId) }
        expectFailure { row.copy(periodMonth = "2026-13").toEntity(row.orgId, row.pharmacyId) }
    }

    private fun expectFailure(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
