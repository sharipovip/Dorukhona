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
import com.darmon.desktop.net.SupabaseApi
import com.darmon.desktop.ui.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.prefs.Preferences
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Что показано в окне. */
enum class Stage { LOGIN, READY }

enum class DataSource {
    CLOUDFLARE,
    SUPABASE_DIRECT,
}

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
 * Отдельного offline-движка здесь нет намеренно: ПК-версия работает онлайн.
 * В production dashboard идёт одним запросом через Cloudflare gateway и
 * короткий tenant-scoped edge cache; прямой Supabase канал остаётся резервом.
 */
class AppState(private val scope: CoroutineScope) {

    private val preferences = runCatching {
        Preferences.userNodeForPackage(AppState::class.java)
    }.getOrNull()

    var config by mutableStateOf(ConfigStore.load())

    var themeMode by mutableStateOf(
        runCatching {
            ThemeMode.valueOf(preferences?.get("theme_mode", ThemeMode.LIGHT.name) ?: ThemeMode.LIGHT.name)
        }.getOrDefault(ThemeMode.LIGHT),
    )

    var api: SupabaseApi? by mutableStateOf(null)

    // Production EXE всегда начинается с экрана входа. Конфигурация сервера
    // вшивается в сборку; отдельного экрана её ручного изменения нет.
    var stage by mutableStateOf(Stage.LOGIN)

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

    var dataSource by mutableStateOf(DataSource.SUPABASE_DIRECT)

    var gatewayNote by mutableStateOf<String?>(null)

    init {
        if (config.isConfigured) api = SupabaseApi(config)
    }

    fun clearMessages() {
        error = null
        message = null
    }

    fun toggleTheme() {
        themeMode = if (themeMode == ThemeMode.LIGHT) ThemeMode.DARK else ThemeMode.LIGHT
        runCatching { preferences?.put("theme_mode", themeMode.name) }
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
        stage = Stage.LOGIN
    }

    fun selectPharmacy(id: String) {
        if (id == pharmacyId || busy) return
        pharmacyId = id
        refresh()
    }

    // ---------------------------------------------------------------- данные

    fun refresh() {
        val current = session ?: return
        val client = api ?: return
        val pharmacy = pharmacyId ?: return
        busy = true
        gatewayNote = null
        scope.launch {
            try {
                // Месяц назад — достаточно для обзора; при нужде период расширим.
                val since = OffsetDateTime.now().minusDays(30).toString()
                val gatewayPayload = if (client.isGatewayConfigured) {
                    runCatching {
                        client.directorDashboard(current.token, pharmacy, since)
                    }.onFailure {
                        // A gateway outage must not make the whole PC cabinet unusable.
                        gatewayNote = "Cloudflare временно недоступен — прямой резервный канал"
                    }.getOrNull()
                } else {
                    null
                }

                if (gatewayPayload != null) {
                    sales = gatewayPayload.sales
                    stock = gatewayPayload.stock
                    staff = gatewayPayload.staff
                    dataSource = DataSource.CLOUDFLARE
                } else {
                    // Development and outage fallback: three reads happen in parallel,
                    // keeping the old direct-Supabase behavior without extra latency.
                    val loaded = coroutineScope {
                        val salesDeferred = async { client.sales(current.token, pharmacy, since) }
                        val stockDeferred = async { client.stock(current.token, pharmacy) }
                        val staffDeferred = async { client.staff(current.token, current.staff.orgId.orEmpty()) }
                        Triple(salesDeferred.await(), stockDeferred.await(), staffDeferred.await())
                    }
                    sales = loaded.first
                    stock = loaded.second
                    staff = loaded.third
                    dataSource = DataSource.SUPABASE_DIRECT
                }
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
