package com.darmon.app.data.remote

import com.darmon.app.BuildConfig
import com.darmon.app.data.remote.dto.InventoryBatchRowDto
import com.darmon.app.data.remote.dto.InventoryRowDto
import com.darmon.app.data.remote.dto.MedicineRowDto
import com.darmon.app.data.remote.dto.PullCursorDto
import com.darmon.app.data.remote.dto.PullResponse
import com.darmon.app.data.remote.dto.PullTablesDto
import com.darmon.app.data.remote.dto.SyncOperationDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

/**
 * Ошибка Auth/REST с уже разобранным кодом Supabase.
 * Сырые URL и тела ответа намеренно не попадают в message: этот объект может
 * дойти до UI, а пользователю нужны понятные локализованные подсказки.
 */
class SupabaseApiException(
    val statusCode: Int,
    val errorCode: String?,
    val serverMessage: String?,
    val operation: String,
) : IllegalStateException(
    "Supabase $operation failed (${errorCode ?: statusCode})",
)

private val AuthJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

private fun supabaseError(statusCode: Int, raw: String, operation: String): SupabaseApiException {
    val json = runCatching { AuthJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    fun field(name: String): String? = json?.get(name)
        ?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        ?.takeIf { it.isNotBlank() }
    return SupabaseApiException(
        statusCode = statusCode,
        errorCode = field("error_code") ?: field("code") ?: field("error"),
        serverMessage = field("msg") ?: field("message") ?: field("error_description"),
        operation = operation,
    )
}

private suspend fun HttpResponse.requireSuccess(operation: String): String {
    val raw = bodyAsText()
    if (status.value !in 200..299) {
        throw supabaseError(status.value, raw, operation)
    }
    return raw
}

/**
 * The sync RPCs return JSON objects. Decode their error body ourselves instead
 * of letting Ktor throw a generic ResponseException and losing the real HTTP
 * status/code that explains the failed synchronization.
 */
private suspend inline fun <reified T> HttpResponse.requireJsonBody(operation: String): T {
    val raw = bodyAsText()
    if (status.value !in 200..299) {
        throw supabaseError(status.value, raw, operation)
    }
    return AuthJson.decodeFromString(raw)
}

internal fun normalizeAuthResponse(raw: String): SupabaseAuthResponse {
    val root = AuthJson.parseToJsonElement(raw).jsonObject
    val response = AuthJson.decodeFromJsonElement<SupabaseAuthResponse>(root)
    // GoTrue normally wraps the user in { user: {...} }. Some deployments,
    // proxies, and older Auth responses return the user object at the root.
    // Normalize both shapes so registration never loses the real server ID.
    if (response.user != null) return response
    val directId = root["id"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
    if (directId.isNullOrBlank()) return response
    val directEmail = root["email"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
    val directIdentities = root["identities"]?.let {
        runCatching {
            AuthJson.decodeFromJsonElement<List<SupabaseIdentityDto>>(it)
        }.getOrNull()
    }
    return response.copy(
        user = SupabaseUserDto(
            id = directId,
            email = directEmail,
            identities = directIdentities,
        ),
    )
}

private suspend fun HttpResponse.authResponse(operation: String): SupabaseAuthResponse =
    normalizeAuthResponse(requireSuccess(operation))

internal fun buildSignupResendPayload(email: String): JsonObject = buildJsonObject {
    put("type", "signup")
    put("email", email)
}

internal fun buildPasswordRecoveryPayload(email: String): JsonObject = buildJsonObject {
    put("email", email)
}

@Serializable
data class SupabaseAuthResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    val user: SupabaseUserDto? = null,
)

@Serializable
data class SupabaseUserDto(
    val id: String,
    val email: String? = null,
    val identities: List<SupabaseIdentityDto>? = null,
)

@Serializable
data class SupabaseIdentityDto(
    @SerialName("identity_id") val identityId: String? = null,
    val provider: String? = null,
)

/**
 * GoTrue can hide a repeated signup behind a successful 200 response. The
 * empty identities array marks that no new identity was created; a fresh
 * email signup has an identity. `/resend` safely no-ops if the existing user
 * was already confirmed, and sends the message when the user is unconfirmed.
 */
internal fun isExistingSignupWithoutSessionResponse(response: SupabaseAuthResponse): Boolean =
    response.accessToken.isNullOrBlank() && response.user?.identities?.isEmpty() == true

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
            expectSuccess = false
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
            })
        }.authResponse("sign in")
    }

    suspend fun refreshSession(refreshToken: String): SupabaseAuthResponse {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        require(refreshToken.isNotBlank())
        return client.post("$url/auth/v1/token?grant_type=refresh_token") {
            expectSuccess = false
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("refresh_token", refreshToken) })
        }.authResponse("refresh session")
    }

    suspend fun signUp(
        email: String,
        password: String,
        fullName: String,
        emailRedirectTo: String? = null,
        termsVersion: String? = null,
        privacyVersion: String? = null,
        legalConsentAt: String? = null,
    ): SupabaseAuthResponse {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        return client.post("$url/auth/v1/signup") {
            expectSuccess = false
            emailRedirectTo?.let { parameter("redirect_to", it) }
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
                put("data", buildJsonObject {
                    put("full_name", fullName)
                    termsVersion?.let { put("terms_version", it) }
                    privacyVersion?.let { put("privacy_version", it) }
                    legalConsentAt?.let { put("legal_consent_at", it) }
                })
            })
        }.authResponse("sign up")
    }

    /** Resend confirmation for a signup that was created before the app finished onboarding. */
    suspend fun resendSignupConfirmation(email: String, emailRedirectTo: String) {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        client.post("$url/auth/v1/resend") {
            expectSuccess = false
            // GoTrue reads type and email from the JSON request body. Keep the
            // redirect in the query string: Auth JS uses the same contract and
            // otherwise a resend falls back to the project Site URL instead of
            // returning to the Android deep link.
            parameter("redirect_to", emailRedirectTo)
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            setBody(buildSignupResendPayload(email))
        }.requireSuccess("signup confirmation")
    }

    suspend fun sendPasswordRecovery(email: String) {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        client.post("$url/auth/v1/recover") {
            expectSuccess = false
            parameter("redirect_to", "com.darmon.app://auth/reset")
            header("apikey", anonKey)
            contentType(ContentType.Application.Json)
            // Keep the recovery payload to GoTrue's stable public contract.
            // An empty gotrue_meta_security object is only needed for CAPTCHA
            // flows and makes some Auth deployments reject the request.
            setBody(buildPasswordRecoveryPayload(email))
        }.requireSuccess("password recovery")
    }

    suspend fun updatePassword(recoveryAccessToken: String, newPassword: String) {
        check(isConfigured) { AppStrings.get(R.string.error_cloud_not_configured) }
        client.put("$url/auth/v1/user") {
            expectSuccess = false
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $recoveryAccessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("password", newPassword) })
        }.requireSuccess("update password")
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

    /** Director-only, tenant-scoped activation change. The server policy checks the target row. */
    suspend fun setStaffActive(accessToken: String, staffId: String, isActive: Boolean) {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && staffId.isNotBlank())
        client.patch("$url/rest/v1/staff_profiles") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("Prefer", "return=minimal")
            parameter("id", "eq.$staffId")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("is_active", isActive) })
        }
    }

    /** Create a branch through the director's RLS policy; never create only local state. */
    suspend fun createPharmacy(
        accessToken: String,
        orgId: String,
        name: String,
        address: String?,
        phone: String?,
    ): SupabasePharmacyDto {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && orgId.isNotBlank() && name.isNotBlank())
        val rows: List<SupabasePharmacyDto> = client.post("$url/rest/v1/pharmacies") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("Prefer", "return=representation")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("org_id", orgId)
                put("name", name.trim())
                if (address.isNullOrBlank()) put("address", JsonNull) else put("address", address.trim())
                if (phone.isNullOrBlank()) put("phone", JsonNull) else put("phone", phone.trim())
            })
        }.body()
        return rows.single()
    }

    /**
     * Stable, tenant-checked inventory pull. The server returns a high-water
     * mark and a (server_updated_at|id) cursor so equal timestamps cannot be
     * skipped. The same RPC is used by the Worker and the direct fallback.
     */
    suspend fun pullInventory(accessToken: String, pharmacyId: String, cursor: String?): PullResponse {
        check(accessToken.isNotBlank()) { "Access token is required" }
        require(pharmacyId.isNotBlank())
        val cursorValue = cursor?.takeIf { it.isNotBlank() }
        val separator = cursorValue?.lastIndexOf('|') ?: -1
        val afterUpdatedAt = if (cursorValue != null && separator > 0) {
            cursorValue.substring(0, separator)
        } else {
            cursorValue
        }
        val afterId = if (cursorValue != null && separator > 0) {
            cursorValue.substring(separator + 1).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val payload = buildJsonObject {
            put("p_pharmacy_id", pharmacyId)
            if (afterUpdatedAt.isNullOrBlank()) put("p_after_updated_at", JsonNull)
            else put("p_after_updated_at", afterUpdatedAt)
            if (afterId.isNullOrBlank()) put("p_after_id", JsonNull)
            else put("p_after_id", afterId)
            put("p_limit", 500)
        }
        val raw: JsonObject = client.post("$url/rest/v1/rpc/pull_inventory_delta_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.requireJsonBody("inventory pull")
        val rows = raw["inventory"]?.jsonArray?.map {
            Json.decodeFromJsonElement<InventoryRowDto>(it)
        }.orEmpty()
        val batches = raw["batches"]?.jsonArray?.map {
            Json.decodeFromJsonElement<InventoryBatchRowDto>(it)
        }.orEmpty()
        val medicines = raw["medicines"]?.jsonArray?.map {
            Json.decodeFromJsonElement<MedicineRowDto>(it)
        }.orEmpty()
        val hasMore = raw["has_more"]?.jsonPrimitive?.content?.toBoolean() ?: false
        val next = raw["next_cursor"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        return PullResponse(
            serverTime = raw["server_time"]?.jsonPrimitive?.content,
            cursor = PullCursorDto(offset = rows.size, hasMore = hasMore, next = next),
            tables = PullTablesDto(inventory = rows, batches = batches, medicines = medicines),
        )
    }

    /** Apply one outbox operation in the same transaction used by the Worker. */
    suspend fun applySyncOperation(
        accessToken: String,
        operation: SyncOperationDto,
        deviceId: String,
    ): JsonObject {
        check(accessToken.isNotBlank()) { "Access token is required" }
        return client.post("$url/rest/v1/rpc/apply_sync_operation_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("p_operation", buildJsonObject {
                    put("client_uuid", operation.clientUuid)
                    put("type", operation.type)
                    put("occurred_at", operation.occurredAt)
                    put("device_id", deviceId)
                    put("payload", operation.payload)
                })
            })
        }.requireJsonBody("atomic sync push")
    }

    /**
     * Первичная регистрация аптеки: организация + филиал + профиль директора.
     *
     * Серверная v2-функция дополнительно проверяет legal metadata, записывает
     * неизменяемый audit-факт согласия и проверяет владельца организации и
     * филиала перед повторным bootstrap.
     */
    suspend fun bootstrapOrganization(
        accessToken: String,
        orgId: String,
        orgName: String,
        pharmacyId: String,
        pharmacyName: String,
        address: String?,
        directorName: String?,
        termsVersion: String,
        privacyVersion: String,
        legalConsentAt: String,
    ): JsonObject {
        val body = buildJsonObject {
            put("p_org_id", orgId)
            put("p_org_name", orgName)
            put("p_pharmacy_id", pharmacyId)
            put("p_pharmacy_name", pharmacyName)
            put("p_address", address ?: "")
            put("p_director_name", directorName ?: "")
            put("p_terms_version", termsVersion)
            put("p_privacy_version", privacyVersion)
            put("p_legal_consent_at", legalConsentAt)
        }
        return client.post("$url/rest/v1/rpc/bootstrap_organization_v2") {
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

    /**
     * Создать расход через ограниченный RPC (миграция 0008).
     * Только подтверждённые ответы created/duplicate считаются успехом.
     * На экраны/синхронизацию этот метод пока НЕ подключён.
     */
    suspend fun createExpense(accessToken: String, expense: com.darmon.app.data.local.entity.ExpenseEntity): String {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank()) { "Access token is required" }
        val response = client.post("$url/rest/v1/rpc/create_pharmacy_expense_v3") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(expenseRpcBody(expense))
        }.bodyAsText()
        val result = Json.parseToJsonElement(response).jsonPrimitive.content
        check(result == "created" || result == "duplicate") { "Unrecognized expense acknowledgement" }
        return result
    }

    /** Страница расходов одного филиала. RLS дополнительно проверяет доступ на сервере. */
    suspend fun fetchExpensePage(
        accessToken: String, orgId: String, pharmacyId: String, staffId: String, afterId: String?, limit: Int = 200,
    ): List<com.darmon.app.data.remote.dto.ExpenseRowDto> {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && orgId.isNotBlank() && pharmacyId.isNotBlank() && staffId.isNotBlank())
        require(limit in 1..200)
        val payload = buildJsonObject {
            put("p_pharmacy_id", pharmacyId)
            put("p_expected_staff_id", staffId)
            if (afterId == null) put("p_after_id", kotlinx.serialization.json.JsonNull) else put("p_after_id", afterId)
            put("p_limit", limit)
        }
        return client.post("$url/rest/v1/rpc/fetch_pharmacy_expenses_v3") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.body()
    }

    /** Branch-scoped expense catalog. These methods require migration 0015 on the server. */
    suspend fun upsertExpenseCategory(
        accessToken: String, expectedStaffId: String, pharmacyId: String,
        category: com.darmon.app.data.local.entity.ExpenseCategoryEntity,
    ): com.darmon.app.data.remote.dto.ExpenseCategoryRowDto {
        check(isConfigured)
        require(accessToken.isNotBlank() && expectedStaffId.isNotBlank() && pharmacyId.isNotBlank())
        val payload = buildJsonObject {
            put("p_expected_staff_id", expectedStaffId)
            put("p_pharmacy_id", pharmacyId)
            put("p_id", category.id)
            put("p_name", category.name)
            put("p_is_active", category.isActive)
        }
        val rows: List<com.darmon.app.data.remote.dto.ExpenseCategoryRowDto> = client.post("$url/rest/v1/rpc/upsert_pharmacy_expense_category_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.requireJsonBody("expense category push")
        return rows.single().also { it.toEntity(category.orgId, pharmacyId) }
    }

    suspend fun fetchExpenseCategories(
        accessToken: String, expectedStaffId: String, pharmacyId: String,
    ): List<com.darmon.app.data.remote.dto.ExpenseCategoryRowDto> {
        check(isConfigured)
        require(accessToken.isNotBlank() && expectedStaffId.isNotBlank() && pharmacyId.isNotBlank())
        val payload = buildJsonObject {
            put("p_expected_staff_id", expectedStaffId)
            put("p_pharmacy_id", pharmacyId)
        }
        return client.post("$url/rest/v1/rpc/fetch_pharmacy_expense_categories_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.requireJsonBody("expense category pull")
    }

    suspend fun upsertElectricitySettings(
        accessToken: String, expectedStaffId: String, expectedOrgId: String, pharmacyId: String, tariffText: String,
    ): com.darmon.app.data.remote.dto.ElectricitySettingsRowDto {
        check(isConfigured)
        require(accessToken.isNotBlank() && expectedStaffId.isNotBlank() && expectedOrgId.isNotBlank() && pharmacyId.isNotBlank())
        val payload = buildJsonObject {
            put("p_expected_staff_id", expectedStaffId)
            put("p_pharmacy_id", pharmacyId)
            put("p_tariff_text", tariffText)
        }
        val rows: List<com.darmon.app.data.remote.dto.ElectricitySettingsRowDto> = client.post("$url/rest/v1/rpc/upsert_pharmacy_electricity_settings_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.requireJsonBody("electricity settings push")
        return rows.single().also { it.toEntity(expectedOrgId = expectedOrgId, expectedPharmacyId = pharmacyId) }
    }

    suspend fun fetchElectricitySettings(
        accessToken: String, expectedStaffId: String, pharmacyId: String,
    ): List<com.darmon.app.data.remote.dto.ElectricitySettingsRowDto> {
        check(isConfigured)
        require(accessToken.isNotBlank() && expectedStaffId.isNotBlank() && pharmacyId.isNotBlank())
        val payload = buildJsonObject {
            put("p_expected_staff_id", expectedStaffId)
            put("p_pharmacy_id", pharmacyId)
        }
        return client.post("$url/rest/v1/rpc/fetch_pharmacy_electricity_settings_v1") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.requireJsonBody("electricity settings pull")
    }

    /** Loyalty RPC: require the matching Supabase migrations and an authenticated session. */
    suspend fun registerLoyaltyCustomer(accessToken: String, registration: LoyaltyRegistration): String {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank())
        val payload = loyaltyRegisterBody(registration)
        val raw = client.post("$url/rest/v1/rpc/register_loyalty_customer") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.bodyAsText()
        val result = Json.parseToJsonElement(raw).jsonPrimitive.content
        check(result == "created" || result == "duplicate") { "Unexpected loyalty acknowledgement" }
        return result
    }

    suspend fun lookupLoyaltyCard(accessToken: String, pharmacyId: String, qrCode: String): com.darmon.app.data.remote.dto.LoyaltyLookupDto? {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank())
        val payload = loyaltyLookupBody(pharmacyId, qrCode)
        val result: List<com.darmon.app.data.remote.dto.LoyaltyLookupDto> = client.post("$url/rest/v1/rpc/lookup_loyalty_card") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.body()
        check(result.size <= 1 && result.all { it.verificationRequired }) { "Invalid loyalty lookup response" }
        return result.singleOrNull()
    }

    suspend fun getLoyaltyCheckoutQuote(
        accessToken: String, staffId: String, pharmacyId: String, qrCode: String,
    ): com.darmon.app.data.remote.dto.LoyaltyCheckoutQuoteDto? {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && java.util.UUID.fromString(staffId).toString() == staffId)
        require(java.util.UUID.fromString(pharmacyId).toString() == pharmacyId)
        require(com.darmon.app.core.loyalty.LoyaltyCardCode.parse(qrCode) != null)
        val rows: List<com.darmon.app.data.remote.dto.LoyaltyCheckoutQuoteDto> = client.post("$url/rest/v1/rpc/get_loyalty_checkout_quote_v1") {
            header("apikey", anonKey); header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("p_expected_staff_id", staffId); put("p_pharmacy_id", pharmacyId); put("p_qr_code", qrCode)
            })
        }.body()
        check(rows.size <= 1)
        return rows.singleOrNull()?.also {
            require(it.cardScope in setOf("branch", "network") && it.discountBasisPoints in 0..1500 && it.policyRevision > 0)
            require(java.util.UUID.fromString(it.customerId).toString() == it.customerId)
        }
    }

    suspend fun recordLoyaltyMonthlyAccrual(
        accessToken: String, staffId: String, pharmacyId: String,
        operationId: String, customerId: String, occurredAt: String, amountMinor: Long,
    ): String {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && amountMinor >= 0)
        listOf(staffId, pharmacyId, operationId, customerId).forEach {
            require(java.util.UUID.fromString(it).toString() == it)
        }
        val raw = client.post("$url/rest/v1/rpc/record_loyalty_monthly_accrual_v1") {
            header("apikey", anonKey); header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("p_expected_staff_id", staffId); put("p_pharmacy_id", pharmacyId)
                put("p_customer_id", customerId); put("p_operation_id", operationId)
                put("p_occurred_at", occurredAt); put("p_amount_minor", amountMinor)
            })
        }.bodyAsText()
        val status = Json.parseToJsonElement(raw).jsonPrimitive.content
        check(status in setOf("recorded", "duplicate"))
        return status
    }

    suspend fun getLoyaltyMonthlySummary(
        accessToken: String, staffId: String, pharmacyId: String, customerId: String, limit: Int = 24,
    ): List<com.darmon.app.data.remote.dto.LoyaltyMonthlySummaryDto> {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && limit in 1..60)
        listOf(staffId, pharmacyId, customerId).forEach { require(java.util.UUID.fromString(it).toString() == it) }
        val rows: List<com.darmon.app.data.remote.dto.LoyaltyMonthlySummaryDto> = client.post("$url/rest/v1/rpc/get_loyalty_monthly_summary_v1") {
            header("apikey", anonKey); header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("p_expected_staff_id", staffId); put("p_pharmacy_id", pharmacyId)
                put("p_customer_id", customerId); put("p_limit", limit)
            })
        }.body()
        require(rows.size <= limit && rows.all { it.purchaseCount >= 0 && it.purchaseAmountMinor >= 0 })
        return rows
    }

    suspend fun setLoyaltyPolicy(accessToken: String, pharmacyId: String, scope: String,
        policy: com.darmon.app.core.loyalty.DiscountPolicy, revision: Long): Long {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank())
        require(policy is com.darmon.app.core.loyalty.DiscountPolicy.Fixed && policy.basisPoints in 0..1500) {
            "Loyalty POS supports fixed discounts up to 15%"
        }
        val payload = loyaltyPolicyBody(pharmacyId, scope, policy, revision)
        val raw = client.post("$url/rest/v1/rpc/set_loyalty_policy") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.bodyAsText()
        val nextRevision = Json.parseToJsonElement(raw).jsonPrimitive.long
        check(nextRevision > revision) { "Invalid policy revision" }
        return nextRevision
    }

    /** Только для директора: выборка политики через RLS. Отсутствие не означает 0%. */
    suspend fun fetchLoyaltyPolicy(accessToken: String, orgId: String, pharmacyId: String): com.darmon.app.data.remote.dto.LoyaltyPolicyDto? {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && orgId.isNotBlank() && pharmacyId.isNotBlank())
        val result: List<com.darmon.app.data.remote.dto.LoyaltyPolicyDto> = client.get("$url/rest/v1/loyalty_policies") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            parameter("org_id", "eq.$orgId")
            parameter("pharmacy_id", "eq.$pharmacyId")
            parameter("select", "pharmacy_id,org_id,default_scope,discount_mode,fixed_basis_points,tiers,revision")
            parameter("limit", "2")
        }.body()
        check(result.size <= 1) { "Duplicate loyalty policy" }
        return result.singleOrNull()?.also { it.checkedPolicy(orgId, pharmacyId) }
    }

    /** Директор получает состояние карточки, но не старый QR. */
    suspend fun loyaltyCardStatus(accessToken: String, customerId: String): com.darmon.app.data.remote.dto.LoyaltyCardStatusDto {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank() && java.util.UUID.fromString(customerId).toString() == customerId)
        val result: List<com.darmon.app.data.remote.dto.LoyaltyCardStatusDto> = client.post("$url/rest/v1/rpc/loyalty_card_status") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("p_customer_id", customerId) })
        }.body()
        check(result.size == 1 && result.single().version >= 1) { "Invalid card status" }
        return result.single()
    }

    /**
     * Черновик перевыпуска. При `superseded` QR этого запроса уже недействителен.
     * Отметка о проверке не является автоматическим подтверждением личности.
     */
    suspend fun reissueLoyaltyCard(accessToken: String, customerId: String, requestId: String,
        expectedVersion: Long, newQr: String, identityChecked: Boolean): com.darmon.app.data.remote.dto.LoyaltyReissueDto {
        check(isConfigured) { "Supabase is not configured" }
        require(accessToken.isNotBlank())
        val payload = loyaltyReissueBody(customerId, requestId, expectedVersion, newQr, identityChecked)
        val result: com.darmon.app.data.remote.dto.LoyaltyReissueDto = client.post("$url/rest/v1/rpc/reissue_loyalty_card") {
            header("apikey", anonKey)
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.body()
        check(result.status in setOf("created", "duplicate", "superseded") && result.version == expectedVersion + 1) {
            "Invalid reissue acknowledgement"
        }
        return result
    }

}
