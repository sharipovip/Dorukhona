package com.darmon.app.core.print

/**
 * Что печатается в QR-коде чека.
 *
 * Зачем QR на чеке: покупатель может навести камеру и увидеть чек у себя в
 * телефоне (номер, дата, сумма, аптека), а при споре — предъявить его.
 * Заодно это защищает от подмены бумажки: номер, дата и сумма закодированы
 * одной строкой.
 *
 * Почему не ссылка на сайт: у аптеки может не быть публичной страницы чека, а
 * выдумывать адрес, который отдаёт 404, — хуже, чем не иметь ссылки. Поэтому
 * внутрь кладём обычный текст в формате «ключ=значение»: он читается любой
 * камерой и не требует интернета.
 *
 * Важно: в QR попадают только те данные, которые и так напечатаны на чеке
 * (номер, дата, сумма, название аптеки). Ничего лишнего — ни имён покупателей,
 * ни состава корзины, ни данных сотрудника.
 *
 * Функция чистая: одинаковый вход — одинаковый QR, поэтому её легко проверить.
 */
object ReceiptQr {

    /**
     * Собрать текст для QR.
     *
     * @param pharmacyName название аптеки (обрезается до 40 символов);
     * @param receiptNo    номер чека;
     * @param occurredAt   время чека в миллисекундах;
     * @param totalMinor   сумма в минорных единицах;
     * @param currency     подпись валюты («с.» / «TJS»).
     */
    fun build(
        pharmacyName: String,
        receiptNo: String?,
        occurredAt: Long,
        totalMinor: Long,
        currency: String = "TJS",
    ): String {
        val shortName = pharmacyName.trim().take(40)
        val number = receiptNo?.trim()?.takeIf { it.isNotBlank() } ?: "—"
        return listOf(
            "Дорухона:$shortName",
            "Чек:$number",
            "Дата:${formatDateTime(occurredAt)}",
            "Сумма:${money(totalMinor)}$currency",
        ).joinToString("\n")
    }

    /** Сумма без символа валюты: 1234,50 (как на бумаге). */
    fun money(minor: Long): String {
        val sign = if (minor < 0) "-" else ""
        val abs = kotlin.math.abs(minor)
        return sign + (abs / 100) + "," + (abs % 100).toString().padStart(2, '0')
    }

    /**
     * Время в местном поясе «дд.мм.гггг чч:мм».
     *
     * Считаем вручную, без java.time: на Android 7 (minSdk 24) java.time есть
     * только через десугаризацию, а QR-код должен работать везде одинаково.
     */
    fun formatDateTime(millis: Long): String {
        val calendar = java.util.Calendar.getInstance()
        calendar.timeInMillis = millis
        fun two(value: Int) = value.toString().padStart(2, '0')
        return buildString {
            append(two(calendar.get(java.util.Calendar.DAY_OF_MONTH)))
            append('.')
            append(two(calendar.get(java.util.Calendar.MONTH) + 1))
            append('.')
            append(calendar.get(java.util.Calendar.YEAR))
            append(' ')
            append(two(calendar.get(java.util.Calendar.HOUR_OF_DAY)))
            append(':')
            append(two(calendar.get(java.util.Calendar.MINUTE)))
        }
    }
}
