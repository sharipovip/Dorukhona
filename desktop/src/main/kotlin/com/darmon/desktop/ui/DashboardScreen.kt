package com.darmon.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.dbl
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(state: AppState) {
    val today = state.todaySales
    val month = state.sales
    val low = state.stock.filter { it.isLow }
    val daily = remember(month) { salesByDay(month, 14) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Даромади имрӯз",
                value = money(state.revenue(today)),
                hint = "чекҳо: ${today.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Чеки миёна",
                value = money(if (today.isEmpty()) 0.0 else state.revenue(today) / today.size),
                hint = "имрӯз",
                accent = AccentBlue,
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Даромади 30 рӯз",
                value = money(state.revenue(month)),
                hint = "чекҳо: ${month.size}",
                accent = Color(0xFF8B5CF6),
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Камӣ",
                value = "${low.size} мавқеъ",
                hint = "анбор: ${money(state.stockValue())}",
                accent = if (low.isEmpty()) BrandGreen else AccentAmber,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.weight(0.9f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "Динамикаи фурӯш · 14 рӯз", modifier = Modifier.weight(1.35f)) {
                Text(
                    "Рӯзи ҷорӣ: ${money(today.sumOf { it.totalAmount.dbl() })}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SalesTrendChart(daily, Modifier.fillMaxWidth().height(142.dp))
            }
            SectionCard(title = "Тақсимоти пардохт", modifier = Modifier.weight(0.65f)) {
                PaymentDonut(month, Modifier.fillMaxWidth().height(142.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    PaymentLegend("Нақд", month.count { it.paymentMethod == "cash" }, BrandGreen)
                    PaymentLegend("Корт", month.count { it.paymentMethod == "card" }, AccentBlue)
                    PaymentLegend("QR", month.count { it.paymentMethod == "qr" }, Color(0xFF8B5CF6))
                }
            }
        }

        Row(
            modifier = Modifier.weight(1.1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = "Чекҳои охирин", modifier = Modifier.weight(1.2f)) {
                if (month.isEmpty()) {
                    EmptyHint("Дар 30 рӯзи охир чек нест")
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(month.take(14), key = { it.id }) { sale ->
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

            SectionCard(title = "Диққат лозим: камӣ", modifier = Modifier.weight(0.8f)) {
                if (low.isEmpty()) {
                    EmptyHint("Ҳамаи мавқеъҳо дар меъёр")
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(low.take(20), key = { it.medicineId ?: it.name }) { row ->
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
                                    background = MaterialTheme.colorScheme.errorContainer,
                                    foreground = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SalesTrendChart(values: List<Pair<LocalDate, Double>>, modifier: Modifier = Modifier) {
    var started by remember(values) { mutableStateOf(false) }
    LaunchedEffect(values) { started = true }
    val animation by animateFloatAsState(if (started) 1f else 0f, label = "sales-bars")
    val maxValue = values.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
    val barColor = MaterialTheme.colorScheme.primary

    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val chartHeight = size.height - 18.dp.toPx()
            val slot = size.width / values.size.coerceAtLeast(1)
            for (line in 0..3) {
                val y = chartHeight * line / 3f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
            values.forEachIndexed { index, (_, value) ->
                val barHeight = (value / maxValue * (chartHeight - 8.dp.toPx()) * animation).toFloat()
                val width = (slot * 0.58f).coerceAtLeast(5f)
                val left = index * slot + (slot - width) / 2f
                drawRoundRect(
                    color = barColor.copy(alpha = 0.76f + index.toFloat() / values.size * 0.24f),
                    topLeft = Offset(left, chartHeight - barHeight),
                    size = Size(width, barHeight.coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(5f, 5f),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(values.firstOrNull()?.first?.let { it.dayOfMonth.toString() } ?: "—", style = MaterialTheme.typography.labelSmall)
            Text(values.getOrNull(values.size / 2)?.first?.let { it.dayOfMonth.toString() } ?: "—", style = MaterialTheme.typography.labelSmall)
            Text(values.lastOrNull()?.first?.let { it.dayOfMonth.toString() } ?: "—", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun PaymentDonut(sales: List<com.darmon.desktop.model.SaleRow>, modifier: Modifier = Modifier) {
    val counts = listOf(
        sales.count { it.paymentMethod == "cash" },
        sales.count { it.paymentMethod == "card" },
        sales.count { it.paymentMethod == "qr" },
        sales.count { it.paymentMethod !in setOf("cash", "card", "qr") },
    )
    val colors = listOf(BrandGreen, AccentBlue, Color(0xFF8B5CF6), AccentAmber)
    // Цвет темы читаем ДО Canvas: внутри области рисования тема недоступна.
    val centerColor = MaterialTheme.colorScheme.surface
    val total = counts.sum().coerceAtLeast(1)
    Canvas(modifier) {
        val diameter = minOf(size.width, size.height) * 0.82f
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        var start = -90f
        counts.forEachIndexed { index, count ->
            val sweep = count.toFloat() / total * 360f
            if (sweep > 0f) {
                drawArc(
                    color = colors[index],
                    startAngle = start,
                    sweepAngle = sweep - 3f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = Size(diameter, diameter),
                    style = Stroke(width = 18.dp.toPx()),
                )
            }
            start += sweep
        }
        drawCircle(
            color = centerColor,
            radius = diameter * 0.26f,
            center = Offset(size.width / 2f, size.height / 2f),
        )
    }
}

@Composable
private fun PaymentLegend(label: String, count: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.foundation.layout.Box(
            Modifier.width(8.dp).height(8.dp).background(color, MaterialTheme.shapes.small),
        )
        Text("$label $count", style = MaterialTheme.typography.labelSmall)
    }
}

private fun salesByDay(sales: List<com.darmon.desktop.model.SaleRow>, days: Int): List<Pair<LocalDate, Double>> {
    val zone = ZoneId.systemDefault()
    val end = LocalDate.now()
    val totals = sales.mapNotNull { sale ->
        runCatching {
            OffsetDateTime.parse(sale.occurredAt).atZoneSameInstant(zone).toLocalDate() to sale.totalAmount.dbl()
        }.getOrNull()
    }.groupingBy { it.first }.fold(0.0) { acc, item -> acc + item.second }
    return (days - 1 downTo 0).map { offset ->
        val day = end.minusDays(offset.toLong())
        day to (totals[day] ?: 0.0)
    }
}

/**
 * Название способа оплаты на языке интерфейса.
 *
 * Версия без языка сохранена для мест, где язык не важен. Экраны и печать
 * вызывают вариант с [Lang]: иначе при русском интерфейсе печаталось бы
 * «Нақд» — это и было замечено при проверке.
 */
fun paymentTitle(lang: Lang, method: String?): String = when (method?.lowercase()) {
    "cash" -> Texts.t(lang, "dash.pay_cash")
    "card" -> Texts.t(lang, "dash.pay_card")
    "qr" -> Texts.t(lang, "dash.pay_qr")
    "credit" -> Texts.t(lang, "pay.credit")
    "mixed" -> Texts.t(lang, "pay.mixed")
    null, "" -> "—"
    else -> method
}

fun paymentTitle(method: String?): String = paymentTitle(Lang.TG, method)

fun formatDate(iso: String): String {
    val parsed = runCatching {
        java.time.OffsetDateTime.parse(iso)
            .atZoneSameInstant(java.time.ZoneId.systemDefault())
            .toInstant()
    }.getOrNull() ?: return iso.take(16).replace('T', ' ')
    return SimpleDateFormat("dd.MM HH:mm", Locale("ru")).format(Date.from(parsed))
}
