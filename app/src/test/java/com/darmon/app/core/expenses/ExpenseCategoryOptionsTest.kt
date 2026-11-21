package com.darmon.app.core.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseCategoryOptionsTest {
    @Test fun keepsBuiltInsFirstAndMarksElectricityOnlyForBuiltIn() {
        val options = ExpenseCategoryOptions.build(
            builtInLabels = listOf("Electricity", "Water", "Rent"),
            previouslyUsedLabels = listOf("Tax", "electricity"),
            electricityLabel = "Electricity",
        )
        assertEquals(listOf("Electricity", "Water", "Rent", "Tax"), options.map { it.label })
        assertTrue(options.first().isElectricity)
        assertTrue(options.first().isBuiltIn)
        assertFalse(options.last().isElectricity)
        assertFalse(options.last().isBuiltIn)
    }

    @Test fun trimsAndDeduplicatesWithoutLocaleSensitiveCaseRules() {
        val options = ExpenseCategoryOptions.build(
            builtInLabels = listOf("Water", " Rent "),
            previouslyUsedLabels = listOf(" rent", "Delivery", " DELIVERY ", "Tax"),
            electricityLabel = "Electricity",
            maxRecentCustom = 2,
        )
        assertEquals(listOf("Water", "Rent", "Delivery", "Tax"), options.map { it.label })
    }

    @Test fun ignoresEmptyAndOverlongLabels() {
        val options = ExpenseCategoryOptions.build(
            builtInLabels = listOf("Electricity", " ", "x".repeat(101)),
            previouslyUsedLabels = listOf(" ", "x".repeat(101), "Water"),
            electricityLabel = "Electricity",
        )
        assertEquals(listOf("Electricity", "Water"), options.map { it.label })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnreasonableSuggestionLimit() {
        ExpenseCategoryOptions.build(emptyList(), emptyList(), "", maxRecentCustom = 101)
    }
}
