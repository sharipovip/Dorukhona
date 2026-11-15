package com.darmon.app.core.push

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Пуш-уведомления (Firebase Cloud Messaging).
 *
 * Библиотека Firebase подключена всегда, а конфигурация
 * (`google-services.json`) — по желанию. Поэтому весь код здесь
 * обёрнут в проверки: без конфигурации приложение работает как обычно,
 * просто не получает уведомлений.
 *
 * Зачем это нужно в аптеке:
 *   · заведующий узнаёт о дефиците товара, не открывая приложение;
 *   · директор — о крупной продаже или возврате;
 *   · истекающий срок годности не остаётся незамеченным.
 */
object PushTokens {

    private const val TAG = "PushTokens"
    private const val PREFS = "darmon_push"
    private const val KEY_TOKEN = "fcm_token"
    private const val KEY_DEVICE_ID = "device_id"

    /** Firebase инициализирован и готов выдавать токен. */
    @Volatile
    var isAvailable: Boolean = false
        private set

    /** Последняя ошибка — для экрана диагностики и логов. */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * Вызывается один раз при старте приложения.
     *
     * Проверяет, есть ли вообще конфигурация Firebase. Если файла нет —
     * приложение не падает и не показывает ошибку пользователю:
     * уведомления просто выключены.
     */
    fun initialize(context: Context) {
        isAvailable = runCatching {
            // Первый и самый надёжный признак: плагин google-services
            // генерирует ресурс google_app_id. Если его нет — конфигурации нет,
            // и трогать Firebase вообще нельзя: любой вызов бросит исключение.
            val hasConfig = context.resources.getIdentifier(
                "google_app_id", "string", context.packageName,
            ) != 0
            if (!hasConfig) {
                Log.i(TAG, "google-services.json не подключён: уведомления выключены")
                return@runCatching false
            }

            // Второй признак: FirebaseApp действительно инициализирован.
            // FirebaseInitProvider делает это сам при старте процесса; если его
            // нет в манифесте (например, отключён tools:node="remove"),
            // getApps() будет пуст — тогда инициализируем вручную.
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
                    ?: run {
                        Log.i(TAG, "Firebase не инициализировался: уведомления выключены")
                        return@runCatching false
                    }
            }
            Log.i(TAG, "Firebase подключён: уведомления доступны")
            true
        }.getOrElse { e ->
            lastError = e.message
            Log.w(TAG, "Firebase не инициализировался", e)
            false
        }
    }

    /**
     * Постоянный идентификатор устройства.
     *
     * Нужен, чтобы сервер знал, куда слать уведомление конкретному телефону.
     * Генерируется один раз и хранится в настройках: не зависит от Firebase
     * и не сбрасывается при переустановке только в пределах одного профиля.
     */
    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, fresh).apply()
        return fresh
    }

    /**
     * Забрать токен FCM. Возвращает null, если уведомления недоступны —
     * вызывающий код должен это молча принять.
     */
    suspend fun fetchToken(context: Context): String? {
        if (!isAvailable) return null
        return try {
            // Ждём задачу Firebase через корутину, а не Tasks.await():
            // Tasks.await тянет дополнительную зависимость из play-services-tasks,
            // которая приходит только в runtime-scope и не видна компилятору.
            val token = suspendCancellableCoroutine<String?> { cont ->
                FirebaseMessaging.getInstance().token
                    .addOnCompleteListener { task ->
                        // Проверка обязательна: слушатель может сработать уже
                        // после отмены корутины — повторный resume() бросит
                        // IllegalStateException и уронит приложение.
                        if (!cont.isActive) return@addOnCompleteListener
                        if (task.isSuccessful) {
                            cont.resume(task.result)
                        } else {
                            lastError = task.exception?.message
                            cont.resume(null)
                        }
                    }
            }
            if (!token.isNullOrBlank()) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_TOKEN, token).apply()
            }
            token
        } catch (e: Exception) {
            lastError = e.message
            Log.w(TAG, "Не удалось получить токен FCM", e)
            null
        }
    }

    /** Токен из кэша — если сеть недоступна, но он уже был получен раньше. */
    fun cachedToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    /**
     * Отписаться от темы аптеки — вызывается при выходе из аккаунта,
     * чтобы на телефон не приходили уведомления прежней аптеки.
     */
    fun unsubscribeFromAll(pharmacyId: String?) {
        if (!isAvailable) return
        runCatching {
            FirebaseMessaging.getInstance().unsubscribeFromTopic(TOPIC_ALL)
            pharmacyId?.let {
                FirebaseMessaging.getInstance().unsubscribeFromTopic(topicName(it))
            }
        }.onFailure { Log.w(TAG, "Не удалось отписаться от тем", it) }
    }

    /**
     * Подписаться на тему аптеки.
     *
     * Темы удобнее списка токенов: сервер публикует одно сообщение
     * в тему «pharmacy_<id>», и его получают все сотрудники этой аптеки.
     * Не нужно хранить и обновлять список токенов на каждого.
     */
    fun subscribeTo(context: Context, pharmacyId: String) {
        if (!isAvailable) return
        runCatching {
            FirebaseMessaging.getInstance().subscribeToTopic(topicName(pharmacyId))
            FirebaseMessaging.getInstance().subscribeToTopic(TOPIC_ALL)
        }.onFailure { Log.w(TAG, "Не удалось подписаться на тему аптеки", it) }
    }

    /**
     * FCM разрешает в имени темы только [a-zA-Z0-9-_.~%].
     * UUID аптеки состоит из допустимых символов, но подстрахуемся:
     * иначе subscribeToTopic() выбросит исключение на неожиданном id.
     *
     * Функция чистая и покрыта тестом (PushTopicTest).
     */
    internal fun String.sanitizeTopic(): String =
        replace(Regex("[^a-zA-Z0-9-_.~%]"), "_")

    /**
     * Имя темы для аптеки. Одна функция на подписку и отписку —
     * чтобы они не разъехались.
     *
     * Префикс `branch_`, а не `pharmacy_`, специально: общая тема сети
     * называется `pharmacy_all`. Будь префикс одинаковым, аптека с id `all`
     * получила бы тему общей рассылки — и сообщения для всей сети уходили бы
     * одной аптеке (или наоборот). Этот случай ловит PushTopicTest.
     */
    internal fun topicName(pharmacyId: String): String =
        "branch_" + pharmacyId.sanitizeTopic()

    /** Общая тема сети — на неё подписаны все аптеки. */
    const val TOPIC_ALL = "pharmacy_all"
}
