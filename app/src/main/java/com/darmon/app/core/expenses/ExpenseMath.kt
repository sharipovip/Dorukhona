package com.darmon.app.core.expenses

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Расчёты будущего журнала расходов. Денежный итог — целые дирамы/тийины
 * (1 сомони = 100). Используется в локальном прототипе экрана расходов.
 *
 * Значения принимаются строками, чтобы не терять точность как у Double.
 * Пустые, отрицательные, экспоненциальные и слишком точные значения отклоняются.
 */
object ExpenseMath {
    private val decimalPattern = Regex("^[0-9]+(?:[.,][0-9]+)?$")
    private val hundred = BigDecimal.valueOf(100)

    private fun decimal(text: String, maxFraction: Int): BigDecimal {
        val value = text.trim()
        require(value.length <= 32 && decimalPattern.matches(value)) { "invalid decimal" }
        val normalized = value.replace(',', '.')
        val fraction = normalized.substringAfter('.', "")
        require(fraction.length <= maxFraction) { "too many decimal places" }
        return BigDecimal(normalized)
    }

    private fun toMinor(amount: BigDecimal): Long = amount.multiply(hundred)
        .setScale(0, RoundingMode.HALF_UP).longValueExact()

    /** Сумма в сомони, максимум две цифры после запятой. */
    fun amountMinor(amount: String): Long = toMinor(decimal(amount, 2))

    /** True for a positive tariff with up to four decimal places. */
    fun isValidElectricityTariff(tariff: String): Boolean =
        runCatching { decimal(tariff, 4).signum() > 0 }.getOrDefault(false)

    /** кВт·ч (до 3 знаков) × тариф в сомони за кВт·ч (до 4 знаков). */
    fun electricityMinor(kwh: String, tariff: String): Long =
        toMinor(decimal(kwh, 3).multiply(decimal(tariff, 4)))

    /** Если введены показания счётчика: текущее не может быть меньше предыдущего. */
    fun electricityFromReadingsMinor(previous: String, current: String, tariff: String): Long {
        val before = decimal(previous, 3)
        val after = decimal(current, 3)
        require(after >= before) { "current reading is less than previous" }
        return toMinor(after.subtract(before).multiply(decimal(tariff, 4)))
    }
}

/** Для будущих отчётов: движение денег и расходы на прибыль — не одно и то же.
 * Признание и классификацию конкретных операций должен подтвердить бухгалтер.
 */
enum class ExpenseCashFlowKind {
    OPERATING_EXPENSE,
    LOAN_INTEREST,
    LOAN_PRINCIPAL_REPAYMENT,
    BORROWED_FUNDS_RECEIVED,
}
