package com.darmon.desktop.net

import com.darmon.desktop.model.AuthResponse
import com.darmon.desktop.model.DirectorDashboardPayload
import com.darmon.desktop.model.OrgRow
import com.darmon.desktop.model.PharmacyRow
import com.darmon.desktop.model.ReturnRow
import com.darmon.desktop.model.SaleRow
import com.darmon.desktop.model.ShiftRow
import com.darmon.desktop.model.StaffRow
import com.darmon.desktop.model.StockRow
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Клиент Supabase для ПК-версии: только REST + Auth, никакой логики поверх.
 *
 * Все права проверяет сервер (RLS + SECURITY DEFINER-функции), поэтому
 * ПК-версия не может сделать больше, чем разрешено роли вошедшего.
 */
class SupabaseApi(private val config: ServerConfig) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val client = HttpClient(OkHttp) {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 20_000
        }
    }

    private val base = config.baseUrl
    private val gateway = config.gatewayBaseUrl
    private val anon = config.anonKey

    val isGatewayConfigured: Boolean
        get() = config.isGatewayConfigured

    // ---------------------------------------------------------------- авторизация

    suspend fun signIn(email: String, password: String): AuthResponse {
        val response: HttpResponse = client.post("$base/auth/v1/token?grant_type=password") {
            header("apikey", anon)
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(buildJsonObject {
                put("email", email.trim())
                put("password", password)
            })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val parsed = runCatching { json.decodeFromString<AuthResponse>(body) }.getOrNull()
            throw IllegalStateException(
                parsed?.errorDescription ?: parsed?.msg ?: "Даромадан муяссар нашуд: ${response.status.value}"
            )
        }
        return json.decodeFromString(body)
    }

    /**
     * Reads the director dashboard through Cloudflare when configured.
     * The Worker authenticates the same bearer token, bundles sales/stock/staff
     * and keeps a short tenant-scoped edge cache, so refreshes do not fan out
     * from every PC directly to Supabase.
     */
    suspend fun directorDashboard(
        token: String,
        pharmacyId: String,
        sinceIso: String,
    ): DirectorDashboardPayload {
        check(isGatewayConfigured) { "Cloudflare gateway is not configured" }
        val response = client.get("$gateway/v1/director/dashboard") {
            header("apikey", anon)
            header(HttpHeaders.Authorization, "Bearer $token")
            parameter("pharmacy_id", pharmacyId)
            parameter("since", sinceIso)
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException(readError(response))
        }
        return json.decodeFromString(response.bodyAsText())
    }

    // ---------------------------------------------------------------- чтение данных

    private suspend fun <T> restGet(
        token: String,
        path: String,
        deserializer: DeserializationStrategy<T>,
        block: HttpRequestBuilder.() -> Unit,
    ): T {
        val response = client.get("$base/rest/v1/$path") {
            header("apikey", anon)
            header(HttpHeaders.Authorization, "Bearer $token")
            block()
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException(readError(response))
        }
        return json.decodeFromString(deserializer, response.bodyAsText())
    }

    private suspend fun readError(response: HttpResponse): String {
        val text = runCatching { response.bodyAsText() }.getOrDefault("")
        return when {
            text.contains("JWT") || response.status.value == 401 ->
                "Сессия тамом шуд — бори дигар ворид шавед"
            text.isBlank() -> "Хатои сервер: ${response.status.value}"
            else -> text.take(300)
        }
    }

    suspend fun profile(token: String, userId: String): StaffRow? =
        restGet(token, "staff_profiles", ListSerializer(StaffRow.serializer())) {
            parameter("user_id", "eq.$userId")
            parameter("deleted_at", "is.null")
            parameter("limit", "1")
        }.firstOrNull()

    suspend fun organization(token: String, orgId: String): OrgRow? =
        restGet(token, "organizations", ListSerializer(OrgRow.serializer())) {
            parameter("id", "eq.$orgId")
            parameter("select", "id,name")
            parameter("limit", "1")
        }.firstOrNull()

    suspend fun pharmacies(token: String, orgId: String): List<PharmacyRow> =
        restGet(token, "pharmacies", ListSerializer(PharmacyRow.serializer())) {
            parameter("org_id", "eq.$orgId")
            parameter("deleted_at", "is.null")
            parameter("select", "id,name,address")
            parameter("order", "name.asc")
        }

    suspend fun staff(token: String, orgId: String): List<StaffRow> =
        restGet(token, "staff_profiles", ListSerializer(StaffRow.serializer())) {
            parameter("org_id", "eq.$orgId")
            parameter("deleted_at", "is.null")
            parameter("select", "id,user_id,org_id,pharmacy_id,full_name,role,is_active")
            parameter("order", "full_name.asc")
        }

    suspend fun sales(token: String, pharmacyId: String, sinceIso: String): List<SaleRow> =
        restGet(token, "sales", ListSerializer(SaleRow.serializer())) {
            parameter("pharmacy_id", "eq.$pharmacyId")
            parameter("occurred_at", "gte.$sinceIso")
            parameter("select", "id,occurred_at,total_amount,payment_method,receipt_no,cashier_id")
            parameter("order", "occurred_at.desc")
            parameter("limit", "1000")
        }

    suspend fun stock(token: String, pharmacyId: String): List<StockRow> =
        restGet(token, "inventory", ListSerializer(StockRow.serializer())) {
            parameter("pharmacy_id", "eq.$pharmacyId")
            parameter("select", "medicine_id,quantity,retail_price,min_threshold,medicines(name_tg,name_ru)")
            parameter("order", "quantity.asc")
            parameter("limit", "2000")
        }

    /**
     * Смены аптеки — только чтение, для Z-отчёта на ПК.
     *
     * Берём последние смены за период (по умолчанию — 30 дней, как и продажи).
     * Открытая смена тоже попадает в список: по ней можно посмотреть
     * промежуточный итог (X-отчёт), не закрывая её.
     */
    suspend fun shifts(token: String, pharmacyId: String, sinceIso: String): List<ShiftRow> =
        restGet(token, "shifts", ListSerializer(ShiftRow.serializer())) {
            parameter("pharmacy_id", "eq.$pharmacyId")
            parameter("opened_at", "gte.$sinceIso")
            parameter("select", "id,cashier_id,opened_at,closed_at,opening_cash,closing_cash_actual")
            parameter("order", "opened_at.desc")
            parameter("limit", "200")
        }

    /** Чеки выбранной смены. */
    suspend fun shiftSales(token: String, shiftId: String): List<SaleRow> =
        restGet(token, "sales", ListSerializer(SaleRow.serializer())) {
            parameter("shift_id", "eq.$shiftId")
            parameter("select", "id,occurred_at,total_amount,payment_method,receipt_no,cashier_id")
            parameter("order", "occurred_at.asc")
            parameter("limit", "2000")
        }

    /** Возвраты выбранной смены. */
    suspend fun shiftReturns(token: String, shiftId: String): List<ReturnRow> =
        restGet(token, "sale_returns", ListSerializer(ReturnRow.serializer())) {
            parameter("shift_id", "eq.$shiftId")
            parameter("select", "id,shift_id,total_amount,payment_method,occurred_at")
            parameter("order", "occurred_at.asc")
            parameter("limit", "2000")
        }

    // ---------------------------------------------------------------- удаление

    /**
     * Удаление сотрудника вместе с его данными. Права проверяет сервер
     * (public.fn_staff_delete): директор, своя организация, не владелец.
     */
    suspend fun deleteStaffMember(token: String, staffId: String) {
        val response = client.post("$base/rest/v1/rpc/fn_staff_delete") {
            header("apikey", anon)
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(buildJsonObject { put("p_staff_id", staffId) })
        }
        if (!response.status.isSuccess()) throw IllegalStateException(readError(response))
    }

    /**
     * Удаление своего аккаунта владельцем: вместе с аккаунтом уходит вся
     * организация. Номи ташкилот сервер сверяет сам.
     */
    suspend fun deleteMyAccount(token: String, orgName: String) {
        val response = client.post("$base/rest/v1/rpc/fn_account_delete") {
            header("apikey", anon)
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(buildJsonObject { put("p_org_name", orgName) })
        }
        if (!response.status.isSuccess()) throw IllegalStateException(readError(response))
    }
}
