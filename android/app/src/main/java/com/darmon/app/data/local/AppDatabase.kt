package com.darmon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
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
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun pharmacyDao(): PharmacyDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun salesDao(): SalesDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun staffDao(): StaffDao

    companion object {
        const val NAME = "app.db"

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
    }
}
