package com.jtexpress.bevest.ui.common

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** A black-on-white QR code bitmap for [content], [px] pixels square. */
fun qrBitmap(content: String, px: Int = 512): Bitmap {
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        px,
        px,
        mapOf(EncodeHintType.MARGIN to 1),
    )
    val pixels = IntArray(px * px) { i ->
        if (matrix[i % px, i / px]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, px, px, Bitmap.Config.ARGB_8888)
}

/** Shows [content] as a scannable QR code, e.g. a vest ID label. */
@Composable
fun QrCode(content: String, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 240.dp) {
    val image = remember(content) { qrBitmap(content).asImageBitmap() }
    Image(
        bitmap = image,
        contentDescription = contentDescription,
        filterQuality = FilterQuality.None,
        modifier = modifier.size(size),
    )
}
