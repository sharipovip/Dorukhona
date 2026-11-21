package com.darmon.app.core.returns

/** Предохранитель для текущей модели возвратов, не заменяет серверные проверки. */
object ReturnSafety {
    fun samePharmacy(salePharmacyId: String, activePharmacyId: String): Boolean =
        salePharmacyId.isNotBlank() && salePharmacyId == activePharmacyId

    fun undiscounted(saleDiscount: Long, subtotal: Long, total: Long, lineDiscounts: List<Long>): Boolean =
        saleDiscount == 0L && subtotal <= total && lineDiscounts.all { it == 0L }

    fun uniqueMedicines(ids: List<String>): Boolean = ids.distinct().size == ids.size
}
