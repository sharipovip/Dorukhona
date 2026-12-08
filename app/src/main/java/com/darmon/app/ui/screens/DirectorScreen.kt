package com.darmon.app.ui.screens

import com.darmon.app.ui.components.keyboardAwareField

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.print.AndroidPrinter
import com.darmon.app.ui.components.LanguageToggleButton
import com.darmon.app.ui.components.ScreenTitleRow
import com.darmon.app.core.AppLocale
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.entity.PharmacyEntity
import com.darmon.app.data.local.entity.StaffEntity
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.ui.pos.StatusBadge
import com.darmon.app.ui.export.shareReportFile
import com.darmon.app.ui.sync.SyncStatusTopBarAction
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentAmberSoft
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.AccentBlueSoft
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.AccentRedSoft
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight
import com.darmon.app.ui.theme.BrandGreenVibrant
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AnalyticsPeriod(val days: Int?) {
    TODAY(1),
    DAYS_7(7),
    DAYS_30(30),
    ALL(null),
}

data class DayPoint(
    val label: String,
    val revenueMinor: Long,
    val profitMinor: Long,
)

data class TopMedicineStat(
    val nameTg: String,
    val nameRu: String? = null,
    val qtyMilli: Long,
    val revenueMinor: Long,
    /** сколько упаковок — для отчёта, чтобы в Excel было числом, а не текстом */
    val qtyUnits: String = Money.qtyToUnits(qtyMilli).stripTrailingZeros().toPlainString(),
    /** выручка в сомани числом — Excel покажет как число и сможет суммировать */
    val revenueAmount: String = Money.toAmount(revenueMinor).stripTrailingZeros().toPlainString(),
)

data class DirectorUiState(
    val period: AnalyticsPeriod = AnalyticsPeriod.DAYS_7,
    val selectedBranchId: String? = null, // null = вся сеть
    val activePharmacyId: String? = null,
    val pharmacies: List<PharmacyEntity> = emptyList(),
    val staffList: List<StaffEntity> = emptyList(),
    val revenueMinor: Long = 0,
    val costMinor: Long = 0,
    val profitMinor: Long = 0,
    val marginPercent: Int = 0,
    val checksCount: Int = 0,
    val avgCheckMinor: Long = 0,
    val cashMinor: Long = 0,
    val cardMinor: Long = 0,
    val qrMinor: Long = 0,
    val stockPurchaseMinor: Long = 0,
    val stockRetailMinor: Long = 0,
    val deficitCount: Int = 0,
    val topMedicines: List<TopMedicineStat> = emptyList(),
    /** Дневная (или почасовая для «Сегодня») разбивка для графика. */
    val dailyPoints: List<DayPoint> = emptyList(),
    val message: String? = null,
)

