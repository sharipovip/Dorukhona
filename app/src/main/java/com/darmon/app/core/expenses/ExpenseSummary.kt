package com.darmon.app.core.expenses

import java.math.BigInteger

/** Не финансовая отчётность: итоги по выбранным пользователем видам записей. */
data class ExpenseSummaryInput(val kind: String, val amountMinor: Long)

data class ExpenseSummary(
    val operatingMinor: BigInteger,
    val interestMinor: BigInteger,
    val principalRepaymentMinor: BigInteger,
    val debtRepaymentMinor: BigInteger,
    val borrowingReceivedMinor: BigInteger,
    val debtReceivedMinor: BigInteger,
    val unclassifiedMinor: BigInteger,
    val unclassifiedCount: Int,
) {
    companion object {
        fun calculate(rows: Iterable<ExpenseSummaryInput>): ExpenseSummary {
            val totals = mutableMapOf<ExpenseClassification, BigInteger>()
            var unknown = BigInteger.ZERO
            var unknownCount = 0
            for (row in rows) {
                require(row.amountMinor > 0) { "invalid amount" }
                val amount = BigInteger.valueOf(row.amountMinor)
                val type = ExpenseClassification.fromCode(row.kind)
                if (type == null) {
                    unknown += amount
                    unknownCount = Math.addExact(unknownCount, 1)
                } else totals[type] = (totals[type] ?: BigInteger.ZERO) + amount
            }
            fun total(kind: ExpenseClassification) = totals[kind] ?: BigInteger.ZERO
            return ExpenseSummary(total(ExpenseClassification.OPERATING), total(ExpenseClassification.LOAN_INTEREST),
                total(ExpenseClassification.PRINCIPAL_REPAYMENT), total(ExpenseClassification.DEBT_REPAYMENT),
                total(ExpenseClassification.BORROWING_RECEIVED), total(ExpenseClassification.DEBT_RECEIVED),
                unknown, unknownCount)
        }
    }
}

/** Суммы могут превысить Long при подсчёте многих записей. */
fun formatExpenseMinor(amount: BigInteger): String {
    require(amount.signum() >= 0)
    val parts = amount.divideAndRemainder(BigInteger.valueOf(100))
    return "${parts[0]}.${parts[1].toString().padStart(2, '0')}"
}
