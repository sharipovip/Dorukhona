package com.darmon.app.core.print

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.annotation.RequiresApi

/**
 * Печать из Android через системный диалог печати.
 *
 * Зачем: на ПК печать есть, а на телефоне кассир не мог распечатать чек или
 * Z-отчёт — только «поделиться текстом». Теперь чек и отчёт печатаются на
 * любом принтере, который видит телефон (Wi-Fi, Bluetooth, сетевой), а если
 * принтера нет — системный диалог предлагает **«Сохранить как PDF»**.
 *
 * Почему свой PrintDocumentAdapter, а не WebView:
 *  - WebView создаёт второй процесс, грузит страницу и на дешёвых телефонах
 *    открывается 2–4 секунды, а кассир в это время стоит с покупателем;
 *  - здесь мы просто рисуем строки текста на странице A4/ленте — быстро и
 *    предсказуемо, ничего не зависит от шрифтов и интернета.
 *
 * Печать НИЧЕГО не меняет в данных: только выводит уже сохранённый чек.
 */
object AndroidPrinter {

    /** Размер страницы для документа: чек — на ленте, отчёт — A4. */
    enum class Paper { RECEIPT, A4 }

    /**
     * Напечатать текст с QR-кодом в шапке.
     *
     * Зачем отдельная функция: чек должен легко отличить покупатель — он
     * наводит камеру и видит номер, дату и сумму. QR рисуется тем же
     * `PrintDocumentAdapter`, что и текст, поэтому печать остаётся мгновенной.
     *
     * Если QR собрать не удалось (маловероятно), печатается просто текст:
     * бумажный чек важнее картинки.
     */
    fun printWithQr(
        context: Context,
        text: String,
        qrPayload: String,
        jobName: String,
        paper: Paper = Paper.RECEIPT,
        onFailure: (Int) -> Unit = {},
    ): Boolean = runCatching {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (manager == null) {
            onFailure(FAIL_UNAVAILABLE)
            return false
        }
        val adapter = TextPrintAdapter(text, paper, qrPayload = qrPayload)
        manager.print(jobName, adapter, attributes(paper))
        true
    }.getOrElse {
        onFailure(FAIL_ERROR)
        false
    }

    /**
     * Напечатать текст.
     *
     * @param text      готовый текст (чек или отчёт) — тот самый, что уходит в «Поделиться»;
     * @param jobName   имя задания, его видно в очереди печати;
     * @param paper     лента (чек) или A4 (отчёт);
     * @param onFailure вызывается, если системная печать недоступна.
     * @return true, если диалог печати открыт.
     */
    fun print(
        context: Context,
        text: String,
        jobName: String,
        paper: Paper = Paper.A4,
        onFailure: (Int) -> Unit = {},
    ): Boolean = runCatching {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (manager == null) {
            onFailure(FAIL_UNAVAILABLE)
            return false
        }
        val adapter = TextPrintAdapter(text, paper)
        manager.print(jobName, adapter, attributes(paper))
        true
    }.getOrElse {
        onFailure(FAIL_ERROR)
        false
    }

    /** Параметры страницы: лента 80 мм или A4. */
    private fun attributes(paper: Paper): PrintAttributes =
        PrintAttributes.Builder()
            .setMediaSize(
                if (paper == Paper.RECEIPT) {
                    // Ширина ленты 80 мм; высота с запасом — текст рвётся по контенту.
                    PrintAttributes.MediaSize("receipt_80mm", "Чек 80 мм", 3_150, 11_000)
                } else {
                    PrintAttributes.MediaSize.ISO_A4
                },
            )
            .setMinMargins(PrintAttributes.Margins(400, 400, 400, 400))
            .build()

    /** Коды ошибок — экран показывает понятную строку по коду. */
    const val FAIL_UNAVAILABLE = 1
    const val FAIL_ERROR = 2

    /**
     * Адаптер: одна или несколько страниц, текст рисуется построчно.
     *
     * Разметка простая и надёжная: моноширинный шрифт, перенос длинных строк
     * по ширине страницы, разрыв на новую страницу — по высоте.
     */
    @RequiresApi(19)
    private class TextPrintAdapter(
        private val text: String,
        private val paper: Paper,
        /** Если не пусто — на первой странице над текстом рисуется QR-код. */
        private val qrPayload: String? = null,
    ) : PrintDocumentAdapter() {

        private var attributes: PrintAttributes? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?,
        ) {
            attributes = newAttributes
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder("document.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback,
        ) {
            val pdf = PdfDocument()
            try {
                val pageWidthPt = 595   // A4 при 72 dpi
                val pageHeightPt = 842
                val isReceipt = paper == Paper.RECEIPT
                val width = if (isReceipt) 226 else pageWidthPt // 80 мм ≈ 226 pt
                val height = if (isReceipt) 1000 else pageHeightPt

                val paint = Paint().apply {
                    color = Color.BLACK
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    textSize = if (isReceipt) 9f else 11f
                    isAntiAlias = true
                }
                val margin = if (isReceipt) 8f else 40f
                val lineHeight = paint.textSize * 1.45f
                val usable = width - margin * 2

                // Готовим строки с переносом по ширине страницы.
                val lines = mutableListOf<String>()
                text.lineSequence().forEach { raw ->
                    if (raw.isEmpty()) {
                        lines += ""
                        return@forEach
                    }
                    var rest = raw
                    while (rest.isNotEmpty()) {
                        val fit = paint.breakText(rest, true, usable, null)
                        if (fit <= 0) break
                        lines += rest.take(fit)
                        rest = rest.drop(fit)
                    }
                }

                // QR рисуется только на первой странице, над текстом: покупатель
                // видит его сразу, а текст ниже остаётся читаемым.
                val qrBitmap = qrPayload
                    ?.takeIf { it.isNotBlank() }
                    ?.let { payload ->
                        runCatching { QrPainter.bitmap(payload, if (isReceipt) 220 else 260) }.getOrNull()
                    }

                var index = 0
                var pageNumber = 1
                while (index < lines.size) {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
                    val canvas: Canvas = page.canvas
                    var y = margin + paint.textSize
                    if (pageNumber == 1 && qrBitmap != null) {
                        val size = if (isReceipt) 110f else 130f
                        val left = (width - size) / 2f
                        canvas.drawBitmap(
                            qrBitmap,
                            null,
                            android.graphics.RectF(left, margin, left + size, margin + size),
                            null,
                        )
                        y += size + paint.textSize
                    }
                    while (index < lines.size && y < height - margin) {
                        canvas.drawText(lines[index], margin, y, paint)
                        y += lineHeight
                        index++
                    }
                    pdf.finishPage(page)
                    pageNumber++
                }

                // Пустой документ — тоже страница, иначе системная печать выдаст ошибку.
                if (pageNumber == 1) {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
                    page.canvas.drawText("—", margin, margin + paint.textSize, paint)
                    pdf.finishPage(page)
                }

                destination.use { pdf.writeTo(java.io.FileOutputStream(it.fileDescriptor)) }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            } finally {
                pdf.close()
            }
        }
    }
}
