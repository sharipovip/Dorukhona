package com.darmon.app.di

import android.content.Context
import androidx.room.Room
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.CatalogDatabase
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

/**
 * Здесь только базы, DAO и Json.
 * Репозитории и загрузчик каталога создаются через @Inject constructor —
 * дублировать их @Provides нельзя, Dagger выдаст «bound multiple times».
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /** catalog.db: справочники. Пересоздание безопасно — пользовательских данных нет. */
    @Provides
    @Singleton
    fun provideCatalogDatabase(@ApplicationContext context: Context): CatalogDatabase =
        Room.databaseBuilder(context, CatalogDatabase::class.java, CatalogDatabase.NAME)
            .fallbackToDestructiveMigration()
            .build()

    /** app.db: остатки, чеки, очередь. Пересоздавать НЕЛЬЗЯ — потеряются неотправленные чеки. */
    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .build()

    @Provides fun catalogDao(db: CatalogDatabase): CatalogDao = db.catalogDao()
    @Provides fun inventoryDao(db: AppDatabase): InventoryDao = db.inventoryDao()
    @Provides fun salesDao(db: AppDatabase): SalesDao = db.salesDao()
    @Provides fun syncQueueDao(db: AppDatabase): SyncQueueDao = db.syncQueueDao()
    @Provides fun staffDao(db: AppDatabase): StaffDao = db.staffDao()

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true   // сервер может добавить поля — старый APK не упадёт
        encodeDefaults = true
        explicitNulls = false
    }

}
