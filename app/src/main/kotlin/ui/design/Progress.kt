// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.toxiColors
import kotlin.math.floor

private val BarHeight = 8.dp
private val StripeWidth = 8.dp
private const val STRIPE_MILLIS = 700
private const val RING_SEGMENTS = 12
private const val RING_MILLIS = 1100

/**
 * Progress bar in the brand gradient (cyan to purple in the default
 * variant). With [progress] between 0 and 1 it shows that much; with
 * `null` it shows that something is going on without knowing how far it
 * is: the whole bar in moving stripes, which stand still when animations
 * are off. The stripes, not the movement, tell the two kinds apart.
 *
 * Accessibility services get the value as a progress bar; pass
 * [contentDescription] to say what is progressing ("Sending photo.jpg").
 */
@Composable
fun ToxiProgressBar(progress: Float?, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val colors = MaterialTheme.toxiColors
    val edge = MaterialTheme.colorScheme.outlineVariant
    val shown = progress?.takeUnless(Float::isNaN)?.coerceIn(0f, 1f)
    val phase = if (shown == null) stripePhase() else 0f
    Canvas(
        modifier
            .fillMaxWidth()
            .height(BarHeight)
            .then(if (shown != null) Modifier.progressSemantics(shown) else Modifier.progressSemantics())
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(colors.progressTrack, cornerRadius = radius)
        drawRoundRect(edge, cornerRadius = radius, style = Stroke(1.dp.toPx()))
        val gradient = if (layoutDirection == LayoutDirection.Rtl) colors.gradient.reversed() else colors.gradient
        if (shown == null) {
            val bar = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), radius)) }
            clipPath(bar) {
                drawRect(Brush.horizontalGradient(gradient))
                drawStripes(colors.progressTrack, StripeWidth.toPx(), phase)
            }
        } else if (shown > 0f) {
            // Never narrower than a dot, so that a little progress is still visible.
            val width = (size.width * shown).coerceAtLeast(size.height)
            val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRoundRect(
                Brush.horizontalGradient(gradient, startX = start, endX = start + width),
                topLeft = Offset(start, 0f),
                size = Size(width, size.height),
                cornerRadius = radius,
            )
        }
    }
}

/** Slanted gaps in the track colour over the gradient, shifted by [phase] (0 to 1 is one stripe further). */
private fun DrawScope.drawStripes(color: Color, width: Float, phase: Float) {
    val step = width * 2
    val slant = size.height
    var x = -step - slant + phase * step
    while (x < size.width + slant) {
        val stripe = Path().apply {
            moveTo(x + slant, 0f)
            lineTo(x + slant + width, 0f)
            lineTo(x + width, size.height)
            lineTo(x, size.height)
            close()
        }
        drawPath(stripe, color)
        x += step
    }
}

@Composable
private fun stripePhase(): Float {
    if (LocalReduceMotion.current) return 0f
    val phase by rememberInfiniteTransition(label = "progress").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(STRIPE_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "progress-stripes",
    )
    return phase
}

/**
 * The loading spinner of the concept boards: a ring of twelve segments
 * that fade out behind a bright one moving round. Drawn here, so it takes
 * the colours of the variant and scales to any size. With animations off
 * it stands still.
 *
 * Use it only while something is really being waited for. It is announced
 * as [contentDescription] ("Loading…" by default); pass `null` where text
 * next to it already says what is happening.
 */
@Composable
fun LoadingRing(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = stringResource(R.string.tokens_loading),
    colors: List<Color> = MaterialTheme.toxiColors.gradient,
) {
    val head = if (LocalReduceMotion.current) {
        0
    } else {
        val turn by rememberInfiniteTransition(label = "loading").animateFloat(
            initialValue = 0f,
            targetValue = RING_SEGMENTS.toFloat(),
            animationSpec = infiniteRepeatable(tween(RING_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "loading-head",
        )
        // Whole steps: the bright segment jumps from one to the next, as in the artwork's frames.
        floor(turn).toInt() % RING_SEGMENTS
    }
    val semantics = if (contentDescription != null) {
        Modifier.progressSemantics().semantics { this.contentDescription = contentDescription }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    Canvas(modifier.size(size).then(semantics)) {
        val stroke = this.size.minDimension * 0.13f
        val inset = stroke / 2
        val arc = Size(this.size.width - stroke, this.size.height - stroke)
        val slot = 360f / RING_SEGMENTS
        val sweep = slot * 0.7f
        for (i in 0 until RING_SEGMENTS) {
            // 0 for the head, growing for the segments it has left behind.
            val age = Math.floorMod(head - i, RING_SEGMENTS) / (RING_SEGMENTS - 1).toFloat()
            drawArc(
                color = lerp(colors.first(), colors.last(), age).copy(alpha = 1f - 0.75f * age),
                startAngle = -90f + i * slot - sweep / 2,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arc,
                style = Stroke(stroke, cap = StrokeCap.Butt),
            )
        }
    }
}
