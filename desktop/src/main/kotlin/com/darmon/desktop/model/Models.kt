package com.darmon.desktop.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Числа из PostgREST приходят по-разному: `numeric` обычно числом, но при
 * больших значениях или в отдельных версиях — строкой. Поэтому деньги и
 * количества читаем через [JsonElement] и приводим сами: приложение не должно
 * падать из-за того, что сервер прислал `"12.50"` вместо `12.5`.
 */
fun JsonElement?.dbl(): Double {
    val e = this ?: return 0.0
    if (e is JsonNull) return 0.0
    val p = e as? JsonPrimitive ?: return 0.0
    return p.content.trim().replace(" ", "").replace(",", ".").toDoubleOrNull() ?: 0.0
}

fun JsonElement?.text(): String? {
    val e = this ?: return null
    if (e is JsonNull) return null
    return (e as? JsonPrimitive)?.content
}

@Serializable
data class AuthResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val user: AuthUser? = null,
    @SerialName("error_description") val errorDescription: String? = null,
    @SerialName("msg") val msg: String? = null,
)

@Serializable
data class AuthUser(val id: String, val email: String? = null)

@Serializable
data class StaffRow(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("org_id") val orgId: String? = null,
    @SerialName("pharmacy_id") val pharmacyId: String? = null,
    @SerialName("full_name") val fullName: String = "",
    val role: String = "cashier",
    @SerialName("is_active") val isActive: Boolean = true,
)

@Serializable
data class OrgRow(val id: String, val name: String)

@Serializable
data class PharmacyRow(
    val id: String,
    val name: String = "",
    val address: String? = null,
)

@Serializable
data class SaleRow(
    val id: String,
    @SerialName("occurred_at") val occurredAt: String = "",
    @SerialName("total_amount") val totalAmount: JsonElement? = null,
    @SerialName("payment_method") val paymentMethod: String? = null,
    @SerialName("receipt_no") val receiptNo: String? = null,
    @SerialName("cashier_id") val cashierId: String? = null,
)

@Serializable
data class MedicineRef(
    @SerialName("name_tg") val nameTg: String? = null,
    @SerialName("name_ru") val nameRu: String? = null,
)

@Serializable
data class StockRow(
    @SerialName("medicine_id") val medicineId: String? = null,
    val quantity: JsonElement? = null,
    @SerialName("retail_price") val retailPrice: JsonElement? = null,
    @SerialName("min_threshold") val minThreshold: JsonElement? = null,
    val medicines: MedicineRef? = null,
) {
    val name: String
        get() = medicines?.nameTg?.takeIf { it.isNotBlank() }
            ?: medicines?.nameRu?.takeIf { it.isNotBlank() }
            ?: "—"

    /** Деньги в базе — в сомони, количество — в упаковках. */
    val qty: Double get() = quantity.dbl()
    val price: Double get() = retailPrice.dbl()
    val stockValue: Double get() = qty * price
    val isLow: Boolean get() = qty <= minThreshold.dbl()
}

@Serializable
data class RpcResult(val ok: Boolean = false)

/** One Cloudflare response replaces the three dashboard REST calls. */
@Serializable
data class DirectorDashboardPayload(
    val sales: List<SaleRow> = emptyList(),
    val stock: List<StockRow> = emptyList(),
    val staff: List<StaffRow> = emptyList(),
    @SerialName("server_time") val serverTime: String? = null,
    val source: String? = null,
)

/**
 * Смена в ПК-версии — только чтение.
 *
 * Поле `total_amount` в `sales` — сумма в сомони (numeric). В отличие от
 * Android, где деньги лежат в минорных единицах, здесь значения дробные,
 * поэтому считаем через [dbl] и печатаем с двумя знаками.
 */
@Serializable
data class ShiftRow(
    val id: String,
    @SerialName("cashier_id") val cashierId: String? = null,
    @SerialName("opened_at") val openedAt: String = "",
    @SerialName("closed_at") val closedAt: String? = null,
    @SerialName("opening_cash") val openingCash: JsonElement? = null,
    @SerialName("closing_cash_actual") val closingCashActual: JsonElement? = null,
) {
    val isOpen: Boolean get() = closedAt.isNullOrBlank()
    val openingCashValue: Double get() = openingCash.dbl()
    val closingCashValue: Double get() = closingCashActual.dbl()
}

/** Одна смена вместе с её чеками и возвратами — данные для Z-отчёта. */
data class ShiftBundle(
    val shift: ShiftRow,
    val cashierName: String,
    val sales: List<SaleRow>,
    val returns: List<ReturnRow>,
)

/** Возврат покупателя — читается как есть, ничего не меняет. */
@Serializable
data class ReturnRow(
    val id: String,
    @SerialName("shift_id") val shiftId: String? = null,
    @SerialName("total_amount") val totalAmount: JsonElement? = null,
    @SerialName("payment_method") val paymentMethod: String? = null,
    @SerialName("occurred_at") val occurredAt: String = "",
) {
    val amount: Double get() = totalAmount.dbl()
}
