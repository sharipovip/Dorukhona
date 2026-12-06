package com.darmon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.dbl

@Composable
fun SalesScreen(state: AppState) {
    var query by remember { mutableStateOf("") }
    val filtered = state.sales.filter { sale ->
        query.isBlank() ||
            (sale.receiptNo?.contains(query, ignoreCase = true) == true) ||
            formatDate(sale.occurredAt).contains(query)
    }
    val total = filtered.sumOf { it.totalAmount.dbl() }
    val cash = filtered.filter { it.paymentMethod == "cash" }.sumOf { it.totalAmount.dbl() }
    val card = filtered.filter { it.paymentMethod == "card" }.sumOf { it.totalAmount.dbl() }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Чекҳо дар 30 рӯз",
                value = "${filtered.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Маблағ",
                value = money(total),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Нақд",
                value = money(cash),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Корт / QR",
                value = money(card),
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = "Чекҳо", modifier = Modifier.weight(1f)) {
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Ҷустуҷӯ аз рӯи рақами чек ё сана",
            )
            HeaderRow()
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            if (filtered.isEmpty()) {
                EmptyHint("Чек ёфт нашуд")
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(filtered) { sale ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                formatDate(sale.occurredAt),
                                modifier = Modifier.weight(0.5f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                sale.receiptNo ?: "—",
                                modifier = Modifier.weight(0.5f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                paymentTitle(sale.paymentMethod),
                                modifier = Modifier.weight(0.35f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                money(sale.totalAmount.dbl()),
                                modifier = Modifier.weight(0.35f),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow() {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("Сана ва вақт", Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text("Чек", Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text("Пардохт", Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
        Text("Маблағ", Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.TextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, style = MaterialTheme.typography.bodySmall) },
            singleLine = true,
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
