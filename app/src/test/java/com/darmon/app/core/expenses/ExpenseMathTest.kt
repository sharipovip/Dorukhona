package com.darmon.app.core.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExpenseMathTest {
    @Test fun validatesPositiveElectricityTariffWithoutFloatingPoint() {
        assertTrue(ExpenseMath.isValidElectricityTariff("0.0001"))
        assertTrue(ExpenseMath.isValidElectricityTariff("4,25"))
        assertFalse(ExpenseMath.isValidElectricityTariff("0"))
        assertFalse(ExpenseMath.isValidElectricityTariff("-1"))
        assertFalse(ExpenseMath.isValidElectricityTariff("1.23456"))
    }

    @Test fun amountUsesMinorUnitsAndComma() {
        assertEquals(12345L, ExpenseMath.amountMinor("123,45"))
        assertEquals(0L, ExpenseMath.amountMinor("0"))
    }

    @Test fun electricityUsesExactDecimalAndRoundsOnce() {
        assertEquals(1690L, ExpenseMath.electricityMinor("100", "0.169"))
        assertEquals(1L, ExpenseMath.electricityMinor("0.5", "0.01"))
        assertEquals(1235L, ExpenseMath.electricityMinor("10", "1,2345"))
    }

    @Test fun meterReadingsUseDifference() {
        assertEquals(1690L, ExpenseMath.electricityFromReadingsMinor("1200", "1300", "0.169"))
    }

    @Test fun rejectsInvalidNumbersAndMeterRollback() {
        listOf("", "-1", "NaN", "1e2", "1.001", "1,2,3").forEach {
            expectFailure { ExpenseMath.amountMinor(it) }
        }
        expectFailure { ExpenseMath.electricityMinor("1.0001", "0.1") }
        expectFailure { ExpenseMath.electricityMinor("1", "0.00001") }
        expectFailure { ExpenseMath.electricityFromReadingsMinor("20", "19", "1") }
        expectFailure { ExpenseMath.amountMinor("99999999999999999999999999999999") }
    }

    private fun expectFailure(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) {
        } catch (_: ArithmeticException) { }
    }
}
