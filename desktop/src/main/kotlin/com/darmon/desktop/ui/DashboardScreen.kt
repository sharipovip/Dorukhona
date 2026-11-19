package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.dbl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(state: AppState) {
    val today = state.todaySales
    val month = state.sales
    val low = state.stock.filter { it.isLow }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Выручка сегодня",
                value = money(state.revenue(today)),
                hint = "чеков: ${today.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Средний чек сегодня",
                value = money(if (today.isEmpty()) 0.0 else state.revenue(today) / today.size),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Выручка за 30 дней",
                value = money(state.revenue(month)),
                hint = "чеков: ${month.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Дефицит",
                value = "${low.size} позиций",
                hint = "склад: ${money(state.stockValue())}",
                accent = if (low.isEmpty()) BrandGreen else AccentAmber,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "Последние чеки", modifier = Modifier.weight(1.2f)) {
                if (month.isEmpty()) {
                    EmptyHint("Чеков за последние 30 дней нет")
                } else {
                    LazyColumn(Modifier.height(340.dp)) {
                        items(month.take(14)) { sale ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    formatDate(sale.occurredAt),
                                    modifier = Modifier.weight(0.55f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    sale.receiptNo ?: "—",
                                    modifier = Modifier.weight(0.45f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    paymentTitle(sale.paymentMethod),
                                    modifier = Modifier.weight(0.3f),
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
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }
                }
            }

            SectionCard(title = "Требует внимания: дефицит", modifier = Modifier.weight(0.8f)) {
                if (low.isEmpty()) {
                    EmptyHint("Все позиции в норме")
                } else {
                    LazyColumn(Modifier.height(340.dp)) {
                        items(low.take(20)) { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    row.name,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                Badge(
                                    text = qty(row.qty) + " уп.",
                                    background = androidx.compose.ui.graphics.Color(0xFFFEF3C7),
                                    foreground = AccentAmber,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

fun paymentTitle(method: String?): String = when (method?.lowercase()) {
    "cash" -> "Наличные"
    "card" -> "Карта"
    "qr" -> "QR"
    "credit" -> "В долг"
    "mixed" -> "Смешанно"
    null, "" -> "—"
    else -> method
}

fun formatDate(iso: String): String {
    val parsed = runCatching {
        java.time.OffsetDateTime.parse(iso)
            .atZoneSameInstant(java.time.ZoneId.systemDefault())
            .toInstant()
    }.getOrNull() ?: return iso.take(16).replace('T', ' ')
    return SimpleDateFormat("dd.MM HH:mm", Locale("ru")).format(Date.from(parsed))
}
