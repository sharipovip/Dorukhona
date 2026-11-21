package com.darmon.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.darmon.desktop.model.PharmacyRow
import com.darmon.desktop.model.SaleRow
import com.darmon.desktop.model.StaffRow
import com.darmon.desktop.model.StockRow
import com.darmon.desktop.model.dbl
import com.darmon.desktop.net.ConfigStore
import com.darmon.desktop.net.ServerConfig
import com.darmon.desktop.net.SupabaseApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Что показано в окне. */
enum class Stage { CONNECT, LOGIN, READY }

enum class Tab(val title: String) {
    DASHBOARD("Хулоса"),
    SALES("Фурӯш"),
    STOCK("Анбор"),
    STAFF("Кормандон"),
    SETTINGS("Танзимот"),
}

data class Session(
    val token: String,
    val userId: String,
    val staff: StaffRow,
    val org: String,
    val pharmacies: List<PharmacyRow>,
)

/**
 * Состояние ПК-приложения.
 *
 * Отдельного «движка синхронизации» здесь нет намеренно: ПК-версия работает
 * только при наличии интернета и берёт данные прямо с сервера. Это проще и
 * честнее — директор всегда видит актуальные цифры, а не кэш.
 */
class AppState(private val scope: CoroutineScope) {

    var config by mutableStateOf(ConfigStore.load())

    var api: SupabaseApi? by mutableStateOf(null)

    var stage by mutableStateOf(if (config.isConfigured) Stage.LOGIN else Stage.CONNECT)

    var busy by mutableStateOf(false)

    var error by mutableStateOf<String?>(null)

    var message by mutableStateOf<String?>(null)

    var session by mutableStateOf<Session?>(null)

    var tab by mutableStateOf(Tab.DASHBOARD)
    var pharmacyId by mutableStateOf<String?>(null)

    var sales by mutableStateOf<List<SaleRow>>(emptyList())

    var stock by mutableStateOf<List<StockRow>>(emptyList())

    var staff by mutableStateOf<List<StaffRow>>(emptyList())

    var lastRefresh by mutableStateOf<java.time.LocalDateTime?>(null)

    init {
        if (config.isConfigured) api = SupabaseApi(config)
    }

    // ---------------------------------------------------------------- настройки сервера

    fun saveConfig(url: String, anonKey: String) {
        val next = ServerConfig(url, anonKey)
        if (!next.isConfigured) {
            error = "Суроға бояд бо https:// оғоз шавад ва калид набояд холӣ бошад"
            return
        }
        ConfigStore.save(next)
        config = next
        api = SupabaseApi(next)
        error = null
        stage = Stage.LOGIN
    }

    /** Вернуться к экрану подключения (сменить адрес сервера). */
    fun openServerSettings() {
        error = null
        message = null
        stage = Stage.CONNECT
    }

    fun clearMessages() {
        error = null
        message = null
    }

    // ---------------------------------------------------------------- вход

    fun signIn(email: String, password: String) {
        val client = api ?: run { error = "Сервер танзим нашудааст"; return }
        if (email.isBlank() || password.isBlank()) {
            error = "Логин ва рамзро ворид кунед"
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                val auth = client.signIn(email, password)
                val token = auth.accessToken ?: error("Сервер токени дастрасиро надод")
                val userId = auth.user?.id ?: error("Сервер корбарро барнагардонд")
                val profile = client.profile(token, userId)
                    ?: error("Ин аккаунт профили корманд надорад. Ба соҳиби дорухона муроҷиат кунед.")
                if (!profile.isActive) error("Корманд ғайрифаъол аст. Даромадан манъ аст.")

                val orgId = profile.orgId ?: error("Профил ташкилот надорад")
                val org = client.organization(token, orgId)
                val pharmacies = client.pharmacies(token, orgId)

                session = Session(
                    token = token,
                    userId = userId,
                    staff = profile,
                    org = org?.name.orEmpty(),
                    pharmacies = pharmacies,
                )
                pharmacyId = profile.pharmacyId ?: pharmacies.firstOrNull()?.id
                stage = Stage.READY
                refresh()
            } catch (t: Throwable) {
                error = t.message ?: "Даромадан муяссар нашуд"
            } finally {
                busy = false
            }
        }
    }

    fun signOut() {
        session = null
        sales = emptyList()
        stock = emptyList()
        staff = emptyList()
        pharmacyId = null
        lastRefresh = null
        tab = Tab.DASHBOARD
        stage = if (config.isConfigured) Stage.LOGIN else Stage.CONNECT
    }

    fun selectPharmacy(id: String) {
        if (id == pharmacyId) return
        pharmacyId = id
        refresh()
    }

    // ---------------------------------------------------------------- данные

    fun refresh() {
        val current = session ?: return
        val client = api ?: return
        val pharmacy = pharmacyId ?: return
        busy = true
        scope.launch {
            try {
                // Месяц назад — достаточно для обзора; при нужде период расширим.
                val since = OffsetDateTime.now().minusDays(30).toString()
                sales = client.sales(current.token, pharmacy, since)
                stock = client.stock(current.token, pharmacy)
                staff = client.staff(current.token, current.staff.orgId.orEmpty())
                lastRefresh = java.time.LocalDateTime.now()
                error = null
            } catch (t: Throwable) {
                error = t.message ?: "Маълумотро бор карда нашуд"
            } finally {
                busy = false
            }
        }
    }

    // ---------------------------------------------------------------- удаление

    fun deleteStaff(member: StaffRow, onDone: () -> Unit = {}) {
        val current = session ?: return
        val client = api ?: return
        busy = true
        scope.launch {
            try {
                client.deleteStaffMember(current.token, member.id)
                message = "Корманд нест карда шуд: ${member.fullName}"
                staff = staff.filterNot { it.id == member.id }
                onDone()
            } catch (t: Throwable) {
                error = t.message ?: "Кормандро нест карда нашуд"
            } finally {
                busy = false
            }
        }
    }

    fun deleteMyAccount(orgName: String, onDone: () -> Unit = {}) {
        val current = session ?: return
        val client = api ?: return
        busy = true
        scope.launch {
            try {
                client.deleteMyAccount(current.token, orgName)
                onDone()
                signOut()
                message = "Аккаунт ва ҳамаи маълумот нест карда шуд"
            } catch (t: Throwable) {
                error = t.message ?: "Аккаунтро нест карда нашуд"
            } finally {
                busy = false
            }
        }
    }

    // ---------------------------------------------------------------- вычисления для обзора

    val todaySales: List<SaleRow>
        get() {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now()
            return sales.filter { sale ->
                runCatching {
                    OffsetDateTime.parse(sale.occurredAt).atZoneSameInstant(zone).toLocalDate() == today
                }.getOrDefault(false)
            }
        }

    fun revenue(list: List<SaleRow>): Double = list.sumOf { it.totalAmount.dbl() }

    fun lowStockCount(): Int = stock.count { it.isLow }

    fun stockValue(): Double = stock.sumOf { it.stockValue }

    val sinceLabel: String
        get() = lastRefresh?.format(DateTimeFormatter.ofPattern("HH:mm:ss")) ?: "—"
}
