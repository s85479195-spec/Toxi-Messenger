// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import im.toxi.app.ui.design.BubblePosition
import im.toxi.app.ui.design.Delivery
import im.toxi.core.vo.FT_NOT_STARTED
import im.toxi.core.vo.FT_REJECTED
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PK = "AA"
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/** Noon of the tenth day of 1970, UTC. */
private const val NOON = 10 * DAY + 12 * HOUR

class ChatModelTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private var nextId = 1L

    private fun message(
        text: String,
        sender: Sender,
        timestamp: Long,
        type: MessageType = MessageType.Normal,
        correlationId: Int = 0,
    ) = Message(PK, text, sender, type, correlationId, timestamp).apply { id = nextId++ }

    private fun transfer(
        id: Int,
        name: String,
        size: Long,
        outgoing: Boolean,
        progress: Long,
        destination: String = "",
    ) = FileTransfer(PK, id, 0, size, name, outgoing, progress, destination).apply { this.id = id }

    private fun build(messages: List<Message>, transfers: List<FileTransfer> = emptyList()) =
        buildChatItems(messages, transfers, now = NOON, zone = utc)

    @Test
    fun `an empty conversation has no rows`() = assertEquals(emptyList<ChatItem>(), build(emptyList()))

    @Test
    fun `each day starts with its line and keys are stable and unique`() {
        val items = build(
            listOf(
                message("a", Sender.Received, NOON - DAY),
                message("b", Sender.Received, NOON - DAY + 5 * HOUR),
                message("c", Sender.Sent, NOON),
            ),
        )
        assertEquals(listOf(-1L, 1L, 2L, -3L, 3L), items.map { it.key })
        assertEquals(NOON - DAY, (items[0] as DayItem).time)
        assertEquals(NOON, (items[3] as DayItem).time)
        assertFalse(TYPING_KEY in items.map { it.key })
    }

    @Test
    fun `the day follows the time zone`() {
        val late = message("late", Sender.Received, 10 * DAY + 23 * HOUR)
        val later = message("later", Sender.Received, 10 * DAY + 23 * HOUR + 30_000)
        assertEquals(1, build(listOf(late, later)).count { it is DayItem })
        val plusOne = TimeZone.getTimeZone("GMT+01:00")
        // 23:00:30 UTC is past midnight one zone to the east; 22:59:50 is not.
        val before = message("before", Sender.Received, 10 * DAY + 22 * HOUR + 59 * 60_000 + 50_000)
        val items = buildChatItems(listOf(before, later), emptyList(), NOON, plusOne)
        assertEquals(2, items.count { it is DayItem })
        // Across midnight the two do not share a time line.
        assertTrue((items[1] as TextItem).showMeta)
    }

    @Test
    fun `a pending message stays with the day before it and always shows its state`() {
        val items = build(
            listOf(
                message("old", Sender.Sent, NOON - 3 * DAY),
                message("queued", Sender.Sent, 0),
                message("queued too", Sender.Sent, 0),
            ),
        )
        assertEquals(1, items.count { it is DayItem })
        val texts = items.filterIsInstance<TextItem>()
        assertEquals(listOf(false, true, true), texts.map { it.pending })
        assertTrue(texts.all { it.showMeta })
        assertTrue(texts.all { it.position == BubblePosition.Single })
    }

    @Test
    fun `a pending first message belongs to today`() {
        val items = build(listOf(message("queued", Sender.Sent, 0)))
        assertEquals(NOON, (items[0] as DayItem).time)
    }

    @Test
    fun `an incoming message is never pending`() {
        // Not written by the app, but the column allows it.
        val item = build(listOf(message("odd", Sender.Received, 0))).filterIsInstance<TextItem>().single()
        assertFalse(item.pending)
    }

    @Test
    fun `own messages carry what is known about their delivery, the contact's carry nothing`() {
        val handedOver = message("sent", Sender.Sent, 0, correlationId = 3)
        val messages = listOf(
            message("request", Sender.Sent, NOON - DAY, correlationId = 0),
            message("delivered", Sender.Sent, NOON, correlationId = 2),
            handedOver,
            message("queued", Sender.Sent, 0, correlationId = Int.MIN_VALUE),
            message("theirs", Sender.Received, NOON, correlationId = Int.MIN_VALUE),
            message("file", Sender.Sent, NOON, MessageType.FileTransfer, 1),
        )
        fun states(online: Boolean) = buildChatItems(
            messages,
            emptyList(),
            NOON,
            utc,
            awaiting = setOf(handedOver.id),
            contactOnline = online,
        ).filterIsInstance<TextItem>().map { it.delivery }

        assertEquals(
            listOf(Delivery.Request, Delivery.Delivered, Delivery.Sent, Delivery.Waiting, null),
            states(online = true),
        )
        // While the contact is offline toxcore holds nothing for it: what it had waits again.
        assertEquals(
            listOf(Delivery.Request, Delivery.Delivered, Delivery.Waiting, Delivery.Waiting, null),
            states(online = false),
        )
    }

    @Test
    fun `messages of one sender within a minute share the time line and join`() {
        val texts = build(
            listOf(
                message("1", Sender.Received, NOON),
                message("2", Sender.Received, NOON + 10_000),
                message("3", Sender.Received, NOON + 20_000),
                message("4", Sender.Sent, NOON + 25_000),
                message("5", Sender.Sent, NOON + 25_000 + 60_000),
            ),
        ).filterIsInstance<TextItem>()
        assertEquals(listOf(false, false, true, true, true), texts.map { it.showMeta })
        assertEquals(
            listOf(
                BubblePosition.First,
                BubblePosition.Middle,
                BubblePosition.Last,
                BubblePosition.Single,
                BubblePosition.Single,
            ),
            texts.map { it.position },
        )
    }

    @Test
    fun `an action does not join the bubbles around it`() {
        val texts = build(
            listOf(
                message("1", Sender.Sent, NOON),
                message("waves", Sender.Sent, NOON + 1000, MessageType.Action),
                message("2", Sender.Sent, NOON + 2000),
            ),
        ).filterIsInstance<TextItem>()
        assertEquals(listOf(false, true, false), texts.map { it.action })
        assertTrue(texts.all { it.position == BubblePosition.Single })
        // The time line is still shared, as before.
        assertEquals(listOf(false, false, true), texts.map { it.showMeta })
    }

    @Test
    fun `transfer states follow the record`() {
        val messages = (1..6).map {
            message("m$it", if (it % 2 == 0) Sender.Sent else Sender.Received, NOON, MessageType.FileTransfer, it)
        }
        val transfers = listOf(
            transfer(1, "offer.zip", 100, outgoing = false, progress = FT_NOT_STARTED),
            transfer(2, "mine.zip", 100, outgoing = true, progress = FT_NOT_STARTED),
            transfer(3, "running.zip", 100, outgoing = false, progress = 40),
            transfer(4, "gone.zip", 100, outgoing = true, progress = FT_REJECTED),
            transfer(5, "done.zip", 100, outgoing = false, progress = 100, destination = "file:///data/done.zip"),
        )
        val items = build(messages, transfers).filterIsInstance<TransferItem>()
        assertEquals(
            listOf(
                TransferState.Offered,
                TransferState.Waiting,
                TransferState.Running,
                TransferState.Cancelled,
                TransferState.Completed,
                TransferState.Missing,
            ),
            items.map { it.state },
        )
        assertEquals(0.4f, items[2].fraction, 0.001f)
        // Only a received, complete file kept by the app can be opened and saved.
        assertEquals(listOf(false, false, false, false, true, false), items.map { it.stored })
        // The message of a missing record still names the file and its side.
        assertEquals("m6", items[5].fileName)
        assertTrue(items[5].outgoing)
    }

    @Test
    fun `a file is stored only if it is received, complete and in the app's files`() {
        val messages = (1..3).map { message("f", Sender.Received, NOON, MessageType.FileTransfer, it) }
        val transfers = listOf(
            transfer(1, "a.zip", 10, outgoing = true, progress = 10, destination = "content://x/a"),
            transfer(2, "b.zip", 10, outgoing = false, progress = 10, destination = "content://old/export"),
            transfer(3, "c.zip", 10, outgoing = false, progress = 9, destination = "file:///c.zip"),
        )
        assertTrue(build(messages, transfers).filterIsInstance<TransferItem>().none { it.stored })
    }

    @Test
    fun `an image is previewed when we send it or once it has arrived`() {
        val messages = (1..4).map { message("f", Sender.Received, NOON, MessageType.FileTransfer, it) }
        val transfers = listOf(
            transfer(1, "out.png", 10, outgoing = true, progress = FT_NOT_STARTED, destination = "content://x/1"),
            transfer(2, "in.JPG", 10, outgoing = false, progress = 3),
            transfer(3, "in.jpg", 10, outgoing = false, progress = 10, destination = "file:///in.jpg"),
            transfer(4, "notes.txt", 10, outgoing = false, progress = 10, destination = "file:///notes.txt"),
        )
        assertEquals(
            listOf(true, false, true, false),
            build(messages, transfers).filterIsInstance<TransferItem>().map { it.preview },
        )
    }

    @Test
    fun `only a file we send as a cleaned copy says that metadata was removed`() {
        val messages = (1..3).map { message("f", Sender.Sent, NOON, MessageType.FileTransfer, it) }
        val transfers = listOf(
            transfer(1, "cleaned.jpg", 10, outgoing = true, progress = FT_NOT_STARTED),
            transfer(2, "as-it-is.pdf", 10, outgoing = true, progress = FT_NOT_STARTED),
            transfer(3, "received.jpg", 10, outgoing = false, progress = 10),
        )
        val items = buildChatItems(messages, transfers, now = NOON, zone = utc, cleaned = setOf(1, 3, 99))
        assertEquals(listOf(true, false, false), items.filterIsInstance<TransferItem>().map { it.metadataRemoved })
        assertTrue(build(messages, transfers).filterIsInstance<TransferItem>().none { it.metadataRemoved })
    }

    @Test
    fun `a file without a known type is not an image`() {
        assertFalse(isImageName(""))
        assertFalse(isImageName("archive"))
        assertTrue(isImageName("photo.png"))
    }
}
