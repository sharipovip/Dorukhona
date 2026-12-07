package com.darmon.app.di

import android.content.Context
import androidx.room.Room
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.CatalogDatabase
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.ReturnsDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.dao.LoyaltyAccrualDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCatalogDatabase(@ApplicationContext context: Context): CatalogDatabase =
        Room.databaseBuilder(context, CatalogDatabase::class.java, CatalogDatabase.NAME)
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6,
                AppDatabase.MIGRATION_6_7,
                AppDatabase.MIGRATION_7_8,
                AppDatabase.MIGRATION_8_9,
                AppDatabase.MIGRATION_9_10,
                AppDatabase.MIGRATION_10_11,
                AppDatabase.MIGRATION_11_12,
                AppDatabase.MIGRATION_12_13,
                AppDatabase.MIGRATION_13_14,
                AppDatabase.MIGRATION_14_15,
            )
            .build()

    @Provides fun catalogDao(db: CatalogDatabase): CatalogDao = db.catalogDao()
    @Provides fun expenseDao(db: AppDatabase) = db.expenseDao()
    @Provides fun expenseCategoryDao(db: AppDatabase) = db.expenseCategoryDao()
    @Provides fun electricitySettingsDao(db: AppDatabase) = db.electricitySettingsDao()
    @Provides fun pharmacyDao(db: AppDatabase): PharmacyDao = db.pharmacyDao()
    @Provides fun inventoryDao(db: AppDatabase): InventoryDao = db.inventoryDao()
    @Provides fun salesDao(db: AppDatabase): SalesDao = db.salesDao()
    @Provides fun syncQueueDao(db: AppDatabase): SyncQueueDao = db.syncQueueDao()
    @Provides fun loyaltyAccrualDao(db: AppDatabase): LoyaltyAccrualDao = db.loyaltyAccrualDao()
    @Provides fun staffDao(db: AppDatabase): StaffDao = db.staffDao()
    @Provides fun returnsDao(db: AppDatabase): ReturnsDao = db.returnsDao()

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
}
