package com.darmon.app.ui.pos

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import com.darmon.app.core.print.AndroidPrinter
import com.darmon.app.core.shift.ShiftReport
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenLight
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Экран Z-отчёта (закрытая смена) и X-отчёта (смена ещё открыта).
 *
 * Показывает: сколько чеков, сколько наличными/картой/QR, сколько вернули,
 * сколько должно быть в кассе и расхождение. Расхождение выделяется цветом,
 * но ничего не блокирует и не «исправляет» — решение за человеком.
 *
 * Действия:
 *  - «Поделиться» — отправляет отчёт текстом (WhatsApp, Telegram, почта, файл);
 *  - «Закрыть».
 *
 * Отчёт не меняет данные. Закрытие смены по-прежнему делает кнопка смены
 * через `ShiftSyncRepository` — здесь только бумага/текст для сверки.
 */
@Composable
fun ShiftReportDialog(
    report: ShiftReport.Report?,
    loading: Boolean,
    errorRes: Int?,
    shiftOpen: Boolean,
    shift: ShiftEntity?,
    pharmacyName: String,
    cashierName: String,
    /** Закрыть смену с фактической кассой (только для открытой смены). */
    onCloseShift: ((Long) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val money = remember { { minor: Long -> minMoney(minor) } }
    // Фактическая касса: кассир вводит сумму из ящика, когда закрывает смену.
    var cashInput by remember { mutableStateOf("") }
    var confirmClose by remember { mutableStateOf(false) }
    // Печать не началась (нет службы печати) — показываем причину в отчёте.
    var printProblem by remember { mutableStateOf(false) }

    // Подписи для текстового отчёта — из ресурсов, тот же язык, что в интерфейсе.
    val labelCash = stringResource(R.string.shift_method_cash)
    val labelCard = stringResource(R.string.shift_method_card)
    val labelQr = stringResource(R.string.shift_method_qr)
    val labelOther = stringResource(R.string.shift_method_other)
    val labelTotal = stringResource(R.string.shift_report_total)
    val labelReturns = stringResource(R.string.shift_report_returns_plain)
    val labelExpected = stringResource(R.string.shift_report_expected)
    val labelActual = stringResource(R.string.shift_report_actual)
    val labelDifference = stringResource(R.string.shift_report_difference)

    // Подписи для файла Excel — те же, что на экране.
    val csvLabels = ShiftReportExport.Labels(
        title = stringResource(R.string.shift_report_title_z),
        pharmacy = stringResource(R.string.shift_csv_pharmacy),
        cashier = stringResource(R.string.shift_csv_cashier),
        period = stringResource(R.string.shift_csv_period),
        receipts = stringResource(R.string.shift_report_receipts),
        cash = labelCash,
        card = labelCard,
        qr = labelQr,
        other = labelOther,
        returns = labelReturns,
        total = labelTotal,
        expected = labelExpected,
        actual = labelActual,
        difference = labelDifference,
        shiftOpen = stringResource(R.string.shift_report_now),
        shiftClosed = stringResource(R.string.shift_csv_closed),
    )

    // Эти подписи нужны внутри onClick-лямбд (печать и Excel). Вызывать
    // stringResource прямо там нельзя — это @Composable вне composable-контекста.
    val printReportJobName = stringResource(R.string.print_report_job)
    val reportTitleZ = stringResource(R.string.shift_report_title_z)

    val openedLabel = shift?.openedAt?.let { formatTime(it) } ?: "—"
    val closedLabel = shift?.closedAt?.let { formatTime(it) } ?: stringResource(R.string.shift_report_now)

    val plainText = remember(report, labelCash, labelCard, labelQr, labelOther, labelTotal, labelReturns, labelExpected, labelActual, labelDifference, openedLabel, closedLabel) {
        if (report == null) "" else ShiftReport.asPlainText(
            report = report,
            pharmacyName = pharmacyName,
            cashierName = cashierName,
            openedAtLabel = openedLabel,
            closedAtLabel = closedLabel,
            money = money,
            labelCash = labelCash,
            labelCard = labelCard,
            labelQr = labelQr,
            labelOther = labelOther,
            labelTotal = labelTotal,
            labelReturns = labelReturns,
            labelExpected = labelExpected,
            labelActual = labelActual,
            labelDifference = labelDifference,
        )
    }

    if (confirmClose) {
        val actualMinor = parseMoney(cashInput)
        val difference = actualMinor - (report?.expectedCashMinor ?: 0L)
        val text = when {
            report == null -> stringResource(R.string.shift_report_empty)
            difference == 0L -> stringResource(R.string.shift_report_balanced)
            difference < 0 -> stringResource(R.string.shift_report_shortage, minMoney(-difference))
            else -> stringResource(R.string.shift_report_surplus, minMoney(difference))
        }
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(stringResource(R.string.shift_close_confirm_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.shift_close_confirm_body))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (difference == 0L) BrandGreen else MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = false
                    onCloseShift?.invoke(actualMinor)
                    onDismiss()
                }) { Text(stringResource(R.string.shift_close_confirm_action)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = stringResource(
                        if (shiftOpen) R.string.shift_report_title_x else R.string.shift_report_title_z,
                    ),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "$openedLabel — $closedLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    loading -> Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                    }

                    errorRes != null -> Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )

                    report == null -> Text(
                        text = stringResource(R.string.shift_report_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> {
                        ReportRow(
                            label = stringResource(R.string.shift_report_receipts),
                            value = report.receiptsCount.toString(),
                        )
                        HorizontalDivider()
                        report.byMethod.forEach { method ->
                            ReportRow(
                                label = paymentLabel(method.method),
                                value = "${money(method.totalMinor)}  ·  ${method.count}",
                            )
                        }
                        if (report.returnsCount > 0) {
                            ReportRow(
                                label = stringResource(R.string.shift_report_returns, report.returnsCount),
                                value = "-" + money(report.returnsMinor),
                                accent = true,
                            )
                        }
                        HorizontalDivider()
                        ReportRow(
                            label = stringResource(R.string.shift_report_total),
                            value = money(report.grossMinor),
                            bold = true,
                        )
                        ReportRow(
                            label = stringResource(R.string.shift_report_expected),
                            value = money(report.expectedCashMinor),
                        )
                        ReportRow(
                            label = stringResource(R.string.shift_report_actual),
                            value = money(report.actualCashMinor),
                        )
                        if (!shiftOpen) {
                            Text(
                                text = differenceText(report),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (report.isBalanced) BrandGreenLight
                                        else MaterialTheme.colorScheme.errorContainer,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (report.isBalanced) BrandGreen
                                else MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        if (shiftOpen && onCloseShift != null) {
                            HorizontalDivider()
                            Text(
                                text = stringResource(R.string.shift_close_cash_label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            OutlinedTextField(
                                value = cashInput,
                                onValueChange = { value ->
                                    // Только цифры и один разделитель: меньше ошибок ввода.
                                    val cleaned = value.filter { it.isDigit() || it == '.' || it == ',' }
                                    if (cleaned.length <= 12) cashInput = cleaned
                                },
                                singleLine = true,
                                placeholder = { Text(minMoney(report?.expectedCashMinor ?: 0L)) },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(R.string.shift_close_cash_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (printProblem) {
                            Text(
                                text = stringResource(R.string.print_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            text = stringResource(R.string.shift_report_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (shiftOpen && onCloseShift != null) {
                Button(
                    onClick = { confirmClose = true },
                    enabled = report != null && !loading,
                ) { Text(stringResource(R.string.shift_close_action)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        },
        dismissButton = {
            if (report != null) {
                TextButton(
                    onClick = {
                        // Печать Z-отчёта: системный диалог Android (любой принтер
                        // телефона или «Сохранить как PDF»). Данные не меняются.
                        AndroidPrinter.print(
                            context = context,
                            text = plainText,
                            jobName = printReportJobName,
                            paper = AndroidPrinter.Paper.A4,
                            onFailure = { printProblem = true },
                        )
                    },
                ) {
                    Icon(Icons.Filled.Print, contentDescription = null, modifier = Modifier.width(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_print))
                }
                TextButton(
                    onClick = {
                        // Файл CSV для бухгалтера: те же цифры, но таблицей.
                        if (report != null && shift != null) {
                            ShiftReportExport.shareCsv(
                                context = context,
                                csv = ShiftReportExport.buildCsv(
                                    report = report,
                                    pharmacyName = pharmacyName,
                                    cashierName = cashierName,
                                    opened = shift.openedAt,
                                    closed = shift.closedAt,
                                    money = ::minMoney,
                                    labels = csvLabels,
                                ),
                                fileName = ShiftReportExport.fileName(shift.openedAt, shift.closedAt),
                                subject = reportTitleZ,
                                onFailure = { printProblem = true },
                            )
                        }
                    },
                ) {
                    Icon(Icons.Filled.GridOn, contentDescription = null, modifier = Modifier.width(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.shift_export_excel))
                }
                TextButton(
                    onClick = {
                        // Отчёт только читается: отправляем текст, ничего не записываем.
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, plainText)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(send, pharmacyName))
                        }
                    },
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.width(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_share))
                }
            }
        },
    )
}

@Composable
private fun ReportRow(
    label: String,
    value: String,
    bold: Boolean = false,
    accent: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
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
            color = if (accent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun differenceText(report: ShiftReport.Report): String = when {
    report.isBalanced -> stringResource(R.string.shift_report_balanced)
    report.isShortage -> stringResource(R.string.shift_report_shortage, minMoney(-report.differenceMinor))
    else -> stringResource(R.string.shift_report_surplus, minMoney(report.differenceMinor))
}

@Composable
private fun paymentLabel(method: String): String = when (method.lowercase()) {
    "cash" -> stringResource(R.string.shift_method_cash)
    "card" -> stringResource(R.string.shift_method_card)
    "qr" -> stringResource(R.string.shift_method_qr)
    else -> stringResource(R.string.shift_method_other)
}

/** «1 234,50» или «1234,5» → минорные единицы. Пусто/мусор → 0. */
private fun parseMoney(text: String): Long {
    val cleaned = text.trim().replace(" ", "").replace(',', '.')
    if (cleaned.isEmpty()) return 0
    val parts = cleaned.split('.')
    val whole = parts[0].filter { it.isDigit() }.ifEmpty { "0" }.toLongOrNull() ?: 0
    val frac = parts.getOrNull(1)?.filter { it.isDigit() }?.take(2)?.padEnd(2, '0') ?: "00"
    return whole * 100 + (frac.ifEmpty { "0" }.toLongOrNull() ?: 0)
}

/** Деньги в минорных единицах → «123,45 с.» с разделителем локали. */
private fun minMoney(minor: Long): String =
    String.format(Locale.US, "%.2f", minor / 100.0).replace('.', ',')

private fun formatTime(millis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
