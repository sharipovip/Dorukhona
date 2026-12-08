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
                title = Texts.t(state.lang, "sales.kpi_receipts_30"),
                value = "${filtered.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = Texts.t(state.lang, "sales.kpi_amount"),
                value = money(total),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = Texts.t(state.lang, "sales.kpi_cash"),
                value = money(cash),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = Texts.t(state.lang, "sales.kpi_card"),
                value = money(card),
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = Texts.t(state.lang, "sales.title"), modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = Texts.t(state.lang, "sales.search"),
                    )
                }
                // Отчёты по сменам: Z-отчёт для сверки кассы (только чтение).
                androidx.compose.material3.TextButton(onClick = { state.openShiftTab() }) {
                    androidx.compose.material3.Text(Texts.t(state.lang, "shift.open_button"))
                }
                PrintButton(
                    state = state,
                    data = Printing.ReportData(
                        title = Texts.t(state.lang, "print.report_title"),
                        periodLabel = Texts.t(state.lang, "sales.kpi_receipts_30"),
                        pharmacyLabel = state.session?.org.orEmpty(),
                        metrics = listOf(
                            Texts.t(state.lang, "print.metric_receipts") to filtered.size.toString(),
                            Texts.t(state.lang, "print.metric_revenue") to money(total),
                            Texts.t(state.lang, "print.metric_cash") to money(cash),
                            Texts.t(state.lang, "print.metric_card") to money(card),
                        ),
                        tableHeader = listOf(
                            Texts.t(state.lang, "sales.col_datetime"),
                            Texts.t(state.lang, "sales.col_receipt"),
                            Texts.t(state.lang, "sales.col_payment"),
                            Texts.t(state.lang, "sales.col_amount"),
                        ),
                        tableRows = filtered.take(200).map { sale ->
                            listOf(
                                formatDate(sale.occurredAt),
                                sale.receiptNo ?: "—",
                                paymentTitle(state.lang, sale.paymentMethod),
                                money(sale.totalAmount.dbl()),
                            )
                        },
                    ),
                )
                ExportButton(
                    state = state,
                    suggestedName = CsvExport.fileName("Furush"),
                    buildContent = { lang -> CsvExport.salesCsv(lang, filtered) },
                )
            }
            HeaderRow(state.lang)
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            if (filtered.isEmpty()) {
                EmptyHint(Texts.t(state.lang, "sales.not_found"))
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
                                paymentTitle(state.lang, sale.paymentMethod),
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
private fun HeaderRow(lang: Lang) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(Texts.t(lang, "sales.col_datetime"), Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text(Texts.t(lang, "sales.col_receipt"), Modifier.weight(0.5f), style = MaterialTheme.typography.labelSmall)
        Text(Texts.t(lang, "sales.col_payment"), Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
        Text(Texts.t(lang, "sales.col_amount"), Modifier.weight(0.35f), style = MaterialTheme.typography.labelSmall)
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
