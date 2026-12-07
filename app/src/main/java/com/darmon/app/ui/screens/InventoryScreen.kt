package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.catalog.MedCategory
import com.darmon.app.ui.pos.CategoryPickerRow
import com.darmon.app.ui.components.CenterCardDialog
import com.darmon.app.ui.components.CompactSearchField
import com.darmon.app.ui.components.LanguageToggleButton
import com.darmon.app.ui.components.ScreenTitleRow
import com.darmon.app.ui.pos.BarcodeScannerDialog
import com.darmon.app.core.AppLocale
import com.darmon.app.core.DrugText
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.core.localizedForm
import com.darmon.app.core.localizedIngredient
import com.darmon.app.core.primaryName
import com.darmon.app.core.secondaryName
import dagger.hilt.android.qualifiers.ApplicationContext
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.InventoryRepository
import com.darmon.app.data.repository.WarehouseItem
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
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InventoryUiState(
    val pharmacyId: String? = null,
    val pharmacyName: String = "",
    val canManage: Boolean = false,
    val items: List<WarehouseItem> = emptyList(),
    val query: String = "",
    val statusMessage: String? = null,
) {
    val deficitCount: Int get() = items.count { it.isOutOfStock || it.isLowStock }
    val expiringCount: Int get() = items.count { val d = it.daysToExpiry(); d != null && d <= 60 }
    val totalRetailMinor: Long
        get() = items.sumOf { Money.lineTotal(it.retailPriceMinor, it.availableMilli.coerceAtLeast(0)) }
}

