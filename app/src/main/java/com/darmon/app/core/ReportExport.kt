package com.darmon.app.core

import com.darmon.app.data.local.model.Money
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Выгрузка отчёта директора в файл.
 *
 * Почему без Apache POI и подобных библиотек:
 *  - POI добавляет ~12 МБ к APK и требует мультидекс;
 *  - на телефоне директора опен-офис не нужен — нужен файл, который
 *    откроется в Excel, Google Таблицах и 1С.
 *
 * Поэтому пишем два формата:
 *  1. **CSV с BOM и точкой с запятой** — Excel открывает двойным щелчком,
 *     кириллица не ломается, разделитель верный для русской локали.
 *  2. **XML Spreadsheet 2003 (.xls)** — настоящая таблица с форматами
 *     ячеек и шириной колонок. Excel открывает без предупреждений,
 *     Google Таблицы тоже. Это не настоящий xlsx, но проверенный формат.
 *
 * Оба варианта — обычный текст, никаких зависимостей.
 */
object ReportExport {

    /** Одна строка таблицы: метрика и её значения. */
    data class Row(val label: String, val values: List<String>)

    data class Report(
        val title: String,
        val periodLabel: String,
        val branchLabel: String,
        val generatedAt: Long,
        val summary: List<Row>,
        val topMedicines: List<Row>,
    )

