package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.darmon.app.data.local.entity.AnalogGroupEntity
import com.darmon.app.data.local.entity.CatalogMetaEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.TranslationTermEntity

@Dao
interface CatalogDao {

    @Query(
        """
        SELECT * FROM medicines
        WHERE deleted = 0
        ORDER BY name_tg ASC
        LIMIT :limit
        """
    )
    suspend fun browseAll(limit: Int = 200): List<MedicineEntity>

    /**
     * Поиск по названию, МНН и дозировке сразу на двух языках.
     * search_name уже нормализован (нижний регистр, ё→е) при сборке каталога.
     */
    @Query(
        """
        SELECT * FROM medicines
        WHERE deleted = 0
          AND (search_name LIKE '%' || :query || '%' OR barcode LIKE :query || '%')
        ORDER BY
          CASE WHEN name_tg LIKE :query || '%' THEN 0
               WHEN name_ru LIKE :query || '%' THEN 1
               ELSE 2 END,
          name_tg ASC
        LIMIT :limit
        """
    )
    suspend fun search(query: String, limit: Int): List<MedicineEntity>

    /** Все записи каталога для редкой локальной проверки опечатки в поиске. */
    @Query("SELECT * FROM medicines WHERE deleted = 0 ORDER BY name_tg ASC LIMIT :limit")
    suspend fun fuzzyCandidates(limit: Int = 5000): List<MedicineEntity>

    /**
     * Витрина «бе ретсепт»: препараты одной категории.
     * Сортировка по дозе (сначала самое сильное) — прямо в SQL, чтобы
     * не тянуть весь каталог в память на слабых телефонах.
     */
    @Query(
        """
        SELECT * FROM medicines
        WHERE deleted = 0
          AND (:category = '' OR category_key = :category)
          AND (:otcOnly = 0 OR is_otc = 1)
        ORDER BY dose_mg DESC, name_tg ASC
        LIMIT :limit
        """
    )
    suspend fun byCategory(category: String, otcOnly: Int, limit: Int): List<MedicineEntity>

    @Query("SELECT * FROM medicines WHERE barcode = :barcode AND deleted = 0 LIMIT 1")
    suspend fun byBarcode(barcode: String): MedicineEntity?

    @Query("SELECT * FROM medicines WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): MedicineEntity?

    @Query("SELECT * FROM medicines WHERE external_key LIKE 'custom-%'")
    suspend fun customMedicines(): List<MedicineEntity>

    @Query("SELECT * FROM medicines WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<MedicineEntity>

    @Query(
        """
        SELECT * FROM medicines
        WHERE analog_group_id = :groupId
          AND deleted = 0
          AND id != :excludeId
        ORDER BY
          CASE WHEN active_ingredient_tg = :ingredient OR active_ingredient_ru = :ingredient THEN 0 ELSE 1 END,
          CASE WHEN dosage = :dosage THEN 0 ELSE 1 END,
          name_tg ASC
        LIMIT :limit
        """
    )
    suspend fun analogsByGroup(
        groupId: String,
        excludeId: String,
        ingredient: String?,
        dosage: String?,
        limit: Int,
    ): List<MedicineEntity>

    @Query("SELECT * FROM analog_groups WHERE id = :id LIMIT 1")
    suspend fun analogGroup(id: String): AnalogGroupEntity?

    @Query("SELECT * FROM translation_terms WHERE domain = :domain")
    suspend fun terms(domain: String): List<TranslationTermEntity>

    @Query("SELECT * FROM translation_terms ORDER BY domain, term_tg")
    suspend fun allTerms(): List<TranslationTermEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMedicines(items: List<MedicineEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroups(items: List<AnalogGroupEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTerms(items: List<TranslationTermEntity>)

    @Query("DELETE FROM medicines WHERE id IN (:ids) AND (external_key IS NULL OR external_key NOT LIKE 'custom-%')")
    suspend fun deletePublishedMedicines(ids: List<String>)

    /** Full catalog refresh must not erase organization-owned offline medicines. */
    @Query("DELETE FROM medicines WHERE external_key IS NULL OR external_key NOT LIKE 'custom-%'")
    suspend fun clearPublishedMedicines()

    @Query("SELECT COUNT(*) FROM medicines")
    suspend fun count(): Int

    @Query("SELECT value FROM catalog_meta WHERE `key` = :key LIMIT 1")
    suspend fun meta(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(entry: CatalogMetaEntity)

}
