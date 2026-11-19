package com.darmon.app.core.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.darmon.app.MainActivity
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import timber.log.Timber

/**
 * Приём пуш-уведомлений.
 *
 * Служба регистрируется в манифесте, но активируется только если Firebase
 * настроен (есть google-services.json). Без конфигурации Android её просто
 * не вызывает — и это нормально.
 *
 * Оформление сообщения (то, что увидит заведующий):
 *
 *   ┌──────────────────────────────────┐
 *   │ Дорухона                         │
 *   │ Мало товара: Парасетамол         │
 *   │ Осталось 3 из 10                 │
 *   └──────────────────────────────────┘
 */
class PushService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Timber.i("FCM: получен новый токен")
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token).apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = message.notification?.title
            ?: data["title"]
            ?: getString(R.string.app_name)
        val body = message.notification?.body
            ?: data["body"]
            ?: return

        Timber.i("FCM: уведомление «%s»", title)
        show(title, body, data["route"])
    }

    /**
     * Показ уведомления.
     *
     * На Android 13+ нужно разрешение POST_NOTIFICATIONS — без него
     * система молча отбрасывает уведомление. Поэтому проверяем.
     */
    private fun show(title: String, body: String, route: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Timber.w("FCM: нет разрешения на уведомления, пропускаем")
            return
        }

        // Повторное создание обновляет подписи канала на выбранном языке;
        // важность уже созданного пользователем канала Android сохраняет.
        createChannel()

        // Тап по уведомлению открывает приложение на нужном экране
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            route?.let { putExtra(EXTRA_ROUTE, it) }
        }
        val pending = PendingIntent.getActivity(
            this,
            route?.hashCode() ?: 0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        // ID берём из текста: одинаковые уведомления (например, «мало Парацетамола»)
        // обновляют друг друга, а не плодят десяток строк в шторке.
        val notificationId = (title + body).hashCode()
        runCatching {
            NotificationManagerCompat.from(this).notify(notificationId, notification)
        }.onFailure { Timber.w(it, "FCM: не удалось показать уведомление") }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val language = AppLocale.current(this)
        val texts = AppLocale.contextFor(this, language)

        val channel = NotificationChannel(
            CHANNEL_ID,
            texts.getString(R.string.push_channel_ops),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = texts.getString(R.string.push_channel_ops_desc)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "dorukhona_ops"
        const val EXTRA_ROUTE = "route"
        private const val PREFS = "darmon_push"
        private const val KEY_TOKEN = "fcm_token"
    }
}
