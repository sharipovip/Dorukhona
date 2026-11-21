package com.darmon.desktop.net

import java.io.File
import java.util.Properties

/**
 * Суроғаи сервер и публичный (anon) ключ Supabase.
 *
 * Откуда берём, по старшинству:
 *   1. параметры запуска: -Ddorukhona.url=... -Ddorukhona.key=...
 *   2. файл пользователя: %APPDATA%\Dorukhona\config.properties
 *   3. файл внутри сборки: config.properties (его создаёт GitHub Actions
 *      из Secrets при сборке EXE)
 *
 * Если нигде ничего нет — приложение открывает экран «Подключение», где
 * адрес и ключ можно вписать вручную. Так EXE можно собрать без секретов
 * и настроить у директора на месте.
 *
 * ВАЖНО: anon-ключ — публичный по замыслу Supabase (доступ регулирует RLS).
 * Никаких service_role ключей в клиент не попадает.
 */
data class ServerConfig(val url: String, val anonKey: String) {

    val isConfigured: Boolean
        get() = url.startsWith("https://") && anonKey.isNotBlank() && !url.contains("xxxx")

    /** Срезаем хвосты вида /rest/v1 — их часто копируют из панели Supabase. */
    val baseUrl: String
        get() = url.trim().trimEnd('/')
            .removeSuffix("/rest/v1")
            .removeSuffix("/rest")
            .trimEnd('/')
}

object ConfigStore {

    private val userFile: File by lazy {
        val appData = System.getenv("APPDATA")
            ?: System.getProperty("user.home")
        File(appData, "Dorukhona").apply { mkdirs() }.resolve("config.properties")
    }

    fun load(): ServerConfig {
        // 1. параметры запуска
        val fromProps = ServerConfig(
            url = System.getProperty("dorukhona.url").orEmpty(),
            anonKey = System.getProperty("dorukhona.key").orEmpty(),
        )
        if (fromProps.isConfigured) return fromProps

        // 2. файл пользователя
        val user = readFile(userFile)
        if (user.isConfigured) return user

        // 3. настройки, вшитые при сборке
        val bundled = readResource()
        if (bundled.isConfigured) return bundled

        return ServerConfig("", "")
    }

    fun save(config: ServerConfig) {
        val props = Properties().apply {
            setProperty("supabase.url", config.url.trim())
            setProperty("supabase.anon_key", config.anonKey.trim())
        }
        userFile.outputStream().use { props.store(it, "Dorukhona desktop — server settings") }
    }

    private fun readFile(file: File): ServerConfig {
        if (!file.isFile) return ServerConfig("", "")
        return runCatching {
            val props = Properties()
            file.inputStream().use { props.load(it) }
            ServerConfig(
                url = props.getProperty("supabase.url").orEmpty(),
                anonKey = props.getProperty("supabase.anon_key").orEmpty(),
            )
        }.getOrElse { ServerConfig("", "") }
    }

    private fun readResource(): ServerConfig = runCatching {
        val stream = ConfigStore::class.java.classLoader
            .getResourceAsStream("config.properties")
            ?: return ServerConfig("", "")
        val props = Properties()
        stream.use { props.load(it) }
        ServerConfig(
            url = props.getProperty("supabase.url").orEmpty(),
            anonKey = props.getProperty("supabase.anon_key").orEmpty(),
        )
    }.getOrElse { ServerConfig("", "") }
}
