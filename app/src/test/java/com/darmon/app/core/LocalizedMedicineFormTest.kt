package com.darmon.app.core

import com.darmon.app.data.local.entity.MedicineEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalizedMedicineFormTest {
    @Test fun keepsFormAsInCatalogForBothLanguages() {
        val medicine = MedicineEntity(id = "test", nameTg = "Парацетамол",
            dosageFormTg = "таблетки", dosageFormRu = "таблетки")
        assertEquals("таблетки", medicine.localizedForm(AppLocale.TAJIK))
        assertEquals("таблетки", medicine.localizedForm(AppLocale.RUSSIAN))
    }

    @Test fun preservesOriginalFormAndEmptyValue() {
        val base = MedicineEntity(id = "test", nameTg = "МНН")
        assertEquals("капсулы", base.copy(dosageFormTg = "капсулы").localizedForm(AppLocale.TAJIK))
        assertNull(base.localizedForm(AppLocale.TAJIK))
    }
}
