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
    /** Batch rows are returned together with the inventory page so FEFO data is not lost. */
    val batches: List<InventoryBatchRowDto> = emptyList(),
    /** Organization-owned custom medicines are returned separately from the published catalog. */
    val medicines: List<MedicineRowDto> = emptyList(),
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
    @SerialName("nearest_expiry") val nearestExpiry: String? = null,
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)

@Serializable
data class InventoryBatchRowDto(
    val id: String? = null,
    @SerialName("medicine_id") val medicineId: String? = null,
    @SerialName("batch_number") val batchNumber: String? = null,
    @SerialName("expiry_date") val expiryDate: String? = null,
    val quantity: JsonPrimitive? = null,
    @SerialName("purchase_price") val purchasePrice: JsonPrimitive? = null,
    @SerialName("retail_price") val retailPrice: JsonPrimitive? = null,
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)

/** The subset of medicines needed to hydrate organization-owned catalog entries on another device. */
@Serializable
data class MedicineRowDto(
    val id: String? = null,
    @SerialName("external_key") val externalKey: String? = null,
    @SerialName("name_tg") val nameTg: String? = null,
    @SerialName("name_ru") val nameRu: String? = null,
    @SerialName("name_en") val nameEn: String? = null,
    @SerialName("search_name") val searchName: String? = null,
    @SerialName("active_ingredient_tg") val activeIngredientTg: String? = null,
    @SerialName("active_ingredient_ru") val activeIngredientRu: String? = null,
    val dosage: String? = null,
    @SerialName("dosage_form_tg") val dosageFormTg: String? = null,
    @SerialName("dosage_form_ru") val dosageFormRu: String? = null,
    val barcode: String? = null,
    @SerialName("analog_group_id") val analogGroupId: String? = null,
    val unit: String? = null,
    @SerialName("is_prescription") val isPrescription: Boolean? = null,
    @SerialName("is_verified") val isVerified: Boolean? = null,
    @SerialName("category_key") val categoryKey: String? = null,
    @SerialName("is_otc") val isOtc: Boolean? = null,
    @SerialName("dose_mg") val doseMg: JsonPrimitive? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Long? = null,
    @SerialName("server_updated_at") val serverUpdatedAt: String? = null,
)
