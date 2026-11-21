package com.darmon.app.core.loyalty

import java.security.SecureRandom

/**
 * Случайный идентификатор для QR будущей карточки.
 * QR не содержит имени, телефона, номера паспорта или истории покупок.
 * Код не является доказательством личности: его можно скопировать.
 * Подключён к регистрации/сканированию POS; исходный код не сохраняется в базе как PII.
 */
object LoyaltyCardCode {
    private const val PREFIX = "darmoncust:v1:"
    private val alphabet = "0123456789abcdef"
    private val pattern = Regex("^darmoncust:v1:[0-9a-f]{32}$")

    fun create(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val hex = StringBuilder(bytes.size * 2)
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xff
            hex.append(alphabet[value ushr 4])
            hex.append(alphabet[value and 15])
        }
        return PREFIX + hex.toString()
    }

    /** Возвращает код только при точном совпадении формата, без угадывания. */
    fun parse(scanned: String): String? = scanned.takeIf { pattern.matches(it) }
}
