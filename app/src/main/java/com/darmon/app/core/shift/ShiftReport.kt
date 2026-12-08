package com.darmon.app.core.shift

/**
 * Z-отчёт смены.
 *
 * Зачем: при закрытии смены кассир и бухгалтерия должны видеть одну и ту же
 * картину — сколько пробито наличными, картой, QR, сколько вернули и сколько
 * должно быть в ящике. Без этого «смена закрыта» — просто запись в таблице.
 *
 * Где считается: локально, из чеков этой смены. Касса обязана работать без
 * интернета, поэтому отчёт не может зависеть от сервера. Формулы — только
 * сложение и вычитание уже сохранённых сумм; ничего не досчитывается «на глаз».
 *
 * Границы ответственности:
 *  - отчёт ничего не меняет в базе (чистая функция);
 *  - отчёт не отменяет продажи и не проводит инкассацию;
 *  - расхождение показывается как есть — трактует его человек.
 */
object ShiftReport {

    /** Строка отчёта по одному способу оплаты. */
    data class MethodTotal(
        val method: String,
        val count: Int,
        val totalMinor: Long,
    )

    /**
     * Итог смены.
     *
     * @param receiptsCount  сколько чеков пробито (без возвратов)
     * @param grossMinor     выручка по чекам минус возвраты
     * @param byMethod       разбивка по способам оплаты (включая возвраты вычтенными)
     * @param returnsCount   сколько возвратов оформлено
     * @param returnsMinor   сумма возвратов
     * @param expectedCashMinor  сколько должно быть в кассе наличными
     * @param actualCashMinor    сколько кассир ввёл фактически
     * @param differenceMinor    фактическая касса минус ожидаемая
     */
    data class Report(
        val receiptsCount: Int,
        val grossMinor: Long,
        val byMethod: List<MethodTotal>,
        val returnsCount: Int,
        val returnsMinor: Long,
        val expectedCashMinor: Long,
        val actualCashMinor: Long,
        val differenceMinor: Long,
    ) {
        /** Смена сошлась — расхождение ровно ноль. */
        val isBalanced: Boolean get() = differenceMinor == 0L

        /** Недостача (в кассе меньше, чем должно быть). */
        val isShortage: Boolean get() = differenceMinor < 0L

        /** Излишек (в кассе больше, чем должно быть). */
        val isSurplus: Boolean get() = differenceMinor > 0L
    }

    /** Один чек в минимальном виде — чтобы функция не зависела от Room-сущностей. */
    data class SaleLine(val totalMinor: Long, val paymentMethod: String)

    /** Один возврат в минимальном виде. */
    data class ReturnLine(val totalMinor: Long, val paymentMethod: String)

    private const val CASH = "cash"