private enum class StockActionMode { RECEIVE, WRITE_OFF, STOCKTAKE }

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InventoryViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val inventoryRepository: InventoryRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private fun localizedContext(): Context = AppLocale.contextFor(appContext, AppLocale.current(appContext))
    private fun text(id: Int, vararg args: Any): String = localizedContext().getString(id, *args)

    private val queryFlow = MutableStateFlow("")
    private val msgFlow = MutableStateFlow<String?>(null)

    private val warehouseFlow = authRepository.sessionFlow.flatMapLatest { session ->
        val pharmId = session.pharmacy?.id
        if (pharmId == null) flowOf(emptyList())
        else inventoryRepository.observeWarehouse(pharmId)
    }

    val state: StateFlow<InventoryUiState> = combine(
        authRepository.sessionFlow,
        warehouseFlow,
        queryFlow,
        msgFlow,
    ) { session, allItems, query, msg ->
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) allItems else allItems.filter {
            it.medicine.searchName.contains(q) ||
                it.medicine.nameTg.lowercase().contains(q) ||
                (it.medicine.nameRu?.lowercase()?.contains(q) == true) ||
                (it.medicine.barcode?.contains(q) == true)
        }
        InventoryUiState(
            pharmacyId = session.pharmacy?.id,
            pharmacyName = session.pharmacy?.name.orEmpty(),
            canManage = PermissionMatrix.canManageInventory(session.staff?.role),
            items = filtered,
            query = query,
            statusMessage = msg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InventoryUiState())

    fun onQueryChange(value: String) {
        queryFlow.value = value
    }

    fun clearMessage() {
        msgFlow.value = null
    }

    fun receiveStock(
        medicineId: String,
        qtyText: String,
        purchaseText: String,
        retailText: String,
        thresholdText: String,
        batchNo: String,
        expiryDaysText: String,
    ) {
        val pharm = state.value.pharmacyId ?: return
        viewModelScope.launch {
            runCatching {
                val qty = Money.qtyFromUnits(qtyText.replace(',', '.').toBigDecimalOrNull() ?: error(text(R.string.validation_qty_required)))
                val purchase = Money.fromAmount(purchaseText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO)
                val retail = Money.fromAmount(retailText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO)
                val threshold = Money.qtyFromUnits(thresholdText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.TEN)
                val days = expiryDaysText.toIntOrNull() ?: 365
                inventoryRepository.receiveStock(pharm, medicineId, qty, purchase, retail, threshold, batchNo, days)
            }.onSuccess {
                msgFlow.value = text(R.string.inventory_receive_saved)
            }.onFailure {
                msgFlow.value = text(R.string.error_with_details, it.message ?: "")
            }
        }
    }

    fun writeOff(medicineId: String, qtyText: String, reason: String) {
        val pharm = state.value.pharmacyId ?: return
        viewModelScope.launch {
            runCatching {
                val qty = Money.qtyFromUnits(qtyText.replace(',', '.').toBigDecimalOrNull() ?: error(text(R.string.validation_qty_required)))
                inventoryRepository.writeOff(pharm, medicineId, qty, reason)
            }.onSuccess {
                msgFlow.value = text(R.string.inventory_writeoff_saved)
            }.onFailure {
                msgFlow.value = text(R.string.error_with_details, it.message ?: "")
            }
        }
    }

    fun stocktake(medicineId: String, countedText: String, thresholdText: String, retailText: String) {
        val pharm = state.value.pharmacyId ?: return
        viewModelScope.launch {
            runCatching {
                val counted = Money.qtyFromUnits(countedText.replace(',', '.').toBigDecimalOrNull() ?: error(text(R.string.validation_stock_required)))
                val threshold = thresholdText.replace(',', '.').toBigDecimalOrNull()?.let(Money::qtyFromUnits)
                val retail = retailText.replace(',', '.').toBigDecimalOrNull()?.let(Money::fromAmount)
                inventoryRepository.applyStocktake(pharm, medicineId, counted, threshold, retail)
            }.onSuccess {
                msgFlow.value = text(R.string.inventory_stocktake_saved)
            }.onFailure {
                msgFlow.value = text(R.string.error_with_details, it.message ?: "")
            }
        }
    }

    fun addMedicine(
        nameTg: String,
        nameRu: String,
        ingredient: String,
        dosage: String,
        barcode: String,
        qtyText: String,
        purchaseText: String,
        retailText: String,
        categoryKey: String = "other",
    ) {
        val pharm = state.value.pharmacyId ?: return
        viewModelScope.launch {
            runCatching {
                require(nameTg.isNotBlank()) { text(R.string.validation_name_required) }
                val qty = Money.qtyFromUnits(qtyText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.TEN)
                val purchase = Money.fromAmount(purchaseText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO)
                val retail = Money.fromAmount(retailText.replace(',', '.').toBigDecimalOrNull() ?: java.math.BigDecimal.TEN)
                inventoryRepository.addCustomMedicine(
                    pharmacyId = pharm,
                    nameTg = nameTg,
                    nameRu = nameRu,
                    ingredient = ingredient,
                    dosage = dosage,
                    barcode = barcode,
                    initialQtyMilli = qty,
                    purchasePriceMinor = purchase,
                    retailPriceMinor = retail,
                    minThresholdMilli = 10_000L,
                    categoryKey = categoryKey,
                )
            }.onSuccess { added ->
                msgFlow.value = text(R.string.inventory_medicine_added)
                // Сразу показываем только что добавленный товар. Иначе в
                // справочнике на 1200+ позиций он «теряется» по алфавиту и
                // выглядит так, будто добавление ничего не сохранило.
                queryFlow.value = added.nameTg
            }.onFailure {
                msgFlow.value = text(R.string.error_with_details, it.message ?: "")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    modifier: Modifier = Modifier,
    viewModel: InventoryViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var activeActionItem by remember { mutableStateOf<WarehouseItem?>(null) }
    var activeDetailItem by remember { mutableStateOf<WarehouseItem?>(null) }
    var activeActionMode by remember { mutableStateOf(StockActionMode.RECEIVE) }
    var showAddMedicineDialog by remember { mutableStateOf(false) }
    var scannerOpen by remember { mutableStateOf(false) }

    val visibleItems = remember(state.items, selectedTab) {
        when (selectedTab) {
            1 -> state.items.filter { it.isOutOfStock || it.isLowStock }
            2 -> state.items.filter { val d = it.daysToExpiry(); d != null && d <= 60 }
                .sortedBy { it.daysToExpiry() ?: Int.MAX_VALUE }
            3 -> state.items.filter { it.suggestedOrderMilli > 0 }
                .sortedWith(compareByDescending<WarehouseItem> { it.suggestedOrderMilli }.thenByDescending { it.demand60dMilli })
            else -> state.items
        }
    }

    if (scannerOpen) {
        BarcodeScannerDialog(
            onResult = { code ->
                scannerOpen = false
                viewModel.onQueryChange(code)
            },
            onDismiss = { scannerOpen = false },
        )
    }

    if (showAddMedicineDialog) {
        AddCustomMedicineDialog(
            onSave = { tg, ru, ing, dos, bc, qty, pur, ret, cat ->
                showAddMedicineDialog = false
                viewModel.addMedicine(tg, ru, ing, dos, bc, qty, pur, ret, cat)
            },
            onDismiss = { showAddMedicineDialog = false },
        )
    }

    activeActionItem?.let { target ->
        StockOperationDialog(
            item = target,
            mode = activeActionMode,
            lang = lang,
            onReceive = { qty, pur, ret, thr, batch, days ->
                activeActionItem = null
                viewModel.receiveStock(target.medicine.id, qty, pur, ret, thr, batch, days)
            },
            onWriteOff = { qty, reason ->
                activeActionItem = null
                viewModel.writeOff(target.medicine.id, qty, reason)
            },
            onStocktake = { counted, thr, ret ->
                activeActionItem = null
                viewModel.stocktake(target.medicine.id, counted, thr, ret)
            },
            onDismiss = { activeActionItem = null },
        )
    }

    activeDetailItem?.let { target ->
        WarehouseItemDetailDialog(
            item = target,
            lang = lang,
            canManage = state.canManage,
            showOrderSuggestion = selectedTab == 3,
            onReceive = {
                activeDetailItem = null
                activeActionMode = StockActionMode.RECEIVE
                activeActionItem = target
            },
            onWriteOff = {
                activeDetailItem = null
                activeActionMode = StockActionMode.WRITE_OFF
                activeActionItem = target
            },
            onStocktake = {
                activeDetailItem = null
                activeActionMode = StockActionMode.STOCKTAKE
                activeActionItem = target
            },
            onDismiss = { activeDetailItem = null },
        )
    }

    // Сообщения показываем снекбаром: список под ним не сдвигается и не
    // «прыгает», когда пришёл ответ склада.
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessage()
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = {
                    // Название аптеки — на одной строке с разделом (не под ним).
                    ScreenTitleRow(
                        title = stringResource(R.string.inventory_title),
                        pharmacyName = state.pharmacyName,
                    )
                },
                actions = {
                    if (state.canManage) {
                        IconButton(
                            onClick = { showAddMedicineDialog = true },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.inventory_add_medicine),
                                tint = BrandGreenDark,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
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
            // Сводные карточки склада
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KpiMiniCard(
                    label = stringResource(R.string.inventory_sku_label),
                    value = state.items.size.toString(),
                    bg = BrandGreenLight,
                    fg = BrandGreenDark,
                )
                KpiMiniCard(
                    label = stringResource(R.string.inventory_low_stock),
                    value = state.deficitCount.toString(),
                    bg = AccentAmberSoft,
                    fg = AccentAmber,
                )
                KpiMiniCard(
                    label = stringResource(R.string.inventory_expiring),
                    value = state.expiringCount.toString(),
                    bg = AccentRedSoft,
                    fg = AccentRed,
                )
                KpiMiniCard(
                    label = stringResource(R.string.director_stock_value),
                    value = "${Money.format(state.totalRetailMinor)} ${stringResource(R.string.unit_tjs)}",
                    bg = AccentBlueSoft,
                    fg = AccentBlue,
                )
            }

            if (!state.canManage) {
                Text(
                    text = stringResource(R.string.inventory_readonly_notice),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }

            CompactSearchField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = stringResource(R.string.pos_search_hint),
                onScan = { scannerOpen = true },
                scanDescription = stringResource(R.string.pos_scan),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.inventory_tab_all)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("${stringResource(R.string.inventory_tab_deficit)} (${state.deficitCount})") },
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("${stringResource(R.string.inventory_tab_expiry)} (${state.expiringCount})") },
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = { Text(stringResource(R.string.inventory_tab_order)) },
                )
            }

            // Кнопка отправки автосписка закупок поставщику (WhatsApp / Telegram)
            if (selectedTab == 3 && visibleItems.isNotEmpty()) {
                val supplierHeader = stringResource(R.string.inventory_supplier_request, state.pharmacyName)
                val supplierLines = ArrayList<String>(visibleItems.size)
                for (index in visibleItems.indices) {
                    val item = visibleItems[index]
                    val demand = if (item.demand60dMilli > 0) {
                        stringResource(R.string.inventory_supplier_demand, Money.formatQty(item.demand60dMilli))
                    } else ""
                    supplierLines += stringResource(
                        R.string.inventory_supplier_line,
                        index + 1,
                        item.medicine.primaryName(lang),
                        Money.formatQty(item.suggestedOrderMilli),
                        Money.formatQty(item.availableMilli),
                        demand,
                    )
                }
                val orderText = remember(supplierHeader, supplierLines) {
                    buildString {
                        appendLine(supplierHeader)
                        appendLine("--------------------------")
                        supplierLines.forEach { appendLine(it) }
                    }
                }
                Button(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, orderText)
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.inventory_share_order))
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(visibleItems, key = { it.medicine.id }) { item ->
                    WarehouseItemCard(
                        item = item,
                        lang = lang,
                        showOrderSuggestion = selectedTab == 3,
                        onOpen = { activeDetailItem = item },
                    )
                }
            }
        }
    }
}

