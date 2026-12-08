package com.darmon.desktop.ui

import com.darmon.desktop.AppState
import com.darmon.desktop.model.SaleRow
import com.darmon.desktop.model.StaffRow
import com.darmon.desktop.model.StockRow
import com.darmon.desktop.model.dbl
import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterException
import java.awt.print.PrinterJob
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Печать на ПК (Windows 8/10/11).
 *
 * Используется штатный механизм JDK (`java.awt.print`), поэтому:
 *  - ничего не добавляется к установщику,
 *  - работает на любом принтере, установленном в Windows,
 *  - в диалоге печати есть «Печать в PDF» — это и есть сохранение в PDF.
 *
 * Что печатаем:
 *  1. **Отчёт директора** за период — таблица цифр (то, что видно на экране).
 *  2. **Отчёт по остаткам** — для закупки.
 *  3. **Список сотрудников** — для кадров.
 *
 * Важно: печать НЕ меняет данные и не отправляет их на сервер — только выводит
 * на бумагу/PDF то, что уже загружено в приложение.
 */
object Printing {

    private val dateFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

    /** Итоги, которые попали на бумагу: их передаёт экран, чтобы отчёт совпадал с экраном. */
    data class ReportData(
        val title: String,
        val periodLabel: String,
        val pharmacyLabel: String,
        val metrics: List<Pair<String, String>>,
        val tableHeader: List<String>? = null,
        val tableRows: List<List<String>> = emptyList(),
        val footer: String? = null,
    )

    /** Диалог печати Windows. Возвращает false, если пользователь отменил. */
    fun print(state: AppState, data: ReportData): Boolean {
        val job = PrinterJob.getPrinterJob()
        job.setPrintable(ReportPrintable(state, data))
        job.jobName = data.title
        if (!job.printDialog()) return false
        return try {
            job.print()
            true
        } catch (e: PrinterException) {
            state.showExportFailed(e.message ?: "printer")
            false
        }
    }

    /** Печать чека (повторная): узкая лента, если принтер поддерживает — иначе страница A4. */
    fun printReceipt(state: AppState, sale: SaleRow, pharmacyName: String, staff: StaffRow?) {
        val lines = buildList {
            add(pharmacyName.ifBlank { "Дорухона" })
            add("--------------------------------")
            add("Чек: ${sale.receiptNo ?: "—"}")
            add("Дата: " + formatForPrint(sale.occurredAt))
            if (staff != null) add("Кассир: " + staff.fullName)
            add("--------------------------------")
            add("Сумма: " + money(sale.totalAmount.dbl()))
            add("Оплата: " + paymentTitle(state.lang, sale.paymentMethod))
            add("--------------------------------")
            add(Texts.t(state.lang, "print.thanks"))
        }
        val job = PrinterJob.getPrinterJob()
        job.setPrintable(ReceiptPrintable(lines))
        job.jobName = "Чек ${sale.receiptNo ?: ""}"
        if (!job.printDialog()) return
        runCatching { job.print() }
            .onFailure { state.showExportFailed(it.message ?: "printer") }
    }

    /**
     * Логотип аптеки из ресурсов сборки.
     *
     * Как включить: положить файл `logo.png` в `desktop/src/main/resources/`.
     * Пока файла нет — возвращается 0, и печать выглядит как раньше (без сдвигов).
     * Ошибки чтения картинки не должны ломать печать: всё в runCatching.
     */
    private fun drawLogo(g: Graphics2D, x: Int, y: Int, size: Int): Int = runCatching {
        val stream = Printing::class.java.classLoader.getResourceAsStream("logo.png")
        if (stream == null) {
            0
        } else {
            val image = stream.use { javax.imageio.ImageIO.read(it) }
            if (image == null) {
                0
            } else {
                val width = (image.width.toDouble() * size / image.height).toInt()
                    .coerceAtMost(size * 3)
                g.drawImage(image, x, y, width, size, null)
                size
            }
        }
    }.getOrDefault(0)

    fun formatForPrint(iso: String): String = runCatching {
        OffsetDateTime.parse(iso)
            .atZoneSameInstant(ZoneId.systemDefault())
            .format(dateFormatter)
    }.getOrDefault(iso.take(16).replace('T', ' '))

    // ------------------------------------------------------------ отчёт

