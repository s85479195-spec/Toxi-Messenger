// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.chat.linkified
import im.toxi.app.ui.design.BubblePosition
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.bubbleShape
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import java.text.DateFormat
import java.util.Date

/** A row never takes more of the width than this, so its side shows whose message it is. */
private const val MAX_WIDTH_FRACTION = 0.78f

/** How strongly a mention of the user is underlaid. */
private const val MENTION_ALPHA = 0.28f

/**
 * [text] with its links, and the [mentions] of the user underlaid in [highlight] and set in bold. An action
 * starts with "* " and the author's name, which shift the ranges.
 */
internal fun groupMessageText(
    text: String,
    prefix: String,
    mentions: List<IntRange>,
    highlight: Color,
    onOpenLink: (String) -> Unit,
): AnnotatedString {
    val linked = linkified(prefix + text, onOpenLink)
    if (mentions.isEmpty()) return linked
    return buildAnnotatedString {
        append(linked)
        for (range in mentions) {
            addStyle(
                SpanStyle(background = highlight, fontWeight = FontWeight.Bold),
                range.first + prefix.length,
                range.last + 1 + prefix.length,
            )
        }
    }
}

/**
 * A long press opens the menu of the message, with the long-press haptic; it is offered to accessibility
 * services as an action. Taps go to the links in the text.
 */
@Composable
private fun Modifier.longPress(label: String, onLongClick: () -> Unit): Modifier {
    val haptics = rememberHaptics()
    val longClick by rememberUpdatedState(onLongClick)
    return this
        .pointerInput(Unit) {
            detectTapGestures(
                onLongPress = {
                    haptics.longPress()
                    longClick()
                },
            )
        }
        .semantics {
            onLongClick(label) {
                longClick()
                true
            }
        }
}

/**
 * The line above a message: the author of a received one at the start of a run, and for a private message
 * whom it went to or came from, with the sign for "one person only".
 */
@Composable
private fun MessageLabel(item: GroupTextItem) {
    val name = item.peerName.ifBlank { stringResource(R.string.group_member_unnamed) }
    val text = when {
        item.private && item.outgoing -> stringResource(R.string.group_private_to, name)
        item.private -> stringResource(R.string.group_private_from, name)
        else -> name
    }
    Row(
        Modifier.padding(start = Spacing.s, end = Spacing.s, bottom = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        if (item.private) {
            Icon(
                ToxiIcons.User,
                contentDescription = null,
                tint = MaterialTheme.toxiColors.highlight,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (item.private) MaterialTheme.toxiColors.highlight else MaterialTheme.toxiColors.second,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A message of a group chat: a bubble on the author's side, or for an action ("/me") slanted text with the
 * author's name behind a star. Received messages carry the author's name at the start of a run. Private
 * messages say so above the bubble and have a border in the highlight colour, on both sides. Where a received
 * message mentions the user's name in the group with "@", the mention is underlaid; Toxi finds it on this
 * device only. Below the last message of a run: the time. NGC confirms nothing, so there is no "delivered".
 */
@Composable
fun GroupTextMessage(item: GroupTextItem, onLongClick: () -> Unit, onOpenLink: (String) -> Unit) {
    val open by rememberUpdatedState(onOpenLink)
    val colors = MaterialTheme.toxiColors
    val highlight = colors.accent.copy(alpha = MENTION_ALPHA)
    val author = item.peerName.ifBlank { stringResource(R.string.group_member_unnamed) }
    val prefix = if (item.action) "* ${if (item.outgoing) stringResource(R.string.chat_from_you) else author} " else ""
    val text = remember(item.text, prefix, item.mentions, highlight) {
        groupMessageText(item.text, prefix, item.mentions, highlight) { open(it) }
    }
    val states = listOfNotNull(
        if (item.outgoing) stringResource(R.string.chat_from_you) else null,
        if (item.mentions.isNotEmpty()) stringResource(R.string.group_mentions_you) else null,
    )
    val joined = item.position == BubblePosition.Middle || item.position == BubblePosition.Last
    val press = Modifier
        .longPress(stringResource(R.string.message), onLongClick)
        .semantics(mergeDescendants = true) { if (states.isNotEmpty()) stateDescription = states.joinToString(", ") }
    val time = remember(item.timestamp) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.timestamp)) }
    Row(
        Modifier.fillMaxWidth().padding(top = if (joined) Spacing.xxs else Spacing.s),
        horizontalArrangement = if (item.outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
            contentAlignment = if (item.outgoing) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Column(press, horizontalAlignment = if (item.outgoing) Alignment.End else Alignment.Start) {
                if (item.private || item.showAuthor && !item.action) MessageLabel(item)
                if (item.action) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyLarge,
                        fontStyle = FontStyle.Italic,
                        color = if (item.outgoing) colors.accent else colors.second,
                        modifier = Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xxs),
                    )
                    if (item.showMeta) Meta(time, Modifier.padding(horizontal = Spacing.s))
                } else {
                    val scheme = MaterialTheme.colorScheme
                    Surface(
                        shape = bubbleShape(item.outgoing, item.position),
                        color = if (item.outgoing) colors.fill else scheme.surfaceContainerHighest,
                        contentColor = if (item.outgoing) colors.onFill else scheme.onSurface,
                        border = if (item.private) BorderStroke(2.dp, colors.highlight) else null,
                    ) {
                        Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
                            Text(text, style = MaterialTheme.typography.bodyLarge)
                            if (item.showMeta) {
                                Text(
                                    time,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.align(Alignment.End).padding(top = Spacing.xxs),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Meta(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
