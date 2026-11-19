package com.darmon.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Каталог препаратов — ОТДЕЛЬНАЯ БД (catalog.db).
 *
 * Зачем отдельная база: каталог обновляется снапшотом раз в неделю,
 * а чеки и очередь синхронизации лежат в app.db. Если обновление каталога
 * сорвётся, касса и неотправленные чеки не пострадают.
 *
 * Двуязычность: *_tg обязательны, *_ru — вторые. Поиск идёт по search_name,
 * в котором склеены оба языка (так кассир ищет «парацетамол» и «парасетамол»).
 */
@Entity(
    tableName = "medicines",
    indices = [
        Index(value = ["search_name"]),
        Index(value = ["barcode"]),
        Index(value = ["analog_group_id"]),
        Index(value = ["external_key"], unique = true),
    ],
)
data class MedicineEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "external_key") val externalKey: String? = null,
    @ColumnInfo(name = "name_tg") val nameTg: String,
    @ColumnInfo(name = "name_ru") val nameRu: String? = null,
    @ColumnInfo(name = "name_en") val nameEn: String? = null,
    @ColumnInfo(name = "search_name") val searchName: String = "",
    @ColumnInfo(name = "active_ingredient_tg") val activeIngredientTg: String? = null,
    @ColumnInfo(name = "active_ingredient_ru") val activeIngredientRu: String? = null,
    val dosage: String? = null,
    @ColumnInfo(name = "dosage_form_tg") val dosageFormTg: String? = null,
    @ColumnInfo(name = "dosage_form_ru") val dosageFormRu: String? = null,
    @ColumnInfo(name = "description_tg") val descriptionTg: String? = null,
    @ColumnInfo(name = "description_ru") val descriptionRu: String? = null,
    val manufacturer: String? = null,
    val country: String? = null,
    val barcode: String? = null,
    @ColumnInfo(name = "registry_number") val registryNumber: String? = null,
    @ColumnInfo(name = "analog_group_id") val analogGroupId: String? = null,
    val unit: String = "дона",
    @ColumnInfo(name = "is_prescription") val isPrescription: Boolean = false,
    @ColumnInfo(name = "is_verified") val isVerified: Boolean = true,
    /** Простая категория («дард», «дил», «ҳозима»…) — см. core/catalog/MedCategories.kt */
    @ColumnInfo(name = "category_key") val categoryKey: String? = null,
    /** true — продаётся без рецепта: раздел «бе ретсепт» на кассе. */
    @ColumnInfo(name = "is_otc") val isOtc: Boolean = true,
    /** Наибольшая доза в мг — чтобы сортировать «сначала самое сильное». */
    @ColumnInfo(name = "dose_mg") val doseMg: Double = 0.0,
    @ColumnInfo(name = "image_url") val imageUrl: String? = null,
    val deleted: Boolean = false,
    val version: Long = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0,
)

/** Фармакологическая группа / МНН — то, по чему подбираются аналоги. */
@Entity(tableName = "analog_groups")
data class AnalogGroupEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "name_tg") val nameTg: String,
    @ColumnInfo(name = "name_ru") val nameRu: String? = null,
    @ColumnInfo(name = "name_en") val nameEn: String? = null,
    @ColumnInfo(name = "atc_code") val atcCode: String? = null,
)

/** Проверенные медицинские термины (формы выпуска, единицы, элементы интерфейса). */
@Entity(tableName = "translation_terms")
data class TranslationTermEntity(
    @PrimaryKey val id: String,
    val domain: String,
    @ColumnInfo(name = "term_ru") val termRu: String? = null,
    @ColumnInfo(name = "term_tg") val termTg: String,
)

/** Служебные значения каталога: версия, дата сборки, контрольная сумма. */
@Entity(tableName = "catalog_meta")
data class CatalogMetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)
