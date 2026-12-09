package app.lunatv.player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.floor

internal fun localQrMatrix(value: String) =
    QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 1, 1,
        mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))

/** A passive QR code, generated locally once per value. No focus or network.
 * Standard black/white contrast and quiet zone are required for phone cameras. */
@Composable
internal fun TvQrCode(value: String, description: String, modifier: Modifier = Modifier) {
    val matrix = remember(value) {
        runCatching { localQrMatrix(value) }.getOrNull()
    } ?: return
    Canvas(modifier.semantics { contentDescription = description }) {
        drawRect(Color.White)
        val module = floor(minOf(size.width / matrix.width, size.height / matrix.height))
        if (module < 1f) return@Canvas
        val x0 = floor((size.width - module * matrix.width) / 2)
        val y0 = floor((size.height - module * matrix.height) / 2)
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y)) drawRect(Color.Black, Offset(x0 + x * module, y0 + y * module),
                Size(module, module))
        }
    }
}
