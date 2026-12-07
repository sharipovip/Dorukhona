package com.darmon.app.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/**
 * Фоновая синхронизация. Запускается:
 *  * автоматически каждые 15 минут (минимум, который разрешает Android);
 *  * сразу после каждой продажи — чтобы чек ушёл при первой возможности;
 *  * при появлении сети (ограничение NetworkType.CONNECTED).
 *
 * Работа идемпотентна: повторный запуск не задвоит чек (client_uuid).
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val engine: SyncEngine,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val report = engine.syncNow()
        Timber.i(
            "Синхронизация: отправлено %d, повтор %d, отклонено %d, без подтверждения %d, осталось в outbox %d, получено остатков %d, каталог %s, категории %d, тарифы %d, ошибка каталога %s",
            report.pushed, report.duplicates, report.rejected, report.unconfirmed, report.remainingOutbox, report.pulledInventory, report.catalogVersion,
            report.expenseCategoriesSynced, report.electricitySettingsSynced, report.expenseCatalogSyncError,
        )

        return when {
            report.isOk -> Result.success()
            runAttemptCount < MAX_RETRIES -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        const val MAX_RETRIES = 8
        const val UNIQUE_PERIODIC = "darmon-sync-periodic"
        const val UNIQUE_IMMEDIATE = "darmon-sync-now"
    }
}