@Composable
private fun KpiMiniCard(
    label: String,
    value: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 52.dp)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1)
        }
    }
}

@Composable
private fun WarehouseItemCard(
    item: WarehouseItem,
    lang: String,
    showOrderSuggestion: Boolean,
    onOpen: () -> Unit,
) {
    val days = item.daysToExpiry()
    val isExpired = days != null && days <= 0
    val isExpiring = days != null && days in 1..60
    val stockColor = when {
        item.isOutOfStock -> AccentRed
        item.isLowStock -> AccentAmber
        else -> BrandGreen
    }
    // Компактно: иконка вместо подписи «Остаток: …», полная расшифровка —
    // в карточке препарата снизу.
    val stockIcon = when {
        item.isOutOfStock -> Icons.Filled.Cancel
        item.isLowStock -> Icons.Filled.Warning
        else -> Icons.Filled.Inventory2
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.medicine.primaryName(lang),
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DrugText.shortDose(item.medicine.dosage)?.let { dose ->
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = dose,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = stockIcon,
                        contentDescription = if (item.isOutOfStock) {
                            stringResource(R.string.pos_out_of_stock)
                        } else {
                            stringResource(R.string.pos_in_stock)
                        },
                        tint = stockColor,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = Money.formatQty(item.availableMilli),
                        style = MaterialTheme.typography.labelSmall,
                        color = stockColor,
                        maxLines = 1,
                    )
                    if (isExpired || isExpiring) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Filled.EventBusy,
                            contentDescription = if (isExpired) {
                                stringResource(R.string.inventory_expired)
                            } else {
                                stringResource(R.string.inventory_expiring_days, days ?: 0)
                            },
                            tint = if (isExpired) AccentRed else AccentAmber,
                            modifier = Modifier.size(14.dp),
                        )
                        if (!isExpired) {
                            Text(
                                text = (days ?: 0).toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentAmber,
                                maxLines = 1,
                            )
                        }
                    }
                    if (showOrderSuggestion && item.suggestedOrderMilli > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = Money.formatQty(item.suggestedOrderMilli),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentBlue,
                            maxLines = 1,
                        )
                    }
                }
            }

            Text(
                text = Money.format(item.retailPriceMinor),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = BrandGreenDark,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = stringResource(R.string.pos_details_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(17.dp),
            )
        }
    }
}

