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
        summary = ReportExport.summaryRows(
            checksCount = 187,
            revenueMinor = 1_245_075,
            cashMinor = 800_000,
            cardMinor = 445_075,
            qrMinor = 0,
            costMinor = 933_025,
            profitMinor = 312_050,
            marginPercent = 25,
            avgCheckMinor = 6_658,
            stockPurchaseMinor = 5_000_000,
            stockRetailMinor = 7_000_000,
            deficitCount = 3,
        ),
        topMedicines = listOf(
            ReportExport.Row("Парасетамол 500 мг №20", listOf("42", "630.00")),
            ReportExport.Row("Аспирин \"Кардио\" 100 мг", listOf("31", "465.50")),
        ),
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
