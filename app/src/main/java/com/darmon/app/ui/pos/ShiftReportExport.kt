package com.darmon.app.ui.pos

import com.darmon.app.core.shift.ShiftReport
import com.darmon.app.core.shift.ShiftReport.methodTotal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Z-отчёт в виде файла для Excel.
 *
 * Зачем: текст отчёта удобно отправить в чат, но бухгалтеру нужен файл,
 * который открывается в Excel и суммируется. Здесь отчёт превращается в
 * таблицу «строка — значение» с теми же цифрами, что на экране.
 *
 * Почему CSV с `;` и с BOM:
 *  - `;` — разделитель, который ждёт русская/таджикская локаль Excel;
 *    с запятой Excel положит всё в один столбец;
 *  - BOM (EF BB BF) нужен, чтобы Excel не превратил кириллицу в «кракозябры».
 *
 * Функция чистая: ничего не пишет, не читает и не меняет.
 */
object ShiftReportExport {

    // Файл пишется и отправляется из этого же файла: так экспорт отчёта живёт
    // рядом с его разметкой и не расползается по экранам.

    /** Заголовки таблицы. Каждый — на двух языках, чтобы файл читали оба. */
    data class Labels(
        val title: String,
        val pharmacy: String,
        val cashier: String,
        val period: String,
        val receipts: String,
        val cash: String,
        val card: String,
        val qr: String,
        val other: String,
        val returns: String,
        val total: String,
        val expected: String,
        val actual: String,
        val difference: String,
        val shiftOpen: String,
        val shiftClosed: String,
    )

    /**
     * Собрать CSV.
     *
     * @param report  готовый отчёт (тот же, что на экране);
     * @param money   форматирование денег («1234,50»), без символа валюты;
     * @param opened  время открытия смены в миллисекундах;
     * @param closed  время закрытия (null — смена ещё открыта).
     */
    fun buildCsv(
        report: ShiftReport.Report,
        pharmacyName: String,
        cashierName: String,
        opened: Long,
        closed: Long?,
        money: (Long) -> String,
        labels: Labels,
    ): String {
        val builder = StringBuilder()
        // BOM для Excel: без него кириллица ломается.
        builder.append('\uFEFF')

        fun row(vararg cells: String) {
            builder.append(cells.joinToString(";") { escape(it) })
            builder.append("\r\n")
        }

        row(labels.title)
        row(labels.pharmacy, pharmacyName)
        row(labels.cashier, cashierName)
        row(
            labels.period,
            formatMoment(opened) + " — " + (closed?.let { formatMoment(it) } ?: labels.shiftOpen),
        )
        row("")
        row(labels.receipts, report.receiptsCount.toString())
        row(labels.cash, money(report.methodTotal("cash")))
        row(labels.card, money(report.methodTotal("card")))
        row(labels.qr, money(report.methodTotal("qr")))
        if (report.methodTotal("other") != 0L) {
            row(labels.other, money(report.methodTotal("other")))
        }
        row(labels.returns, "${report.returnsCount} · ${money(report.returnsMinor)}")
        row("")
        row(labels.total, money(report.grossMinor))
        row(labels.expected, money(report.expectedCashMinor))
        row(labels.actual, money(report.actualCashMinor))
        row(labels.difference, money(report.differenceMinor))
        return builder.toString()
    }

    /**
     * Сохранить отчёт в файл и отдать его системному «Поделиться».
     *
     * Зачем файл, а не только текст: бухгалтер складывает выгрузки в папку, а
     * текст из чата приходится переносить руками. Отправка идёт через
     * FileProvider — иначе на Android 7+ приложение упадёт с
     * FileUriExposedException (см. ReportShare, там та же схема).
     */
    fun shareCsv(
        context: android.content.Context,
        csv: String,
        fileName: String,
        subject: String,
        onFailure: () -> Unit = {},
    ) {
        runCatching {
            val dir = java.io.File(context.cacheDir, "reports").apply { mkdirs() }
            // Чистим старые выгрузки, чтобы кэш не рос бесконечно.
            runCatching {
                val limit = System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000
                dir.listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
            }
            val file = java.io.File(dir, fileName).apply { writeText(csv, Charsets.UTF_8) }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, subject)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(intent, subject))
        }.onFailure { onFailure() }
    }

    /** Имя файла: дата смены + «Z», чтобы файлы не перезаписывали друг друга. */
    fun fileName(opened: Long, closed: Long?): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(closed ?: opened))
        return "Z-otchet_$stamp.csv"
    }

    private fun formatMoment(millis: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(millis))

    /** Точка с запятой и кавычки внутри значения ломают таблицу — экранируем. */
    private fun escape(value: String): String {
        val needsQuotes = value.contains(';') || value.contains('"') ||
            value.contains('\n') || value.contains('\r')
        if (!needsQuotes) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}
