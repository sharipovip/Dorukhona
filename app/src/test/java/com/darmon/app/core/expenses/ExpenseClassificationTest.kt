package com.darmon.app.core.expenses

import org.junit.Assert.*
import org.junit.Test

class ExpenseClassificationTest {
    @Test fun principalAndLoansAreNotProfitOrExpense() {
        assertFalse(ExpenseClassification.PRINCIPAL_REPAYMENT.affectsProfit)
        assertFalse(ExpenseClassification.BORROWING_RECEIVED.affectsProfit)
        assertFalse(ExpenseClassification.DEBT_REPAYMENT.affectsProfit)
        assertFalse(ExpenseClassification.DEBT_RECEIVED.affectsProfit)
        assertTrue(ExpenseClassification.OPERATING.affectsProfit)
        assertTrue(ExpenseClassification.LOAN_INTEREST.affectsProfit)
        assertNull(ExpenseClassification.fromCode("unclassified"))
    }
    @Test fun periodIsOptionalAndStrict() {
        assertNull(ExpensePeriod.parseOrNull(" "))
        assertEquals("2026-11", ExpensePeriod.parseOrNull(" 2026-11 "))
        for (text in listOf("2026-00", "2026-13", "2026-1", "0000-01", "11-2026", "2026-11-01")) {
            try { ExpensePeriod.parseOrNull(text); fail("Expected invalid period: $text") }
            catch (_: IllegalArgumentException) { }
        }
    }
}