@HiltViewModel
class DirectorViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val salesDao: SalesDao,
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
    private val staffDao: StaffDao,
    private val pharmacyDao: PharmacyDao,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private fun text(id: Int, vararg args: Any): String =
        AppLocale.contextFor(appContext, AppLocale.current(appContext)).getString(id, *args)

    private val _state = MutableStateFlow(DirectorUiState())
    val state: StateFlow<DirectorUiState> = _state.asStateFlow()

    private val periodFlow = MutableStateFlow(AnalyticsPeriod.DAYS_7)
    private val branchFilterFlow = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            combine(
                authRepository.sessionFlow,
                staffDao.observeAll(),
                pharmacyDao.observeAll(),
                salesDao.observeRecentAll(500),
                periodFlow,
            ) { session, staff, pharmacies, _, period ->
                Triple(session, staff to pharmacies, period)
            }.collectLatest { (session, lists, period) ->
                recompute(
                    activePharmId = session.pharmacy?.id,
                    staff = lists.first,
                    pharmacies = lists.second,
                    period = period,
                    branchFilter = branchFilterFlow.value,
                )
            }
        }
    }

    fun selectPeriod(period: AnalyticsPeriod) {
        periodFlow.value = period
        _state.update { it.copy(period = period) }
    }

    fun selectBranchFilter(pharmacyId: String?) {
        branchFilterFlow.value = pharmacyId
        viewModelScope.launch {
            recompute(
                activePharmId = _state.value.activePharmacyId,
                staff = _state.value.staffList,
                pharmacies = _state.value.pharmacies,
                period = periodFlow.value,
                branchFilter = pharmacyId,
            )
        }
    }

    fun switchWorkingBranch(pharmacyId: String) {
        viewModelScope.launch {
            authRepository.switchActivePharmacy(pharmacyId)
        }
    }

    fun addStaff(fullName: String, username: String, optionalEmail: String, password: String, role: String, pharmacyId: String) {
        viewModelScope.launch {
            authRepository.createStaffMember(fullName, username, optionalEmail, password, role, pharmacyId)
                .onSuccess { staff -> _state.update { s -> s.copy(message = text(R.string.director_staff_added, staff.fullName)) } }
                .onFailure { error -> _state.update { s -> s.copy(message = text(R.string.error_with_details, error.message ?: "")) } }
        }
    }

    fun toggleStaffActive(staffId: String, active: Boolean) {
        viewModelScope.launch {
            authRepository.setStaffActive(staffId, active)
        }
    }

    /**
     * Удаление сотрудника навсегда — вместе с чеками, возвратами и сменами.
     *
     * Удаление делает сервер (fn_staff_delete), поэтому нужен интернет:
     * без него человек решил бы, что данные удалены, а они остались.
     */
    fun deleteStaff(staff: StaffEntity) {
        viewModelScope.launch {
            authRepository.deleteStaffMember(staff.id)
                .onSuccess {
                    _state.update { s ->
                        s.copy(message = text(R.string.director_staff_deleted) + " · " + staff.fullName)
                    }
                }
                .onFailure { error ->
                    _state.update { s ->
                        s.copy(message = text(R.string.error_with_details, error.message.orEmpty()))
                    }
                }
        }
    }

    fun addBranch(name: String, address: String, phone: String) {
        viewModelScope.launch {
            authRepository.createBranch(name, address, phone)
                .onSuccess { branch -> _state.update { s -> s.copy(message = text(R.string.director_branch_created, branch.name)) } }
                .onFailure { error -> _state.update { s -> s.copy(message = text(R.string.error_with_details, error.message ?: "")) } }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private suspend fun recompute(
        activePharmId: String?,
        staff: List<StaffEntity>,
        pharmacies: List<PharmacyEntity>,
        period: AnalyticsPeriod,
        branchFilter: String?,
    ) {
        val now = System.currentTimeMillis()
        val fromMillis = period.days?.let { now - it * 86_400_000L } ?: 0L

        val sales = if (branchFilter == null) {
            salesDao.salesAllSince(fromMillis)
        } else {
            salesDao.salesForPharmacySince(branchFilter, fromMillis)
        }

        val saleIds = sales.map { it.id }
        val items = if (saleIds.isEmpty()) emptyList() else salesDao.itemsForSales(saleIds)

        val revenue = sales.sumOf { it.totalMinor }
        val cost = items.sumOf { Money.lineTotal(it.purchasePriceMinor, it.quantityMilli) }
        val profit = (revenue - cost).coerceAtLeast(0L)
        val marginPct = if (revenue > 0) ((profit * 100L) / revenue).toInt() else 0
        val count = sales.size
        val avg = if (count > 0) revenue / count else 0L

        val cash = sales.filter { it.paymentMethod == "cash" }.sumOf { it.totalMinor }
        val card = sales.filter { it.paymentMethod == "card" }.sumOf { it.totalMinor }
        val qr = sales.filter { it.paymentMethod == "qr" }.sumOf { it.totalMinor }

        val catalogIds = items.map { it.medicineId }.distinct()
        val catalogNames = if (catalogIds.isEmpty()) emptyMap() else {
            catalogDao.byIds(catalogIds).associateBy { it.id }
        }
        val top = items.groupBy { it.medicineId }
            .map { (medicineId, rows) ->
                val catalogMedicine = catalogNames[medicineId]
                TopMedicineStat(
                    nameTg = catalogMedicine?.nameTg ?: rows.first().medicineNameTg,
                    nameRu = catalogMedicine?.nameRu,
                    qtyMilli = rows.sumOf { it.quantityMilli },
                    revenueMinor = rows.sumOf { it.totalMinor },
                )
            }
            .sortedByDescending { it.revenueMinor }

        // ------------- разбивка по дням (или часам для «Сегодня»)
        val zone = java.time.ZoneId.systemDefault()
        val dayFmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM")
        val localDate: (Long) -> java.time.LocalDate =
            { t -> java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() }
        val itemsBySaleId = items.groupBy { it.saleId }

        val dailyPoints: List<DayPoint> = if (period == AnalyticsPeriod.TODAY) {
            val today = java.time.LocalDate.now(zone)
            val todaySales = sales.filter { localDate(it.occurredAt) == today }
            val byHour = todaySales.groupBy { java.time.Instant.ofEpochMilli(it.occurredAt).atZone(zone).hour }
            (0 until 24).map { hour ->
                val hourSales = byHour[hour].orEmpty()
                val hourRevenue = hourSales.sumOf { it.totalMinor }
                val hourCost = hourSales.sumOf { sale ->
                    itemsBySaleId[sale.id].orEmpty()
                        .sumOf { Money.lineTotal(it.purchasePriceMinor, it.quantityMilli) }
                }
                DayPoint(
                    label = "%02d:00".format(hour),
                    revenueMinor = hourRevenue,
                    profitMinor = (hourRevenue - hourCost).coerceAtLeast(0L),
                )
            }
        } else {
            val chartDays = if (period == AnalyticsPeriod.DAYS_7) 7 else 30
            val start = java.time.LocalDate.now(zone).minusDays((chartDays - 1).toLong())
            val salesByDay = sales.groupBy { localDate(it.occurredAt) }
            (0 until chartDays).map { offset ->
                val day = start.plusDays(offset.toLong())
                val daySales = salesByDay[day].orEmpty()
                val dayRevenue = daySales.sumOf { it.totalMinor }
                val dayCost = daySales.sumOf { sale ->
                    itemsBySaleId[sale.id].orEmpty()
                        .sumOf { Money.lineTotal(it.purchasePriceMinor, it.quantityMilli) }
                }
                DayPoint(
                    label = day.format(dayFmt),
                    revenueMinor = dayRevenue,
                    profitMinor = (dayRevenue - dayCost).coerceAtLeast(0L),
                )
            }
        }

        val invRows = if (branchFilter == null) {
            inventoryDao.getAllNetwork()
        } else {
            inventoryDao.getAllForPharmacy(branchFilter)
        }
        val stockPurchase = invRows.sumOf { Money.lineTotal(it.purchasePriceMinor, it.availableMilli.coerceAtLeast(0)) }
        val stockRetail = invRows.sumOf { Money.lineTotal(it.retailPriceMinor, it.availableMilli.coerceAtLeast(0)) }
        val deficit = invRows.count { it.isOutOfStock || it.isLowStock }

        _state.update {
            it.copy(
                period = period,
                selectedBranchId = branchFilter,
                activePharmacyId = activePharmId,
                pharmacies = pharmacies,
                staffList = staff,
                revenueMinor = revenue,
                costMinor = cost,
                profitMinor = profit,
                marginPercent = marginPct,
                checksCount = count,
                avgCheckMinor = avg,
                cashMinor = cash,
                cardMinor = card,
                qrMinor = qr,
                stockPurchaseMinor = stockPurchase,
                stockRetailMinor = stockRetail,
                deficitCount = deficit,
                topMedicines = top,
                dailyPoints = dailyPoints,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectorScreen(
    onOpenPos: () -> Unit,
    onOpenExpenses: () -> Unit,
    onOpenLoyaltySettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DirectorViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()

    // Название аптеки (филиала) для шапки: активный филиал, иначе — первый из списка.
    val activeBranchName = remember(state.pharmacies, state.activePharmacyId) {
        val id = state.activePharmacyId
        (state.pharmacies.firstOrNull { it.id == id } ?: state.pharmacies.firstOrNull())?.name
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddStaffDialog by remember { mutableStateOf(false) }
    var showAddBranchDialog by remember { mutableStateOf(false) }
    var showTaxReportDialog by remember { mutableStateOf(false) }
    // Печать не началась: сообщаем об этом в том же окне.
    var printProblem by remember { mutableStateOf(false) }

    if (showAddStaffDialog) {
        AddStaffDialog(
            pharmacies = state.pharmacies,
            defaultPharmacyId = state.activePharmacyId ?: state.pharmacies.firstOrNull()?.id.orEmpty(),
            onSave = { name, username, optEmail, pass, role, pharmId ->
                showAddStaffDialog = false
                viewModel.addStaff(name, username, optEmail, pass, role, pharmId)
            },
            onDismiss = { showAddStaffDialog = false },
        )
    }

    if (showAddBranchDialog) {
        AddBranchDialog(
            onSave = { name, addr, phone ->
                showAddBranchDialog = false
                viewModel.addBranch(name, addr, phone)
            },
            onDismiss = { showAddBranchDialog = false },
        )
    }

    if (showTaxReportDialog) {
        val reportTitle = stringResource(R.string.report_title_tax)
        val currency = stringResource(R.string.unit_tjs)
        val periodLabel = when (state.period) {
            AnalyticsPeriod.TODAY -> stringResource(R.string.director_period_today)
            AnalyticsPeriod.DAYS_7 -> stringResource(R.string.director_period_7d)
            AnalyticsPeriod.DAYS_30 -> stringResource(R.string.director_period_30d)
            AnalyticsPeriod.ALL -> stringResource(R.string.director_period_all)
        }
        val reportPeriodLabel = stringResource(R.string.report_period)
        val reportPharmacyLabel = stringResource(R.string.report_pharmacy)
        val branchesLine = stringResource(
            R.string.report_branches_count,
            if (state.selectedBranchId == null) state.pharmacies.size else 1,
        )
        val checksLine = stringResource(R.string.report_checks_count, state.checksCount)
        val branchName = if (state.selectedBranchId == null) {
            stringResource(R.string.report_all_network, state.pharmacies.size)
        } else {
            state.pharmacies.firstOrNull { it.id == state.selectedBranchId }?.name
                ?: stringResource(R.string.report_branch)
        }
        val revenueLine = "${stringResource(R.string.report_gross_revenue)}: ${Money.format(state.revenueMinor)} $currency"
        val cashLine = "${stringResource(R.string.report_cash)}: ${Money.format(state.cashMinor)} $currency"
        val cardLine = "${stringResource(R.string.report_bank_cards)}: ${Money.format(state.cardMinor)} $currency"
        val qrLine = "${stringResource(R.string.report_qr)}: ${Money.format(state.qrMinor)} $currency"
        val costLine = "${stringResource(R.string.report_cost)}: ${Money.format(state.costMinor)} $currency"
        val profitLine = "${stringResource(R.string.report_gross_profit)}: ${Money.format(state.profitMinor)} $currency (${state.marginPercent}%)"
        val averageLine = "${stringResource(R.string.report_average_check)}: ${Money.format(state.avgCheckMinor)} $currency"
        val purchaseStockLine = "${stringResource(R.string.report_stock_purchase)}: ${Money.format(state.stockPurchaseMinor)} $currency"
        val retailStockLine = "${stringResource(R.string.report_stock_retail)}: ${Money.format(state.stockRetailMinor)} $currency"
        val deficitLine = "${stringResource(R.string.report_deficit_positions)}: ${state.deficitCount}"
        val reportText = remember(
            state, reportTitle, currency, periodLabel, reportPeriodLabel, branchesLine,
            checksLine, branchName, reportPharmacyLabel, revenueLine, cashLine, cardLine, qrLine, costLine,
            profitLine, averageLine, purchaseStockLine, retailStockLine, deficitLine,
        ) {
            buildString {
                appendLine(reportTitle)
                appendLine("$reportPeriodLabel: $periodLabel")
                appendLine("$reportPharmacyLabel: $branchName")
                appendLine(branchesLine)
                appendLine("------------------------------------")
                appendLine(checksLine)
                appendLine(revenueLine)
                appendLine("  • $cashLine")
                appendLine("  • $cardLine")
                appendLine("  • $qrLine")
                appendLine(costLine)
                appendLine(profitLine)
                appendLine(averageLine)
                appendLine(purchaseStockLine)
                appendLine(retailStockLine)
                appendLine(deficitLine)
            }
        }
        AlertDialog(
            onDismissRequest = { showTaxReportDialog = false },
            title = { Text(stringResource(R.string.director_tax_report), fontWeight = FontWeight.Bold) },
            text = {
                Text(reportText, style = MaterialTheme.typography.bodySmall)
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 0) Печать: тот же текст отчёта, но сразу на бумагу или в PDF.
                    // Нужно бухгалтеру и проверяющему: подписать и положить в папку.
                    OutlinedButton(
                        onClick = {
                            AndroidPrinter.print(
                                context = context,
                                text = reportText,
                                jobName = context.getString(R.string.director_tax_report),
                                paper = AndroidPrinter.Paper.A4,
                                onFailure = { printProblem = true },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_print))
                    }
                    if (printProblem) {
                        Text(
                            text = stringResource(R.string.print_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    // 1) Настоящий файл: Excel открывает двойным щелчком
                    Button(
                        onClick = {
                            shareReportFile(
                                context = context,
                                state = state,
                                reportText = reportText,
                                asExcel = true,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.director_download_excel))
                    }
                    // 2) CSV: для 1С и бухгалтерских программ
                    OutlinedButton(
                        onClick = {
                            shareReportFile(
                                context = context,
                                state = state,
                                reportText = reportText,
                                asExcel = false,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.director_download_csv))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showTaxReportDialog = false }) { Text(stringResource(R.string.action_close)) }
            },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = {
                    ScreenTitleRow(
                        title = stringResource(R.string.director_title),
                        pharmacyName = activeBranchName,
                    )
                },
                actions = {
                    SyncStatusTopBarAction()
                    // Отступ между «облачком» синхронизации и переключателем языка
                    Spacer(Modifier.width(6.dp))
                    LanguageToggleButton()
                    Spacer(Modifier.width(4.dp))
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            // Разделы директора. Раньше это были две «висящие» текстовые ссылки
            // под строкой поиска: непонятно, куда ведут и относятся ли к отчёту.
            // Теперь — видимые кнопки-плитки с иконками и подписями.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DirectorShortcut(
                    icon = Icons.Filled.Payments,
                    title = stringResource(R.string.expense_title),
                    subtitle = stringResource(R.string.director_shortcut_expenses_hint),
                    onClick = onOpenExpenses,
                    modifier = Modifier.weight(1f),
                )
                DirectorShortcut(
                    icon = Icons.Filled.CardGiftcard,
                    title = stringResource(R.string.loyalty_settings_title),
                    subtitle = stringResource(R.string.director_shortcut_loyalty_hint),
                    onClick = onOpenLoyaltySettings,
                    modifier = Modifier.weight(1f),
                )
            }
            state.message?.let { msg ->
                Surface(
                    onClick = viewModel::clearMessage,
                    color = BrandGreenLight,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = BrandGreenDark,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.director_reports)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("${stringResource(R.string.director_staff)} (${state.staffList.size})") },
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("${stringResource(R.string.director_pharmacies)} (${state.pharmacies.size})") },
                )
            }

            when (selectedTab) {
                0 -> AnalyticsOverviewTab(
                    state = state,
                    lang = lang,
                    onPeriodSelect = viewModel::selectPeriod,
                    onBranchSelect = viewModel::selectBranchFilter,
                    onOpenTaxReport = { showTaxReportDialog = true },
                )
                1 -> StaffManagementTab(
                    staffList = state.staffList,
                    pharmacies = state.pharmacies,
                    onAddStaff = { showAddStaffDialog = true },
                    onToggleActive = viewModel::toggleStaffActive,
                    onDeleteStaff = { member -> viewModel.deleteStaff(member) },
                )
                2 -> BranchesManagementTab(
                    pharmacies = state.pharmacies,
                    activePharmacyId = state.activePharmacyId,
                    onSelectWorkingBranch = viewModel::switchWorkingBranch,
                    onAddBranch = { showAddBranchDialog = true },
                )
            }
        }
    }
}

@Composable
private fun AnalyticsOverviewTab(
    state: DirectorUiState,
    lang: String,
    onPeriodSelect: (AnalyticsPeriod) -> Unit,
    onBranchSelect: (String?) -> Unit,
    onOpenTaxReport: () -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.period == AnalyticsPeriod.TODAY,
                    onClick = { onPeriodSelect(AnalyticsPeriod.TODAY) },
                    label = { Text(stringResource(R.string.director_period_today)) },
                )
                FilterChip(
                    selected = state.period == AnalyticsPeriod.DAYS_7,
                    onClick = { onPeriodSelect(AnalyticsPeriod.DAYS_7) },
                    label = { Text(stringResource(R.string.director_period_7d)) },
                )
                FilterChip(
                    selected = state.period == AnalyticsPeriod.DAYS_30,
                    onClick = { onPeriodSelect(AnalyticsPeriod.DAYS_30) },
                    label = { Text(stringResource(R.string.director_period_30d)) },
                )
                FilterChip(
                    selected = state.period == AnalyticsPeriod.ALL,
                    onClick = { onPeriodSelect(AnalyticsPeriod.ALL) },
                    label = { Text(stringResource(R.string.director_period_all)) },
                )
            }
        }

        if (state.pharmacies.size > 1) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.selectedBranchId == null,
                        onClick = { onBranchSelect(null) },
                        label = { Text(stringResource(R.string.director_all_network, state.pharmacies.size)) },
                    )
                    state.pharmacies.forEach { branch ->
                        FilterChip(
                            selected = state.selectedBranchId == branch.id,
                            onClick = { onBranchSelect(branch.id) },
                            label = { Text(branch.name) },
                        )
                    }
                }
            }
        }

        // Главная изумрудная карточка выручки и чистой маржи
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(BrandGreenDark, BrandGreen, BrandGreenVibrant)
                        )
                    )
                    .padding(20.dp),
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.director_revenue_today),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                    Text(
                        text = "${Money.format(state.revenueMinor)} ${stringResource(R.string.unit_tjs)}",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.director_profit),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                            Text(
                                text = "${Money.format(state.profitMinor)} ${stringResource(R.string.unit_tjs)} (${state.marginPercent}%)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF6EE7B7),
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${stringResource(R.string.director_checks)}: ${state.checksCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                            Text(
                                text = "${stringResource(R.string.director_avg_check)}: ${Money.format(state.avgCheckMinor)}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }

        // Разбивка способов оплаты + Налоговый отчёт
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaymentBarRow(
                        label = stringResource(R.string.pos_pay_cash),
                        amountMinor = state.cashMinor,
                        totalMinor = state.revenueMinor,
                        color = BrandGreen,
                    )
                    PaymentBarRow(
                        label = stringResource(R.string.pos_pay_card),
                        amountMinor = state.cardMinor,
                        totalMinor = state.revenueMinor,
                        color = AccentBlue,
                    )
                    PaymentBarRow(
                        label = stringResource(R.string.pos_pay_qr),
                        amountMinor = state.qrMinor,
                        totalMinor = state.revenueMinor,
                        color = AccentAmber,
                    )

                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onOpenTaxReport,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.director_tax_report))
                    }
                }
            }
        }

        // Анимированный график продаж и прибыли
        if (state.dailyPoints.isNotEmpty() && state.dailyPoints.any { it.revenueMinor > 0 }) {
            item {
                SalesProfitChartCard(
                    points = state.dailyPoints,
                    isHourly = state.period == AnalyticsPeriod.TODAY,
                )
            }
        }

        // Сводка оценки склада и прогноза закупок
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.director_stock_value),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.inventory_purchase_price), style = MaterialTheme.typography.bodySmall)
                        Text("${Money.format(state.stockPurchaseMinor)} ${stringResource(R.string.unit_tjs)}", fontWeight = FontWeight.SemiBold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.inventory_retail_price), style = MaterialTheme.typography.bodySmall)
                        Text("${Money.format(state.stockRetailMinor)} ${stringResource(R.string.unit_tjs)}", fontWeight = FontWeight.Bold, color = BrandGreenDark)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.inventory_low_stock), style = MaterialTheme.typography.bodySmall)
                        StatusBadge(
                            text = "${state.deficitCount} SKU",
                            bg = if (state.deficitCount > 0) AccentAmberSoft else BrandGreenLight,
                            fg = if (state.deficitCount > 0) AccentAmber else BrandGreenDark,
                        )
                    }
                }
            }
        }

        if (state.topMedicines.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.director_top_medicines),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        // на экране — только первые пять (иначе простыня на весь экран),
                        // в файл выгружаются ВСЕ позиции из state.topMedicines
                        state.topMedicines.take(5).forEachIndexed { idx, stat ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val productName = if (lang == AppLocale.RUSSIAN) stat.nameRu?.takeIf { it.isNotBlank() } ?: stat.nameTg else stat.nameTg
                                Text(
                                    text = "${idx + 1}. $productName",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.director_top_line,
                                        Money.formatQty(stat.qtyMilli),
                                        Money.format(stat.revenueMinor),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (idx < minOf(5, state.topMedicines.size) - 1) HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentBarRow(
    label: String,
    amountMinor: Long,
    totalMinor: Long,
    color: Color,
) {
    val progress = if (totalMinor > 0) (amountMinor.toFloat() / totalMinor.toFloat()).coerceIn(0f, 1f) else 0f
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("${Money.format(amountMinor)} ${stringResource(R.string.unit_tjs)}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { progress },
            color = color,
            trackColor = color.copy(alpha = 0.14f),
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp)),
        )
    }
}

