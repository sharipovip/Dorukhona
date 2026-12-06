package com.darmon.app.ui.screens

import com.darmon.app.ui.components.keyboardAwareField

import android.content.Context
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.ui.components.CompactSearchField
import com.darmon.app.ui.sync.SyncStatusTopBarAction
import com.darmon.app.core.AppLocale
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.dao.ReturnsDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleReturnEntity
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.ReturnsRepository
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentAmberSoft
import com.darmon.app.ui.theme.BrandGreen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Экран возвратов покупателей.
 *
 * Два состояния, переключаются кнопкой:
 *   1. СПИСОК — история возвратов этой аптеки.
 *   2. ОФОРМЛЕНИЕ — выбор чека → выбор позиций → причина → Оформить.
 *
 * Ограничение «не больше, чем продано» держит ReturnsRepository;
 * на экране уже показывается, сколько осталось вернуть по каждой позиции.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReturnsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val salesDao: SalesDao,
    private val returnsDao: ReturnsDao,
    private val returnsRepository: ReturnsRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private fun localizedContext(): Context = AppLocale.contextFor(appContext, AppLocale.current(appContext))
    private fun text(id: Int, vararg args: Any): String = localizedContext().getString(id, *args)

    data class HistoryRow(
        val head: SaleReturnEntity,
        val summary: String,
    )

    val role: StateFlow<String?> = authRepository.sessionFlow
        .map { it.staff?.role }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val history: StateFlow<List<HistoryRow>> = authRepository.sessionFlow
        .flatMapLatest { session ->
            val pid = session.pharmacy?.id
            if (pid == null) {
                flowOf(emptyList())
            } else {
                returnsDao.observeRecent(pid, 100).map { rows ->
                    rows.map { head ->
                        val items = returnsDao.items(head.id)
                        val summary = items.joinToString(", ") { "${it.medicineNameTg} ×${Money.formatQty(it.quantityMilli)}" }
                        HistoryRow(head, summary)
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var cachedSales: List<SaleEntity> = emptyList()

    suspend fun recentSales(): List<SaleEntity> {
        val pid = authRepository.currentSession()?.pharmacy?.id ?: return emptyList()
        cachedSales = salesDao.recent(pid, 50)
        return cachedSales
    }

    suspend fun findSaleByReceipt(receiptNo: String): SaleEntity? {
        val pid = authRepository.currentSession()?.pharmacy?.id ?: return null
        return salesDao.byReceiptNo(pid, receiptNo.trim())
    }

    suspend fun returnableLines(saleId: String) = returnsRepository.returnableLines(saleId)

    data class SubmitState(val loading: Boolean = false, val error: String? = null, val done: Boolean = false)

    var submit by mutableStateOf(SubmitState())
        private set

    fun createReturn(
        saleId: String,
        lines: Map<String, Long>,
        reason: String,
        paymentMethod: String,
    ) {
        viewModelScope.launch {
            submit = SubmitState(loading = true)
            val session = authRepository.currentSession()
            val pharmacyId = session?.pharmacy?.id
            val staffId = session?.staff?.id
            if (pharmacyId == null || staffId == null) {
                submit = SubmitState(error = text(R.string.returns_no_active_session))
                return@launch
            }
            val result = returnsRepository.createReturn(
                saleId = saleId,
                pharmacyId = pharmacyId,
                cashierId = staffId,
                shiftId = null,
                lines = lines,
                reason = reason,
                paymentMethod = paymentMethod,
            )
            submit = result.fold(
                onSuccess = { SubmitState(done = true) },
                onFailure = { SubmitState(error = text(R.string.error_with_details, it.message ?: text(R.string.returns_failed))) },
            )
        }
    }

    fun resetSubmit() {
        submit = SubmitState()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReturnsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReturnsViewModel = hiltViewModel(),
) {
    val scope = rememberCoroutineScope()
    val role by viewModel.role.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val canReturn = PermissionMatrix.canReturnGoods(role)

    // 0 — список, 1 — выбор чека, 2 — оформление
    var step by remember { mutableStateOf(0) }
    var sales by remember { mutableStateOf<List<SaleEntity>>(emptyList()) }
    var receiptQuery by remember { mutableStateOf("") }
    var selectedSale by remember { mutableStateOf<SaleEntity?>(null) }
    var lines by remember { mutableStateOf<List<ReturnsRepository.ReturnableLine>>(emptyList()) }
    val quantities = remember { mutableStateMapOf<String, Long>() }
    var reason by remember { mutableStateOf("") }
    var payment by remember { mutableStateOf("cash") }
    var searchError by remember { mutableStateOf<String?>(null) }

    val dateFormatter = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    val submit = viewModel.submit
    val receiptNotFoundText = stringResource(R.string.returns_receipt_not_found)

    // диалог успеха
    if (submit.done) {
        AlertDialog(
            onDismissRequest = {
                viewModel.resetSubmit()
                step = 0
                selectedSale = null
                quantities.clear()
                reason = ""
            },
            title = { Text(stringResource(R.string.returns_success_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.returns_success_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.resetSubmit()
                    step = 0
                    selectedSale = null
                    quantities.clear()
                    reason = ""
                }) { Text(stringResource(R.string.action_done)) }
            },
        )
    }

    if (submit.error != null) {
        AlertDialog(
            onDismissRequest = { viewModel.resetSubmit() },
            title = { Text(stringResource(R.string.error_title), fontWeight = FontWeight.Bold) },
            text = { Text(submit.error!!) },
            confirmButton = {
                TextButton(onClick = { viewModel.resetSubmit() }) { Text(stringResource(R.string.action_understood)) }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (step) {
                            0 -> stringResource(R.string.returns_title)
                            1 -> stringResource(R.string.returns_select_receipt)
                            else -> stringResource(R.string.returns_process_title)
                        },
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when (step) {
                            0 -> onBack()
                            else -> { step -= 1; searchError = null }
                        }
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    SyncStatusTopBarAction()
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BrandGreen,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ),
            )
        },
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (step) {
                // ---------------------------------------------------------- список
                0 -> {
                    if (canReturn) {
                        Button(
                            onClick = {
                                step = 1
                                scope.launch {
                                    sales = viewModel.recentSales()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        ) { Text(stringResource(R.string.returns_submit)) }
                    }

                    if (history.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.returns_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(history, key = { it.head.id }) { row ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = AccentAmberSoft),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.padding(14.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                "-${Money.format(row.head.totalMinor)} ${stringResource(R.string.unit_tjs)}",
                                                fontWeight = FontWeight.Bold,
                                                color = AccentAmber,
                                            )
                                            Text(
                                                dateFormatter.format(Date(row.head.occurredAt)),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(row.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        row.head.reason?.let {
                                            Spacer(Modifier.height(4.dp))
                                            Text(stringResource(R.string.returns_reason_format, it), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ------------------------------------------------------ выбор чека
                1 -> {
                    Column(Modifier.padding(16.dp)) {
                        CompactSearchField(
                            value = receiptQuery,
                            onValueChange = { receiptQuery = it; searchError = null },
                            placeholder = stringResource(R.string.returns_receipt_number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    val found = viewModel.findSaleByReceipt(receiptQuery)
                                    if (found == null) {
                                        searchError = receiptNotFoundText
                                    } else {
                                        selectedSale = found
                                        lines = viewModel.returnableLines(found.id)
                                        quantities.clear()
                                        step = 2
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.action_find)) }
                        searchError?.let {
                            Spacer(Modifier.height(8.dp))
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.returns_recent_receipts), style = MaterialTheme.typography.bodySmall)
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(sales, key = { it.id }) { sale ->
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedSale = sale
                                        scope.launch {
                                            lines = viewModel.returnableLines(sale.id)
                                            quantities.clear()
                                            step = 2
                                        }
                                    },
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column {
                                        Text(
                                            stringResource(R.string.returns_receipt_title, sale.receiptNo ?: sale.id.take(8)),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            dateFormatter.format(Date(sale.occurredAt)),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Text(
                                        "${Money.format(sale.totalMinor)} ${stringResource(R.string.unit_tjs)}",
                                        fontWeight = FontWeight.Bold,
                                        color = BrandGreen,
                                    )
                                }
                            }
                        }
                    }
                }

                // ------------------------------------------------------ оформление
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(lines, key = { it.medicineId }) { line ->
                            val qty = quantities[line.medicineId] ?: 0L
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (line.canReturn) MaterialTheme.colorScheme.surface
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                ),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(line.name, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        stringResource(R.string.returns_sold, Money.formatQty(line.soldMilli)) + " · " +
                                            stringResource(R.string.returns_already_returned, Money.formatQty(line.alreadyReturnedMilli)) + " · " +
                                            stringResource(R.string.returns_available, Money.formatQty(line.remainingMilli)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        IconButton(
                                            onClick = {
                                                val next = (qty - 1000).coerceAtLeast(0)
                                                if (next == 0L) quantities.remove(line.medicineId)
                                                else quantities[line.medicineId] = next
                                            },
                                            enabled = line.canReturn && qty > 0,
                                        ) {
                                            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.action_less))
                                        }
                                        Text(
                                            Money.formatQty(qty),
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.width(70.dp),
                                        )
                                        IconButton(
                                            onClick = {
                                                val next = (qty + 1000).coerceAtMost(line.remainingMilli)
                                                quantities[line.medicineId] = next
                                            },
                                            enabled = line.canReturn && qty < line.remainingMilli,
                                        ) {
                                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.action_more))
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            "${Money.format(Money.lineTotal(line.priceMinor, qty))} ${stringResource(R.string.unit_tjs)}",
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.returns_method), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("cash" to stringResource(R.string.pos_pay_cash), "card" to stringResource(R.string.pos_pay_card), "qr" to stringResource(R.string.pos_pay_qr)).forEach { (key, label) ->
                                    FilterChip(
                                        selected = payment == key,
                                        onClick = { payment = key },
                                        label = { Text(label) },
                                    )
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = reason,
                                onValueChange = { reason = it },
                                label = { Text(stringResource(R.string.returns_reason_optional)) },
                                placeholder = { Text(stringResource(R.string.returns_reason_hint)) },
                                modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                                maxLines = 2,
                            )

                            Spacer(Modifier.height(16.dp))
                            val total = lines.sumOf { line ->
                                Money.lineTotal(line.priceMinor, quantities[line.medicineId] ?: 0L)
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.returns_amount), fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${Money.format(total)} TJS",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = AccentAmber,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    val sale = selectedSale ?: return@Button
                                    viewModel.createReturn(
                                        saleId = sale.id,
                                        lines = quantities.toMap(),
                                        reason = reason,
                                        paymentMethod = payment,
                                    )
                                },
                                enabled = quantities.isNotEmpty() && !submit.loading,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (submit.loading) stringResource(R.string.returns_processing) else stringResource(R.string.returns_submit))
                            }
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                }
            }
        }
    }
}
