package com.darmon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.ShiftBundle
import com.darmon.desktop.model.ShiftRow
import com.darmon.desktop.model.dbl
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Z-отчёт на ПК: по каждой смене — сколько чеков, какими способами оплаты,
 * сколько вернули и сколько должно было остаться в кассе.
 *
 * Почему это нужно директору на компьютере: смену закрывает кассир на
 * телефоне, а сверять деньги удобнее на большом экране и печатать на обычном
 * принтере. Поэтому окно открывается из «Продажи» и может отдать отчёт на
 * печать через системный диалог Windows (там же «Печать в PDF»).
 *
 * Данные только читаются. Ничего не закрывается и не правится.
 */

/** Сводка по одной смене: считается из чеков, как на Android. */
data class ShiftSummary(
    val receiptsCount: Int,
    val gross: Double,
    val cash: Double,
    val card: Double,
    val qr: Double,
    val other: Double,
    val returnsCount: Int,
    val returnsTotal: Double,
    val expectedCash: Double,
    val actualCash: Double,
    val difference: Double,
) {
    val isBalanced: Boolean get() = kotlin.math.abs(difference) < 0.01
}

/** Посчитать сводку. nаличные возвраты уменьшают кассу, карта/QR — нет. */
fun summarize(bundle: ShiftBundle): ShiftSummary {
    var cash = 0.0
    var card = 0.0
    var qr = 0.0
    var other = 0.0
    bundle.sales.forEach { sale ->
        val amount = sale.totalAmount.dbl()
        when (sale.paymentMethod?.lowercase()) {
            "cash" -> cash += amount
            "card" -> card += amount
            "qr" -> qr += amount
            else -> other += amount
        }
    }
    var cashReturns = 0.0
    bundle.returns.forEach { ret ->
        if (ret.paymentMethod?.lowercase() == "cash") cashReturns += ret.amount
    }
    val expected = bundle.shift.openingCashValue + cash - cashReturns
    val actual = bundle.shift.closingCashValue
    return ShiftSummary(
        receiptsCount = bundle.sales.size,
        gross = cash + card + qr + other,
        cash = cash,
        card = card,
        qr = qr,
        other = other,
        returnsCount = bundle.returns.size,
        returnsTotal = bundle.returns.sumOf { it.amount },
        expectedCash = expected,
        actualCash = actual,
        difference = actual - expected,
    )
}

@Composable
fun ShiftReportScreen(state: AppState, modifier: Modifier = Modifier) {
    val lang = state.lang

    fun t(key: String, vararg args: Any) =
        if (args.isEmpty()) Texts.t(lang, key) else Texts.t(lang, key, *args)

    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Assessment, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(
                text = t("shift.title"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = t("shift.hint"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))

        if (state.shifts.isEmpty()) {
            Text(
                text = t("shift.empty"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.shifts) { shift ->
                    ShiftRowCard(
                        shift = shift,
                        cashierName = state.staff.firstOrNull { it.id == shift.cashierId }?.fullName.orEmpty(),
                        onOpen = { state.openShiftReport(shift.id) },
                        openLabel = t("shift.open_report"),
                        openNote = t("shift.open_now"),
                    )
                }
            }
        }
    }

    state.shiftReport?.let { bundle ->
        ShiftReportDialog(state = state, bundle = bundle)
    }
    if (state.shiftReportLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun ShiftRowCard(
    shift: ShiftRow,
    cashierName: String,
    onOpen: () -> Unit,
    openLabel: String,
    openNote: String,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${formatMoment(shift.openedAt)} — " +
                        (shift.closedAt?.let { formatMoment(it) } ?: openNote),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = cashierName.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpen) { Text(openLabel) }
        }
    }
}

@Composable
private fun ShiftReportDialog(state: AppState, bundle: ShiftBundle) {
    val lang = state.lang
    val summary = remember(bundle) { summarize(bundle) }

    fun t(key: String, vararg args: Any) =
        if (args.isEmpty()) Texts.t(lang, key) else Texts.t(lang, key, *args)

    val title = if (bundle.shift.isOpen) t("shift.report_x") else t("shift.report_z")

    // Модальное окно поверх экрана: закрывается кнопкой «Закрыть».
    androidx.compose.ui.window.Dialog(onDismissRequest = { state.closeShiftReport() }) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(20.dp).width(520.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "${formatMoment(bundle.shift.openedAt)} — " +
                    (bundle.shift.closedAt?.let { formatMoment(it) } ?: t("shift.now")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = t("shift.cashier", bundle.cashierName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))

            ReportLine(t("shift.receipts"), summary.receiptsCount.toString(), bold = true)
            HorizontalDivider()
            ReportLine(t("shift.method_cash"), money(summary.cash) + "  ·  " + t("shift.returns_note"))
            ReportLine(t("shift.method_card"), money(summary.card))
            ReportLine(t("shift.method_qr"), money(summary.qr))
            if (summary.other > 0) ReportLine(t("shift.method_other"), money(summary.other))
            if (summary.returnsCount > 0) {
                ReportLine(
                    t("shift.returns", summary.returnsCount),
                    "-" + money(summary.returnsTotal),
                )
            }
            HorizontalDivider()
            ReportLine(t("shift.total"), money(summary.gross), bold = true)
            ReportLine(t("shift.expected"), money(summary.expectedCash))
            ReportLine(t("shift.actual"), money(summary.actualCash))
            Spacer(Modifier.height(8.dp))

            val diffText = when {
                summary.isBalanced -> t("shift.balanced")
                summary.difference < 0 -> t("shift.shortage", money(-summary.difference))
                else -> t("shift.surplus", money(summary.difference))
            }
            Text(
                text = diffText,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = if (summary.isBalanced) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = t("shift.note"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { state.closeShiftReport() }) {
                    Text(t("action.close"))
                }
                TextButton(onClick = {
                    Printing.print(
                        state,
                        Printing.ReportData(
                            title = title,
                            periodLabel = "${formatMoment(bundle.shift.openedAt)} — " +
                                (bundle.shift.closedAt?.let { formatMoment(it) } ?: t("shift.now")),
                            pharmacyLabel = t("shift.cashier", bundle.cashierName),
                            metrics = buildList {
                                add(t("shift.receipts") to summary.receiptsCount.toString())
                                add(t("shift.method_cash") to money(summary.cash))
                                add(t("shift.method_card") to money(summary.card))
                                add(t("shift.method_qr") to money(summary.qr))
                                if (summary.other > 0) add(t("shift.method_other") to money(summary.other))
                                if (summary.returnsCount > 0) {
                                    add(
                                        t("shift.returns", summary.returnsCount) to
                                            "-" + money(summary.returnsTotal),
                                    )
                                }
                                add(t("shift.total") to money(summary.gross))
                                add(t("shift.expected") to money(summary.expectedCash))
                                add(t("shift.actual") to money(summary.actualCash))
                                add(
                                    t("shift.difference") to when {
                                        summary.isBalanced -> money(0.0)
                                        else -> money(summary.difference)
                                    },
                                )
                            },
                            footer = t("shift.note"),
                        ),
                    )
                }) {
                    Icon(Icons.Filled.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("action.print"))
                }
            }
        }
    }
    }
}

@Composable
internal fun ReportLine(label: String, value: String, bold: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

private val momentFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

/** ISO-время с сервера → «07.12.2026 18:40» в местном поясе. */
fun formatMoment(iso: String): String = runCatching {
    OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).format(momentFormatter)
}.getOrDefault(iso.take(16).replace('T', ' '))
