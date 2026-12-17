package com.koodoreader.reader.shell

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * QR code generation for the Wi-Fi transfer sheet (D-IMP-05).
 *
 * ## Why a library and not a hand-rolled encoder
 *
 * A QR encoder that is subtly wrong produces a matrix that *decodes* to
 * something else entirely — worse than no code at all, because the user gets
 * a confident-looking symbol. zxing core (com.google.zxing:core, Apache-2.0)
 * is pure Java with zero .so files, so it is AGPL-clean and costs nothing in
 * the APK's native payload.
 *
 * ## Pure-JVM core
 *
 * [buildMatrix] touches no Android APIs: it returns the zxing [BitMatrix],
 * which is what the JVM unit test round-trips through `QRCodeReader` to prove
 * the encoded symbol carries the correct URL. [bitmap] is the thin Android
 * paint step (BitMatrix → Bitmap) and is only exercised on a real device.
 */
object QrCodeEncoder {

    /**
     * Encode [text] as a QR symbol matrix.
     *
     * @param text the content — the transfer-page URL. QR capacity is
     *   thousands of bytes in byte mode; a URL is at most a few dozen.
     * @param size requested square dimension in modules/px. zxing picks the
     *   smallest version that fits the content; the returned matrix is at
     *   least the content's minimum dimension and (per zxing's contract for
     *   QR) exactly [size] when that is large enough.
     */
    fun buildMatrix(text: String, size: Int): BitMatrix {
        require(text.isNotEmpty()) { "text must not be empty" }
        require(size in 21..1024) { "size must be 21..1024, was $size" }
        val hints = HashMap<EncodeHintType, Any>()
        // Middle-tier error correction: tolerant of the phone screen being
        // photographed at an angle by a camera phone or laptop, without paying
        // the higher redundancy cost H would impose.
        hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
        hints[EncodeHintType.MARGIN] = 1
        hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    }

    /**
     * Paint the matrix as an ARGB_8888 bitmap: black modules on white, the
     * highest-contrast pair, so decoders on any camera work at any zoom.
     */
    fun bitmap(text: String, sizePx: Int): Bitmap {
        val matrix = buildMatrix(text, sizePx)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        val foreground = 0xFF00_0000.toInt()
        val background = 0xFF_FF_FF.toInt()
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (matrix.get(x, y)) foreground else background
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }
}
