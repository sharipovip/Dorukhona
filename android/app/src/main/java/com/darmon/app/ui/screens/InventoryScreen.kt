package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentRed

data class StockUi(
    val nameTg: String,
    val nameRu: String,
    val quantity: Double,
    val threshold: Double,
    val daysToExpiry: Int?,
)

private val demoStock = listOf(
    StockUi("Парасетамол 500 мг №20", "Парацетамол 500 мг №20", 100.0, 20.0, 420),
    StockUi("Ибупрофен 400 мг №20", "Ибупрофен 400 мг №20", 6.0, 10.0, 35),
    StockUi("Амокситсиллин 500 мг №20", "Амоксициллин 500 мг №20", 0.0, 5.0, 210),
    StockUi("Маҳлули натрий хлорид 0,9% 5 мл", "Натрия хлорид 0,9% 5 мл", 240.0, 50.0, 12),
)

/**
 * Склад: остатки, дефицит, сроки годности.
 * Порог min_stock_threshold задаётся в карточке товара; при падении ниже
 * система помечает позицию и добавляет её в список закупок.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.inventory_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(demoStock) { item ->
                val isOut = item.quantity <= 0.0
                val isLow = !isOut && item.quantity <= item.threshold
                val isExpiring = item.daysToExpiry != null && item.daysToExpiry <= 60

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(item.nameTg, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = item.nameRu,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.inventory_stock_left, item.quantity.toInt().toString()),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (isOut || isLow) {
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text(
                                                text = stringResource(R.string.inventory_low_stock),
                                                color = if (isOut) AccentRed else AccentAmber,
                                            )
                                        },
                                    )
                                }
                                if (isExpiring) {
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text(
                                                text = stringResource(R.string.inventory_expiring),
                                                color = AccentRed,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
