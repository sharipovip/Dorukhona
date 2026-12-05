package com.darmon.app.data.remote

import com.darmon.app.data.local.model.CatalogManifest
import com.darmon.app.data.remote.dto.PullResponse
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.PushResponse
import com.darmon.app.data.sync.SyncSettings
import com.darmon.app.di.BaseUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

/**
 * Client for the Worker gateway. The normal production path is the gateway;
 * the separate SupabaseCloudApi is retained only as an authenticated direct
 * fallback when API_BASE_URL has not been configured.
 */
@Singleton
class SyncApi @Inject constructor(
    private val client: HttpClient,
    private val settings: SyncSettings,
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
        val token = settings.accessTokenValue()
            ?.takeIf { it.isNotBlank() }
            ?: error(AppStrings.get(R.string.sync_error_no_session))
        return client.post("$base/v1/sync/push") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    /**
     * Дельта остатков для КОНКРЕТНОГО филиала (сервер не угадывает, какой филиал у устройства).
     * Раньше параметр не передавался — и шлюз не мог безопасно обслуживать несколько аптек.
     */
    suspend fun pull(cursor: String?, pharmacyId: String): PullResponse {
        requireConfigured()
        val token = settings.accessTokenValue()
            ?.takeIf { it.isNotBlank() }
            ?: error(AppStrings.get(R.string.sync_error_no_session))
        return client.get("$base/v1/sync/pull") {
            header("Authorization", "Bearer $token")
            parameter("pharmacy_id", pharmacyId)
            if (!cursor.isNullOrBlank()) parameter("cursor", cursor)
        }.body()
    }

    /**
     * Closed-signup staff provisioning. The Worker creates the Auth user with
     * its service key and creates the profile only after director authorization.
     */
    suspend fun createStaff(
        fullName: String,
        email: String,
        password: String,
        role: String,
        pharmacyId: String,
        phone: String?,
    ): JsonObject {
        requireConfigured()
        val token = settings.accessTokenValue()
            ?.takeIf { it.isNotBlank() }
            ?: error(AppStrings.get(R.string.sync_error_no_session))
        return client.post("$base/v1/admin/staff") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("full_name", fullName)
                put("email", email)
                put("password", password)
                put("role", role)
                put("pharmacy_id", pharmacyId)
                if (!phone.isNullOrBlank()) put("phone", phone)
            })
        }.body()
    }

    /** Скачать файл каталога (снапшот или дельту). path — относительный или полный URL. */
    suspend fun download(path: String): ByteArray {
        requireConfigured()
        val url = if (path.startsWith("http")) path else "$base$path"
        return client.get(url).readRawBytes()
    }
}
