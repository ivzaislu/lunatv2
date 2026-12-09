package app.lunatv.player.ui.components

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test

class TvQrCodeTest {
    @Test fun locallyGeneratedCodeDecodesToExactServerAddress() {
        val url = "http://192.168.10.234:9118"
        val matrix = localQrMatrix(url)
        val scale = 5
        val width = matrix.width * scale
        val height = matrix.height * scale
        val pixels = IntArray(width * height) { index ->
            if (matrix.get((index % width) / scale, (index / width) / scale)) 0xff000000.toInt()
            else 0xffffffff.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))
        val decoded = QRCodeReader().decode(bitmap, mapOf(DecodeHintType.PURE_BARCODE to true))
        assertEquals(url, decoded.text)
        assertFalse(matrix.get(0, 0))
        assertFalse(matrix.get(matrix.width - 1, matrix.height - 1))
    }
}
