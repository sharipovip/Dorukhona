package com.darmon.app.data.remote

import com.darmon.app.data.local.entity.ExpenseEntity
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Тело RPC без токена и без назначения автора со стороны клиента.
 * Сервер получает автора и организацию из проверенного профиля auth.uid().
 */
internal fun expenseRpcBody(item: ExpenseEntity): JsonObject = buildJsonObject {
    put("p_id", item.id)
    put("p_pharmacy_id", item.pharmacyId)
    put("p_expected_staff_id", item.createdBy)
    put("p_category", item.category)
    put("p_note", item.note)
    put("p_amount_minor", item.amountMinor)
    put("p_occurred_at", Instant.ofEpochMilli(item.occurredAt).toString())
    put("p_cash_flow_kind", item.cashFlowKind)
    if (item.periodMonth == null) put("p_period_month", JsonNull) else put("p_period_month", item.periodMonth)
    if (item.kwhText == null) put("p_kwh_text", JsonNull) else put("p_kwh_text", item.kwhText)
    if (item.tariffText == null) put("p_tariff_text", JsonNull) else put("p_tariff_text", item.tariffText)
}