    private class ReportPrintable(
        private val state: AppState,
        private val data: ReportData,
    ) : Printable {

        override fun print(graphics: Graphics, format: PageFormat, pageIndex: Int): Int {
            if (pageIndex > 0) return Printable.NO_SUCH_PAGE
            val g = graphics as Graphics2D
            g.setRenderingHint(
                java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
            )

            val left = format.imageableX.toInt()
            var y = format.imageableY.toInt() + 24
            val pageWidth = format.imageableWidth.toInt()

            fun line(text: String, font: Font = Font("SansSerif", Font.PLAIN, 11), color: Color = Color.BLACK) {
                g.font = font
                g.color = color
                g.drawString(text, left, y)
                y += g.fontMetrics.height + 4
            }

            fun rule() {
                g.color = Color(0xCC, 0xCC, 0xCC)
                g.drawLine(left, y - 8, left + pageWidth - 40, y - 8)
                y += 4
                g.color = Color.BLACK
            }

            // Логотип: если файл logo.png положен в ресурсы сборки, он печатается
            // в шапке. Если файла нет — просто название, без пустого места.
            val logoHeight = drawLogo(g, left, y - 14, 40)
            y += logoHeight

            g.color = Color.BLACK
            g.font = Font("SansSerif", Font.BOLD, 16)
            g.drawString("ДОРУХОНА", left + (if (logoHeight > 0) 48 else 0), y)
            y += g.fontMetrics.height + 4
            line(data.title, Font("SansSerif", Font.BOLD, 13))
            line(data.periodLabel, Font("SansSerif", Font.PLAIN, 10), Color(0x55, 0x55, 0x55))
            line(data.pharmacyLabel, Font("SansSerif", Font.PLAIN, 10), Color(0x55, 0x55, 0x55))
            line(
                Texts.t(state.lang, "print.generated") + " " +
                    java.time.LocalDateTime.now().format(dateFormatter),
                Font("SansSerif", Font.PLAIN, 9),
                Color(0x77, 0x77, 0x77),
            )
            rule()

            data.metrics.forEach { (label, value) ->
                g.font = Font("SansSerif", Font.PLAIN, 11)
                g.drawString(label, left, y)
                val valueWidth = g.fontMetrics.stringWidth(value)
                g.drawString(value, left + pageWidth - valueWidth - 44, y)
                y += g.fontMetrics.height + 4
            }

            if (data.tableHeader != null && data.tableRows.isNotEmpty()) {
                rule()
                val columns = data.tableHeader.size
                val colWidth = (pageWidth - 40) / columns
                g.font = Font("SansSerif", Font.BOLD, 10)
                data.tableHeader.forEachIndexed { index, cell ->
                    g.drawString(cell, left + index * colWidth, y)
                }
                y += g.fontMetrics.height + 4
                g.font = Font("SansSerif", Font.PLAIN, 10)
                data.tableRows.take(28).forEach { row ->
                    if (y > format.imageableY.toInt() + format.imageableHeight.toInt() - 40) return@forEach
                    row.forEachIndexed { index, cell ->
                        g.drawString(trimToWidth(cell, colWidth - 8, g.fontMetrics), left + index * colWidth, y)
                    }
                    y += g.fontMetrics.height + 3
                }
            }

            data.footer?.let {
                rule()
                line(it, Font("SansSerif", Font.PLAIN, 9), Color(0x77, 0x77, 0x77))
            }
            return Printable.PAGE_EXISTS
        }

        private fun trimToWidth(text: String, maxWidth: Int, metrics: java.awt.FontMetrics): String {
            if (metrics.stringWidth(text) <= maxWidth) return text
            var result = text
            while (result.length > 1 && metrics.stringWidth(result + "…") > maxWidth) {
                result = result.dropLast(1)
            }
            return result + "…"
        }
    }

    // ------------------------------------------------------------ чек

    private class ReceiptPrintable(private val lines: List<String>) : Printable {
        override fun print(graphics: Graphics, format: PageFormat, pageIndex: Int): Int {
            if (pageIndex > 0) return Printable.NO_SUCH_PAGE
            val g = graphics as Graphics2D
            g.font = Font("Monospaced", Font.PLAIN, 10)
            var y = format.imageableY.toInt() + 14
            val left = format.imageableX.toInt() + 6
            lines.forEach { text ->
                g.drawString(text, left, y)
                y += g.fontMetrics.height + 2
            }
            return Printable.PAGE_EXISTS
        }
    }

    fun money(value: Double): String = moneyEnglish(value)
}

/** Деньги для печати: без неразрывных пробелов, чтобы принтер не удивился. */
internal fun moneyEnglish(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
