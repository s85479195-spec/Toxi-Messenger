// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.text.SpannableString
import android.text.format.Formatter
import android.text.style.URLSpan
import android.text.util.Linkify
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.BubblePosition
import im.toxi.app.ui.design.Delivery
import im.toxi.app.ui.design.MessageMeta
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiProgressBar
import im.toxi.app.ui.design.bubbleShape
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import java.text.DateFormat
import java.util.Date

/** A row never takes more of the width than this, so its side shows whose message it is. */
private const val MAX_WIDTH_FRACTION = 0.78f

/** Loads the picture at a location, scaled down to at most the given width in pixels; null if it cannot. */
typealias ImageLoader = suspend (location: String, widthPx: Int) -> ImageBitmap?

/**
 * Web addresses, e-mail addresses and phone numbers in [text] as links
 * that call [onOpen] with the URI, like `autoLink` of the old TextView.
 */
internal fun linkified(text: String, onOpen: (String) -> Unit): AnnotatedString {
    val spannable = SpannableString(text)
    val found = try {
        Linkify.addLinks(spannable, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES or Linkify.PHONE_NUMBERS)
    } catch (_: Exception) {
        false
    }
    if (!found) return AnnotatedString(text)
    val style = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        append(text)
        for (span in spannable.getSpans(0, spannable.length, URLSpan::class.java)) {
            val url = span.url
            addLink(
                LinkAnnotation.Clickable(url, style) { onOpen(url) },
                spannable.getSpanStart(span),
                spannable.getSpanEnd(span),
            )
        }
    }
}

/** "14:02" in the user's format. */
@Composable
private fun timeOf(timestamp: Long): String =
    remember(timestamp) { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp)) }

/** The time of a message, empty while it has none (an own message that is not confirmed). */
@Composable
internal fun timeOrEmpty(item: TextItem): String = if (item.timestamp == 0L) "" else timeOf(item.timestamp)

/** How a screen reader says the state of an own message; null for the contact's. */
@Composable
internal fun deliverySpoken(item: TextItem, contactName: String): String? = when (item.delivery) {
    null -> null
    Delivery.Waiting -> stringResource(R.string.delivery_waiting_spoken, contactName)
    Delivery.Sent -> stringResource(R.string.delivery_sent_spoken, contactName)
    Delivery.Delivered -> stringResource(R.string.delivery_delivered_spoken, timeOrEmpty(item))
    Delivery.Request -> stringResource(R.string.delivery_request_spoken, timeOrEmpty(item))
}

/**
 * The line under a message: the time, and for an own message what is
 * known about it, in words with its icon. Tox reports that the friend's
 * client received a message and nothing more: never "read".
 */
@Composable
private fun TextMeta(item: TextItem, contactName: String, color: Color, modifier: Modifier = Modifier) {
    val spoken = deliverySpoken(item, contactName)
    MessageMeta(
        timeOrEmpty(item),
        item.delivery,
        color,
        if (spoken == null) modifier else modifier.clearAndSetSemantics { contentDescription = spoken },
    )
}

/**
 * A long press opens the menu of a message, with the long-press haptic; a
 * tap calls [onClick] if there is one. Both are offered to accessibility
 * services as actions with their labels. Without [onClick] the row is not
 * announced as a button.
 */
@Composable
private fun Modifier.messagePress(
    onLongClick: () -> Unit,
    longClickLabel: String,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
): Modifier {
    val haptics = rememberHaptics()
    val longClick by rememberUpdatedState(onLongClick)
    val click by rememberUpdatedState(onClick)
    return this
        .pointerInput(onClick != null) {
            detectTapGestures(
                onLongPress = {
                    haptics.longPress()
                    longClick()
                },
                onTap = if (onClick != null) {
                    { click?.invoke() }
                } else {
                    null
                },
            )
        }
        .semantics {
            this.onLongClick(longClickLabel) {
                longClick()
                true
            }
            if (onClick != null) {
                this.onClick(clickLabel) {
                    click?.invoke()
                    true
                }
            }
        }
}

/** Puts [content] on the sender's side, at most [MAX_WIDTH_FRACTION] wide. */
@Composable
private fun Sided(outgoing: Boolean, joined: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(top = if (joined) Spacing.xxs else Spacing.s),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
            contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
        ) { content() }
    }
}

