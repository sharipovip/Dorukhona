package com.darmon.desktop.net

import com.darmon.desktop.model.SaleRow
import com.darmon.desktop.model.ShiftRow
import com.darmon.desktop.model.StaffRow
import com.darmon.desktop.model.StockRow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Последний снимок данных на диске.
 *
 * Зачем: ПК-версия работает онлайн, но интернет у аптеки пропадает регулярно.
 * Раньше в этом случае директор видел пустые таблицы и не мог даже вспомнить,
 * сколько было продаж вчера. Теперь при каждом удачном обновлении данные
 * складываются в файл, а при запуске без сети — показываются из него с
 * подписью «данные на 18:40».
 *
 * Что это НЕ делает:
 *  - не является офлайн-режимом для продаж (продажи — только на Android);
 *  - ничего не отправляет и не меняет на сервере;
 *  - не хранит пароли и токены — только то, что и так видно на экране.
 *
 * Где лежит файл: `%APPDATA%\Dorukhona\snapshot.json` (Windows 8/10/11).
 */
object Snapshot {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    /** Один снимок: всё, что нужно первому экрану и отчётам. */
    @Serializable
    data class Data(
        val pharmacyId: String = "",
        val savedAt: String = "",
        val sales: List<SaleRow> = emptyList(),
        val stock: List<StockRow> = emptyList(),
        val staff: List<StaffRow> = emptyList(),
        val shifts: List<ShiftRow> = emptyList(),
    ) {
        /** Когда снимок сделан в человеческом виде. */
        val savedAtLabel: String
            get() = runCatching {
                LocalDateTime.parse(savedAt, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
            }.getOrDefault(savedAt)
    }

    /** Папка данных приложения на этом компьютере. */
    fun directory(): File {
        val appData = System.getenv("APPDATA")
        val base = if (!appData.isNullOrBlank() && File(appData).isDirectory) {
            File(appData, "Dorukhona")
        } else {
            // Не Windows или APPDATA не задан: домашняя папка.
            File(System.getProperty("user.home"), ".dorukhona")
        }
        if (!base.exists()) base.mkdirs()
        return base
    }

    private fun file(): File = File(directory(), "snapshot.json")

    /** Сохранить снимок. Ошибки не поднимаются: кэш не должен ломать работу. */
    fun save(data: Data): Boolean = runCatching {
        val target = file()
        val temp = File(target.parentFile, "snapshot.json.tmp")
        temp.writeText(json.encodeToString(Data.serializer(), data))
        // Пишем через временный файл: обрыв на середине не испортит старый снимок.
        if (target.exists()) target.delete()
        temp.renameTo(target)
    }.getOrDefault(false)

    /** Прочитать снимок. null — снимка нет или он битый. */
    fun load(): Data? = runCatching {
        val target = file()
        if (!target.isFile || target.length() == 0L) return null
        json.decodeFromString(Data.serializer(), target.readText())
    }.getOrNull()

    /** Удалить снимок (выход из аккаунта, смена аптеки). */
    fun clear() {
        runCatching { file().delete() }
    }
}
