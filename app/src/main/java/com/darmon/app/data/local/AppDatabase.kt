package com.darmon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
import com.darmon.app.data.local.dao.ReturnsDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.LowStockAlertEntity
import com.darmon.app.data.local.entity.PharmacyEntity
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.data.local.entity.StaffEntity
import com.darmon.app.data.local.entity.SaleReturnEntity
import com.darmon.app.data.local.entity.SaleReturnItemEntity
import com.darmon.app.data.local.entity.SyncQueueEntity

/**
 * app.db — рабочие данные аптеки: филиалы, остатки, чеки, сотрудники, очередь отправки.
 * Миграции сохраняют неотправленные чеки при обновлении APK.
 */
@Database(
    entities = [
        PharmacyEntity::class,
        InventoryEntity::class,
        InventoryBatchEntity::class,
        SaleEntity::class,
        SaleItemEntity::class,
        SyncQueueEntity::class,
        StaffEntity::class,
        ShiftEntity::class,
        LowStockAlertEntity::class,
        SaleReturnEntity::class,
        SaleReturnItemEntity::class,
        ExpenseEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun expenseDao(): ExpenseDao
    abstract fun pharmacyDao(): PharmacyDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun salesDao(): SalesDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun staffDao(): StaffDao
    abstract fun returnsDao(): ReturnsDao

    companion object {
        const val NAME = "app.db"

        /** Пока неподтверждённые записи остаются в состоянии pending. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_expenses` ADD COLUMN `cash_flow_kind` TEXT NOT NULL DEFAULT 'unclassified'")
                db.execSQL("ALTER TABLE `local_expenses` ADD COLUMN `period_month` TEXT")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_expenses` ADD COLUMN `sync_status` TEXT NOT NULL DEFAULT 'pending'")
            }
        }

        /** Локальные расходы; существующие таблицы и очередь не меняются. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `local_expenses` (
                        `id` TEXT NOT NULL, `org_id` TEXT NOT NULL,
                        `pharmacy_id` TEXT NOT NULL, `created_by` TEXT NOT NULL,
                        `category` TEXT NOT NULL, `note` TEXT NOT NULL,
                        `amount_minor` INTEGER NOT NULL, `occurred_at` INTEGER NOT NULL,
                        `kwh_text` TEXT, `tariff_text` TEXT,
                        PRIMARY KEY(`id`)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_expenses_org_id_pharmacy_id_occurred_at` ON `local_expenses` (`org_id`, `pharmacy_id`, `occurred_at`)")
            }
        }

        /**
         * Миграция 3 → 4: журнал покупателей на кассе.
         *
         * sales получает имя покупателя (по умолчанию «Покупатель №N») и флаг
         * «в чеке был рецептурный препарат» — фиксация рецептурных отпусков.
         * Данные не удаляются и никак не перезаписываются.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sales` ADD COLUMN `customer_name` TEXT")
                db.execSQL("ALTER TABLE `sales` ADD COLUMN `has_prescription` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Миграция 4 → 5: локальная карта фото упаковок.
         *
         * Сама таблица — просто привязка medicine_id → файл/ссылка.
         * Изображения лежат в Storage; ничего не удаляется.
         */
        /**
         * Миграция 5 → 6: фото упаковок убраны из приложения совсем.
         * Система «фото таблетки/упаковки» больше не используется (снимки,
         * галерея, выгрузка в Storage) — таблица удаляется. Схема остальных
         * таблиц не меняется, данные не затрагиваются.
         */
        /**
         * Миграция 6 → 7: ссылка на безналичную оплату (QR).
         *
         * В `sales` добавляется необязательная колонка `payment_ref`:
         * «QR · Душанбе Сити · 992XXXXXXXXX». Старые чеки остаются как есть
         * (NULL), поэтому данные не теряются, а откат не нужен.
         * Колонка локальная — на сервер не уходит.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sales` ADD COLUMN `payment_ref` TEXT")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `medicine_photos`")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `medicine_photos` (
                        `medicine_id` TEXT NOT NULL,
                        `local_path` TEXT,
                        `remote_url` TEXT,
                        `updated_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`medicine_id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pharmacies` (
                        `id` TEXT NOT NULL,
                        `org_id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `address` TEXT,
                        `phone` TEXT,
                        `is_active` INTEGER NOT NULL DEFAULT 1,
                        `created_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_pharmacies_org_id` ON `pharmacies` (`org_id`)")
                db.execSQL("ALTER TABLE `staff` ADD COLUMN `email` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `staff` ADD COLUMN `password_hash` TEXT")
                db.execSQL("ALTER TABLE `staff` ADD COLUMN `created_at` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_staff_email` ON `staff` (`email`)")
            }
        }
        /**
         * Миграция 2 → 3: возвраты покупателей.
         *
         * Важно: старые данные НЕ удаляются. Неотправленные чеки из очереди
         * синхронизации и локальная история остаются на месте — обновление APK
         * не должно ничего терять.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sale_returns` (
                        `id` TEXT NOT NULL,
                        `sale_id` TEXT,
                        `pharmacy_id` TEXT NOT NULL,
                        `cashier_id` TEXT NOT NULL,
                        `shift_id` TEXT,
                        `total_minor` INTEGER NOT NULL DEFAULT 0,
                        `payment_method` TEXT NOT NULL DEFAULT 'cash',
                        `reason` TEXT,
                        `device_uuid` TEXT,
                        `occurred_at` INTEGER NOT NULL DEFAULT 0,
                        `sync_status` TEXT NOT NULL DEFAULT 'PENDING',
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_returns_sale_id` ON `sale_returns` (`sale_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_returns_pharmacy_id_occurred_at` ON `sale_returns` (`pharmacy_id`, `occurred_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_returns_sync_status` ON `sale_returns` (`sync_status`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sale_return_items` (
                        `id` TEXT NOT NULL,
                        `return_id` TEXT NOT NULL,
                        `medicine_id` TEXT NOT NULL,
                        `medicine_name_tg` TEXT NOT NULL,
                        `quantity_milli` INTEGER NOT NULL,
                        `price_minor` INTEGER NOT NULL,
                        `total_minor` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_return_items_return_id` ON `sale_return_items` (`return_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sale_return_items_medicine_id` ON `sale_return_items` (`medicine_id`)")
            }
        }
    }
}
