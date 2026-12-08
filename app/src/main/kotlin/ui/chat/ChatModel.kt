// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.compose.runtime.Immutable
import im.toxi.app.ui.design.BubblePosition
import im.toxi.app.ui.design.Delivery
import im.toxi.core.vo.CONTACT_REQUEST_CORRELATION
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.isComplete
import im.toxi.core.vo.isRejected
import im.toxi.core.vo.isStarted
import java.net.URLConnection
import java.util.TimeZone

/** Messages of one sender that follow each other faster than this share one time line. */
private const val GROUP_MILLIS = 60_000L
private const val DAY_MILLIS = 86_400_000L

/** Most unconfirmed messages in a row that are looked through for the day they belong to. */
private const val MAX_UNTIMED_RUN = 64

/** Key of the typing indicator in the list; message ids start at 1. */
const val TYPING_KEY = 0L

/** One message of the conversation. [key] is the database id of the message, stable for the life of the row. */
@Immutable
sealed interface ChatItem {
    val key: Long
}

/**
 * A text or action message. [timestamp] is 0 while an outgoing message is
 * waiting for the receipt of the friend's client; afterwards it is the time
 * of that receipt. For incoming messages it is the time of arrival.
 * [delivery] is what is known about an outgoing message, null for incoming.
 */
@Immutable
data class TextItem(
    override val key: Long,
    val text: String,
    val outgoing: Boolean,
    val action: Boolean,
    val timestamp: Long,
    val showMeta: Boolean,
    val position: BubblePosition,
    val delivery: Delivery? = null,
) : ChatItem {
    /** Outgoing and not confirmed by the friend's client: it has no time yet. */
    val pending: Boolean get() = outgoing && timestamp == 0L
}

/**
 * What Toxi knows about one of the user's own text messages, null for any
 * other. [awaiting] holds the messages toxcore took while the contact is
 * online ([im.toxi.domain.feature.ChatManager.awaitingReceipt]); they count
 * as sent only while the contact is still online, since toxcore drops them
 * when the contact goes offline or the instance ends.
 */
fun deliveryOf(message: Message, awaiting: Set<Long>, contactOnline: Boolean): Delivery? = when {
    message.sender != Sender.Sent || message.type == MessageType.FileTransfer -> null
    message.timestamp != 0L && message.correlationId == CONTACT_REQUEST_CORRELATION -> Delivery.Request
    message.timestamp != 0L -> Delivery.Delivered
    contactOnline && message.id in awaiting -> Delivery.Sent
    else -> Delivery.Waiting
}

/** What can be said about a file transfer; the actions on offer follow from it. */
enum class TransferState {
    /** The friend offers a file: accept or reject. */
    Offered,

    /** Our offer has not been accepted yet: cancel. */
    Waiting,

    /** Data is flowing: cancel. */
    Running,
    Completed,

    /** Rejected, cancelled by either side, or interrupted by a restart of the app. */
    Cancelled,

    /** The message is there but its transfer record is not: nothing can be done with it but delete it. */
    Missing,
}

@Immutable
data class TransferItem(
    override val key: Long,
    val transferId: Int,
    val fileName: String,
    val fileSize: Long,
    val progress: Long,
    val outgoing: Boolean,
    val state: TransferState,
    /** Where the bytes are: the URI that is sent, or the file that was received. Empty if unknown. */
    val location: String,
    /** The file is an image that can be shown: one we send, or one that arrived completely. */
    val preview: Boolean,
    /** A received file that is complete and stored by the app: it can be opened and saved elsewhere. */
    val stored: Boolean,
    val timestamp: Long,
    val showMeta: Boolean,
    /** What is sent is a copy of the file that Toxi took the metadata out of. Known until the app restarts. */
    val metadataRemoved: Boolean = false,
) : ChatItem {
    /** Between 0 and 1 while [TransferState.Running]. */
    val fraction: Float get() = if (fileSize > 0) (progress.toFloat() / fileSize).coerceIn(0f, 1f) else 0f
}

internal fun isImageName(fileName: String): Boolean = try {
    URLConnection.guessContentTypeFromName(fileName)?.startsWith("image/") == true
} catch (_: Exception) {
    false
}

private fun stateOf(ft: FileTransfer): TransferState = when {
    ft.isRejected() -> TransferState.Cancelled
    ft.isComplete() -> TransferState.Completed
    ft.isStarted() -> TransferState.Running
    ft.outgoing -> TransferState.Waiting
    else -> TransferState.Offered
}

/** The local day a moment falls on, counted from 1970. */
internal fun epochDay(time: Long, zone: TimeZone): Long = Math.floorDiv(time + zone.getOffset(time), DAY_MILLIS)

/** What the rows are put together from besides the messages themselves. */
@Immutable
data class RowInputs(
    /** The file transfers of the conversation by id. */
    val transfers: Map<Int, FileTransfer> = emptyMap(),
    /** The transfers that send a copy without metadata. */
    val cleaned: Set<Int> = emptySet(),
    /** With [contactOnline], decides the state of own messages; see [deliveryOf]. */
    val awaiting: Set<Long> = emptySet(),
    val contactOnline: Boolean = false,
    val now: Long = System.currentTimeMillis(),
    val zone: TimeZone = TimeZone.getDefault(),
)