    private val fileNameFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)

    fun baseFileName(report: Report): String {
        val stamp = fileNameFormat.format(Date(report.generatedAt))
        return "Dorukhona-otchet-$stamp"
    }

    fun buildCsv(report: Report): String {
        val sb = StringBuilder()
        fun line(vararg cells: String) {
            sb.append(cells.joinToString(";") { escapeCsv(it) }).append("\r\n")
        }

        line(report.title)
        line("Период", report.periodLabel)
        line("Аптека", report.branchLabel)
        line("Сформирован", formatDate(report.generatedAt))
        line("")

        line("Показатель", "Значение")
        report.summary.forEach { line(it.label, it.values.firstOrNull() ?: "") }

        if (report.topMedicines.isNotEmpty()) {
            line("")
            line("Товар", "Количество", "Выручка, TJS")
            report.topMedicines.forEach { row ->
                line(
                    row.label,
                    row.values.getOrElse(0) { "" },
                    row.values.getOrElse(1) { "" },
                )
            }
        }
        return sb.toString()
    }

    /**
     * XML Spreadsheet 2003. Excel открывает как обычную книгу.
     * Все ячейки — текст, чтобы длинные названия препаратов не
     * превращались в даты и не обрезались.
     */
    fun buildExcelXml(report: Report): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n")
        sb.append("<?mso-application progid=\"Excel.Sheet\"?>\r\n")
        sb.append("<Workbook xmlns=\"urn:schemas-microsoft-com:office:spreadsheet\"\r\n")
        sb.append(" xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\">\r\n")
        sb.append(" <Styles>\r\n")
        sb.append("  <Style ss:ID=\"title\"><Font ss:Bold=\"1\" ss:Size=\"14\"/></Style>\r\n")
        sb.append("  <Style ss:ID=\"head\"><Font ss:Bold=\"1\"/>")
        sb.append("<Interior ss:Color=\"#DDEBF7\" ss:Pattern=\"Solid\"/></Style>\r\n")
        sb.append("  <Style ss:ID=\"num\"><NumberFormat ss:Format=\"#,##0.00\"/></Style>\r\n")
        sb.append(" </Styles>\r\n")

        // --- лист 1: сводка
        sb.append(" <Worksheet ss:Name=\"Сводка\">\r\n  <Table>\r\n")
        sb.append("   <Column ss:Width=\"240\"/><Column ss:Width=\"140\"/>\r\n")
        sb.append("   <Row><Cell ss:StyleID=\"title\"><Data ss:Type=\"String\">")
        sb.append(escapeXml(report.title)).append("</Data></Cell></Row>\r\n")
        sb.append("   <Row><Cell><Data ss:Type=\"String\">Период</Data></Cell>")
        sb.append("<Cell><Data ss:Type=\"String\">").append(escapeXml(report.periodLabel))
        sb.append("</Data></Cell></Row>\r\n")
        sb.append("   <Row><Cell><Data ss:Type=\"String\">Аптека</Data></Cell>")
        sb.append("<Cell><Data ss:Type=\"String\">").append(escapeXml(report.branchLabel))
        sb.append("</Data></Cell></Row>\r\n")
        sb.append("   <Row><Cell><Data ss:Type=\"String\">Сформирован</Data></Cell>")
        sb.append("<Cell><Data ss:Type=\"String\">").append(formatDate(report.generatedAt))
        sb.append("</Data></Cell></Row>\r\n")
        sb.append("   <Row></Row>\r\n")
        sb.append("   <Row><Cell ss:StyleID=\"head\"><Data ss:Type=\"String\">Показатель</Data></Cell>")
        sb.append("<Cell ss:StyleID=\"head\"><Data ss:Type=\"String\">Значение</Data></Cell></Row>\r\n")
        report.summary.forEach { row ->
            sb.append("   <Row><Cell><Data ss:Type=\"String\">").append(escapeXml(row.label))
            sb.append("</Data></Cell><Cell><Data ss:Type=\"String\">")
            sb.append(escapeXml(row.values.firstOrNull() ?: ""))
            sb.append("</Data></Cell></Row>\r\n")
        }
        sb.append("  </Table>\r\n </Worksheet>\r\n")

        // --- лист 2: товары
        if (report.topMedicines.isNotEmpty()) {
            sb.append(" <Worksheet ss:Name=\"Товары\">\r\n  <Table>\r\n")
            sb.append("   <Column ss:Width=\"300\"/><Column ss:Width=\"110\"/><Column ss:Width=\"140\"/>\r\n")
            sb.append("   <Row><Cell ss:StyleID=\"head\"><Data ss:Type=\"String\">Товар</Data></Cell>")
            sb.append("<Cell ss:StyleID=\"head\"><Data ss:Type=\"String\">Количество</Data></Cell>")
            sb.append("<Cell ss:StyleID=\"head\"><Data ss:Type=\"String\">Выручка, TJS</Data></Cell></Row>\r\n")
            report.topMedicines.forEach { row ->
                sb.append("   <Row><Cell><Data ss:Type=\"String\">").append(escapeXml(row.label))
                sb.append("</Data></Cell><Cell><Data ss:Type=\"String\">")
                sb.append(escapeXml(row.values.getOrElse(0) { "" }))
                sb.append("</Data></Cell><Cell ss:StyleID=\"num\"><Data ss:Type=\"Number\">")
                sb.append(row.values.getOrElse(1) { "0" })
                sb.append("</Data></Cell></Row>\r\n")
            }
            sb.append("  </Table>\r\n </Worksheet>\r\n")
        }

        sb.append("</Workbook>\r\n")
        return sb.toString()
    }

    /** Сводка «показатель → значение» из того, что уже посчитал экран. */
    fun summaryRows(
        checksCount: Int,
        revenueMinor: Long,
        cashMinor: Long,
        cardMinor: Long,
        qrMinor: Long,
        costMinor: Long,
        profitMinor: Long,
        marginPercent: Int,
        avgCheckMinor: Long,
        stockPurchaseMinor: Long,
        stockRetailMinor: Long,
        deficitCount: Int,
    ): List<Row> = listOf(
        Row("Количество чеков", listOf(checksCount.toString())),
        Row("Валовая выручка, TJS", listOf(Money.format(revenueMinor))),
        Row("  • наличные", listOf(Money.format(cashMinor))),
        Row("  • банковские карты", listOf(Money.format(cardMinor))),
        Row("  • QR-оплата", listOf(Money.format(qrMinor))),
        Row("Себестоимость, TJS", listOf(Money.format(costMinor))),
        Row("Валовая прибыль, TJS", listOf(Money.format(profitMinor))),
        Row("Маржа, %", listOf(marginPercent.toString())),
        Row("Средний чек, TJS", listOf(Money.format(avgCheckMinor))),
        Row("Остаток по закупке, TJS", listOf(Money.format(stockPurchaseMinor))),
        Row("Остаток по рознице, TJS", listOf(Money.format(stockRetailMinor))),
        Row("Позиций в дефиците", listOf(deficitCount.toString())),
    )

    private fun formatDate(millis: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(millis))

    /**
     * Экранирование для CSV.
     *
     * Дополнительно защищаемся от «CSV-инъекции»: если название начинается
     * с = + - @, Excel воспримет его как формулу. Префикс табуляции
     * заставляет Excel показать текст как текст.
     */
    private fun escapeCsv(value: String): String {
        var v = value ?: ""
        // Защита от CSV-инъекции: Excel выполнит «=1+1» как формулу.
        // Но обычное отрицательное число («-5.00») — это данные, а не формула,
        // поэтому числа пропускаем как есть.
        if (v.isNotEmpty() && v[0] in listOf('=', '+', '-', '@') && !v.isPlainNumber()) {
            v = "\t$v"
        }
        return if (v.contains(';') || v.contains('"') || v.contains('\n') || v.contains('\r')) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else {
            v
        }
    }

    /** «-5.00», «-12», «-0.5» — число, а не формула. */
    private fun String.isPlainNumber(): Boolean =
        matches(Regex("^-?\\d+(\\.\\d+)?$"))

    private fun escapeXml(value: String): String {
        val v = value ?: ""
        val clean = v.filter { it == '\n' || it == '\r' || it == '\t' || it >= ' ' }
        return clean
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
