package com.darmon.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.ui.pos.StatusBadge
import com.darmon.app.ui.sync.SyncStatusHost
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentAmberSoft
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.AccentRedSoft
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReceiptsViewModel @Inject constructor(
    authRepository: AuthRepository,
    private val salesDao: SalesDao,
) : ViewModel() {

    val sales: StateFlow<List<SaleEntity>> = authRepository.sessionFlow
        .flatMapLatest { session ->
            val pid = session.pharmacy?.id
            if (pid == null) flowOf(emptyList()) else salesDao.observeRecent(pid, 150)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun loadItems(saleId: String, onLoaded: (List<SaleItemEntity>) -> Unit) {
        viewModelScope.launch {
            onLoaded(salesDao.items(saleId))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptsScreen(
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReceiptsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val sales by viewModel.sales.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()

    var selectedSale by remember { mutableStateOf<SaleEntity?>(null) }
    var selectedItems by remember { mutableStateOf<List<SaleItemEntity>>(emptyList()) }

    val dateFormatter = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }

    selectedSale?.let { sale ->
        val shareText = remember(sale, selectedItems) {
            buildString {
                appendLine("ДОРУХОНА · Чек №${sale.receiptNo ?: sale.id.take(6)}")
                appendLine("Дата: ${dateFormatter.format(Date(sale.occurredAt))}")
                sale.customerName?.let { appendLine("Покупатель: $it") }
                if (sale.hasPrescription) appendLine("ОТПУЩЕНО ПО РЕЦЕПТУ")
                appendLine("--------------------------")
                selectedItems.forEach {
                    appendLine("${it.medicineNameTg}: ${Money.formatQty(it.quantityMilli)} × ${Money.format(it.priceMinor)} = ${Money.format(it.totalMinor)}")
                }
                appendLine("--------------------------")
                appendLine("ИТОГО: ${Money.format(sale.totalMinor)} TJS (${sale.paymentMethod.uppercase()})")
            }
        }
        AlertDialog(
            onDismissRequest = { selectedSale = null },
            title = { Text(stringResource(R.string.pos_receipt_title, sale.receiptNo ?: sale.id.take(6)), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sale.customerName?.let { name ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Покупатель", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (sale.hasPrescription) {
                        StatusBadge(
                            text = "Рецептурный отпуск",
                            bg = AccentRedSoft,
                            fg = AccentRed,
                        )
                    }
                    selectedItems.forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${Money.formatQty(line.quantityMilli)}× ${line.medicineNameTg}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text(Money.format(line.totalMinor), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.pos_total), fontWeight = FontWeight.Bold)
                        Text("${Money.format(sale.totalMinor)} ${stringResource(R.string.unit_tjs)}", fontWeight = FontWeight.ExtraBold, color = BrandGreenDark)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    context.startActivity(Intent.createChooser(send, null))
                }) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pos_share_receipt))
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedSale = null }) { Text(stringResource(R.string.action_close)) }
            },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = { Text(stringResource(R.string.nav_receipts), fontWeight = FontWeight.Bold) },
                actions = {
                    Surface(
                        onClick = { AppLocale.toggle(context) },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Language, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (lang == AppLocale.TAJIK) "ТҶ" else "РУ",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    IconButton(onClick = onSignOut) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = stringResource(R.string.action_sign_out))
                    }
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
            SyncStatusHost()

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sales, key = { it.id }) { sale ->
                    val synced = sale.syncStatus == SyncStatus.DONE
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.loadItems(sale.id) { loaded ->
                                    selectedItems = loaded
                                    selectedSale = sale
                                }
                            },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = "№${sale.receiptNo ?: sale.id.take(6)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = buildString {
                                        append("${dateFormatter.format(Date(sale.occurredAt))} · ${sale.paymentMethod.uppercase()}")
                                        sale.customerName?.let { append(" · $it") }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "${Money.format(sale.totalMinor)} ${stringResource(R.string.unit_tjs)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandGreenDark,
                                )
                                Spacer(Modifier.height(4.dp))
                                StatusBadge(
                                    text = if (synced) "Cloud ✓" else "SQLite",
                                    bg = if (synced) BrandGreenLight else AccentAmberSoft,
                                    fg = if (synced) BrandGreenDark else AccentAmber,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