    /**
     * Собирает отчёт.
     *
     * Правила:
     *  1. Способы оплаты группируются по коду: cash / card / qr / всё остальное в «other».
     *  2. Возвраты вычитаются из общей суммы и из кассы, если возврат наличными.
     *  3. Ожидаемая касса = наличные − возвраты наличными. Безналичные в ящик не попадают.
     *  4. Расхождение = фактическая касса − ожидаемая.
     *
     * @param openingCashMinor остаток в кассе на момент открытия смены (обычно 0)
     */
    fun build(
        sales: List<SaleLine>,
        returns: List<ReturnLine>,
        actualCashMinor: Long,
        openingCashMinor: Long = 0,
    ): Report {
        val saleCash = sales.filter { it.paymentMethod.equals(CASH, true) }.sumOf { it.totalMinor }
        val saleCard = sales.filter { it.paymentMethod.equals("card", true) }.sumOf { it.totalMinor }
        val saleQr = sales.filter { it.paymentMethod.equals("qr", true) }.sumOf { it.totalMinor }
        val saleOther = sales
            .filterNot { it.paymentMethod.equals(CASH, true) || it.paymentMethod.equals("card", true) || it.paymentMethod.equals("qr", true) }
            .sumOf { it.totalMinor }

        val returnCash = returns.filter { it.paymentMethod.equals(CASH, true) }.sumOf { it.totalMinor }
        val returnCard = returns.filter { it.paymentMethod.equals("card", true) }.sumOf { it.totalMinor }
        val returnQr = returns.filter { it.paymentMethod.equals("qr", true) }.sumOf { it.totalMinor }
        val returnOther = returns
            .filterNot { it.paymentMethod.equals(CASH, true) || it.paymentMethod.equals("card", true) || it.paymentMethod.equals("qr", true) }
            .sumOf { it.totalMinor }

        val byMethod = listOf(
            MethodTotal(CASH, sales.count { it.paymentMethod.equals(CASH, true) }, saleCash - returnCash),
            MethodTotal("card", sales.count { it.paymentMethod.equals("card", true) }, saleCard - returnCard),
            MethodTotal("qr", sales.count { it.paymentMethod.equals("qr", true) }, saleQr - returnQr),
            MethodTotal("other", sales.count { !it.paymentMethod.equals(CASH, true) && !it.paymentMethod.equals("card", true) && !it.paymentMethod.equals("qr", true) }, saleOther - returnOther),
        ).filter { it.count > 0 || it.totalMinor != 0L }

        val gross = sales.sumOf { it.totalMinor } - returns.sumOf { it.totalMinor }
        val expectedCash = openingCashMinor + saleCash - returnCash

        return Report(
            receiptsCount = sales.size,
            grossMinor = gross,
            byMethod = byMethod,
            returnsCount = returns.size,
            returnsMinor = returns.sumOf { it.totalMinor },
            expectedCashMinor = expectedCash,
            actualCashMinor = actualCashMinor,
            differenceMinor = actualCashMinor - expectedCash,
        )
    }

    /**
     * Текст отчёта для печати/отправки — обычный текст, без вёрстки.
     * Такой текст можно отправить в WhatsApp, сохранить в файл или напечатать
     * даже без Bluetooth-принтера.
     */
    fun asPlainText(
        report: Report,
        pharmacyName: String,
        cashierName: String,
        openedAtLabel: String,
        closedAtLabel: String,
        money: (Long) -> String,
        labelCash: String,
        labelCard: String,
        labelQr: String,
        labelOther: String,
        labelTotal: String,
        labelReturns: String,
        labelExpected: String,
        labelActual: String,
        labelDifference: String,
    ): String = buildString {
        appendLine(pharmacyName.trim().ifEmpty { "Дорухона" })
        appendLine("Кассир: $cashierName")
        appendLine("$openedAtLabel — $closedAtLabel")
        appendLine("--------------------------------")
        appendLine("$labelCash: ${money(report.cashTotalMinor())}")
        appendLine("$labelCard: ${money(report.methodTotal("card"))}")
        appendLine("$labelQr: ${money(report.methodTotal("qr"))}")
        if (report.methodTotal("other") != 0L) {
            appendLine("$labelOther: ${money(report.methodTotal("other"))}")
        }
        appendLine("$labelReturns: ${report.returnsCount} · ${money(report.returnsMinor)}")
        appendLine("--------------------------------")
        appendLine("$labelTotal: ${money(report.grossMinor)}")
        appendLine("$labelExpected: ${money(report.expectedCashMinor)}")
        appendLine("$labelActual: ${money(report.actualCashMinor)}")
        appendLine("$labelDifference: ${money(report.differenceMinor)}")
    }

    /** Сумма по способу оплаты, 0 если способа не было. */
    fun Report.methodTotal(method: String): Long =
        byMethod.firstOrNull { it.method == method }?.totalMinor ?: 0L

    /** Наличные за вычетом наличных возвратов — «касса за смену». */
    fun Report.cashTotalMinor(): Long = methodTotal(CASH)
}
