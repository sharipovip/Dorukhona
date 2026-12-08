package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.SaleRow
import com.darmon.desktop.model.StaffRow
import com.darmon.desktop.model.StockRow
import com.darmon.desktop.model.dbl
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * Экспорт ПК-версии в CSV для Excel.
 *
 * ПОЧЕМУ CSV, А НЕ XLSX:
 *  - xlsx требует Apache POI (~12 МБ в установщике) или отдельной библиотеки;
 *  - Excel, LibreOffice, Google Таблицы и 1С открывают CSV «из коробки»;
 *  - формат одинаков с Android-экспортом (`core/ReportExport.kt`): BOM + `;`.
 *
 * ПОЧЕМУ ФАЙЛОВЫЙ ДИАЛОГ SWING:
 *  - это JDK, ничего не добавляет к размеру EXE и работает и на Windows 8, и на 11;
 *  - Compose Desktop своего диалога сохранения файла не имеет.
 *
 * ВАЖНО: файл только читается из состояния экрана. Ни сервер, ни данные
 * приложения здесь не меняются — это гарантия, что экспорт ничего не «двигает».
 */
object CsvExport {

    /** Excel ждёт точку с запятой как разделитель и BOM для кириллицы. */
    private const val SEP = ";"
    private const val BOM = "\uFEFF"

    fun salesCsv(lang: Lang, sales: List<SaleRow>): String = buildString {
        append(BOM)
        row(
            Texts.t(lang, "sales.col_datetime"),
            Texts.t(lang, "sales.col_receipt"),
            Texts.t(lang, "sales.col_payment"),
            Texts.t(lang, "sales.col_amount"),
        )
        sales.forEach { sale ->
            row(
                formatDate(sale.occurredAt),
                sale.receiptNo.orEmpty(),
                paymentTitle(lang, sale.paymentMethod),
                moneyPlain(sale.totalAmount.dbl()),
            )
        }
        // Итоговая строка — чтобы директор не считал вручную.
        row("", "", Texts.t(lang, "sales.kpi_amount"), moneyPlain(sales.sumOf { it.totalAmount.dbl() }))
    }

    fun stockCsv(lang: Lang, stock: List<StockRow>): String = buildString {
        append(BOM)
        row(
            Texts.t(lang, "stock.col_medicine"),
            Texts.t(lang, "stock.col_qty"),
            Texts.t(lang, "stock.col_price"),
            Texts.t(lang, "stock.col_value"),
            Texts.t(lang, "stock.badge_low"),
        )
        stock.forEach { item ->
            row(
                item.name,
                qtyPlain(item.qty),
                moneyPlain(item.price),
                moneyPlain(item.stockValue),
                if (item.isLow) "1" else "0",
            )
        }
        row("", "", "", moneyPlain(stock.sumOf { it.stockValue }), "")
    }

    fun staffCsv(lang: Lang, staff: List<StaffRow>): String = buildString {
        append(BOM)
        row(
            Texts.t(lang, "settings.employee"),
            Texts.t(lang, "settings.role"),
            Texts.t(lang, "staff.kpi_active"),
        )
        staff.forEach { member ->
            row(
                member.fullName,
                Texts.role(lang, member.role),
                if (member.isActive) "1" else "0",
            )
        }
    }

    private fun StringBuilder.row(vararg cells: String) {
        // Кавычки удваиваем — иначе запятая/точка с запятой внутри названия сломает колонки.
        append(cells.joinToString(SEP) { cell ->
            val safe = cell.replace("\r", " ").replace("\n", " ")
            if (safe.contains(SEP) || safe.contains('"') || safe.contains(',')) {
                "\"" + safe.replace("\"", "\"\"") + "\""
            } else {
                safe
            }
        })
        append("\r\n")
    }

    /** Деньги без символа валюты: Excel должен видеть число, а не текст. */
    fun moneyPlain(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun qtyPlain(value: Double): String =
        if (value % 1.0 == 0.0) String.format(Locale.US, "%.0f", value)
        else String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')

    /**
     * Сохранить текст в файл. Возвращает путь для сообщения пользователю
     * или null, если диалог отменён.
     */
    fun saveWithDialog(suggestedName: String, content: String): File? {
        val chooser = JFileChooser().apply {
            dialogTitle = "CSV"
            selectedFile = File(suggestedName)
            fileFilter = FileNameExtensionFilter("CSV (*.csv)", "csv")
            isAcceptAllFileFilterUsed = true
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val raw = chooser.selectedFile
        val target = if (raw.name.lowercase().endsWith(".csv")) raw else File(raw.parentFile, raw.name + ".csv")
        target.writeText(content, Charsets.UTF_8)
        return target
    }

    /** Имя файла с датой: «Продажи-2026-12-07.csv» без запрещённых символов Windows. */
    fun fileName(prefix: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val safe = prefix.replace(Regex("[\\\\/:*?\"<>|]"), "-")
        return "$safe-$stamp.csv"
    }
}

/**
 * Кнопка экспорта + диалог выбора файла.
 *
 * Сделано прямо в композабле (а не через состояние приложения), чтобы диалог
 * открывался ровно один раз: побочный эффект держим в обработчике клика.
 */
@Composable
fun ExportButton(
    state: AppState,
    suggestedName: String,
    buildContent: (Lang) -> String,
    modifier: Modifier = Modifier,
) {
    var busy by remember { mutableStateOf(false) }
    var pendingPath by remember { mutableStateOf<String?>(null) }

    OutlinedButton(
        onClick = {
            if (busy) return@OutlinedButton
            busy = true
            try {
                val file = CsvExport.saveWithDialog(suggestedName, buildContent(state.lang))
                if (file != null) {
                    state.showExported(file.absolutePath)
                } else {
                    // Диалог отменён — это не ошибка, ничего не показываем.
                    pendingPath = null
                }
            } catch (t: Throwable) {
                state.showExportFailed(t.message ?: t.javaClass.simpleName)
            } finally {
                busy = false
            }
        },
        modifier = modifier,
    ) {
        Icon(Icons.Filled.FileDownload, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text(Texts.t(state.lang, "export.csv"), style = MaterialTheme.typography.labelLarge)
    }

    // Ссылка на сохранённый файл в сообщении приложения уже показана через state;
    // pendingPath оставлен для будущей кнопки «Открыть папку».
    pendingPath
}

/**
 * Кнопка «Печать»: открывает диалог печати Windows. В нём же есть «Печать в PDF»,
 * поэтому отдельная кнопка PDF не нужна — это одно и то же действие.
 */
@Composable
fun PrintButton(
    state: AppState,
    data: Printing.ReportData,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(onClick = { Printing.print(state, data) }, modifier = modifier) {
        Icon(Icons.Filled.Print, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text(Texts.t(state.lang, "print.report"), style = MaterialTheme.typography.labelLarge)
    }
}
