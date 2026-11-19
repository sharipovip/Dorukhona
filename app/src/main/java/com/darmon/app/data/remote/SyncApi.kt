package com.darmon.app.data.remote

import com.darmon.app.data.local.model.CatalogManifest
import com.darmon.app.data.remote.dto.PullResponse
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.PushResponse
import com.darmon.app.di.BaseUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.contentType
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

/**
 * Единственная точка выхода в сеть.
 *
 * Приложение НИКОГДА не обращается к Supabase напрямую: только к шлюзу
 * (Cloudflare Worker / локальный мок). Причина: шлюз держит service_role-ключ,
 * валидирует операции и защищает базу от 100 000 телефонов напрямую.
 */
@Singleton
class SyncApi @Inject constructor(
    private val client: HttpClient,
    @BaseUrl private val baseUrl: String,
) {
    private val base = baseUrl.trimEnd('/')

    /** Адрес шлюза задан? Если нет — приложение работает полностью офлайн. */
    val isConfigured: Boolean get() = base.isNotBlank()

    private fun requireConfigured() {
        check(isConfigured) { AppStrings.get(R.string.error_api_not_configured) }
    }

    suspend fun manifest(): CatalogManifest {
        requireConfigured()
        return client.get("$base/v1/catalog/manifest").body()
    }

    suspend fun push(request: PushRequest): PushResponse {
        requireConfigured()
        return client.post("$base/v1/sync/push") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    /**
     * Дельта остатков для КОНКРЕТНОГО филиала (сервер не угадывает, какой филиал у устройства).
     * Раньше параметр не передавался — и шлюз не мог безопасно обслуживать несколько аптек.
     */
    suspend fun pull(since: String?, pharmacyId: String): PullResponse {
        requireConfigured()
        return client.get("$base/v1/sync/pull") {
            parameter("pharmacy_id", pharmacyId)
            if (!since.isNullOrBlank()) parameter("since", since)
        }.body()
    }

    /** Скачать файл каталога (снапшот или дельту). path — относительный или полный URL. */
    suspend fun download(path: String): ByteArray {
        requireConfigured()
        val url = if (path.startsWith("http")) path else "$base$path"
        return client.get(url).readRawBytes()
    }
}
