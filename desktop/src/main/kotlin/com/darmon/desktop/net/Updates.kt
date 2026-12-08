package com.darmon.desktop.net

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Версия сборки ПК.
 *
 * Зачем отдельный файл: workflow GitHub Actions подставляет реальные значения
 * (тег, хеш коммита, дату) при сборке EXE. Локальная сборка показывает
 * «dev», чтобы не выдавать себя за релиз.
 */
object AppVersion {

    /** Версия приложения — её подменяет workflow (`-Ddorukhona.version=`). */
    val version: String
        get() = System.getProperty("dorukhona.version")
            ?.takeIf { it.isNotBlank() }
            ?: "dev"

    /** Короткий хеш коммита, если известен. */
    val commit: String
        get() = System.getProperty("dorukhona.commit")?.takeIf { it.isNotBlank() } ?: ""

    /** Дата сборки. */
    val buildDate: String
        get() = System.getProperty("dorukhona.build_date")?.takeIf { it.isNotBlank() } ?: ""

    /** Подпись для окна «О программе» и настроек. */
    fun label(): String = buildString {
        append("v")
        append(version)
        if (commit.isNotBlank()) {
            append(" · ")
            append(commit.take(7))
        }
    }
}

/**
 * Проверка «есть ли новая версия».
 *
 * Что делает: скачивает **один маленький текстовый файл** с сервера обновлений
 * и сравнивает номер версии. Никаких запросов с данными аптеки — только
 * `GET` публичного файла и **раз в сутки**, чтобы не грузить сеть.
 *
 * Где взять файл: релиз на GitHub (`.../releases/latest` → `version.txt`).
 * Ссылка вшивается в сборку через `dorukhona.update_url`; если её нет,
 * кнопка «Проверить обновление» честно отвечает «не настроено».
 *
 * Почему не самобновление: тихая подмена EXE — это риск (антивирус, права
 * администратора, испорченная закачка). Правильный путь — открыть страницу
 * релиза и дать человеку установить новую версию: так же, как ставят другие
 * программы на Windows 10/11.
 */
object UpdateChecker {

    /** Результат проверки — без исключений наружу. */
    sealed interface Result {
        /** Ссылка на обновления не вшита в сборку. */
        data object NotConfigured : Result

        data class UpToDate(val current: String) : Result

        data class Available(val latest: String, val url: String) : Result

        data class Failed(val reason: String) : Result
    }

    private const val PREFS_LAST_CHECK = "last_update_check"

    /** Как часто проверять автоматически (раз в сутки — достаточно). */
    private const val CHECK_INTERVAL_HOURS = 24

    /**
     * Проверить обновление.
     *
     * @param updateUrl адрес `version.txt` (одна строка вида `1.4.2`)
     * @param releasePage страница, куда отправить пользователя
     */
    fun check(updateUrl: String, releasePage: String): Result {
        if (updateUrl.isBlank() || !updateUrl.startsWith("https://")) return Result.NotConfigured
        return runCatching {
            // Таймауты короткие: проверка не должна задерживать запуск.
            val connection = java.net.URI(updateUrl).toURL().openConnection().apply {
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("Cache-Control", "no-cache")
            }
            val text = connection.getInputStream().bufferedReader().use { it.readText() }
            val latest = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (latest.isBlank()) return Result.Failed("empty")
            if (isNewer(latest, AppVersion.version)) {
                Result.Available(latest, releasePage)
            } else {
                Result.UpToDate(AppVersion.version)
            }
        }.getOrElse { Result.Failed(it.message ?: "network") }
    }

    /**
     * Сравнение версий вида «1.2.10» и «1.2.9».
     * Возвращает true, если [candidate] новее [current].
     * Нечисловые хвосты (например, «1.2.0-beta») сравниваются по числу до них.
     */
    fun isNewer(candidate: String, current: String): Boolean {
        // «dev» — локальная сборка без версии. Любой релиз новее, но сама
        // локальная сборка не должна считаться «обновлением» для себя же.
        if (current.isBlank() || current == "dev") return false
        val a = numbersOf(candidate)
        val b = numbersOf(current)
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun numbersOf(version: String): List<Int> =
        version.trim()
            .removePrefix("v")
            .split('.', '-', '+')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }

    /** Пора ли проверять автоматически (раз в сутки, при запуске). */
    fun isDue(settings: java.util.prefs.Preferences?): Boolean {
        val last = runCatching { settings?.get(PREFS_LAST_CHECK, "") }.getOrNull().orEmpty()
        if (last.isBlank()) return true
        val parsed = runCatching { LocalDateTime.parse(last, ISO) }.getOrNull() ?: return true
        return parsed.plusHours(CHECK_INTERVAL_HOURS.toLong()).isBefore(LocalDateTime.now())
    }

    /** Запомнить, что проверка была. */
    fun markChecked(settings: java.util.prefs.Preferences?) {
        runCatching { settings?.put(PREFS_LAST_CHECK, LocalDateTime.now().format(ISO)) }
    }

    private val ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    /** Скачать установщик в папку «Загрузки» (если ссылка на файл известна). */
    fun downloadInstaller(url: String, fileName: String): File? = runCatching {
        val dir = File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory }
            ?: File(System.getProperty("java.io.tmpdir"))
        val target = File(dir, fileName)
        java.net.URI(url).toURL().openStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        target
    }.getOrNull()
}
