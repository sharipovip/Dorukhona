package com.darmon.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Контракт обмена с шлюзом (Cloudflare Worker или локальный мок).
 * ВАЖНО: это тот же формат, что отдаёт tools/mock-worker/server.py.
 */

// ------------------------------------------------------------------- отправка
@Serializable
data class PushRequest(
    @SerialName("device_id") val deviceId: String,
    @SerialName("app_version") val appVersion: String? = null,
    val ops: List<SyncOperationDto>,
)

@Serializable
data class SyncOperationDto(
    @SerialName("client_uuid") val clientUuid: String,
    val type: String,                       // sale | shift_open | shift_close | stock_receipt | write_off | stocktake | sale_return | medicine_upsert
    @SerialName("occurred_at") val occurredAt: String,
    /** содержимое чека/движения «как есть» — сервер валидирует и применяет */
    val payload: JsonObject,
)

@Serializable
data class PushResponse(
    @SerialName("server_time") val serverTime: String? = null,
    val applied: List<AppliedOpDto> = emptyList(),
    val duplicates: List<DuplicateOpDto> = emptyList(),
    val rejected: List<RejectedOpDto> = emptyList(),
    val summary: PushSummaryDto? = null,
)

@Serializable
data class AppliedOpDto(
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("server_id") val serverId: String? = null,
)

@Serializable
data class DuplicateOpDto(
    @SerialName("client_uuid") val clientUuid: String,
    val note: String? = null,
)

@Serializable
data class RejectedOpDto(
    @SerialName("client_uuid") val clientUuid: String,
    val reason: String? = null,
)

@Serializable
data class PushSummaryDto(
    val sent: Int = 0,
    val applied: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
)

// ------------------------------------------------------------------ получение
@Serializable
data class PullResponse(
    val since: String? = null,
    @SerialName("server_time") val serverTime: String? = null,
    val cursor: PullCursorDto? = null,
    val tables: PullTablesDto = PullTablesDto(),
)

@Serializable
data class PullCursorDto(
    val offset: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    /** Stable (server_updated_at|id) cursor for the next page. */
    val next: String? = null,
)

@Serializable
data class PullTablesDto(
    val inventory: List<InventoryRowDto> = emptyList(),
)

/**
 * Остаток с сервера. Числа приходят то строкой, то числом (numeric в JSON),
 * поэтому разбираем через JsonPrimitive — так принимаем оба вида и не теряем
 * точность, как случилось бы с Double.
 */
@Serializable
data class InventoryRowDto(
    val id: String? = null,
    @SerialName("medicine_id") val medicineId: String? = null,
    @SerialName("medicine_key") val medicineKey: String? = null,
    @SerialName("name_tg") val nameTg: String? = null,
    val quantity: JsonPrimitive? = null,
    @SerialName("retail_price") val retailPrice: JsonPrimitive? = null,
    @SerialName("min_threshold") val minThreshold: JsonPrimitive? = null,
    @SerialName("purchase_price") val purchasePrice: JsonPrimitive? = null,
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)
