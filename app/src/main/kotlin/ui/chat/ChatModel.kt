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

/** Key of the typing indicator in the list; message ids start at 1 and day keys are negative. */
const val TYPING_KEY = 0L

/**
 * One row of the conversation. [key] is stable for the life of the row: the
 * database id of a message, and the negated id of the first message of a
 * day for the line above it.
 */
@Immutable
sealed interface ChatItem {
    val key: Long
}

/** The line above the first message of a day. [time] is a moment of that day. */
@Immutable
data class DayItem(override val key: Long, val time: Long) : ChatItem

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

/**
 * Turns the rows of the database into the rows of the list, oldest first, in
 * the order the database returns them (the order they were written in).
 *
 * - A [DayItem] precedes the first message of each day. A message that is
 *   still being sent has no time yet; it stays with the day of the message
 *   before it, or today if it is the first.
 * - The time line of a message is hidden when the next one is from the same
 *   sender and less than a minute later; a message that is being sent
 *   always shows its state.
 * - Text bubbles that share a time line that way are joined in shape.
 * - [cleaned] holds the ids of the transfers that send a copy without metadata.
 * - [awaiting] and [contactOnline] decide the state of own messages, see [deliveryOf].
 */
fun buildChatItems(
    messages: List<Message>,
    transfers: List<FileTransfer>,
    now: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
    cleaned: Set<Int> = emptySet(),
    awaiting: Set<Long> = emptySet(),
    contactOnline: Boolean = false,
): List<ChatItem> {
    if (messages.isEmpty()) return emptyList()
    val byId = HashMap<Int, FileTransfer>(transfers.size * 2)
    for (ft in transfers) byId[ft.id] = ft

    val items = ArrayList<ChatItem>(messages.size + 8)
    var lastDay = Long.MIN_VALUE
    var lastTime = now
    var joinedAbove = false
    for (i in messages.indices) {
        val message = messages[i]
        val next = messages.getOrNull(i + 1)
        val time = if (message.timestamp != 0L) message.timestamp else lastTime
        lastTime = time
        val day = epochDay(time, zone)
        if (day != lastDay) {
            items += DayItem(-message.id, time)
            lastDay = day
            joinedAbove = false
        }

        val outgoing = message.sender == Sender.Sent
        val unsent = message.timestamp == 0L
        val closeToNext = next != null &&
            next.sender == message.sender &&
            next.timestamp != 0L &&
            next.timestamp - message.timestamp < GROUP_MILLIS &&
            epochDay(next.timestamp, zone) == day

        if (message.type == MessageType.FileTransfer) {
            val ft = byId[message.correlationId]
            val stored = ft != null && !ft.outgoing && ft.isComplete() && ft.destination.startsWith("file://")
            items += TransferItem(
                key = message.id,
                transferId = message.correlationId,
                fileName = ft?.fileName ?: message.message,
                fileSize = ft?.fileSize ?: 0,
                progress = ft?.progress ?: 0,
                outgoing = ft?.outgoing ?: outgoing,
                state = ft?.let(::stateOf) ?: TransferState.Missing,
                location = ft?.destination.orEmpty(),
                preview = ft != null && isImageName(ft.fileName) && (ft.isComplete() || ft.outgoing),
                stored = stored,
                timestamp = message.timestamp,
                showMeta = !closeToNext,
                metadataRemoved = ft != null && ft.outgoing && ft.id in cleaned,
            )
            joinedAbove = false
            continue
        }

        val action = message.type == MessageType.Action
        val joinsBelow = closeToNext && !unsent && !action && next?.type == MessageType.Normal
        items += TextItem(
            key = message.id,
            text = message.message,
            outgoing = outgoing,
            action = action,
            timestamp = message.timestamp,
            showMeta = unsent || !closeToNext,
            position = when {
                joinedAbove && joinsBelow -> BubblePosition.Middle
                joinedAbove -> BubblePosition.Last
                joinsBelow -> BubblePosition.First
                else -> BubblePosition.Single
            },
            delivery = deliveryOf(message, awaiting, contactOnline),
        )
        joinedAbove = joinsBelow
    }
    return items
}
