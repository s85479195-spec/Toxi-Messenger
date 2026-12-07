// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.set
import im.toxi.app.ui.theme.Radius
import io.nayuki.qrcodegen.QrCode
import kotlin.math.floor

/** Light modules a scanner needs around a QR code (ISO/IEC 18004). */
const val QR_QUIET_ZONE = 4

/** [content] as a QR code with the lowest error correction, which keeps the code coarse and easy to scan. */
fun qrCodeOf(content: String): QrCode = QrCode.encodeText(content, QrCode.Ecc.LOW)

/**
 * A QR code of [content], drawn from its modules so it is sharp at any
 * size. It is always black on white, in the light and in the dark theme,
 * and keeps the quiet zone of [QR_QUIET_ZONE] modules around it: that
 * white margin is part of the code, not a tile behind it.
 *
 * [contentDescription] says what the code holds ("QR code of your Tox ID").
 */
@Composable
fun QrCodeImage(content: String, contentDescription: String, modifier: Modifier = Modifier, size: Dp = 240.dp) {
    val qr = remember(content) { qrCodeOf(content) }
    Canvas(
        modifier
            .size(size)
            .clip(RoundedCornerShape(Radius.s))
            .background(Color.White)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Image
            },
    ) {
        // Whole pixels per module: scanners read sharp edges best.
        val module = floor(this.size.minDimension / (qr.size + 2 * QR_QUIET_ZONE)).coerceAtLeast(1f)
        val origin = Offset(
            (this.size.width - module * qr.size) / 2,
            (this.size.height - module * qr.size) / 2,
        )
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                if (qr.getModule(x, y)) {
                    drawRect(Color.Black, origin + Offset(x * module, y * module), Size(module, module))
                }
            }
        }
    }
}

/**
 * The QR code of [content] as a picture for sharing: the code scaled to
 * [sizePx] with a white margin of [paddingPx] on every side.
 */
fun qrCodeBitmap(content: String, sizePx: Int, paddingPx: Int): Bitmap {
    val qr = qrCodeOf(content)
    val modules = createBitmap(qr.size, qr.size, Bitmap.Config.RGB_565)
    for (x in 0 until qr.size) {
        for (y in 0 until qr.size) {
            modules[x, y] = if (qr.getModule(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    val code = modules.scale(sizePx, sizePx, false)
    val padded = createBitmap(sizePx + 2 * paddingPx, sizePx + 2 * paddingPx, Bitmap.Config.RGB_565)
    AndroidCanvas(padded).apply {
        drawColor(AndroidColor.WHITE)
        drawBitmap(code, paddingPx.toFloat(), paddingPx.toFloat(), null)
    }
    return padded
}
