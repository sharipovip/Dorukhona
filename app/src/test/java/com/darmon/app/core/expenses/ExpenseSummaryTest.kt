package com.darmon.app.core.expenses

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpenseSummaryTest {
    @Test fun separateExpensesFromFinancingAndUnclassified() {
        val totals = ExpenseSummary.calculate(listOf(
            ExpenseSummaryInput("operating", 100), ExpenseSummaryInput("loan_interest", 20),
            ExpenseSummaryInput("principal_repayment", 300), ExpenseSummaryInput("borrowing_received", 500),
            ExpenseSummaryInput("debt_repayment", 70), ExpenseSummaryInput("debt_received", 80),
            ExpenseSummaryInput("unclassified", 90), ExpenseSummaryInput("new_unknown_kind", 10),
        ))
        assertEquals(BigInteger.valueOf(100), totals.operatingMinor)
        assertEquals(BigInteger.valueOf(20), totals.interestMinor)
        assertEquals(BigInteger.valueOf(300), totals.principalRepaymentMinor)
        assertEquals(BigInteger.valueOf(500), totals.borrowingReceivedMinor)
        assertEquals(BigInteger.valueOf(70), totals.debtRepaymentMinor)
        assertEquals(BigInteger.valueOf(80), totals.debtReceivedMinor)
        assertEquals(BigInteger.valueOf(100), totals.unclassifiedMinor)
        assertEquals(2, totals.unclassifiedCount)
    }
    @Test fun aggregateCannotOverflowLong() {
        val totals = ExpenseSummary.calculate(listOf(ExpenseSummaryInput("operating", Long.MAX_VALUE), ExpenseSummaryInput("operating", Long.MAX_VALUE)))
        assertEquals("184467440737095516.14", formatExpenseMinor(totals.operatingMinor))
        assertEquals("0.01", formatExpenseMinor(BigInteger.ONE))
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidAmount() { ExpenseSummary.calculate(listOf(ExpenseSummaryInput("operating", -1))) }
}
