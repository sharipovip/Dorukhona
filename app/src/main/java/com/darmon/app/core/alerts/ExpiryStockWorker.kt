package com.darmon.app.core.alerts

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.darmon.app.DarmonApplication
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.primaryName
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.sync.SyncSettings
import com.darmon.app.data.local.dao.CatalogDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/**
 * Фоновый дозор за сроком годности и нулевым остатком.
 *
 * Требование: предупреждение НЕ должно «висеть в свайпе» и молча исчезать.
 * Пока проблема есть — уведомление висит (ongoing, без авто-отмены,
 * приоритет высокий) и повторяется каждые 6 часов. Как только причина
 * устранена (товар пробили/список закрыли, просроченные партии списали) —
 * уведомление снимается само.
 *
 * Ничего не удаляет и не списывает — только напоминает фармацевту.
 */
@HiltWorker
class ExpiryStockWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val settings: SyncSettings,
    private val inventoryDao: InventoryDao,
    private val catalogDao: CatalogDao,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val pharmacyId = settings.pharmacyIdValue() ?: return Result.success()
        val horizon = System.currentTimeMillis() + NEAR_EXPIRY_DAYS * 86_400_000L

        val expiring = runCatching { inventoryDao.countExpiring(pharmacyId, horizon) }.getOrDefault(0)
        val lowStock = runCatching { inventoryDao.countLowStock(pharmacyId) }.getOrDefault(0)

        val manager = applicationContext.getSystemService(NotificationManager::class.java)
            ?: return Result.success()

        if (expiring == 0 && lowStock == 0) {
            manager.cancel(ALERT_ID)
            return Result.success()
        }

        val language = AppLocale.current(applicationContext)
        val texts = AppLocale.contextFor(applicationContext, language)
        val names = runCatching {
            val ids = inventoryDao.expiringMedicineIds(pharmacyId, horizon)
            if (ids.isEmpty()) emptyList()
            else catalogDao.byIds(ids).map { it.primaryName(language) }
        }.getOrDefault(emptyList())

        val parts = mutableListOf<String>()
        if (expiring > 0) {
            parts += texts.getString(R.string.expiry_watch_expiring_count, expiring)
        }
        if (lowStock > 0) {
            parts += texts.getString(R.string.expiry_watch_low_count, lowStock)
        }

        val title = texts.getString(R.string.expiry_watch_title)
        val text = buildString {
            append(parts.joinToString(" · "))
            if (names.isNotEmpty()) append(" · ").append(names.joinToString(", "))
            append(". ").append(texts.getString(R.string.expiry_watch_open_sections))
        }

        val hasNotifyPerm = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasNotifyPerm) {
            Timber.w("Нет разрешения на уведомления — дозор склад забыл бы показать")
            return Result.success()
        }

        val openIntent = android.content.Intent(applicationContext, com.darmon.app.MainActivity::class.java)
            .apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                // Тап открывает приложение; переход на вкладку склада делает пользователь.
                putExtra(EXTRA_OPEN_INVENTORY, true)
            }
        val pending = android.app.PendingIntent.getActivity(
            applicationContext,
            0,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(applicationContext, DarmonApplication.CHANNEL_LOW_STOCK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)          // висит до устранения причины
            .setAutoCancel(false)      // тап не прячет предупреждение
            .setContentIntent(pending)
            .build()

        manager.notify(ALERT_ID, notification)
        Timber.i("Дозор склада: expiring=%d lowStock=%d", expiring, lowStock)
        return Result.success()
    }

    companion object {
        private const val ALERT_ID = 4101
        const val NEAR_EXPIRY_DAYS = 30L
        const val UNIQUE_PERIODIC = "darmon-expiry-watch-periodic"
        const val UNIQUE_NOW = "darmon-expiry-watch-now"
        const val EXTRA_OPEN_INVENTORY = "open_inventory"
    }
}
