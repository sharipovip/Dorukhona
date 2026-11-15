package com.darmon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.LowStockAlertEntity
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.data.local.entity.StaffEntity
import com.darmon.app.data.local.entity.SyncQueueEntity

/**
 * app.db — рабочие данные аптеки: остатки, чеки, очередь отправки.
 * Никогда не пересоздаётся: здесь неотправленные чеки.
 */
@Database(
    entities = [
        InventoryEntity::class,
        InventoryBatchEntity::class,
        SaleEntity::class,
        SaleItemEntity::class,
        SyncQueueEntity::class,
        StaffEntity::class,
        ShiftEntity::class,
        LowStockAlertEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun inventoryDao(): InventoryDao
    abstract fun salesDao(): SalesDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun staffDao(): StaffDao

    companion object {
        const val NAME = "app.db"
    }
}
