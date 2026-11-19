package com.darmon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Чеков за 30 дней",
                value = "${filtered.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Сумма",
                value = money(total),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Наличные",
                value = money(cash),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Карта / QR",
                value = money(card),
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = "Чеки") {
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Поиск по номеру чека или дате",
            )
            HeaderRow()
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            if (filtered.isEmpty()) {
                EmptyHint("Чеков не найдено")
            } else {
                LazyColumn(Modifier.height(430.dp)) {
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
        Text("Дата и время", Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text("Чек", Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text("Оплата", Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
        Text("Сумма", Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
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
