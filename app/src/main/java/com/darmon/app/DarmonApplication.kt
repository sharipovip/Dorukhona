package com.darmon.app

import android.content.Context
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.darmon.app.core.AppLocale
import com.darmon.app.core.AppStrings
import com.darmon.app.core.CrashGuard
import com.darmon.app.core.alerts.ExpiryScheduler
import com.darmon.app.core.push.PushTokens
import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import io.sentry.android.core.SentryAndroid
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class DarmonApplication : Application(), Configuration.Provider {

    // Тоже лениво: HiltWorkerFactory тянет за собой весь граф зависимостей
    // WorkManager. Создавать его в момент внедрения — риск упасть до onCreate.
    @Inject
    lateinit var workerFactoryProvider: Lazy<HiltWorkerFactory>

    // dagger.Lazy: Hilt НЕ создаёт эти объекты в момент внедрения.
    // Иначе конструктор SyncScheduler/CatalogUpdater выполнялся бы ещё до
    // onCreate — вне любого runCatching, и любая ошибка там убивала процесс.
    @Inject
    lateinit var syncScheduler: Lazy<SyncScheduler>

    @Inject
    lateinit var catalogUpdater: Lazy<CatalogUpdater>

    @Inject
    lateinit var expiryScheduler: Lazy<ExpiryScheduler>

    /** Короткие фоновые задачи при старте — переживают уничтожение Activity. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactoryProvider.get())
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.DEBUG else Log.INFO)
            .build()

    /**
     * Ставим защиту от падений МАКСИМАЛЬНО РАНО — до Hilt.
     *
     * attachBaseContext вызывается раньше onCreate и раньше, чем Hilt
     * создаст хоть один объект. Если упадёт инициализация зависимостей,
     * причина уже будет записана и показана при следующем запуске.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        runCatching { CrashGuard.install(base) }
    }



    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())

        // CrashGuard уже установлен в attachBaseContext — раньше, чем здесь.

        // Строки из ресурсов для слоя данных и фоновых задач: без этого
        // AppStrings.get() вернёт пустоту, и сообщения об ошибках пропадут.
        runCatching { AppStrings.init(this) }

        // Sentry и каналы уведомлений тоже не должны ронять старт:
        // на некоторых прошивках getSystemService(NotificationManager) ведёт себя странно.
        runCatching { initCrashReporting() }
            .onFailure { Log.w("Darmon", "Крашлитика не включилась", it) }
        runCatching { createNotificationChannels() }
            .onFailure { Log.w("Darmon", "Каналы уведомлений не созданы", it) }

        // Пуш-уведомления включаются только если Firebase настроен
        // (в проекте есть google-services.json). Иначе — тихо пропускаем.
        //
        // runCatching обязателен: это единственный вызов в onCreate, который
        // трогает стороннюю библиотеку. Любое исключение здесь — и приложение
        // закрывается ещё до первого экрана, без единого сообщения на экране.
        // Уведомления не стоят того, чтобы из-за них не открывалась касса.
        runCatching { PushTokens.initialize(this) }
            .onFailure { Timber.w(it, "Уведомления не запустились — работаем без них") }

        // Фоновая синхронизация НЕ должна ронять старт: WorkManager может быть
        // недоступен (например, отключён оптимизатором батареи на Xiaomi/Huawei),
        // и раньше это закрывало приложение ещё до первого экрана.
        runCatching { syncScheduler.get().ensurePeriodic() }
            .onFailure { Timber.w(it, "Расписание синхронизации не создано — работаем офлайн") }

        // Фоновый дозор склада: сроки годности и ноль остатка. Как только
        // проблема появляется (партия истекает / остаток нулевой), появляется
        // постоянное предупреждение и не исчезает, пока причина не устранена.
        runCatching {
            expiryScheduler.get().ensurePeriodic()
            expiryScheduler.get().checkNow()
        }.onFailure { Timber.w(it, "Дозор склада не запланирован") }

        // Первый запуск: загружаем стартовый справочник из APK, чтобы касса
        // работала сразу, даже без интернета. Каталог с сервера потом заменит его целиком.
        appScope.launch {
            runCatching { catalogUpdater.get().seedCatalogIfEmpty() }
                .onSuccess { if (it) Timber.i("Стартовый каталог загружен из APK") }
                .onFailure { Timber.w(it, "Стартовый каталог не загружен") }
        }
    }

    /**
     * Sentry включается только если DSN задан (в local.properties или GitHub Secrets).
     * В debug-сборках отправка ошибок выключена, чтобы не жечь квоту Free-тарифа.
     */
    private fun initCrashReporting() {
        val dsn = BuildConfig.SENTRY_DSN
        if (dsn.isBlank()) {
            Timber.w("SENTRY_DSN не задан — крашлитика отключена")
            return
        }
        SentryAndroid.init(this) { options ->
            options.dsn = dsn
            options.environment = if (BuildConfig.DEBUG) "debug" else "production"
            options.release = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}"
            options.tracesSampleRate = if (BuildConfig.DEBUG) 0.0 else 0.1
            options.isEnableAutoSessionTracking = true
            options.isAttachScreenshot = false   // в кассе на экране могут быть данные покупателя
            options.isSendDefaultPii = false
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val language = AppLocale.current(this)
        val texts = AppLocale.contextFor(this, language)

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LOW_STOCK,
                texts.getString(R.string.inventory_low_stock),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = texts.getString(R.string.inventory_purchase_list) }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SYNC,
                texts.getString(R.string.sync_in_progress),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
    }

    companion object {
        const val CHANNEL_LOW_STOCK = "low_stock"
        const val CHANNEL_SYNC = "sync"
    }
}
