package com.darmon.app.ui.pos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.R
import com.darmon.app.ui.sync.SyncStatusHost
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.BrandGreen

/**
 * Касса — экран, на котором кассир проводит весь день.
 * Правила, заложенные в вёрстке:
 *  * то, чего нет на складе, видно сразу — и сразу с аналогами, которые есть;
 *  * итог и кнопки оплаты всегда на виду (внизу), не нужно прокручивать;
 *  * скан штрихкода — одна кнопка, без меню.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen(
    onOpenInventory: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PosViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var scannerOpen by remember { mutableStateOf(false) }

    if (scannerOpen) {
        BarcodeScannerDialog(
            onResult = { code ->
                scannerOpen = false
                viewModel.onBarcodeScanned(code)
            },
            onDismiss = { scannerOpen = false },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pos_title)) },
                actions = {
                    IconButton(onClick = onOpenInventory) {
                        Icon(
                            Icons.Filled.Inventory2,
                            contentDescription = stringResource(R.string.inventory_title),
                        )
                    }
                    TextButton(onClick = onSignOut) { Text(stringResource(R.string.action_back)) }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { scannerOpen = true }) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.pos_scan))
            }
        },
        bottomBar = {
            CartPanel(
                state = state,
                onIncrease = { id -> viewModel.changeQuantity(id, Cart.ONE_PACK_MILLI) },
                onDecrease = { id -> viewModel.changeQuantity(id, -Cart.ONE_PACK_MILLI) },
                onRemove = viewModel::removeFromCart,
                onClear = viewModel::clearCart,
                onPay = viewModel::checkout,
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SyncStatusHost()

            if (state.needsSetup) Banner(stringResource(R.string.pos_needs_setup), AccentAmber)
            state.message?.let { text ->
                Banner(
                    text = text,
                    color = if (state.messageIsError) MaterialTheme.colorScheme.error else BrandGreen,
                    onDismiss = viewModel::dismissMessage,
                )
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = { Text(stringResource(R.string.pos_search_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )

            when {
                state.searchTooShort -> Hint(stringResource(R.string.pos_search_min))
                state.isSearching -> Hint(stringResource(R.string.sync_in_progress))
                state.notFound -> Hint(stringResource(R.string.pos_no_results))
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.results, key = { it.id }) { item ->
                    SearchResultRow(
                        item = item,
                        inCartMilli = state.cart.firstOrNull { it.medicineId == item.id }?.qtyMilli ?: 0,
                        onAdd = { viewModel.addToCart(item) },
                        onShowAnalogs = { viewModel.onShowAnalogs(item) },
                    )
                }

                if (state.analogs.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.pos_analogs_title) +
                                (state.analogForName?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    items(state.analogs, key = { "analog-" + it.id }) { analog ->
                        SearchResultRow(
                            item = analog,
                            inCartMilli = state.cart.firstOrNull { it.medicineId == analog.id }?.qtyMilli ?: 0,
                            onAdd = { viewModel.addToCart(analog) },
                            onShowAnalogs = {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    item: PosItemUi,
    inCartMilli: Long,
    onAdd: () -> Unit,
    onShowAnalogs: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (item.isOutOfStock) {
                AccentAmber.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(item.nameTg, style = MaterialTheme.typography.titleSmall)
                val subtitle = listOfNotNull(item.nameRu, item.dosage).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (item.isOutOfStock) {
                        stringResource(R.string.pos_out_of_stock)
                    } else {
                        stringResource(R.string.pos_stock, item.stockText)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        item.isOutOfStock -> AccentAmber
                        item.isLowStock -> AccentAmber
                        else -> BrandGreen
                    },
                    fontWeight = FontWeight.Medium,
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${item.priceText} ${stringResource(R.string.unit_tjs)}",
                    fontWeight = FontWeight.Bold,
                )
                if (inCartMilli > 0) {
                    Text(
                        text = stringResource(R.string.pos_items_count, (inCartMilli / Cart.ONE_PACK_MILLI).toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentBlue,
                    )
                }
                if (item.isOutOfStock) {
                    TextButton(onClick = onShowAnalogs) {
                        Text(stringResource(R.string.pos_analogs_title))
                    }
                } else {
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.pos_add))
                    }
                }
            }
        }
    }
}

@Composable
private fun CartPanel(
    state: PosUiState,
    onIncrease: (String) -> Unit,
    onDecrease: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onPay: (String) -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.cart.isEmpty()) {
                        stringResource(R.string.pos_cart_empty)
                    } else {
                        stringResource(R.string.pos_items_count, state.itemsCount)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.pos_total) + " ",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "${state.totalText} ${stringResource(R.string.unit_tjs)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (state.cart.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 180.dp).padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.cart, key = { it.medicineId }) { line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(line.nameTg, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "${line.qtyText} × ${Money_format(line.priceMinor)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onDecrease(line.medicineId) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Remove, contentDescription = null)
                            }
                            Text(line.qtyText, fontWeight = FontWeight.Medium)
                            IconButton(onClick = { onIncrease(line.medicineId) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                            }
                            Text(
                                text = line.totalText,
                                modifier = Modifier.padding(start = 8.dp),
                                fontWeight = FontWeight.Medium,
                            )
                            IconButton(onClick = { onRemove(line.medicineId) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pos_remove))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onClear, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.pos_clear_cart))
                    }
                    Button(
                        onClick = { onPay("cash") },
                        enabled = !state.isPaying,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.pos_pay_cash)) }
                    Button(
                        onClick = { onPay("card") },
                        enabled = !state.isPaying,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.pos_pay_card)) }
                }
            }
        }
    }
}

@Composable
private fun Banner(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Close, contentDescription = null, tint = color)
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Spacer(Modifier.padding(4.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** Короткий помощник, чтобы не тащить Money в каждый композабл. */
private fun Money_format(minor: Long): String = com.darmon.app.data.local.model.Money.format(minor)