@Composable
private fun WarehouseItemDetailDialog(
    item: WarehouseItem,
    lang: String,
    canManage: Boolean,
    showOrderSuggestion: Boolean,
    onReceive: () -> Unit,
    onWriteOff: () -> Unit,
    onStocktake: () -> Unit,
    onDismiss: () -> Unit,
) {
    val days = item.daysToExpiry()
    // Центральная карточка с анимацией появления — не поверх нижней навигации.
    CenterCardDialog(onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.medicine.primaryName(lang),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
                item.medicine.secondaryName(lang)?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                WarehouseInfoRow(stringResource(R.string.pos_active_ingredient), item.medicine.localizedIngredient(lang))
                WarehouseInfoRow(
                    stringResource(R.string.pos_dosage),
                    DrugText.formAndDose(item.medicine.localizedForm(lang), item.medicine.dosage),
                )
                WarehouseInfoRow(
                    stringResource(R.string.inventory_stock_current, Money.formatQty(item.availableMilli)),
                    if (item.isLowStock) stringResource(R.string.inventory_low_stock) else null,
                    if (item.isOutOfStock) AccentRed else if (item.isLowStock) AccentAmber else BrandGreenDark,
                )
                WarehouseInfoRow(stringResource(R.string.inventory_min_threshold), Money.formatQty(item.minThresholdMilli))
                WarehouseInfoRow(stringResource(R.string.inventory_purchase_price), "${Money.format(item.purchasePriceMinor)} ${stringResource(R.string.unit_tjs)}")
                WarehouseInfoRow(stringResource(R.string.inventory_retail_price), "${Money.format(item.retailPriceMinor)} ${stringResource(R.string.unit_tjs)}")
                item.medicine.manufacturer?.let { WarehouseInfoRow(stringResource(R.string.pos_manufacturer), it) }
                item.medicine.barcode?.let { WarehouseInfoRow(stringResource(R.string.inventory_barcode), it) }
                when {
                    days != null && days <= 0 -> WarehouseInfoRow(stringResource(R.string.inventory_expired), null, AccentRed)
                    days != null && days <= 60 -> WarehouseInfoRow(stringResource(R.string.inventory_expiring_days, days), null, AccentAmber)
                }
                if (showOrderSuggestion && item.suggestedOrderMilli > 0) {
                    WarehouseInfoRow(
                        stringResource(R.string.inventory_purchase_list),
                        stringResource(R.string.inventory_order_units, Money.formatQty(item.suggestedOrderMilli)),
                        AccentBlue,
                    )
                    if (item.demand60dMilli > 0) {
                        Text(
                            stringResource(R.string.inventory_demand_hint, Money.formatQty(item.demand60dMilli)),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentBlue,
                        )
                    }
                }
            }

            // Действия склада — внизу карточки
            if (canManage) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(stringResource(R.string.action_choose), fontWeight = FontWeight.SemiBold)
                FilledTonalButton(onClick = onReceive, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.inventory_receive))
                }
                OutlinedButton(onClick = onStocktake, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.inventory_stocktake))
                }
                OutlinedButton(onClick = onWriteOff, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.inventory_write_off))
                }
            }
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_close))
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun WarehouseInfoRow(
    label: String,
    value: String?,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!value.isNullOrBlank()) {
            Text(value, style = MaterialTheme.typography.bodySmall, color = color, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun StockOperationDialog(
    item: WarehouseItem,
    mode: StockActionMode,
    lang: String,
    onReceive: (qty: String, purchase: String, retail: String, threshold: String, batch: String, expiryDays: String) -> Unit,
    onWriteOff: (qty: String, reason: String) -> Unit,
    onStocktake: (counted: String, threshold: String, retail: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var qty by remember {
        mutableStateOf(
            if (mode == StockActionMode.STOCKTAKE) Money.formatQty(item.availableMilli) else "20"
        )
    }
    var purchase by remember {
        mutableStateOf(if (item.purchasePriceMinor > 0) Money.format(item.purchasePriceMinor) else "10.00")
    }
    var retail by remember {
        mutableStateOf(if (item.retailPriceMinor > 0) Money.format(item.retailPriceMinor) else "15.00")
    }
    var threshold by remember { mutableStateOf(Money.formatQty(item.minThresholdMilli)) }
    var batchNo by remember { mutableStateOf("B-2026") }
    var expiryDays by remember { mutableStateOf("365") }
    val defaultReason = stringResource(R.string.inventory_reason_expired_damage)
    var reason by remember(defaultReason) { mutableStateOf(defaultReason) }

    val title = when (mode) {
        StockActionMode.RECEIVE -> stringResource(R.string.inventory_receive)
        StockActionMode.WRITE_OFF -> stringResource(R.string.inventory_write_off)
        StockActionMode.STOCKTAKE -> stringResource(R.string.inventory_stocktake)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title, fontWeight = FontWeight.Bold)
                Text(item.medicine.primaryName(lang), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = qty,
                    onValueChange = { qty = it },
                    label = {
                        Text(
                            if (mode == StockActionMode.STOCKTAKE) {
                                stringResource(R.string.inventory_counted_qty)
                            } else {
                                stringResource(R.string.pos_quantity)
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )

                if (mode == StockActionMode.RECEIVE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = purchase,
                            onValueChange = { purchase = it },
                            label = { Text(stringResource(R.string.inventory_purchase_price)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = retail,
                            onValueChange = { retail = it },
                            label = { Text(stringResource(R.string.inventory_retail_price)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = threshold,
                            onValueChange = { threshold = it },
                            label = { Text(stringResource(R.string.inventory_min_threshold)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = expiryDays,
                            onValueChange = { expiryDays = it },
                            label = { Text(stringResource(R.string.inventory_expiry_days)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                    }
                    OutlinedTextField(
                        value = batchNo,
                        onValueChange = { batchNo = it },
                        label = { Text(stringResource(R.string.inventory_batch_no)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                }

                if (mode == StockActionMode.WRITE_OFF) {
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text(stringResource(R.string.inventory_reason)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                }

                if (mode == StockActionMode.STOCKTAKE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = threshold,
                            onValueChange = { threshold = it },
                            label = { Text(stringResource(R.string.inventory_min_threshold)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = retail,
                            onValueChange = { retail = it },
                            label = { Text(stringResource(R.string.inventory_retail_price)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when (mode) {
                    StockActionMode.RECEIVE -> onReceive(qty, purchase, retail, threshold, batchNo, expiryDays)
                    StockActionMode.WRITE_OFF -> onWriteOff(qty, reason)
                    StockActionMode.STOCKTAKE -> onStocktake(qty, threshold, retail)
                }
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun AddCustomMedicineDialog(
    onSave: (tg: String, ru: String, ing: String, dos: String, bc: String, qty: String, pur: String, ret: String, category: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var nameTg by remember { mutableStateOf("") }
    var nameRu by remember { mutableStateOf("") }
    var ingredient by remember { mutableStateOf("") }
    var dosage by remember { mutableStateOf("500 мг") }
    // Категория нового препарата: по умолчанию «Дигар», можно выбрать любую
    var category by remember { mutableStateOf(MedCategory.OTHER.key) }
    var barcode by remember { mutableStateOf("") }
    var scannerOpen by remember { mutableStateOf(false) }
    var qty by remember { mutableStateOf("30") }
    var purchase by remember { mutableStateOf("12.00") }
    var retail by remember { mutableStateOf("18.00") }

    if (scannerOpen) {
        BarcodeScannerDialog(
            onResult = { code ->
                barcode = code
                scannerOpen = false
            },
            onDismiss = { scannerOpen = false },
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.inventory_add_medicine), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameTg,
                        onValueChange = { nameTg = it },
                        label = { Text(stringResource(R.string.inventory_name_tg)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                    OutlinedTextField(
                        value = nameRu,
                        onValueChange = { nameRu = it },
                        label = { Text(stringResource(R.string.inventory_name_ru)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                    CategoryPickerRow(
                        selected = category,
                        onSelect = { category = it },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = ingredient,
                            onValueChange = { ingredient = it },
                            label = { Text(stringResource(R.string.inventory_mnn)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = dosage,
                            onValueChange = { dosage = it },
                            label = { Text(stringResource(R.string.inventory_dosage)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = barcode,
                            onValueChange = { barcode = it },
                            label = { Text(stringResource(R.string.inventory_barcode)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        IconButton(
                            onClick = { scannerOpen = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.QrCodeScanner,
                                contentDescription = stringResource(R.string.reference_scan_barcode),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = qty,
                            onValueChange = { qty = it },
                            label = { Text(stringResource(R.string.pos_quantity)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = purchase,
                            onValueChange = { purchase = it },
                            label = { Text(stringResource(R.string.inventory_purchase_price)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                        OutlinedTextField(
                            value = retail,
                            onValueChange = { retail = it },
                            label = { Text(stringResource(R.string.inventory_retail_price)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).keyboardAwareField(),
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onSave(nameTg, nameRu, ingredient, dosage, barcode, qty, purchase, retail, category) }) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
