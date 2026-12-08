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
import com.darmon.desktop.ui.Lang
import com.darmon.desktop.ui.Texts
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

enum class Tab {
    DASHBOARD,
    SALES,
    STOCK,
    STAFF,
    SETTINGS,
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

    /** Язык интерфейса ПК: ТҶ (по умолчанию) или РУ. Выбор запоминается на этом компьютере. */
    var lang by mutableStateOf(
        runCatching {
            Lang.fromCode(preferences?.get("lang", Lang.TG.code))
        }.getOrDefault(Lang.TG),
    )

    var api: SupabaseApi? by mutableStateOf(null)

    // Production EXE всегда начинается с экрана входа. Конфигурация сервера
    // вшивается в сборку; отдельного экрана её ручного изменения нет.
    var stage by mutableStateOf(Stage.LOGIN)

    var busy by mutableStateOf(false)

    var error by mutableStateOf<String?>(null)

    var message by mutableStateOf<String?>(null)

    /** Ключ текста ошибки/сообщения — чтобы сменить язык без перезагрузки данных. */
    private var errorKey: String? = null
    private var messageKey: String? = null

    private fun setErrorKey(key: String) {
        errorKey = key
        error = Texts.t(lang, key)
    }

    private fun setMessageKey(key: String, vararg args: Any) {
        messageKey = key
        message = if (args.isEmpty()) Texts.t(lang, key) else Texts.t(lang, key, *args)
    }

    private fun clearErrors() {
        errorKey = null
        error = null
    }

    private fun clearMessages() {
        errorKey = null
        messageKey = null
        error = null
        message = null
    }

    var session by mutableStateOf<Session?>(null)

    var tab by mutableStateOf(Tab.DASHBOARD)
    var pharmacyId by mutableStateOf<String?>(null)

    var sales by mutableStateOf<List<SaleRow>>(emptyList())

    /** Смены последнего месяца — для Z-отчёта. Только чтение. */
    var shifts by mutableStateOf<List<com.darmon.desktop.model.ShiftRow>>(emptyList())

    /** Открытый Z-отчёт (null — окно закрыто). */
    var shiftReport by mutableStateOf<com.darmon.desktop.model.ShiftBundle?>(null)

    /** Идёт загрузка отчёта по смене. */
    var shiftReportLoading by mutableStateOf(false)

    var stock by mutableStateOf<List<StockRow>>(emptyList())

    var staff by mutableStateOf<List<StaffRow>>(emptyList())

    var lastRefresh by mutableStateOf<java.time.LocalDateTime?>(null)

    var dataSource by mutableStateOf(DataSource.SUPABASE_DIRECT)

    var gatewayNote by mutableStateOf<String?>(null)

    /** Когда последний раз данные реально пришли с сервера (для подписи «данные на 14:20»). */
    var lastLoadedAt by mutableStateOf<java.time.LocalDateTime?>(null)

    /**
     * Счётчик запросов «поставить курсор в поиск» (Ctrl+F).
     * Экраны подписаны на изменение и сами решают, есть ли у них поиск.
     */
    var focusSearchEvent by mutableStateOf(0)

    init {
        if (config.isConfigured) api = SupabaseApi(config)
    }

    /** Смена языка интерфейса. Не `setLang`, чтобы не конфликтовать с сеттером свойства [lang]. */
    fun chooseLang(value: Lang) {
        if (lang == value) return
        lang = value
        runCatching { preferences?.put("lang", value.code) }
        // Текущее сообщение/ошибку переводим сразу, чтобы не висела старая строка.
        errorKey?.let { error = Texts.t(lang, it) }
        messageKey?.let { message = Texts.t(lang, it) }
    }

    fun toggleLanguage() = chooseLang(lang.next())

    /** Экспорт CSV завершился: показываем путь к файлу, а не только «готово». */
    fun showExported(path: String) {
        setMessageKey("export.saved", path)
    }

    fun showExportFailed(reason: String) {
        errorKey = null
        error = Texts.t(lang, "export.failed", reason)
    }

    /** Подпись раздела левого меню на текущем языке. */
    fun tabTitle(tab: Tab): String = Texts.tab(lang, tab)

    fun text(key: String, vararg args: Any): String =
        if (args.isEmpty()) Texts.t(lang, key) else Texts.t(lang, key, *args)

