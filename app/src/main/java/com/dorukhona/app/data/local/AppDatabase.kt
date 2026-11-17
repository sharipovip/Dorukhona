package com.dorukhona.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import com.dorukhona.app.domain.InventoryEntity
import com.dorukhona.app.domain.MedicineEntity
import com.dorukhona.app.domain.PharmacyEntity
import com.dorukhona.app.domain.SaleEntity
import com.dorukhona.app.domain.SaleItemEntity
import com.dorukhona.app.domain.StaffEntity
import com.dorukhona.app.domain.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicineDao {
    @Query("SELECT * FROM medicines ORDER BY nameRu")
    fun observeAll(): Flow<List<MedicineEntity>>

    @Query("SELECT * FROM medicines")
    suspend fun allOnce(): List<MedicineEntity>

    @Query("SELECT * FROM medicines WHERE barcode = :barcode LIMIT 1")
    suspend fun byBarcode(barcode: String): MedicineEntity?

    @Query("SELECT * FROM medicines WHERE analogGroupId = :groupId")
    suspend fun byAnalogGroup(groupId: String): List<MedicineEntity>

    @Query("SELECT COUNT(*) FROM medicines")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<MedicineEntity>)
}

@Dao
interface InventoryDao {
    @Query("SELECT * FROM inventory WHERE pharmacyId = :pharmacyId")
    fun observeByPharmacy(pharmacyId: Int): Flow<List<InventoryEntity>>

    @Query("SELECT * FROM inventory WHERE pharmacyId = :pharmacyId")
    suspend fun allOnce(pharmacyId: Int): List<InventoryEntity>

    @Query("SELECT * FROM inventory WHERE pharmacyId = :pharmacyId AND medicineId = :medicineId LIMIT 1")
    suspend fun byMedicine(pharmacyId: Int, medicineId: Int): InventoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<InventoryEntity>)

    @Update
    suspend fun update(item: InventoryEntity)
}

@Dao
interface StaffDao {
    @Query("SELECT * FROM staff ORDER BY id")
    fun observeAll(): Flow<List<StaffEntity>>

    @Query("SELECT * FROM staff WHERE login = :login AND password = :password AND isActive = 1 LIMIT 1")
    suspend fun find(login: String, password: String): StaffEntity?

    @Query("SELECT * FROM staff WHERE login = :login LIMIT 1")
    suspend fun byLogin(login: String): StaffEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<StaffEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: StaffEntity)

    @Update
    suspend fun update(item: StaffEntity)

    @Query("SELECT COALESCE(MAX(id),0) FROM staff")
    suspend fun maxId(): Int
}

@Dao
interface PharmacyDao {
    @Query("SELECT * FROM pharmacies ORDER BY id")
    fun observeAll(): Flow<List<PharmacyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<PharmacyEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PharmacyEntity)

    @Query("SELECT COALESCE(MAX(id),0) FROM pharmacies")
    suspend fun maxId(): Int
}

@Dao
interface SaleDao {
    @Query("SELECT * FROM sales ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sales ORDER BY createdAt DESC")
    suspend fun allOnce(): List<SaleEntity>

    @Query("SELECT * FROM sale_items WHERE saleId = :saleId")
    suspend fun items(saleId: Int): List<SaleItemEntity>

    @Query("SELECT * FROM sale_items")
    suspend fun allItems(): List<SaleItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sale: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<SaleItemEntity>)

    @Query("SELECT COALESCE(MAX(id),0) FROM sales")
    suspend fun maxId(): Int
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_queue WHERE status = 'PENDING' ORDER BY createdAt")
    fun observePending(): Flow<List<SyncQueueEntity>>

    @Query("SELECT * FROM sync_queue WHERE status = 'PENDING'")
    suspend fun pendingOnce(): List<SyncQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SyncQueueEntity)

    @Query("UPDATE sync_queue SET status = 'SYNCED'")
    suspend fun markAllSynced()

    @Query("UPDATE sales SET syncStatus = 'SYNCED'")
    suspend fun markSalesSynced()
}

@Database(
    entities = [
        MedicineEntity::class,
        InventoryEntity::class,
        StaffEntity::class,
        PharmacyEntity::class,
        SaleEntity::class,
        SaleItemEntity::class,
        SyncQueueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicineDao(): MedicineDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun staffDao(): StaffDao
    abstract fun pharmacyDao(): PharmacyDao
    abstract fun saleDao(): SaleDao
    abstract fun syncDao(): SyncDao
}