/** A message as the list shows it, with the line of its day above it if it is the first of that day. */
@Immutable
data class MessageRow(val item: ChatItem, val dayAbove: Long?)

/**
 * The row of the message at [index] of a conversation of [count] messages
 * that is read newest first (index 0 is the newest, as in the list, which is
 * laid out from the bottom). [at] gives the message at an index if it is
 * loaded, without loading it; null if the message at [index] is not.
 *
 * - The line of a day goes above the first message of each day. A message
 *   that is not confirmed has no time yet: it stays with the day of the
 *   message before it, or today if it is the oldest. Whether a message
 *   starts a day is decided once the one before it is loaded.
 * - The time line of a message is hidden when the next one is from the same
 *   sender, of the same day and less than a minute later; an own message
 *   that is not confirmed always shows its state.
 * - Text bubbles that share a time line that way are joined in shape.
 */
fun messageRow(index: Int, count: Int, at: (Int) -> Message?, inputs: RowInputs): MessageRow? {
    val message = at(index) ?: return null
    val older = if (index + 1 < count) at(index + 1) else null
    val newer = if (index > 0) at(index - 1) else null
    val time = effectiveTime(index, count, at, inputs.now)
    val dayAbove = when {
        index == count - 1 -> time
        message.timestamp == 0L || older == null || time == null -> null
        else -> effectiveTime(index + 1, count, at, inputs.now)
            ?.takeIf { epochDay(it, inputs.zone) != epochDay(time, inputs.zone) }
            ?.let { time }
    }
    val closeToNewer = closeTo(message, newer, inputs.zone)

    if (message.type == MessageType.FileTransfer) {
        return MessageRow(transferItem(message, inputs, showMeta = !closeToNewer), dayAbove)
    }

    val joinedAbove = older != null && dayAbove == null && joins(older, message, inputs.zone)
    val joinsBelow = newer != null && joins(message, newer, inputs.zone)
    val action = message.type == MessageType.Action
    val item = TextItem(
        key = message.id,
        text = message.message,
        outgoing = message.sender == Sender.Sent,
        action = action,
        timestamp = message.timestamp,
        showMeta = message.timestamp == 0L || !closeToNewer,
        position = when {
            joinedAbove && joinsBelow -> BubblePosition.Middle
            joinedAbove -> BubblePosition.Last
            joinsBelow -> BubblePosition.First
            else -> BubblePosition.Single
        },
        delivery = deliveryOf(message, inputs.awaiting, inputs.contactOnline),
    )
    return MessageRow(item, dayAbove)
}

/**
 * The moment the day of the message at [index] is taken from: its own time, or for an unconfirmed message
 * that of the nearest older message with a time, or [now] if there is none. Null if that is not loaded.
 */
private fun effectiveTime(index: Int, count: Int, at: (Int) -> Message?, now: Long): Long? {
    var i = index
    while (i < count && i - index < MAX_UNTIMED_RUN) {
        val message = at(i) ?: return null
        if (message.timestamp != 0L) return message.timestamp
        i++
    }
    return if (i == count) now else null
}

/** [newer] follows [message] from the same sender within a minute on the same day; both have a time. */
private fun closeTo(message: Message, newer: Message?, zone: TimeZone): Boolean = newer != null &&
    newer.sender == message.sender &&
    message.timestamp != 0L &&
    newer.timestamp != 0L &&
    newer.timestamp - message.timestamp < GROUP_MILLIS &&
    epochDay(newer.timestamp, zone) == epochDay(message.timestamp, zone)

/** The bubbles of two text messages join: they share a time line, and neither is an action or a file. */
private fun joins(message: Message, newer: Message, zone: TimeZone): Boolean =
    message.type == MessageType.Normal && newer.type == MessageType.Normal && closeTo(message, newer, zone)

private fun transferItem(message: Message, inputs: RowInputs, showMeta: Boolean): TransferItem {
    val ft = inputs.transfers[message.correlationId]
    return TransferItem(
        key = message.id,
        transferId = message.correlationId,
        fileName = ft?.fileName ?: message.message,
        fileSize = ft?.fileSize ?: 0,
        progress = ft?.progress ?: 0,
        outgoing = ft?.outgoing ?: (message.sender == Sender.Sent),
        state = ft?.let(::stateOf) ?: TransferState.Missing,
        location = ft?.destination.orEmpty(),
        preview = ft != null && isImageName(ft.fileName) && (ft.isComplete() || ft.outgoing),
        stored = ft != null && !ft.outgoing && ft.isComplete() && ft.destination.startsWith("file://"),
        timestamp = message.timestamp,
        showMeta = showMeta,
        metadataRemoved = ft != null && ft.outgoing && ft.id in inputs.cleaned,
    )
}
