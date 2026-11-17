package com.dorukhona.app

import android.app.Application
import androidx.room.Room
import com.dorukhona.app.data.local.AppDatabase
import com.dorukhona.app.data.repository.AppRepository

class DorukhonaApp : Application() {

    lateinit var repository: AppRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "dorukhona.db")
            .fallbackToDestructiveMigration()
            .build()
        repository = AppRepository(db)
    }
}
