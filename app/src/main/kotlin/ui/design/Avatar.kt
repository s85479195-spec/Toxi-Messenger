// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import im.toxi.app.R
import im.toxi.app.ui.theme.toxiColors

/**
 * Whether a contact can be reached, in Tox's terms: online and available,
 * away, busy, or not connected. Each state has its own shape and colour
 * (see [PresenceBadge]) and a name (see [presenceLabel]).
 */
enum class Presence { Available, Away, Busy, Offline }

/** The name of a presence state, as the status picker calls it. */
@Composable
fun presenceLabel(presence: Presence): String = stringResource(
    when (presence) {
        Presence.Available -> R.string.status_available
        Presence.Away -> R.string.status_away
        Presence.Busy -> R.string.status_busy
        Presence.Offline -> R.string.toxi_offline
    },
)

/** Up to two initials: the first letters of the first two words. */
fun initialsOf(name: String): String = name.trim()
    .split(Regex("\\s+"))
    .filter { it.isNotEmpty() }
    .take(2)
    .joinToString("") { it.codePointAt(0).let(Character::toChars).concatToString().uppercase() }
    .ifEmpty { "?" }

/** Background colours for initials; each one keeps white text at 5:1 or more. */
internal val avatarColors = listOf(
    Color(0xFFC62828),
    Color(0xFFAD1457),
    Color(0xFF8E24AA),
    Color(0xFF5E35B1),
    Color(0xFF1565C0),
    Color(0xFF00796B),
    Color(0xFF2E7D32),
    Color(0xFFB23C00),
)

/** A stable colour per contact key, so a contact keeps its colour across renames. */
fun avatarColorFor(key: String): Color = avatarColors[Math.floorMod(key.hashCode(), avatarColors.size)]

/**
 * Round avatar: the picture if there is one, else initials on a colour
 * derived from the contact's key.
 *
 * [presence] adds a [PresenceBadge] at the bottom corner; the avatar is
 * cut out around it, so it works on any background. The avatar is
 * announced as the name and the presence ([presenceLabel] replaces the
 * standard name of the state).
 *
 * [ring] draws the brand gradient around the avatar, as on the "Avatars /
 * Profile Frames" of the concept boards. It is decoration for the places
 * that feature one person (the own profile, a call); it must not be the
 * only sign of a state.
 */
@Composable
fun Avatar(
    name: String,
    key: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    picture: ImageBitmap? = null,
    presence: Presence? = null,
    presenceLabel: String? = null,
    ring: Boolean = false,
) {
    val state = presenceLabel ?: presence?.let { presenceLabel(it) }
    val description = listOfNotNull(name, state).joinToString(", ")
    val badge = size * BADGE_FRACTION
    val ringWidth = (size * RING_FRACTION).coerceAtLeast(2.dp)
    val gradient = MaterialTheme.toxiColors.gradient
    Box(modifier.size(size).clearAndSetSemantics { contentDescription = description }) {
        Box(Modifier.fillMaxSize().then(if (presence != null) Modifier.cutOutCorner(badge, 2.dp) else Modifier)) {
            if (ring) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = ringWidth.toPx()
                    drawCircle(
                        Brush.linearGradient(gradient, Offset.Zero, Offset(this.size.width, this.size.height)),
                        radius = (this.size.minDimension - stroke) / 2,
                        style = Stroke(stroke),
                    )
                }
            }
            // Inside a ring the picture keeps a gap as wide as the ring.
            val face = Modifier.fillMaxSize().padding(if (ring) 2 * ringWidth else 0.dp).clip(CircleShape)
            if (picture != null) {
                Image(bitmap = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = face)
            } else {
                Box(face.background(avatarColorFor(key)), contentAlignment = Alignment.Center) {
                    // Sized with the avatar, not with the font scale: larger text would not fit the circle.
                    val inner = if (ring) size - 4 * ringWidth else size
                    Text(
                        initialsOf(name),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = with(LocalDensity.current) { (inner * INITIALS_FRACTION).toSp() },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                }
            }
        }
        if (presence != null) {
            PresenceBadge(presence, Modifier.align(Alignment.BottomEnd), size = badge, contentDescription = null)
        }
    }
}

private const val BADGE_FRACTION = 0.3f
private const val RING_FRACTION = 0.05f
private const val INITIALS_FRACTION = 0.38f

/** Erases a circle for a badge of [badge] size plus [gap] in the bottom end corner of what is drawn. */
private fun Modifier.cutOutCorner(badge: Dp, gap: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val radius = badge.toPx() / 2
        val x = if (layoutDirection == LayoutDirection.Rtl) radius else size.width - radius
        drawCircle(Color.Black, radius + gap.toPx(), Offset(x, size.height - radius), blendMode = BlendMode.Clear)
    }

/**
 * The sign of a presence state, after the status indicators of the
 * concept boards. The states differ by shape, not only by colour:
 * a filled dot (available), a crescent moon (away), a disc with a bar
 * like a "do not disturb" sign (busy) and a ring with a cross (offline).
 *
 * It is announced as [contentDescription], by default the name of the
 * state; pass `null` where that name stands next to it as text.
 */
@Composable
fun PresenceBadge(
    presence: Presence,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    contentDescription: String? = presenceLabel(presence),
) {
    val colors = MaterialTheme.toxiColors
    val color = when (presence) {
        Presence.Available -> colors.online
        Presence.Away -> colors.away
        Presence.Busy -> colors.busy
        Presence.Offline -> colors.offline
    }
    Canvas(
        modifier.size(size).clearAndSetSemantics {
            if (contentDescription != null) this.contentDescription = contentDescription
        },
    ) { drawPresence(presence, color) }
}

private fun DrawScope.drawPresence(presence: Presence, color: Color) {
    val r = size.minDimension / 2
    val disc = Path().apply { addOval(Rect(center, r)) }
    when (presence) {
        Presence.Available -> drawPath(disc, color)

        Presence.Away -> {
            // A disc with a bite out of its upper right: a crescent, also when mirrored.
            val bite = Path().apply { addOval(Rect(Offset(center.x + r * 0.42f, center.y - r * 0.36f), r * 0.8f)) }
            drawPath(Path.combine(PathOperation.Difference, disc, bite), color)
        }

        Presence.Busy -> {
            val bar = Path().apply {
                val half = r * 0.2f
                addRoundRect(
                    RoundRect(
                        Rect(center.x - r * 0.58f, center.y - half, center.x + r * 0.58f, center.y + half),
                        CornerRadius(half),
                    ),
                )
            }
            drawPath(Path.combine(PathOperation.Difference, disc, bar), color)
        }

        Presence.Offline -> {
            val stroke = r * 0.3f
            val arm = r * 0.34f
            drawCircle(color, r - stroke / 2, style = Stroke(stroke))
            drawLine(color, center - Offset(arm, arm), center + Offset(arm, arm), stroke, StrokeCap.Round)
            drawLine(color, center + Offset(-arm, arm), center + Offset(arm, -arm), stroke, StrokeCap.Round)
        }
    }
}