    fun roleTitle(role: String): String = Texts.role(lang, role)

    fun toggleTheme() {
        themeMode = if (themeMode == ThemeMode.LIGHT) ThemeMode.DARK else ThemeMode.LIGHT
        runCatching { preferences?.put("theme_mode", themeMode.name) }
    }

    // ---------------------------------------------------------------- вход

    fun signIn(email: String, password: String) {
        val client = api ?: run { setErrorKey("error.no_server"); return }
        if (email.isBlank() || password.isBlank()) {
            setErrorKey("error.no_credentials")
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                val auth = client.signIn(email, password)
                val token = auth.accessToken ?: throw TextKeyException("error.no_token")
                val userId = auth.user?.id ?: throw TextKeyException("error.no_user")
                val profile = client.profile(token, userId) ?: throw TextKeyException("error.no_profile")
                if (!profile.isActive) throw TextKeyException("error.inactive")

                val orgId = profile.orgId ?: throw TextKeyException("error.no_org")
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
                error = friendlyMessage(t, "error.login_failed")
            } finally {
                busy = false
            }
        }
    }

    fun signOut() {
        // Снимок привязан к аккаунту: чужой директор не должен увидеть данные.
        runCatching { com.darmon.desktop.net.Snapshot.clear() }
        cachedLabel = null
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
                        gatewayNote = Texts.t(lang, "gateway.fallback")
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
                // Смены — отдельным чтением: шлюз их не отдаёт, а отчёт нужен директору.
                shifts = runCatching { client.shifts(current.token, pharmacy, since) }
                    .getOrDefault(emptyList())
                lastRefresh = java.time.LocalDateTime.now()
                clearErrors()
                // Последний удачный снимок — чтобы при обрыве сети показать вчерашние данные,
                // а не пустой экран.
                lastLoadedAt = java.time.LocalDateTime.now()
                // Снимок на диск: при следующем запуске без сети экран не будет пустым.
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.darmon.desktop.net.Snapshot.save(
                            com.darmon.desktop.net.Snapshot.Data(
                                pharmacyId = pharmacy,
                                savedAt = java.time.LocalDateTime.now().toString(),
                                sales = sales,
                                stock = stock,
                                staff = staff,
                                shifts = shifts,
                            ),
                        )
                    }
                }
            } catch (t: Throwable) {
                // Сеть пропала: показываем последний сохранённый снимок, а не пустоту.
                val cached = runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.darmon.desktop.net.Snapshot.load()
                    }
                }.getOrNull()
                if (cached != null && cached.pharmacyId == pharmacy) {
                    sales = cached.sales
                    stock = cached.stock
                    staff = cached.staff
                    shifts = cached.shifts
                    cachedLabel = cached.savedAtLabel
                    setMessageKey("msg.offline_snapshot", cached.savedAtLabel)
                } else {
                    error = friendlyMessage(t, "error.load_failed")
                }
            } finally {
                busy = false
            }
        }
    }

    /** Подпись «данные на 18:40» для случая, когда показан снимок с диска. */
    var cachedLabel by mutableStateOf<String?>(null)

    // ---------------------------------------------------------------- Z-отчёт

    /** Показан ли экран отчётов по сменам в разделе «Продажи». */
    var showShiftReports by mutableStateOf(false)

    /** Открыть вкладку отчётов по сменам (кнопка в «Продажах»). */
    fun openShiftTab() {
        showShiftReports = true
        // Смены к этому моменту уже загружены вместе с продажами; если нет — обновим.
        if (shifts.isEmpty()) refresh()
    }

    fun closeShiftTab() {
        showShiftReports = false
    }

    /**
     * Открыть Z-отчёт по смене: подтянуть её чеки и возвраты и показать окно.
     *
     * Ничего не пишется и не закрывается — это бумага для сверки. Если смена
     * ещё открыта, отчёт будет промежуточным (X-отчёт).
     */
    fun openShiftReport(shiftId: String) {
        val current = session ?: return
        val client = api ?: return
        val shift = shifts.firstOrNull { it.id == shiftId } ?: return
        shiftReportLoading = true
        clearErrors()
        scope.launch {
            try {
                val payload = coroutineScope {
                    val salesDeferred = async { client.shiftSales(current.token, shiftId) }
                    val returnsDeferred = async { client.shiftReturns(current.token, shiftId) }
                    salesDeferred.await() to returnsDeferred.await()
                }
                val cashier = staff.firstOrNull { it.id == shift.cashierId }?.fullName.orEmpty()
                shiftReport = com.darmon.desktop.model.ShiftBundle(
                    shift = shift,
                    cashierName = cashier.ifBlank { "—" },
                    sales = payload.first,
                    returns = payload.second,
                )
            } catch (t: Throwable) {
                error = friendlyMessage(t, "error.load_failed")
            } finally {
                shiftReportLoading = false
            }
        }
    }

    fun closeShiftReport() {
        shiftReport = null
    }

    // ---------------------------------------------------------------- обновление

    /** Адреса для проверки обновлений вшиваются при сборке (см. KEYS_AND_BUILD.md). */
    private val updateUrl: String
        get() = System.getProperty("dorukhona.update_url").orEmpty()

    private val releasePage: String
        get() = System.getProperty("dorukhona.release_url").orEmpty()

    /**
     * Проверить, есть ли новая версия.
     *
     * Отправляется ОДИН GET-запрос к публичному файлу версии; никакие данные
     * аптеки, сотрудников или продаж не передаются. Если обновление есть —
     * открываем страницу релиза в браузере: установку делает человек, а не
     * программа за его спиной.
     */
    fun checkForUpdates(onResult: (String) -> Unit) {
        if (updateUrl.isBlank()) {
            onResult(Texts.t(lang, "update.not_configured"))
            return
        }
        scope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.darmon.desktop.net.UpdateChecker.check(updateUrl, releasePage)
            }
            com.darmon.desktop.net.UpdateChecker.markChecked(preferences)
            val text = when (result) {
                is com.darmon.desktop.net.UpdateChecker.Result.NotConfigured ->
                    Texts.t(lang, "update.not_configured")

                is com.darmon.desktop.net.UpdateChecker.Result.UpToDate ->
                    Texts.t(lang, "update.up_to_date", result.current)

                is com.darmon.desktop.net.UpdateChecker.Result.Available -> {
                    // Страница релиза — в браузере по умолчанию.
                    if (releasePage.isNotBlank() && java.awt.Desktop.isDesktopSupported()) {
                        runCatching {
                            java.awt.Desktop.getDesktop().browse(java.net.URI(releasePage))
                        }
                    }
                    Texts.t(lang, "update.available", result.latest)
                }

                is com.darmon.desktop.net.UpdateChecker.Result.Failed ->
                    Texts.t(lang, "update.failed")
            }
            onResult(text)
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
                setMessageKey("msg.staff_deleted", member.fullName)
                staff = staff.filterNot { it.id == member.id }
                onDone()
            } catch (t: Throwable) {
                error = friendlyMessage(t, "error.staff_delete")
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
                setMessageKey("msg.account_deleted")
            } catch (t: Throwable) {
                error = friendlyMessage(t, "error.account_delete")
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

    /**
     * Человеческая ошибка вместо технической строки от сети/сервера.
     * Специально не показываем текст исключения: «UnknownHostException» директору не нужен.
     */
    private fun friendlyMessage(t: Throwable, fallbackKey: String): String {
        val raw = (t.message ?: "").lowercase()
        val key = when {
            "unauthorized" in raw || "jwt" in raw || "401" in raw -> "error.session_expired"
            "unknownhost" in raw || "connect" in raw || "timeout" in raw ||
                "socket" in raw || "network" in raw || "ssl" in raw -> "error.no_internet"
            t is TextKeyException -> t.key
            else -> fallbackKey
        }
        return Texts.t(lang, key)
    }

    fun revenue(list: List<SaleRow>): Double = list.sumOf { it.totalAmount.dbl() }

    fun lowStockCount(): Int = stock.count { it.isLow }

    fun stockValue(): Double = stock.sumOf { it.stockValue }

    val sinceLabel: String
        get() = lastRefresh?.format(DateTimeFormatter.ofPattern("HH:mm:ss")) ?: "—"
}

/**
 * Ошибка, у которой есть ключ перевода в [Texts] — вместо технической строки.
 * Бросается там, где сервер вернул не тот ответ, который ожидался.
 */
class TextKeyException(val key: String) : RuntimeException(key)
