package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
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

@Composable
fun StockScreen(state: AppState) {
    var query by remember { mutableStateOf("") }
    var onlyLow by remember { mutableStateOf(false) }

    val filtered = state.stock.filter { row ->
        (query.isBlank() || row.name.contains(query, ignoreCase = true)) &&
            (!onlyLow || row.isLow)
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Мавқеъ дар анбор",
                value = "${state.stock.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Арзиши анбор",
                value = money(state.stockValue()),
                hint = "бо нархҳои чакана",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Камӣ",
                value = "${state.stock.count { it.isLow }} мавқеъ",
                accent = if (state.stock.none { it.isLow }) BrandGreen else AccentAmber,
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = "Боқимондаҳо", modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Ҷустуҷӯ аз рӯи номи дору",
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = onlyLow, onCheckedChange = { onlyLow = it })
                    Text("Танҳо камӣ", style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("Дору", Modifier.weight(1.4f), style = MaterialTheme.typography.labelSmall)
                Text("Боқимонда", Modifier.weight(0.4f), style = MaterialTheme.typography.labelSmall)
                Text("Нарх", Modifier.weight(0.4f), style = MaterialTheme.typography.labelSmall)
                Text("Маблағ", Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            if (filtered.isEmpty()) {
                EmptyHint("Ҳеҷ чиз ёфт нашуд")
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(filtered) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1.4f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    row.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                if (row.isLow) {
                                    Badge("камӣ", androidx.compose.ui.graphics.Color(0xFFFEF3C7), AccentAmber)
                                }
                            }
                            Text(
                                qty(row.qty),
                                modifier = Modifier.weight(0.4f),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                money(row.price),
                                modifier = Modifier.weight(0.4f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                money(row.stockValue),
                                modifier = Modifier.weight(0.5f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                }
            }
        }
    }
}
