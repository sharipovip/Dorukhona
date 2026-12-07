package com.darmon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.local.dao.ExpenseCategoryDao
import com.darmon.app.data.local.dao.ElectricitySettingsDao
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import com.darmon.app.data.local.entity.ElectricitySettingsEntity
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
import com.darmon.app.data.local.entity.LoyaltyAccrualEntity
import com.darmon.app.data.local.dao.LoyaltyAccrualDao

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
        ExpenseCategoryEntity::class,
        ElectricitySettingsEntity::class,
        LoyaltyAccrualEntity::class,
    ],
    version = 15,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun expenseDao(): ExpenseDao
    abstract fun expenseCategoryDao(): ExpenseCategoryDao
    abstract fun electricitySettingsDao(): ElectricitySettingsDao
    abstract fun pharmacyDao(): PharmacyDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun salesDao(): SalesDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun staffDao(): StaffDao
    abstract fun returnsDao(): ReturnsDao
    abstract fun loyaltyAccrualDao(): LoyaltyAccrualDao

    companion object {
        const val NAME = "app.db"

        /** Отдельный локальный справочник пользовательских категорий по филиалу. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `local_expense_categories` (
                        `id` TEXT NOT NULL,
                        `org_id` TEXT NOT NULL,
                        `pharmacy_id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `normalized_name` TEXT NOT NULL,
                        `created_by` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_local_expense_categories_org_id_pharmacy_id_normalized_name` ON `local_expense_categories` (`org_id`, `pharmacy_id`, `normalized_name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_expense_categories_org_id_pharmacy_id_created_at` ON `local_expense_categories` (`org_id`, `pharmacy_id`, `created_at`)")
            }
        }

        /** Архивирование пользовательских категорий и тариф электричества по филиалу. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_expense_categories` ADD COLUMN `is_active` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `local_electricity_settings` (
                        `org_id` TEXT NOT NULL,
                        `pharmacy_id` TEXT NOT NULL,
                        `tariff_text` TEXT NOT NULL,
                        `updated_by` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`org_id`, `pharmacy_id`)
                    )
                """.trimIndent())
            }
        }

        /** Локальная очередь изменений каталога для повторной серверной синхронизации. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `local_expense_categories` ADD COLUMN `updated_at` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `local_expense_categories` ADD COLUMN `sync_status` TEXT NOT NULL DEFAULT 'pending'")
                db.execSQL("UPDATE `local_expense_categories` SET `updated_at` = `created_at`")
                db.execSQL("ALTER TABLE `local_electricity_settings` ADD COLUMN `sync_status` TEXT NOT NULL DEFAULT 'pending'")
            }
        }

        /** Отдельный outbox месячных агрегатов карт; не добавляет customer id к sales. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `loyalty_accrual_outbox` (
                        `operation_id` TEXT NOT NULL,
                        `customer_id` TEXT NOT NULL,
                        `pharmacy_id` TEXT NOT NULL,
                        `occurred_at` INTEGER NOT NULL,
                        `amount_minor` INTEGER NOT NULL,
                        `status` TEXT NOT NULL DEFAULT 'pending',
                        `next_attempt_at` INTEGER NOT NULL DEFAULT 0,
                        `last_error` TEXT,
                        PRIMARY KEY(`operation_id`)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_loyalty_accrual_outbox_status_next_attempt_at` ON `loyalty_accrual_outbox` (`status`, `next_attempt_at`)")
            }
        }

        /** Keep new outbox rows tied to the authenticated staff session. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sync_queue` ADD COLUMN `owner_staff_id` TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_queue_owner_staff_id_status_created_at` ON `sync_queue` (`owner_staff_id`, `status`, `created_at`)")
            }
        }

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
