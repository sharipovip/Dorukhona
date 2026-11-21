package com.darmon.app.core.qr

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.oned.Code128Writer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Сохтани QR-код дар дохили барнома — бе интернет ва бе хидмати беруна.
 *
 * Барои чӣ ZXing: он аллакай дар лоиҳа ҳаст (`libs.zxing.core`), офлайн кор
 * мекунад ва барои QR-и матнӣ кофист. Сканери ML Kit барои хондани кодҳо
 * истифода мешавад, навиштани код бошад — кори ZXing.
 */
object QrCodes {

    /**
     * @param text    матни QR (пайванд ё рамзи мерчант аз бонк)
     * @param sizePx  андозаи тасвир дар пиксел
     * @return Bitmap ё null, агар матн холӣ бошад
     */
    fun bitmap(text: String, sizePx: Int = 720): Bitmap? {
        if (text.isBlank()) return null
        return runCatching {
            val hints: Map<EncodeHintType, Any> = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }.getOrNull()
    }

    /**
     * Штрих-коди хаттӣ (Code 128) аз рақами корт.
     *
     * Барои чӣ: мизоҷ рақами кортро бо барномаи бонкии худ месконад ва
     * маблағро бе хатои дастӣ мефиристад. Code 128 рақамҳоро зич менависад
     * ва ҳамаи сканерҳои телефонӣ онро мехонанд.
     *
     * @param text   матн (рақами корт, бе фосила)
     * @param widthPx бараш; баландӣ аз рӯи нисбат ҳисоб мешавад
     */
    fun barcode(text: String, widthPx: Int = 900, heightPx: Int = 260): Bitmap? {
        val clean = text.filter { it.isDigit() || it.isLetter() }
        if (clean.isBlank()) return null
        return runCatching {
            val hints: Map<EncodeHintType, Any> = mapOf(
                EncodeHintType.MARGIN to 8,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = Code128Writer().encode(clean, BarcodeFormat.CODE_128, widthPx, heightPx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }.getOrNull()
    }
}
