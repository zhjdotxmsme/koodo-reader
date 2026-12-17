package com.koodoreader.reader.shell

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Round-trips the [QrCodeEncoder.buildMatrix] output through zxing's own
 * decoder. The Android `bitmap()` paint step is a pure pixel-copy of this
 * matrix, so proving the BitMatrix decodes back to the exact URL is
 * end-to-end proof of the symbol — no device needed. This catches the failure
 * mode the task card warns about: an encoder that is "close" but scans as
 * *something else*.
 *
 * zxing 3.3.0 has no BitMatrixLuminanceSource, so [BitMatrixSource] adapts
 * the matrix to the [LuminanceSource] contract: white → 0xFF, black → 0x00,
 * the luminance convention the binarizers expect.
 */
class QrCodeEncoderTest {

    private class BitMatrixSource(private val matrix: BitMatrix) :
        LuminanceSource(matrix.width, matrix.height) {

        override fun getRow(y: Int, result: ByteArray?): ByteArray {
            val out = if (result != null && result.size >= width) result else ByteArray(width)
            for (x in 0 until width) {
                out[x] = if (matrix.get(x, y)) 0x00.toByte() else 0xFF.toByte()
            }
            return out
        }

        override fun getMatrix(): ByteArray {
            val out = ByteArray(width * height)
            var i = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[i++] = if (matrix.get(x, y)) 0x00.toByte() else 0xFF.toByte()
                }
            }
            return out
        }
    }

    private fun decode(text: String, size: Int): String {
        val matrix = QrCodeEncoder.buildMatrix(text, size)
        val binarizer = HybridBinarizer(BitMatrixSource(matrix))
        return QRCodeReader().decode(BinaryBitmap(binarizer)).text
    }

    @Test
    fun roundTripDecodesToTheExactTransferUrl() {
        val url = "http://192.168.31.42:8080/"
        assertEquals(url, decode(url, 512))
    }

    @Test
    fun roundTripDecodesShortAndLongUrls() {
        assertEquals(
            "http://10.0.251.57:54321/",
            decode("http://10.0.251.57:54321/", 256),
        )
        // A plausible longer LAN address.
        assertEquals(
            "http://192.168.1.254:9999/upload?book=1234",
            decode("http://192.168.1.254:9999/upload?book=1234", 640),
        )
    }

    @Test
    fun rejectsEmptyAndBadSizes() {
        try {
            QrCodeEncoder.buildMatrix("", 128)
            throw AssertionError("expected require(text.isNotEmpty) to throw")
        } catch (expected: IllegalArgumentException) {
        }
        try {
            QrCodeEncoder.buildMatrix("http://x/", 10)
            throw AssertionError("expected size range require to throw")
        } catch (expected: IllegalArgumentException) {
        }
    }
}
