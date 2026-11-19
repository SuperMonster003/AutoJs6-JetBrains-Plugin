package io.github.supermonster003.autojs6.jetbrains.connection.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.image.BufferedImage

/** QR code images with ZXing core (T14): black modules on white, error correction L and a two-module margin like the extension. */
object QrImages {

    fun render(text: String, size: Int): BufferedImage {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                image.setRGB(x, y, if (matrix.get(x, y)) BLACK else WHITE)
            }
        }
        return image
    }

    /** Modules per side of the code for [text] (tests: the payload stays small enough to scan from a screen). */
    fun modules(text: String): Int {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 0)
        return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints).width
    }

    private const val BLACK = 0x000000
    private const val WHITE = 0xFFFFFF
}
