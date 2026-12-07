// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** What the baghead's face says. Pick it for the state, and say the state in text next to it. */
enum class BagheadExpression {
    /** Two round eyes: the default, for empty lists and brand moments. */
    Neutral,

    /** Eyes as arcs: something worked ("you're all set"). */
    Happy,

    /** Closed eyes and "zZ": offline, not connected. */
    Sleeping,

    /** Crossed eyes: something went wrong. */
    Dizzy,

    /** Wide eyes and "!": needs attention, an unexpected result. */
    Surprised,

    /** One eye narrowed and "?": nothing found, an unknown contact. */
    Thinking,
}

/**
 * The paper-bag mascot drawn in code: the tilted bag with its torn edge and
 * darker side fold, two eyes and the glitch streaks. It is vector art, so
 * it stays sharp from 24 dp to full-screen sizes, and its streaks and
 * colour fringe take the theme's primary and secondary colour, so it
 * follows the accent the user chose and both the light and the dark theme.
 *
 * Use it for the large art of a state (empty, offline, error, success,
 * nothing found). For the small, fixed-colour sticker and logo pieces cut
 * from the owner's artwork use [Mascot].
 *
 * It is decoration by default: the state must be said in the text next to
 * it. Pass [contentDescription] only where it stands alone.
 *
 * @param streaks false leaves the glitch streaks out (calm surfaces, tiny sizes in lists).
 */
@Composable
fun Baghead(
    expression: BagheadExpression,
    modifier: Modifier = Modifier,
    size: Dp = 160.dp,
    contentDescription: String? = null,
    streaks: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val primary = scheme.primary
    val secondary = scheme.secondary
    val mark = scheme.onSurface
    val semantics = if (contentDescription == null) {
        Modifier
    } else {
        Modifier.semantics {
            this.contentDescription = contentDescription
            role = Role.Image
        }
    }
    // Below this the creases and the gusset line turn into noise, and the contour needs more weight.
    val detailed = size >= 72.dp
    Canvas(modifier.size(size).then(semantics)) {
        val side = this.size.minDimension
        translate((this.size.width - side) / 2, (this.size.height - side) / 2) {
            scale(side / VIEW, pivot = Offset.Zero) {
                drawBaghead(expression, primary, secondary, mark, detailed, streaks)
            }
        }
    }
}

// Everything below is in a 100 x 100 box, measured on the owner's symbol (branding/MASCOTS.md).
private const val VIEW = 100f

private val paper = Color(0xFFD99A5B)
private val paperLight = Color(0xFFEEB47C)
private val paperEdge = Color(0xFFFFDFB8)
private val fold = Color(0xFF9A623F)
private val paperShadow = Color(0xFF6F452D)
private val ink = Color(0xFF17110E)

private fun pts(vararg xy: Float): List<Offset> = xy.toList().chunked(2) { (x, y) -> Offset(x, y) }

private val topEdge =
    pts(13.8f, 38.4f, 21.5f, 36.2f, 22.3f, 33.6f, 39.6f, 28.4f, 40.6f, 29.8f, 52.4f, 26.2f, 53f, 23.6f)
private val tornEdge = pts(
    77.7f, 72.2f, 70.4f, 78.4f, 65f, 74.6f, 59.6f, 80.6f, 53.6f, 76.6f,
    47f, 82.6f, 42f, 78f, 36f, 84.2f, 31f, 79.6f, 24.4f, 84.6f,
)
private val leftEdge = pts(20.8f, 75.6f, 21.6f, 74f, 18.4f, 63.6f, 19.4f, 62f, 16.4f, 49.6f, 17.4f, 48f)
private val sideFold = pts(76f, 16.4f, 84.5f, 29.9f, 92.1f, 74.4f, 77.7f, 72.2f)
private val front = topEdge + Offset(73.9f, 17.4f) + tornEdge + leftEdge
private val silhouette = topEdge + sideFold.take(3) + tornEdge + leftEdge

private val eyes = listOf(Offset(33.3f, 60.4f), Offset(57.4f, 55.3f))
private const val EYE = 6.3f

// The eyes sit on a line that rises to the right like the bag itself.
private val tilt = atan2(eyes[1].y - eyes[0].y, eyes[1].x - eyes[0].x)

/** A point given in the tilted frame of an eye. */
private fun Offset.tilted(x: Float, y: Float) = Offset(
    this.x + x * cos(tilt) - y * sin(tilt),
    this.y + x * sin(tilt) + y * cos(tilt),
)

private fun path(points: List<Offset>, closed: Boolean = true) = Path().apply {
    moveTo(points[0].x, points[0].y)
    points.drop(1).forEach { lineTo(it.x, it.y) }
    if (closed) close()
}

/** Half an ellipse around [center], opening downwards ([up], a smile-shaped eye) or upwards (a closed eye). */
private fun halfEllipse(center: Offset, rx: Float, ry: Float, up: Boolean): List<Offset> = (0..ARC_STEPS).map {
    val angle = PI.toFloat() * it / ARC_STEPS
    val y = if (up) -ry * sin(angle) + ry * 0.45f else ry * sin(angle) - ry * 0.45f
    center.tilted(-rx * cos(angle), y)
}

private const val ARC_STEPS = 16

private fun DrawScope.fill(points: List<Offset>, color: Color, dx: Float = 0f, dy: Float = 0f) =
    translate(dx, dy) { drawPath(path(points), color) }

