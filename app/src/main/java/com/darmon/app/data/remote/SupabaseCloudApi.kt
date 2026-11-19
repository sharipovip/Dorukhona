package com.darmon.app.data.remote

import com.darmon.app.BuildConfig
import com.darmon.app.data.remote.dto.InventoryRowDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

@Serializable
data class SupabaseAuthResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val user: SupabaseUserDto? = null,
)

@Serializable
data class SupabaseUserDto(
    val id: String,
    val email: String? = null,
)

@Serializable
data class SupabaseStaffProfileDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("org_id") val orgId: String,
    @SerialName("pharmacy_id") val pharmacyId: String? = null,
    @SerialName("full_name") val fullName: String,
    val role: String,
    @SerialName("is_active") val isActive: Boolean = true,
)

@Serializable
data class SupabasePharmacyDto(
    val id: String,
    @SerialName("org_id") val orgId: String,
    val name: String,
    val address: String? = null,
    val phone: String? = null,
    @SerialName("is_active") val isActive: Boolean = true,
)

@Serializable
data class SupabaseOrgDto(
    val id: String,
    val name: String,
    @SerialName("owner_id") val ownerId: String,
)

/**
 * Прямой клиент Supabase REST + Auth (Ktor).
 * Работает как с новыми ключами sb_publishable_..., так и с классическими JWT anon-ключами.
 * Используется для авторизации, восстановления пароля и прямой облачной синхронизации,
 * если внешний Cloudflare Worker ещё не подключён в API_BASE_URL.
 */
