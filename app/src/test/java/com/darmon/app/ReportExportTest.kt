package com.darmon.app

import com.darmon.app.core.ReportExport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверки выгрузки отчёта в файл.
 *
 * Ломается это не громко: файл открывается, но вместо кириллицы
 * «ÐŸÐ°Ñ€Ð°Ñ†ÐµÑ‚Ð°Ð¼Ð¾Ð»» или все числа слева как текст и не суммируются.
 * Так что проверяем именно формат.
 */
class ReportExportTest {

    private fun sample() = ReportExport.Report(
        title = "ОТЧЁТ ДЛЯ НАЛОГОВОЙ И БУХГАЛТЕРИИ · ДОРУХОНА",
        periodLabel = "DAYS_7",
        branchLabel = "Вся сеть (2 фил.)",
        generatedAt = 1_700_000_000_000,
        summary = listOf(
            ReportExport.Row("Количество чеков", listOf("187")),
            ReportExport.Row("Валовая выручка, сом.", listOf("12 450,75")),
            ReportExport.Row("  • Наличные", listOf("8 000,00")),
            ReportExport.Row("  • Банковские карты", listOf("4 450,75")),
            ReportExport.Row("  • QR-оплата", listOf("0,00")),
            ReportExport.Row("Себестоимость, сом.", listOf("9 330,25")),
            ReportExport.Row("Валовая прибыль, сом.", listOf("3 120,50")),
            ReportExport.Row("Маржа", listOf("25%")),
            ReportExport.Row("Средний чек, сом.", listOf("66,58")),
            ReportExport.Row("Остаток по закупке", listOf("50 000,00")),
            ReportExport.Row("Остаток по рознице", listOf("70 000,00")),
            ReportExport.Row("Позиций в дефиците", listOf("3")),
        ),
        topMedicines = listOf(
            ReportExport.Row("Парацетамол 500 мг №20", listOf("42", "630.00")),
            ReportExport.Row("Аспирин \"Кардио\" 100 мг", listOf("31", "465.50")),
        ),
        labelPeriod = "Период",
        labelPharmacy = "Аптека",
        labelCreated = "Сформирован",
        labelMetric = "Показатель",
        labelValue = "Значение",
        labelProduct = "Товар",
        labelQuantity = "Количество",
        labelRevenue = "Выручка, сом.",
        sheetSummary = "Сводка",
        sheetProducts = "Товары",
    )

    @Test
    fun `csv содержит разделитель точка с запятой`() {
        val csv = ReportExport.buildCsv(sample())
        assertTrue("нет заголовка колонок", csv.contains("Показатель;Значение"))
        assertTrue("нет разделителя", csv.contains(";"))
    }

    @Test
    fun `csv экранирует кавычки в названии товара`() {
        val csv = ReportExport.buildCsv(sample())
        // Аспирин "Кардио" — кавычки должны быть удвоены по правилам RFC 4180
        assertTrue(csv.contains("\"\"Кардио\"\""))
    }

    @Test
    fun `csv не ломает отрицательные числа`() {
        val report = sample().copy(
            summary = listOf(ReportExport.Row("Прибыль", listOf("-125.50"))),
        )
        val csv = ReportExport.buildCsv(report)
        assertTrue("минус числа должен остаться на месте", csv.contains("-125.50"))
        assertFalse("отрицательное число не должно получать табуляцию", csv.contains("\t-125.50"))
    }

    @Test
    fun `csv защищает от подстановки формулы`() {
        val report = sample().copy(
            topMedicines = listOf(ReportExport.Row("=1+1", listOf("1", "2.00"))),
        )
        val csv = ReportExport.buildCsv(report)
        assertTrue("формула должна быть нейтрализована табуляцией", csv.contains("\t=1+1"))
    }

    @Test
    fun `excel xml начинается с объявления и содержит два листа`() {
        val xml = ReportExport.buildExcelXml(sample())
        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue("нет ссылки на Excel", xml.contains("mso-application progid=\"Excel.Sheet\""))
        assertTrue("нет листа Сводка", xml.contains("<Worksheet ss:Name=\"Сводка\">"))
        assertTrue("нет листа Товары", xml.contains("<Worksheet ss:Name=\"Товары\">"))
        assertTrue("нет закрытия", xml.trimEnd().endsWith("</Workbook>"))
    }

    @Test
    fun `excel xml экранирует амперсанд и кавычки`() {
        val report = sample().copy(
            topMedicines = listOf(ReportExport.Row("Витамин C & D", listOf("1", "2.00"))),
        )
        val xml = ReportExport.buildExcelXml(report)
        assertTrue(xml.contains("Витамин C &amp; D"))
        assertFalse("сырой амперсанд ломает XML", xml.contains("Витамин C & D"))
    }

    @Test
    fun `числа в excel помечены как Number, а не String`() {
        val xml = ReportExport.buildExcelXml(sample())
        assertTrue(xml.contains("ss:Type=\"Number\">630.00"))
    }

    @Test
    fun `имя файла безопасно и с датой`() {
        val name = ReportExport.baseFileName(sample())
        assertTrue("нужен префикс", name.startsWith("Dorukhona-otchet-"))
        assertFalse("в имени не должно быть пробелов", name.contains(" "))
        assertFalse("в имени не должно быть двоеточий", name.contains(":"))
    }
}
