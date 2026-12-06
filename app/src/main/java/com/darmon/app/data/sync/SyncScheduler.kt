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
import kotlinx.coroutines.flow.combine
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
            // A new sale must not cancel a push that is already sending. Append
            // a follow-up worker instead: KEEP could leave a sale waiting for the
            // 15-minute periodic run if the current batch finished just before
            // the sale was inserted. REPLACE cancelled the sender and left rows
            // in_flight.
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    val isSyncing: Flow<Boolean> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(SyncWorker.UNIQUE_IMMEDIATE),
        workManager.getWorkInfosForUniqueWorkFlow(SyncWorker.UNIQUE_PERIODIC),
    ) { immediate, periodic ->
        // ENQUEUED means scheduled (and may be waiting for a constraint), not sending.
        (immediate + periodic).any { it.state == WorkInfo.State.RUNNING }
    }
}