@Singleton
class SupabaseCloudApi @Inject constructor(
    private val client: HttpClient,
) {
    /**
     * Приводим адрес к виду https://project.supabase.co — без хвостов.
     *
     * Люди часто копируют из панели Supabase адрес вместе с /rest/v1/.
     * Если оставить хвост, код склеит /rest/v1/auth/v1/token — и вход упадёт.
     * Поэтому хвост срезаем здесь, а не надеемся на аккуратность при вставке.
     */
    private val url: String = BuildConfig.SUPABASE_URL
        .trim()
        .trimEnd('/')
        .removeSuffix("/rest/v1")
        .removeSuffix("/rest")
        .trimEnd('/')

    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()

    val isConfigured: Boolean
        get() = url.startsWith("https://") && anonKey.isNotBlank() && !url.contains("xxxx")

    suspend fun signInWithPassword(email: String, password: String): SupabaseAuthResponse {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        return client.post("$url/auth/v1/token?grant_type=password") {
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
            })
        }.body()
    }

    suspend fun signUp(
        email: String,
        password: String,
        fullName: String,
        emailRedirectTo: String? = null,
    ): SupabaseAuthResponse {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        return client.post("$url/auth/v1/signup") {
            emailRedirectTo?.let { parameter("redirect_to", it) }
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
                put("data", buildJsonObject { put("full_name", fullName) })
            })
        }.body()
    }

    suspend fun sendPasswordRecovery(email: String) {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        client.post("$url/auth/v1/recover") {
            parameter("redirect_to", "com.darmon.app://auth/reset")
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("gotrue_meta_security", buildJsonObject { })
            })
        }
    }

    suspend fun updatePassword(recoveryAccessToken: String, newPassword: String) {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        client.put("$url/auth/v1/user") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $recoveryAccessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("password", newPassword) })
        }
    }

    suspend fun fetchMyStaffProfile(accessToken: String, userId: String): SupabaseStaffProfileDto? {
        val list: List<SupabaseStaffProfileDto> = client.get("$url/rest/v1/staff_profiles") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            parameter("user_id", "eq.$userId")
            parameter("deleted_at", "is.null")
            parameter("limit", "1")
        }.body()
        return list.firstOrNull()
    }

    /** Название организации — для подтверждения удаления аккаунта. */
    suspend fun fetchOrganization(accessToken: String, orgId: String): SupabaseOrgDto? {
        val list: List<SupabaseOrgDto> = client.get("$url/rest/v1/organizations") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            parameter("id", "eq.$orgId")
            parameter("select", "id,name,owner_id")
            parameter("limit", "1")
        }.body()
        return list.firstOrNull()
    }

    suspend fun fetchPharmacies(accessToken: String, orgId: String): List<SupabasePharmacyDto> =
        client.get("$url/rest/v1/pharmacies") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            parameter("org_id", "eq.$orgId")
            parameter("deleted_at", "is.null")
        }.body()

    suspend fun fetchStaffList(accessToken: String, orgId: String): List<SupabaseStaffProfileDto> =
        client.get("$url/rest/v1/staff_profiles") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            parameter("org_id", "eq.$orgId")
            parameter("deleted_at", "is.null")
        }.body()

    suspend fun pullInventory(accessToken: String?, pharmacyId: String, since: String?): List<InventoryRowDto> {
        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: anonKey
        return client.get("$url/rest/v1/inventory") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $bearer")
            parameter("pharmacy_id", "eq.$pharmacyId")
            parameter(
                "select",
                "id,medicine_id,quantity,retail_price,purchase_price,min_threshold,server_updated_at",
            )
            if (!since.isNullOrBlank()) {
                parameter("server_updated_at", "gt.$since")
            }
            parameter("order", "server_updated_at.asc")
            parameter("limit", "500")
        }.body()
    }

    /**
     * Первичная регистрация аптеки: организация + филиал + профиль директора.
     *
     * Вызывает SQL-функцию public.bootstrap_organization (миграция 0006).
     * Функция выполняется на сервере с SECURITY DEFINER, поэтому обходит RLS —
     * иначе клиент не имеет права создать организацию (и это правильно:
     * иначе любой залогиненный мог бы плодить их пачками).
     *
     * Повторный вызов безопасен: если профиль уже есть, вернётся
     * created = false и существующие идентификаторы.
     */
    suspend fun bootstrapOrganization(
        accessToken: String,
        orgId: String,
        orgName: String,
        pharmacyId: String,
        pharmacyName: String,
        address: String?,
        directorName: String?,
    ): JsonObject {
        val body = buildJsonObject {
            put("p_org_id", orgId)
            put("p_org_name", orgName)
            put("p_pharmacy_id", pharmacyId)
            put("p_pharmacy_name", pharmacyName)
            put("p_address", address ?: "")
            put("p_director_name", directorName ?: "")
        }
        return client.post("$url/rest/v1/rpc/bootstrap_organization") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()
    }

    /**
     * Удаление сотрудника вместе со всеми его данными (чеки, возвраты, смены,
     * движения склада). Решение принимает сервер: функция public.fn_staff_delete
     * проверяет, что вызывающий — директор этой же организации.
     *
     * Только online: без сети вызывать нельзя, иначе на сервере останутся данные.
     */
    suspend fun deleteStaffMember(accessToken: String, staffId: String): JsonObject =
        client.post("$url/rest/v1/rpc/fn_staff_delete") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("p_staff_id", staffId) })
        }.body()

    /**
     * Удаление своего аккаунта владельцем организации: вместе с аккаунтом
     * удаляется вся организация (филиалы, склад, чеки, сотрудники, файлы).
     *
     * p_org_name — название организации, введённое вручную для подтверждения.
     */
    suspend fun deleteMyAccount(accessToken: String, orgName: String): JsonObject =
        client.post("$url/rest/v1/rpc/fn_account_delete") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("p_org_name", orgName) })
        }.body()

    /**
     * Загрузка файла в Supabase Storage (PUT, идемпотентно — x-upsert).
     * Путь и права контролирует политика storage.objects (пишет только org_id из JWT).
     * Возвращает публичный URL объекта.
     */
    suspend fun uploadToStorage(
        accessToken: String,
        bucket: String,
        path: String,
        bytes: ByteArray,
        mimeType: String,
    ): String {
        client.put("$url/storage/v1/object/$bucket/$path") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("x-upsert", "true")
            contentType(ContentType.parse(mimeType))
            setBody(bytes)
        }
        return publicUrl(bucket, path)
    }

    /** Публичная ссылка на объект в бакете media (читают все, запись — менеджеры). */
    fun publicUrl(bucket: String, path: String): String =
        "$url/storage/v1/object/public/$bucket/$path"

    /** Вставка массива строк за один запрос (check constraints и схемы — на сервере). */
    suspend fun postRows(accessToken: String?, table: String, payload: kotlinx.serialization.json.JsonArray) {
        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: anonKey
        client.post("$url/rest/v1/$table") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $bearer")
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
    }

    suspend fun postRow(accessToken: String?, table: String, payload: JsonObject) {
        val bearer = accessToken?.takeIf { it.isNotBlank() } ?: anonKey
        client.post("$url/rest/v1/$table") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $bearer")
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
    }
}
