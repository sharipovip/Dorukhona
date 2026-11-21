package com.darmon.app.data.remote

import com.darmon.app.data.local.entity.ExpenseEntity
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseRpcBodyTest {
    @Test fun bodyContainsStableFieldsAndNeverTrustsClientAuthor() {
        val expense = ExpenseEntity("id-1", "org-1", "pharmacy-1", "staff-1", "Барқ", "", 1690, 0, "100", "0.169")
        val payload = expenseRpcBody(expense)
        assertEquals("id-1", payload["p_id"]!!.jsonPrimitive.content)
        assertEquals("pharmacy-1", payload["p_pharmacy_id"]!!.jsonPrimitive.content)
        assertEquals("1690", payload["p_amount_minor"]!!.jsonPrimitive.content)
        assertEquals("1970-01-01T00:00:00Z", payload["p_occurred_at"]!!.jsonPrimitive.content)
        assertFalse(payload.containsKey("created_by"))
        assertEquals("staff-1", payload["p_expected_staff_id"]!!.jsonPrimitive.content)
        assertFalse(payload.containsKey("org_id"))
        assertFalse(payload.containsKey("token"))
        assertEquals("unclassified", payload["p_cash_flow_kind"]!!.jsonPrimitive.content)
        assertTrue(payload["p_period_month"] is JsonNull)
        val classified = expense.copy(cashFlowKind = "principal_repayment", periodMonth = "2026-01")
        assertEquals("principal_repayment", expenseRpcBody(classified)["p_cash_flow_kind"]!!.jsonPrimitive.content)
        assertEquals("2026-01", expenseRpcBody(classified)["p_period_month"]!!.jsonPrimitive.content)
        assertEquals(payload, expenseRpcBody(expense))
    }

    @Test fun nonEnergyUsesExplicitNulls() {
        val expense = ExpenseEntity("id", "org", "pharmacy", "staff", "Об", "", 100, 0, null, null)
        val payload = expenseRpcBody(expense)
        assertTrue(payload["p_kwh_text"] is JsonNull)
        assertTrue(payload["p_tariff_text"] is JsonNull)
    }
}
