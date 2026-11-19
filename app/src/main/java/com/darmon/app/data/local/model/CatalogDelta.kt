package com.darmon.app.data.local.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Формат недельной дельты каталога (генерирует tools/catalog/pipeline.py).
 * Одна строка = одна операция.
 */
@Serializable
data class DeltaOperation(
    val op: String,                       // "upsert" | "delete"
    val reason: String? = null,           // new | changed | removed
    val id: String,
    val data: MedicineJson? = null,
)

@Serializable
data class MedicineJson(
    val id: String,
    @SerialName("external_key") val externalKey: String? = null,
    // name_tg намеренно с дефолтом: для операции delete сервер может прислать
    // усечённый объект (только id). Полноту проверяет pipeline и applyDelta.
    @SerialName("name_tg") val nameTg: String = "",
    @SerialName("name_ru") val nameRu: String? = null,
    @SerialName("name_en") val nameEn: String? = null,
    @SerialName("search_name") val searchName: String = "",
    @SerialName("active_ingredient_tg") val activeIngredientTg: String? = null,
    @SerialName("active_ingredient_ru") val activeIngredientRu: String? = null,
    val dosage: String? = null,
    @SerialName("dosage_form_tg") val dosageFormTg: String? = null,
    @SerialName("dosage_form_ru") val dosageFormRu: String? = null,
    @SerialName("description_tg") val descriptionTg: String? = null,
    @SerialName("description_ru") val descriptionRu: String? = null,
    val manufacturer: String? = null,
    val country: String? = null,
    val barcode: String? = null,
    @SerialName("registry_number") val registryNumber: String? = null,
    @SerialName("analog_group_id") val analogGroupId: String? = null,
    val unit: String = "дона",
    @SerialName("is_prescription") val isPrescription: Boolean = false,
    @SerialName("is_verified") val isVerified: Boolean = true,
    @SerialName("image_url") val imageUrl: String? = null,
    /** Категория для покупателя без рецепта (см. core/catalog/MedCategories). */
    @SerialName("category_key") val categoryKey: String? = null,
    @SerialName("is_otc") val isOtc: Boolean = true,
    @SerialName("dose_mg") val doseMg: Double = 0.0,
)

/** Манифест каталога — ответ шлюза GET /v1/catalog/manifest */
@Serializable
data class CatalogManifest(
    val version: String,
    @SerialName("built_at") val builtAt: String? = null,
    @SerialName("medicines_count") val medicinesCount: Int = 0,
    val snapshot: CatalogFile? = null,
    val sqlite: CatalogFile? = null,
    val delta: CatalogDelta? = null,
)

@Serializable
data class CatalogFile(
    val key: String? = null,
    val bytes: Long = 0,
    val sha256: String? = null,
    val url: String? = null,
)

@Serializable
data class CatalogDelta(
    @SerialName("from_version") val fromVersion: String? = null,
    val key: String? = null,
    val ops: Int = 0,
    val bytes: Long = 0,
    val sha256: String? = null,
    val url: String? = null,
)