/**
 * A text message as a bubble (outgoing in the fill colour, incoming on the
 * raised surface) or, for an action ("/me"), as slanted text without a
 * bubble behind a star. Screen readers hear "You" before the user's own
 * messages. [marks] are those of a search in the chat.
 */
@Composable
fun TextMessage(
    item: TextItem,
    contactName: String,
    onLongClick: () -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    marks: SearchMarks? = null,
) {
    val open by rememberUpdatedState(onOpenLink)
    val quoted = remember(item.text, item.action) { if (item.action) null else splitQuote(item.text) }
    val linked = remember(item.text, item.action) {
        linkified(if (item.action) "* ${item.text}" else quoted?.body ?: item.text) { open(it) }
    }
    val current = marks?.currentId == item.key
    val text = remember(linked, marks?.query, current) { marks?.let { linked.marked(it.query, current) } ?: linked }
    val own = if (item.outgoing) stringResource(R.string.chat_from_you) else null
    val joined = item.position == BubblePosition.Middle || item.position == BubblePosition.Last
    val press = Modifier
        .messagePress(onLongClick, stringResource(R.string.message))
        .semantics(mergeDescendants = true) { if (own != null) stateDescription = own }
    Sided(item.outgoing, joined, modifier) {
        if (item.action) {
            val colors = MaterialTheme.toxiColors
            Column(
                press.padding(horizontal = Spacing.s, vertical = Spacing.xs),
                horizontalAlignment = if (item.outgoing) Alignment.End else Alignment.Start,
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = if (item.outgoing) colors.accent else colors.second,
                )
                if (item.showMeta) TextMeta(item, contactName, MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val colors = MaterialTheme.toxiColors
            val container = if (item.outgoing) colors.fill else MaterialTheme.colorScheme.surfaceContainerHighest
            val content = if (item.outgoing) colors.onFill else MaterialTheme.colorScheme.onSurface
            Surface(
                shape = bubbleShape(item.outgoing, item.position),
                color = container,
                contentColor = content,
                modifier = press,
            ) {
                Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
                    if (quoted != null) QuoteBlock(quoted.quote, content, marks?.query, current)
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                    if (item.showMeta) {
                        TextMeta(item, contactName, content, Modifier.align(Alignment.End).padding(top = Spacing.xxs))
                    }
                }
            }
        }
    }
}

/** Lines of a quote shown in a bubble; the whole quote is in the message and in what is read out. */
private const val QUOTE_LINES = 4

/**
 * The quote a message starts with (see [splitQuote]), set off by a line on its start side and read out as
 * "Quote: …". It is only shown so: the message itself is plain text with "> " in front of the quoted lines.
 * A quote in which a search ([query]) finds something is shown whole, with what it found marked.
 */
@Composable
private fun QuoteBlock(quote: String, color: Color, query: Folded? = null, current: Boolean = false) {
    val spoken = stringResource(R.string.chat_quote_spoken, quote)
    val text = remember(quote, query, current) {
        AnnotatedString(quote).let { if (query == null) it else it.marked(query, current) }
    }
    Row(
        Modifier
            .padding(bottom = Spacing.xs)
            .height(IntrinsicSize.Min)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(color.copy(alpha = QUOTE_BAR_ALPHA), RoundedCornerShape(2.dp)),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = color.copy(alpha = QUOTE_TEXT_ALPHA),
            maxLines = if (text.spanStyles.isEmpty()) QUOTE_LINES else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Spacing.s),
        )
    }
}

private const val QUOTE_BAR_ALPHA = 0.6f
private const val QUOTE_TEXT_ALPHA = 0.85f

/** What the user can do with the transfers of the list. */
class TransferActions(
    val onAccept: (transferId: Int) -> Unit = {},
    /** Rejects an offer and cancels a transfer that waits or runs; Tox has one control for all three. */
    val onReject: (transferId: Int) -> Unit = {},
    val onOpen: (transferId: Int) -> Unit = {},
    val loadImage: ImageLoader = { _, _ -> null },
    /** The picture [loadImage] would return, if it is at hand without loading; it is then shown at once. */
    val cachedImage: (location: String, widthPx: Int) -> ImageBitmap? = { _, _ -> null },
)

