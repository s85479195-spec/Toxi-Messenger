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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import kotlin.math.PI
import kotlin.math.sin

/** Where a bubble sits in a run of consecutive messages from the same sender. */
enum class BubblePosition { Single, First, Middle, Last }

/**
 * What Toxi knows about an outgoing message. Tox reports only that the
 * friend's client received it, so there is no "read" state.
 */
enum class Delivery {
    /** Kept on this device until the contact is online; toxcore does not have it. */
    Waiting,

    /** toxcore took it while the contact was online; their client has not confirmed it yet. */
    Sent,

    /** The contact's client confirmed that it received the message. */
    Delivered,

    /** The text of the user's contact request. Tox does not confirm requests. */
    Request,
}

/** The state in one or two words, for the line under the message. */
@Composable
fun deliveryLabel(delivery: Delivery): String = when (delivery) {
    Delivery.Waiting -> stringResource(R.string.delivery_waiting)
    Delivery.Sent -> stringResource(R.string.delivery_sent)
    Delivery.Delivered -> stringResource(R.string.delivered)
    Delivery.Request -> stringResource(R.string.delivery_request)
}

/** Clock, one check mark, two check marks; the request has the check mark of "sent", as nothing confirms it. */
val Delivery.icon: Painter
    @Composable get() = when (this) {
        Delivery.Waiting -> ToxiIcons.Clock
        Delivery.Sent, Delivery.Request -> ToxiIcons.Check
        Delivery.Delivered -> ToxiIcons.CheckDouble
    }

/**
 * The line under a message: [meta] (the time, or nothing), then for an
 * outgoing message its state in words and as an icon. The words carry the
 * state; the icon only repeats it, so it is never told by shape or colour
 * alone.
 */
@Composable
fun MessageMeta(meta: String?, delivery: Delivery?, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = delivery?.let { deliveryLabel(it) }
        val text = listOfNotNull(meta?.takeIf { it.isNotEmpty() }, label).joinToString(" · ")
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
        if (delivery != null) {
            Icon(delivery.icon, contentDescription = null, tint = color, modifier = Modifier.size(DELIVERY_ICON))
        }
    }
}

private val DELIVERY_ICON = 14.dp

fun bubbleShape(outgoing: Boolean, position: BubblePosition): Shape {
    val big = Radius.m
    val join = Radius.bubbleJoin
    val joinsAbove = position == BubblePosition.Middle || position == BubblePosition.Last
    val joinsBelow = position == BubblePosition.First || position == BubblePosition.Middle
    return if (outgoing) {
        RoundedCornerShape(
            topStart = big,
            topEnd = if (joinsAbove) join else big,
            bottomEnd = if (joinsBelow) join else big,
            bottomStart = big,
        )
    } else {
        RoundedCornerShape(
            topStart = if (joinsAbove) join else big,
            topEnd = big,
            bottomEnd = big,
            bottomStart = if (joinsBelow) join else big,
        )
    }
}

/**
 * A chat message. Outgoing messages are filled with the variant's fill
 * colour, incoming ones stand on the raised surface, as on the concept
 * boards. [meta] is the time; [delivery] adds the state for outgoing
 * messages (in words, so it is never conveyed by colour or icon alone).
 *
 * [onLongClick] opens whatever the screen offers for a message (copy,
 * delete); it comes with the long-press haptic, and [longClickLabel]
 * tells screen-reader users what it does.
 */
@Composable
fun MessageBubble(
    text: String,
    outgoing: Boolean,
    meta: String,
    modifier: Modifier = Modifier,
    position: BubblePosition = BubblePosition.Single,
    delivery: Delivery? = null,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
) {
    val colors = MaterialTheme.toxiColors
    val container = if (outgoing) colors.fill else MaterialTheme.colorScheme.surfaceContainerHighest
    val content = if (outgoing) colors.onFill else MaterialTheme.colorScheme.onSurface
    val gap = if (position == BubblePosition.First || position == BubblePosition.Single) Spacing.s else Spacing.xxs
    val shape = bubbleShape(outgoing, position)
    val haptics = rememberHaptics()
    val longClick by rememberUpdatedState(onLongClick)
    // Only a long press: a tap does nothing, so the bubble is not announced as a button.
    val press = if (onLongClick != null) {
        Modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = {
                        haptics.longPress()
                        longClick?.invoke()
                    },
                )
            }
            .semantics {
                // The property and the parameter share a name; this is the property.
                this.onLongClick(longClickLabel) {
                    longClick?.invoke()
                    true
                }
            }
    } else {
        Modifier
    }
    Row(
        modifier.fillMaxWidth().padding(top = gap),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        // At most 78 % of the width, so a run of bubbles always shows whose side it is on.
        Box(
            Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
            contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Surface(shape = shape, color = container, contentColor = content, modifier = press) {
                Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                    MessageMeta(
                        meta,
                        delivery.takeIf { outgoing },
                        content,
                        Modifier.align(Alignment.End).padding(top = Spacing.xxs),
                    )
                }
            }
        }
    }
}

private const val MAX_WIDTH_FRACTION = 0.78f

/**
 * The three dots in an incoming bubble, shown while the friend is typing.
 * Tox tells us that (the friend's client sends a typing notification, kept
 * in `Contact.typing`); show this only while that flag is set. The dots
 * rise one after the other; with animations off they stand still.
 * Announced as [contentDescription], "Typing…" by default.
 */
@Composable
fun TypingIndicator(
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.contact_typing),
) {
    val wave = if (LocalReduceMotion.current) {
        null
    } else {
        val turn by rememberInfiniteTransition(label = "typing").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(TYPING_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "typing-wave",
        )
        turn
    }
    Row(modifier.fillMaxWidth().padding(top = Spacing.s), horizontalArrangement = Arrangement.Start) {
        Surface(
            shape = bubbleShape(outgoing = false, BubblePosition.Single),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clearAndSetSemantics { this.contentDescription = contentDescription },
        ) {
            val color = LocalContentColor.current
            Canvas(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.l).size(width = 40.dp, height = 8.dp)) {
                val radius = size.height / 2
                for (dot in 0 until TYPING_DOTS) {
                    // Each dot is a third of a turn behind the one before it; only the upper half of the wave lifts it.
                    val lift = wave?.let { sin(2 * PI * (it - dot / 3f)).toFloat().coerceAtLeast(0f) } ?: 0f
                    val alpha = if (wave == null) STILL_ALPHA[dot] else 0.45f + 0.55f * lift
                    drawCircle(
                        color.copy(alpha = alpha),
                        radius,
                        Offset(radius + dot * (size.width - 2 * radius) / (TYPING_DOTS - 1), radius - lift * radius),
                    )
                }
            }
        }
    }
}

private const val TYPING_MILLIS = 1200
private const val TYPING_DOTS = 3

// Standing still, the dots fade from one side to the other, like the frame on the concept board.
private val STILL_ALPHA = floatArrayOf(1f, 0.8f, 0.6f)

/**
 * The line between the messages of two days: "Today", "12 March". A
 * heading for screen readers, so they can jump from day to day.
 */
@Composable
fun DateSeparator(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = Spacing.m), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs).semantics { heading() },
            )
        }
    }
}
