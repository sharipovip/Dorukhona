package com.darmon.app.core.alerts

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Расписание фонового дозора склада (сроки годности / ноль остатка).
 * Раз в 6 часов + одно немедленное напоминание при каждом старте приложения.
 * Без требований к сети — работает полностью офлайн.
 */
@Singleton
class ExpiryScheduler @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val workManager by lazy { WorkManager.getInstance(context) }

    fun ensurePeriodic() {
        val request = PeriodicWorkRequestBuilder<ExpiryStockWorker>(6, TimeUnit.HOURS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            ExpiryStockWorker.UNIQUE_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun checkNow() {
        val request = OneTimeWorkRequestBuilder<ExpiryStockWorker>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(
            ExpiryStockWorker.UNIQUE_NOW,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}
