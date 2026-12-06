// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import im.toxi.app.R
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing

/** Where a bubble sits in a run of consecutive messages from the same sender. */
enum class BubblePosition { Single, First, Middle, Last }

/**
 * What Toxi knows about an outgoing message. Tox reports only that the
 * friend's client received it, so there is no separate "read" state.
 */
enum class Delivery { Pending, Received }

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
 * A chat message. Outgoing messages use the accent colour, incoming ones
 * a raised surface. [meta] is the time; [delivery] adds the state label
 * for outgoing messages (as text, so it is never conveyed by colour alone).
 */
@Composable
fun MessageBubble(
    text: String,
    outgoing: Boolean,
    meta: String,
    modifier: Modifier = Modifier,
    position: BubblePosition = BubblePosition.Single,
    delivery: Delivery? = null,
) {
    val container = if (outgoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (outgoing) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val gap = if (position == BubblePosition.First || position == BubblePosition.Single) Spacing.s else Spacing.xxs
    Row(
        modifier.fillMaxWidth().padding(top = gap),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        // At most 78 % of the width, so a run of bubbles always shows whose side it is on.
        Box(
            Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
            contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Surface(shape = bubbleShape(outgoing, position), color = container, contentColor = content) {
                Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                    val status = if (outgoing && delivery != null) "$meta · ${deliveryLabel(delivery)}" else meta
                    Text(
                        status,
                        style = MaterialTheme.typography.labelSmall,
                        color = content,
                        modifier = Modifier.align(Alignment.End).padding(top = Spacing.xxs),
                    )
                }
            }
        }
    }
}

private const val MAX_WIDTH_FRACTION = 0.78f

@Composable
private fun deliveryLabel(delivery: Delivery): String = when (delivery) {
    Delivery.Pending -> stringResource(R.string.sending)
    Delivery.Received -> stringResource(R.string.delivered)
}
