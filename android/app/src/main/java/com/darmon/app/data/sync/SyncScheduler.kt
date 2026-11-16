package com.darmon.app.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncScheduler @Inject constructor(@ApplicationContext context: Context) {

    private val workManager by lazy { WorkManager.getInstance(context) }

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /** Регулярная синхронизация. 15 минут — минимальный интервал Android. */
    fun ensurePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            SyncWorker.UNIQUE_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,   // не сбрасывать расписание при каждом запуске приложения
            request,
        )
    }

    /** Немедленная синхронизация (кнопка «отправить сейчас», конец смены, после продажи). */
    fun syncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            SyncWorker.UNIQUE_IMMEDIATE,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    // by lazy: раньше WorkManager.getInstance() вызывался прямо при создании
    // SyncScheduler — то есть внутри внедрения Hilt в Application, ДО CrashGuard
    // и вне runCatching. Любая ошибка WorkManager тут убивала приложение молча.
    val isSyncing: Flow<Boolean> by lazy {
        workManager.getWorkInfosForUniqueWorkFlow(SyncWorker.UNIQUE_IMMEDIATE)
            .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } }
    }
}
