package com.darmon.desktop.net

import java.util.Properties

/**
 * Конфигурация единственного production-сервера Supabase.
 *
 * Адрес и публичный anon/publishable-ключ вшиваются в EXE на этапе GitHub
 * Actions из Secrets. Пользовательский интерфейс не позволяет заменить сервер:
 * это предотвращает подключение директором к случайному или подменённому
 * проекту Supabase.
 *
 * ВАЖНО: anon/publishable-ключ публичен по замыслу Supabase. Доступ к данным
 * защищают RLS и серверные RPC. SUPABASE_SERVICE_ROLE_KEY в клиент не попадает.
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

/**
 * Читает только конфигурацию, которую вложил workflow в конкретную сборку.
 * Файл находится внутри classpath и создаётся из GitHub Secrets; вручную
 * изменить сервер из установленного приложения нельзя.
 */
object ConfigStore {

    private const val bundledResource = "config.properties"

    fun load(): ServerConfig = readBundledConfig()

    private fun readBundledConfig(): ServerConfig = runCatching {
        val stream = ConfigStore::class.java.classLoader
            .getResourceAsStream(bundledResource)
            ?: return@runCatching ServerConfig("", "")
        val props = Properties()
        stream.use { props.load(it) }
        ServerConfig(
            url = props.getProperty("supabase.url").orEmpty().trim(),
            anonKey = props.getProperty("supabase.anon_key").orEmpty().trim(),
        )
    }.getOrElse { ServerConfig("", "") }
}
