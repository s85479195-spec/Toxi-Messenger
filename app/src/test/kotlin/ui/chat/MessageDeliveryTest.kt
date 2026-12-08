// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.app.ui.design.Delivery
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.tox.MAX_MESSAGE_LENGTH
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90"

/**
 * What the chat may say about an own message, from the chat manager to the rows: waiting until toxcore takes it,
 * sent while toxcore holds it for an online contact, delivered once the contact's client confirms it. toxcore is
 * replaced by [im.toxi.app.ui.RecordingTox], which numbers the messages as toxcore does; receipts and connection
 * changes are the calls the Tox event callbacks make.
 */
@RunWith(AndroidJUnit4::class)
class MessageDeliveryTest {
    private lateinit var graph: TestGraph
    private val chat get() = graph.chatManager
    private val sent get() = graph.tox.messages

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.tox.recording = true
        graph.db.contactDao().save(Contact(PK, name = "Ada"))
        graph.db.contactDao().save(Contact(OTHER, name = "Bob"))
    }

    @AfterTest
    fun tearDown() = graph.close()

    private fun rows(pk: String = PK) = runBlocking { graph.db.messageDao().load(pk).first() }.sortedBy { it.id }
    private fun awaiting(pk: String = PK) = runBlocking { chat.awaitingReceipt(PublicKey(pk)).first() }
    private fun online(pk: String = PK) = graph.contactRepository.setConnectionStatus(pk, ConnectionStatus.UDP)

    /** The contact comes online; returns once what waited has been handed over, or refused. */
    private fun connect(pk: String = PK) {
        val handingOver = chat.onFriendConnection(pk, ConnectionStatus.UDP)
        online(pk)
        runBlocking { handingOver?.join() }
    }

    private fun disconnect(pk: String = PK) {
        chat.onFriendConnection(pk, ConnectionStatus.None)
        graph.contactRepository.setConnectionStatus(pk, ConnectionStatus.None)
    }

    private fun send(text: String, pk: String = PK) = chat.sendMessage(PublicKey(pk), text)

    private fun states(pk: String = PK, online: Boolean): List<Delivery?> {
        val awaiting = awaiting(pk)
        return rows(pk).map { deliveryOf(it, awaiting, online) }
    }

    @Test
    fun `a message to an offline contact waits and is not handed to toxcore`() {
        send("hello")
        awaitUntil("the message to be stored") { rows().size == 1 }
        assertEquals(emptyList(), sent.toList())
        assertEquals(listOf<Delivery?>(Delivery.Waiting), states(online = false))
        assertEquals(emptySet(), awaiting())
    }

    @Test
    fun `a message to an online contact is sent, and delivered with its receipt`() {
        online()
        send("hello")
        awaitUntil("toxcore to take it") { awaiting().isNotEmpty() }
        val (_, text, id) = sent.single()
        assertEquals("hello", text)
        assertEquals(listOf<Delivery?>(Delivery.Sent), states(online = true))
        assertEquals(id, rows().single().correlationId)

        chat.onReceipt(PK, id, time = 1234)
        assertEquals(1234, rows().single().timestamp)
        assertEquals(emptySet(), awaiting())
        assertEquals(listOf<Delivery?>(Delivery.Delivered), states(online = true))
        // A second receipt changes nothing.
        chat.onReceipt(PK, id, time = 9999)
        assertEquals(1234, rows().single().timestamp)
    }

    @Test
    fun `a receipt counts only for the contact and the message it names`() {
        online()
        online(OTHER)
        send("to Ada")
        send("to Bob", OTHER)
        awaitUntil("both to be taken") { sent.size == 2 }
        val adasId = sent.first { it.first.string() == PK }.third

        chat.onReceipt(OTHER, adasId + 41)
        chat.onReceipt(PK, adasId + 1)
        assertEquals(listOf(0L), rows().map { it.timestamp })
        // Both have toxcore id 1: only Ada's is delivered.
        chat.onReceipt(PK, adasId)
        assertTrue(rows().single().timestamp != 0L)
        assertEquals(0L, rows(OTHER).single().timestamp)
    }

    @Test
    fun `a long message is confirmed by the receipt of its last part`() {
        online()
        val long = "a".repeat(MAX_MESSAGE_LENGTH + 10)
        send(long)
        awaitUntil("both parts to be taken") { awaiting().isNotEmpty() }
        assertEquals(2, sent.size)
        assertEquals(long, sent.joinToString("") { it.second })

        chat.onReceipt(PK, sent[0].third)
        assertEquals(listOf<Delivery?>(Delivery.Sent), states(online = true))
        chat.onReceipt(PK, sent[1].third)
        assertEquals(listOf<Delivery?>(Delivery.Delivered), states(online = true))
    }

    @Test
    fun `going offline before the receipt makes a sent message wait again, and it is sent again later`() {
        online()
        send("are you there?")
        awaitUntil("toxcore to take it") { awaiting().isNotEmpty() }
        val firstId = sent.single().third

        disconnect()
        assertEquals(emptySet(), awaiting())
        assertEquals(listOf<Delivery?>(Delivery.Waiting), states(online = false))
        // toxcore dropped its receipt; a late one with that id, e.g. from a new instance, is not this message.
        chat.onReceipt(PK, firstId)
        assertEquals(0L, rows().single().timestamp)

        connect()
        assertEquals(listOf("are you there?", "are you there?"), sent.map { it.second })
        assertEquals(listOf<Delivery?>(Delivery.Sent), states(online = true))
        chat.onReceipt(PK, sent[1].third)
        assertEquals(listOf<Delivery?>(Delivery.Delivered), states(online = true))
    }

    @Test
    fun `what waits goes out in order when the contact comes online`() {
        for (text in listOf("one", "two", "three")) send(text)
        awaitUntil("all three to be stored") { rows().size == 3 }
        assertEquals(listOf("one", "two", "three"), rows().map { it.message })
        assertEquals(emptyList(), sent.toList())

        connect()
        assertEquals(3, awaiting().size)
        assertEquals(listOf("one", "two", "three"), sent.map { it.second })
        assertEquals(List<Delivery?>(3) { Delivery.Sent }, states(online = true))
    }

    @Test
    fun `messages written while online go out in the order they were written`() {
        online()
        val texts = (1..30).map { "message $it" }
        for (text in texts) send(text)
        awaitUntil("all to be handed over") { awaiting().size == texts.size }
        assertEquals(texts, sent.map { it.second })
        assertEquals(texts, rows().map { it.message })
    }

    @Test
    fun `a message toxcore refuses waits, and so does everything after it`() {
        online()
        graph.tox.refuseMessages = true
        send("first")
        awaitUntil("the message to be stored") { rows().size == 1 }
        assertEquals(listOf<Delivery?>(Delivery.Waiting), states(online = true))

        send("second")
        awaitUntil("the second to be stored") { rows().size == 2 }
        connect()
        // toxcore still refuses: the first stays waiting, and the second is not tried before it.
        assertEquals(emptyList(), sent.toList())
        assertEquals(List<Delivery?>(2) { Delivery.Waiting }, states(online = true))

        graph.tox.refuseMessages = false
        connect()
        assertEquals(2, awaiting().size)
        assertEquals(listOf("first", "second"), sent.map { it.second })
    }

    @Test
    fun `sent counts only while the contact is online, so a new instance does not show old ones as sent`() {
        online()
        send("hello")
        awaitUntil("toxcore to take it") { awaiting().isNotEmpty() }
        // Tox starts again (a new instance) and sets every contact offline; toxcore reports no going offline.
        graph.contactRepository.resetTransientData()
        assertEquals(listOf<Delivery?>(Delivery.Waiting), states(online = false))
    }

    @Test
    fun `the text of a contact request is never shown as delivered, and received messages have no state`() {
        graph.messageRepository.add(Message(PK, "Hi, it's me", Sender.Sent, MessageType.Normal, 0, 100))
        graph.messageRepository.add(Message(PK, "Hi!", Sender.Received, MessageType.Normal, Int.MIN_VALUE, 200))
        assertEquals(listOf(Delivery.Request, null), states(online = true))
        // Nor is it sent again: it went out with the request.
        connect()
        assertEquals(emptyList(), sent.toList())
    }
}