/**
 * A file transfer: name, size or progress, its state in words and the
 * actions that state allows. A received file that is complete opens with a
 * tap; a long press opens the menu.
 *
 * [aspectRatios] remembers the shape of the previews that were loaded, so
 * a row keeps its height when it scrolls back in.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransferMessage(
    item: TransferItem,
    contactName: String,
    actions: TransferActions,
    aspectRatios: SnapshotStateMap<Long, Float>,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val size = remember(item.fileSize) { Formatter.formatFileSize(context, item.fileSize) }
    val status = when (item.state) {
        TransferState.Offered -> "$size · ${stringResource(R.string.chat_transfer_offered)}"
        TransferState.Waiting -> "$size · ${stringResource(R.string.chat_transfer_waiting, contactName)}"
        TransferState.Running -> stringResource(
            R.string.chat_transfer_progress,
            Formatter.formatFileSize(context, item.progress.coerceAtLeast(0)),
            size,
        )
        TransferState.Completed -> "$size · ${stringResource(R.string.completed)}"
        TransferState.Cancelled -> "$size · ${stringResource(R.string.cancelled)}"
        TransferState.Missing -> stringResource(R.string.chat_transfer_missing)
    }
    val icon = when {
        item.state == TransferState.Completed -> ToxiIcons.CircleCheck
        item.state == TransferState.Cancelled -> ToxiIcons.CircleX
        item.preview -> ToxiIcons.Image
        else -> ToxiIcons.File
    }
    val own = if (item.outgoing) stringResource(R.string.chat_from_you) else null
    val open = if (item.stored) {
        { actions.onOpen(item.transferId) }
    } else {
        null
    }
    Sided(item.outgoing, joined = false, modifier) {
        Column(horizontalAlignment = if (item.outgoing) Alignment.End else Alignment.Start) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .messagePress(
                        onLongClick = onLongClick,
                        longClickLabel = item.fileName,
                        onClick = open,
                        clickLabel = stringResource(R.string.chat_transfer_open),
                    )
                    .semantics { if (own != null) stateDescription = own },
            ) {
                Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    if (item.preview) Preview(item, actions, aspectRatios)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(Spacing.xl))
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(
                                item.fileName,
                                style = MaterialTheme.typography.bodyLarge,
                                // Cut in the middle, so the extension stays readable.
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (item.metadataRemoved) {
                                Text(
                                    stringResource(R.string.chat_transfer_metadata_removed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    when (item.state) {
                        // Nothing is known about how far it is before the friend accepts: the striped bar.
                        TransferState.Waiting -> ToxiProgressBar(null, contentDescription = item.fileName)
                        TransferState.Running -> ToxiProgressBar(item.fraction, contentDescription = item.fileName)
                        else -> {}
                    }
                    val cancel = stringResource(android.R.string.cancel)
                    when (item.state) {
                        TransferState.Offered -> FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            PrimaryButton(stringResource(R.string.accept), { actions.onAccept(item.transferId) })
                            QuietButton(stringResource(R.string.reject), { actions.onReject(item.transferId) })
                        }

                        TransferState.Waiting, TransferState.Running ->
                            QuietButton(cancel, { actions.onReject(item.transferId) })

                        TransferState.Completed -> if (open != null) {
                            QuietButton(stringResource(R.string.chat_transfer_open), open)
                        }

                        TransferState.Cancelled, TransferState.Missing -> {}
                    }
                }
            }
            if (item.showMeta && item.timestamp != 0L) {
                Text(
                    timeOf(item.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.s).padding(top = Spacing.xxs),
                )
            }
        }
    }
}

/** The picture of an image transfer, as wide as the row. Nothing is drawn until it is loaded, or if it cannot be. */
@Composable
private fun Preview(item: TransferItem, actions: TransferActions, aspectRatios: SnapshotStateMap<Long, Float>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val image by produceState(actions.cachedImage(item.location, widthPx), item.location, widthPx) {
            value = actions.loadImage(item.location, widthPx)
            value?.let { if (it.height > 0) aspectRatios[item.key] = it.width.toFloat() / it.height }
        }
        val ratio = aspectRatios[item.key]
        val loaded = image
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                // Only scaled down, like before: a small picture keeps its size.
                modifier = Modifier
                    .width(with(LocalDensity.current) { loaded.width.toDp() }.coerceAtMost(maxWidth))
                    .aspectRatio(loaded.width.toFloat() / loaded.height.coerceAtLeast(1))
                    .clip(MaterialTheme.shapes.small),
            )
        } else if (ratio != null) {
            // Loaded before and scrolled back in, but no longer cached: keep the place while it is decoded again.
            Box(Modifier.fillMaxWidth().aspectRatio(ratio))
        }
    }
}
