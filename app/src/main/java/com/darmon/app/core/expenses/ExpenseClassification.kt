package com.darmon.app.core.expenses

import java.time.YearMonth
import java.time.format.DateTimeParseException

/** Категория и экономический смысл операции независимы друг от друга. */
enum class ExpenseClassification(val code: String, val affectsProfit: Boolean, val inflow: Boolean) {
    OPERATING("operating", true, false),
    LOAN_INTEREST("loan_interest", true, false),
    PRINCIPAL_REPAYMENT("principal_repayment", false, false),
    BORROWING_RECEIVED("borrowing_received", false, true),
    DEBT_REPAYMENT("debt_repayment", false, false),
    DEBT_RECEIVED("debt_received", false, true);

    companion object {
        fun fromCode(code: String): ExpenseClassification? = entries.firstOrNull { it.code == code }
    }
}

/** Не угадываем тип старых операций; решение принимает бухгалтер. */
object ExpensePeriod {
    fun parseOrNull(text: String): String? {
        val value = text.trim()
        if (value.isEmpty()) return null
        require(Regex("^[0-9]{4}-(0[1-9]|1[0-2])$").matches(value)) { "expected YYYY-MM" }
        try {
            val parsed = YearMonth.parse(value)
            require(parsed.year in 1..9999)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("invalid month", e)
        }
        return value
    }
}
