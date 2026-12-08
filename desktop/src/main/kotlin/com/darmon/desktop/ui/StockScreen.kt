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
                title = Texts.t(state.lang, "stock.kpi_positions"),
                value = "${state.stock.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = Texts.t(state.lang, "stock.kpi_value"),
                value = money(state.stockValue()),
                hint = Texts.t(state.lang, "stock.kpi_value_hint"),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = Texts.t(state.lang, "dash.low"),
                value = "${state.stock.count { it.isLow }} ${Texts.t(state.lang, "dash.positions")}",
                accent = if (state.stock.none { it.isLow }) BrandGreen else AccentAmber,
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = Texts.t(state.lang, "stock.balances"), modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = Texts.t(state.lang, "stock.search"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = onlyLow, onCheckedChange = { onlyLow = it })
                    Text(Texts.t(state.lang, "stock.only_low"), style = MaterialTheme.typography.bodySmall)
                }
                PrintButton(
                    state = state,
                    data = Printing.ReportData(
                        title = Texts.t(state.lang, "print.stock_title"),
                        periodLabel = Texts.t(state.lang, "stock.kpi_positions") + ": " + filtered.size,
                        pharmacyLabel = state.session?.org.orEmpty(),
                        metrics = listOf(
                            Texts.t(state.lang, "print.metric_low") to filtered.count { it.isLow }.toString(),
                            Texts.t(state.lang, "print.metric_stock_value") to money(filtered.sumOf { it.stockValue }),
                        ),
                        tableHeader = listOf(
                            Texts.t(state.lang, "stock.col_medicine"),
                            Texts.t(state.lang, "stock.col_qty"),
                            Texts.t(state.lang, "stock.col_price"),
                            Texts.t(state.lang, "stock.col_value"),
                        ),
                        tableRows = filtered.take(200).map { row ->
                            listOf(row.name, qty(row.qty), money(row.price), money(row.stockValue))
                        },
                    ),
                )
                ExportButton(
                    state = state,
                    suggestedName = CsvExport.fileName("Anbor"),
                    buildContent = { lang -> CsvExport.stockCsv(lang, filtered) },
                )
            }

            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(Texts.t(state.lang, "stock.col_medicine"), Modifier.weight(1.4f), style = MaterialTheme.typography.labelSmall)
                Text(Texts.t(state.lang, "stock.col_qty"), Modifier.weight(0.4f), style = MaterialTheme.typography.labelSmall)
                Text(Texts.t(state.lang, "stock.col_price"), Modifier.weight(0.4f), style = MaterialTheme.typography.labelSmall)
                Text(Texts.t(state.lang, "stock.col_value"), Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            if (filtered.isEmpty()) {
                EmptyHint(Texts.t(state.lang, "stock.nothing_found"))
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
                                    Badge(Texts.t(state.lang, "stock.badge_low"), androidx.compose.ui.graphics.Color(0xFFFEF3C7), AccentAmber)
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
