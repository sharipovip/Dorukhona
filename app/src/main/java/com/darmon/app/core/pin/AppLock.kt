package com.darmon.app.core.pin

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Блокировка приложения PIN-кодом.
 *
 * Зачем: телефон лежит на прилавке, и любой посетитель видит выручку и остатки.
 * PIN закрывает приложение после того, как оно ушло в фон.
 *
 * Правила, которые здесь зашиты осознанно:
 *  - **по умолчанию выключено** — владелец сам включает в Настройках;
 *  - PIN не отправляется на сервер и не синхронизируется (это локальный код);
 *  - в настройках хранится только **хеш** с солью, не сам код;
 *  - после 5 неверных попыток — пауза, которая растёт (защита от перебора);
 *  - нет «секретного сброса»: забыли PIN → выход из аккаунта и вход по паролю.
 *
 * Почему SHA-256 с солью, а не Argon2/BCrypt: PIN короткий (4 цифры) и защищает
 * только от «взял телефон в руки», а не от извлечения данных. Для этого сценария
 * соль+хеш+задержка перебора — достаточный уровень без лишних зависимостей.
 * Один и тот же PIN на двух устройствах даст разные хеши (соль разная).
 */
object AppLock {

    private const val PREFS = "dorukhona_app_lock"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_SALT = "salt"
    private const val KEY_FAILS = "fails"
    private const val KEY_LOCKED_UNTIL = "locked_until"

    /** Сколько неверных попыток разрешено без паузы. */
    const val MAX_ATTEMPTS = 5

    /** Пауза после пятой и далее попытки: 30 секунд, потом растёт вдвое. */
    private const val BASE_DELAY_MS = 30_000L

    /** Допустимая длина PIN. */
    val allowedLengths = 4..8

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Включена ли блокировка. По умолчанию — нет. */
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    /** Задан ли PIN (включён и хеш есть). */
    fun hasPin(context: Context): Boolean =
        isEnabled(context) && !prefs(context).getString(KEY_PIN_HASH, null).isNullOrBlank()

    /**
     * Включить блокировку и сохранить PIN.
     * @return false, если PIN не подходит по длине (4–8 цифр).
     */
    fun setPin(context: Context, pin: String): Boolean {
        if (!isValidPin(pin)) return false
        val salt = newSalt()
        prefs(context).edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_PIN_HASH, hash(pin, salt))
            .putBoolean(KEY_ENABLED, true)
            .putInt(KEY_FAILS, 0)
            .putLong(KEY_LOCKED_UNTIL, 0L)
            .apply()
        return true
    }

    /** Выключить блокировку (PIN-хеш удаляется). */
    fun disable(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_PIN_HASH)
            .remove(KEY_SALT)
            .putInt(KEY_FAILS, 0)
            .putLong(KEY_LOCKED_UNTIL, 0L)
            .apply()
    }

    /** Результат проверки PIN. */
    sealed interface CheckResult {
        data object Ok : CheckResult

        /** Неверный PIN, попытки ещё остались. */
        data class Wrong(val attemptsLeft: Int) : CheckResult

        /** Слишком много неверных попыток: нужно подождать. */
        data class Blocked(val untilMillis: Long) : CheckResult

        /** Блокировка выключена или PIN не задан. */
        data object NotRequired : CheckResult
    }

    /** Проверить введённый PIN. */
    fun check(context: Context, pin: String): CheckResult {
        if (!hasPin(context)) return CheckResult.NotRequired
        val store = prefs(context)

        val lockedUntil = store.getLong(KEY_LOCKED_UNTIL, 0L)
        val now = System.currentTimeMillis()
        if (lockedUntil > now) return CheckResult.Blocked(lockedUntil)

        val salt = store.getString(KEY_SALT, null) ?: return CheckResult.NotRequired
        val expected = store.getString(KEY_PIN_HASH, null) ?: return CheckResult.NotRequired

        return if (hash(pin, salt) == expected) {
            store.edit().putInt(KEY_FAILS, 0).putLong(KEY_LOCKED_UNTIL, 0L).apply()
            CheckResult.Ok
        } else {
            val fails = store.getInt(KEY_FAILS, 0) + 1
            if (fails >= MAX_ATTEMPTS) {
                // 5-я попытка: 30 с, 6-я: 60 с, 7-я: 120 с …
                val extra = fails - MAX_ATTEMPTS
                val delay = BASE_DELAY_MS shl extra.coerceAtMost(5)
                store.edit()
                    .putInt(KEY_FAILS, fails)
                    .putLong(KEY_LOCKED_UNTIL, now + delay)
                    .apply()
                CheckResult.Blocked(now + delay)
            } else {
                store.edit().putInt(KEY_FAILS, fails).apply()
                CheckResult.Wrong(MAX_ATTEMPTS - fails)
            }
        }
    }

    /** Сколько секунд осталось до разблокировки (0 — ждать не нужно). */
    fun secondsLocked(context: Context): Long {
        val until = prefs(context).getLong(KEY_LOCKED_UNTIL, 0L)
        val left = until - System.currentTimeMillis()
        return if (left > 0) (left / 1000) + 1 else 0
    }

    /** PIN состоит только из цифр и подходит по длине. */
    fun isValidPin(pin: String): Boolean =
        pin.length in allowedLengths && pin.all { it.isDigit() }

    /**
     * Слабый PIN: 1234, 0000, 1111, 4321 и подобные.
     * Разрешаем, но предупреждаем в интерфейсе — это выбор владельца.
     */
    fun isWeakPin(pin: String): Boolean {
        if (pin.all { it == pin.first() }) return true
        val digits = pin.map { it.digitToInt() }
        val ascending = digits.zipWithNext().all { (a, b) -> b == a + 1 }
        val descending = digits.zipWithNext().all { (a, b) -> b == a - 1 }
        return ascending || descending
    }

    private fun newSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hash(pin: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt.toByteArray(Charsets.UTF_8))
        digest.update(pin.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