private fun DrawScope.line(points: List<Offset>, color: Color, width: Float, closed: Boolean = false) =
    drawPath(path(points, closed), color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))

/** A glitch streak: a flat bar with slanted ends. */
private fun DrawScope.streak(x: Float, y: Float, width: Float, height: Float, color: Color) =
    fill(pts(x + 0.8f, y, x + width, y, x + width - 0.8f, y + height, x, y + height), color)

private fun DrawScope.drawBaghead(
    expression: BagheadExpression,
    primary: Color,
    secondary: Color,
    mark: Color,
    detailed: Boolean,
    streaks: Boolean,
) {
    val contour = if (detailed) 6f else 7.2f

    if (streaks) {
        streak(2f, 45.6f, 13f, 2.6f, secondary)
        streak(6.5f, 66f, 11f, 2.4f, secondary)
    }
    // The colour fringe of the board: the bag's shape once more in each accent, pushed sideways.
    translate(-1.3f, 0.4f) {
        drawPath(path(silhouette), secondary)
        line(silhouette, secondary, contour, closed = true)
    }
    translate(1.3f, -0.4f) {
        drawPath(path(silhouette), primary)
        line(silhouette, primary, contour, closed = true)
    }
    line(silhouette, ink, contour, closed = true)
    fill(silhouette, ink)

    fill(sideFold, fold)
    fill(pts(77.7f, 72.2f, 92.1f, 74.4f, 86.6f, 56f), paperShadow)
    fill(pts(76f, 16.4f, 84.5f, 29.9f, 79.2f, 31.5f), paperShadow)
    if (detailed) line(pts(86.6f, 56f, 84f, 64.5f, 79.8f, 71f), ink, 0.9f)

    fill(front, paperLight)
    if (detailed) {
        // Creases: facets in the darker paper tone.
        fill(pts(77.7f, 72.2f, 70.4f, 78.4f, 65f, 74.6f, 59.6f, 80.6f, 66f, 66f, 76.4f, 58f), paper)
        fill(pts(13.8f, 38.4f, 17.4f, 48f, 16.4f, 49.6f, 19.4f, 62f, 27f, 44f), paper)
        fill(pts(24.4f, 84.6f, 31f, 79.6f, 36f, 84.2f, 30f, 70f, 21.6f, 74f, 20.8f, 75.6f), paper)
        fill(pts(53f, 23.6f, 73.9f, 17.4f, 74.9f, 30f, 62f, 27.5f), paper)
    }
    line(pts(15.8f, 39.6f, 22.6f, 37.6f, 40.2f, 31.6f, 53f, 27.6f, 72.6f, 20f), paperEdge, 1.1f)
    line(pts(73.9f, 17.4f, 77.7f, 72.2f), ink, 1.8f)

    eyes.forEachIndexed { index, eye ->
        when (expression) {
            BagheadExpression.Neutral -> drawCircle(ink, EYE, eye)

            BagheadExpression.Surprised -> {
                drawCircle(ink, EYE * 1.12f, eye)
                drawCircle(Color.White, 1.7f, eye.tilted(-2.2f, -2.6f))
            }

            BagheadExpression.Happy -> line(halfEllipse(eye, EYE * 0.95f, EYE * 0.95f, up = true), ink, 2.9f)

            BagheadExpression.Sleeping -> line(halfEllipse(eye, EYE * 0.95f, EYE * 0.55f, up = false), ink, 2.7f)

            BagheadExpression.Dizzy -> {
                val arm = EYE * 0.82f
                line(listOf(eye.tilted(-arm, -arm), eye.tilted(arm, arm)), ink, 2.9f)
                line(listOf(eye.tilted(-arm, arm), eye.tilted(arm, -arm)), ink, 2.9f)
            }

            BagheadExpression.Thinking -> if (index == 0) {
                line(listOf(eye.tilted(-EYE, 0.4f), eye.tilted(EYE, -0.8f)), ink, 2.8f)
            } else {
                drawCircle(ink, EYE, eye)
            }
        }
    }

    if (streaks) {
        streak(66f, 33f, 30f, 3.2f, primary)
        streak(82.5f, 45.6f, 15.5f, 2.8f, primary)
    }

    when (expression) {
        BagheadExpression.Sleeping -> {
            line(pts(62.6f, 7.6f, 68.4f, 6.7f, 63.4f, 12.9f, 69.2f, 12f), mark, 2f)
            line(pts(82f, 3.8f, 91f, 2.4f, 83.2f, 12.6f, 92.2f, 11.2f), mark, 2.6f)
        }

        BagheadExpression.Surprised -> {
            fill(pts(88.2f, 2.5f, 93.4f, 2f, 92.2f, 15f, 89.6f, 15.2f), mark)
            drawCircle(mark, 1.9f, Offset(91f, 19.4f))
        }

        BagheadExpression.Thinking -> {
            val hook = Path().apply {
                moveTo(84.6f, 7f)
                quadraticTo(84.8f, 1.6f, 90.2f, 1.8f)
                quadraticTo(95.6f, 2.2f, 95.2f, 7f)
                quadraticTo(94.8f, 10.6f, 90.6f, 11.6f)
                lineTo(90.4f, 14.6f)
            }
            drawPath(hook, mark, style = Stroke(2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(mark, 1.8f, Offset(90.5f, 19.6f))
        }

        else -> Unit
    }
}
