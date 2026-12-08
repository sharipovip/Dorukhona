package com.darmon.app.core.print

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Рисование QR-кода для печати.
 *
 * Почему zxing: библиотека уже подключена в проект (ею же читаются штрихкоды),
 * значит для QR не нужна новая зависимость — размер APK не растёт.
 *
 * Почему уровень коррекции M: чек печатается на дешёвой ленте, а бумага у
 * кассы пачкается и мнётся. Уровень M выдерживает ~15 % повреждения площади —
 * этого достаточно, чтобы код читался даже с пятном, и при этом код остаётся
 * компактным (крупные модули легче распознать камерой).
 *
 * Поля (margin) в самом QR обязательны: без «тихой зоны» вокруг кода камера
 * не находит угловые маркеры.
 */
object QrPainter {

    /**
     * Растровое изображение QR.
     *
     * @param payload текст внутри кода;
     * @param sizePx  желаемый размер в пикселях (для печати 220–260 достаточно).
     * @return bitmap или null, если текст не помещается в QR (слишком длинный).
     */
    fun bitmap(payload: String, sizePx: Int): Bitmap? = runCatching {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 2,
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }.getOrNull()
}