@Composable
private fun SalesProfitChartCard(
    points: List<DayPoint>,
    isHourly: Boolean,
) {
    // Плавная анимация столбиков при смене периода/данных (0 → 1).
    val anim = remember { Animatable(0f) }
    LaunchedEffect(points, isHourly) {
        anim.snapTo(0f)
        anim.animateTo(1f, animationSpec = tween(durationMillis = 700))
    }
    val maxRevenue = (points.maxOfOrNull { it.revenueMinor } ?: 0L).coerceAtLeast(1L)
    val barMaxHeight = 120.dp

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.director_chart_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            // легенда
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(BrandGreenDark),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.director_chart_revenue), style = MaterialTheme.typography.labelSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(AccentAmber),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.director_chart_profit), style = MaterialTheme.typography.labelSmall)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(if (isHourly) 4.dp else 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                points.forEach { point ->
                    val revenueFraction = point.revenueMinor.toFloat() / maxRevenue.toFloat()
                    val profitFraction = point.profitMinor.toFloat() / maxRevenue.toFloat()
                    val revenueHeight = (barMaxHeight * revenueFraction * anim.value).coerceAtLeast(2.dp)
                    val profitHeight = (barMaxHeight * profitFraction * anim.value).coerceAtLeast(1.dp)
                    Column(
                        modifier = Modifier.width(if (isHourly) 30.dp else 42.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // выручка (зелёный) с вложенной прибылью (янтарный)
                        Box(
                            modifier = Modifier
                                .width(if (isHourly) 18.dp else 26.dp)
                                .height(barMaxHeight),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(revenueHeight)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(BrandGreenVibrant),
                            )
                            Box(
                                modifier = Modifier
                                    .width(if (isHourly) 10.dp else 14.dp)
                                    .height(profitHeight)
                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                    .background(AccentAmber),
                            )
                        }
                        Text(
                            text = if (isHourly) point.label.take(2) else point.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StaffManagementTab(
    staffList: List<StaffEntity>,
    pharmacies: List<PharmacyEntity>,
    onAddStaff: () -> Unit,
    onToggleActive: (String, Boolean) -> Unit,
    onDeleteStaff: (StaffEntity) -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<StaffEntity?>(null) }

    pendingDelete?.let { member ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            icon = { Icon(Icons.Filled.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.director_staff_delete_title)) },
            text = { Text(stringResource(R.string.director_staff_delete_body, member.fullName)) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteStaff(member)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.director_staff_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.director_staff_delete_cancel))
                }
            },
        )
    }
    val pharmNames = remember(pharmacies) { pharmacies.associateBy({ it.id }, { it.name }) }

    Column(Modifier.fillMaxSize()) {
        Button(
            onClick = onAddStaff,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.director_add_staff))
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(staffList, key = { it.id }) { member ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(member.fullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            if (member.email.isNotBlank() && !member.email.endsWith("@darmon.local")) {
                                Text(member.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (member.email.isNotBlank()) {
                                Text(member.email.substringBefore("@"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusBadge(
                                    text = member.role.uppercase(),
                                    bg = BrandGreenLight,
                                    fg = BrandGreenDark,
                                )
                                member.pharmacyId?.let { pid ->
                                    pharmNames[pid]?.let { pname ->
                                        StatusBadge(text = pname, bg = AccentBlueSoft, fg = AccentBlue)
                                    }
                                }
                            }
                        }

                        if (member.role != PermissionMatrix.DIRECTOR) {
                            IconButton(onClick = { pendingDelete = member }) {
                                Icon(
                                    Icons.Filled.DeleteForever,
                                    contentDescription = stringResource(R.string.director_staff_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Switch(
                                checked = member.isActive,
                                onCheckedChange = { onToggleActive(member.id, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BranchesManagementTab(
    pharmacies: List<PharmacyEntity>,
    activePharmacyId: String?,
    onSelectWorkingBranch: (String) -> Unit,
    onAddBranch: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Button(
            onClick = onAddBranch,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Filled.AddBusiness, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.director_add_branch))
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pharmacies, key = { it.id }) { branch ->
                val isCurrent = branch.id == activePharmacyId
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isCurrent) BrandGreenLight.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(BrandGreenLight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Storefront, contentDescription = null, tint = BrandGreen)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(branch.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            branch.address?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            branch.phone?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (isCurrent) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = BrandGreen)
                        } else {
                            OutlinedButton(onClick = { onSelectWorkingBranch(branch.id) }) {
                                Text(stringResource(R.string.director_select_branch))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddStaffDialog(
    pharmacies: List<PharmacyEntity>,
    defaultPharmacyId: String,
    onSave: (name: String, username: String, optionalEmail: String, pass: String, role: String, pharmacyId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var fullName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var optionalEmail by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(PermissionMatrix.CASHIER) }
    var selectedPharmId by remember { mutableStateOf(defaultPharmacyId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.director_add_staff), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text(stringResource(R.string.field_full_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it.trim() },
                    label = { Text(stringResource(R.string.field_login)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                OutlinedTextField(
                    value = optionalEmail,
                    onValueChange = { optionalEmail = it.trim() },
                    label = { Text(stringResource(R.string.field_email_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.field_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        PermissionMatrix.CASHIER to stringResource(R.string.role_cashier),
                        PermissionMatrix.PHARMACIST to stringResource(R.string.role_pharmacist),
                        PermissionMatrix.MANAGER to stringResource(R.string.role_manager),
                    ).forEach { (r, label) ->
                        FilterChip(
                            selected = role == r,
                            onClick = { role = r },
                            label = { Text(label) },
                        )
                    }
                }
                if (pharmacies.size > 1) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pharmacies.forEach { p ->
                            FilterChip(
                                selected = selectedPharmId == p.id,
                                onClick = { selectedPharmId = p.id },
                                label = { Text(p.name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(fullName, username, optionalEmail, password, role, selectedPharmId) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun AddBranchDialog(
    onSave: (name: String, address: String, phone: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("+992 ") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.director_add_branch), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_pharmacy_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.field_pharmacy_address)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text(stringResource(R.string.field_phone)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onSave(name, address, phone) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Плитка-переход в раздел директора: иконка, название и короткая подпись.
 * Зачем: переходы были текстовыми ссылками без пояснений — новый директор
 * не понимал, что за «Расходы» и «Лояльность» и нужны ли они ему.
 */
@Composable
private fun DirectorShortcut(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = BrandGreenDark,
                modifier = Modifier.size(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
