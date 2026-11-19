package com.darmon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.entity.AnalogGroupEntity
import com.darmon.app.data.local.entity.CatalogMetaEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.TranslationTermEntity

/**
 * catalog.db — справочники. Обновляется целиком снапшотом или дельтой,
 * в нём НЕТ пользовательских данных, поэтому пересоздание безопасно.
 */
@Database(
    entities = [
        MedicineEntity::class,
        AnalogGroupEntity::class,
        TranslationTermEntity::class,
        CatalogMetaEntity::class,
    ],
    // v2 (2026-11-19): категории, признак «без рецепта», доза в мг.
    // Каталог пересоздаётся из снапшота, поэтому миграция не нужна —
    // в DI стоит fallbackToDestructiveMigration(), данные кассы в другой БД.
    version = 2,
    exportSchema = true,
)
abstract class CatalogDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao

    companion object {
        const val NAME = "catalog.db"
        const val META_VERSION = "catalog_version"
        const val META_BUILT_AT = "catalog_built_at"
        const val META_CHECKSUM = "catalog_sha256"
    }
}
