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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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
        }.body()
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
        }.body()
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
        }.body()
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
        }.body()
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
