// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.design.Delivery
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.Message
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.AddContactResult
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.ToxEventListener
import java.time.Duration
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val POLL_MS = 20L
private const val TIMEOUT_MS = 90_000L

/**
 * The states of own messages on two real toxcore instances that reach each other over 127.0.0.1, wired as in the
 * app ([im.toxi.app.tox.EventListenerCallbacks]): a message to Bob while he is online is delivered by the receipt
 * of his client; while he is offline (his Tox ended) a message waits and toxcore never sees it; when he is back
 * (a new instance of the same profile) it goes out and is delivered, once.
 */
@RunWith(AndroidJUnit4::class)
// libtox4j-c is loaded into the NATIVE sandbox only; see GroupIntegrationTest.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeliveryFlowTest {
    private class Side {
        val graph = TestGraph()
        val listener = ToxEventListener()

        init {
            graph.eventListenerCallbacks.setUp(listener)
            graph.startTox(listener, udpEnabled = true)
        }

        val publicKey: PublicKey get() = graph.tox.publicKey
        fun node() = BootstrapNode("127.0.0.1", graph.tox.udpPort(), PublicKey.fromBytes(graph.tox.dhtId()))
        fun messages(with: Side): List<Message> =
            runBlocking { graph.db.messageDao().load(with.publicKey.string()).first() }.sortedBy { it.id }

        fun isOnline(other: Side): Boolean =
            runBlocking { graph.contactRepository.get(other.publicKey.string()).first() }
                ?.connectionStatus.let { it != null && it != ConnectionStatus.None }

        /** What the chat with [other] shows for each own message. */
        fun states(other: Side): List<Delivery?> {
            val awaiting = runBlocking { graph.chatManager.awaitingReceipt(other.publicKey).first() }
            return messages(other).map { deliveryOf(it, awaiting, isOnline(other)) }
        }
    }

    private val alice = Side()
    private val bob = Side()

    @After
    fun tearDown() {
        bob.graph.close()
        alice.graph.close()
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + Duration.ofMillis(TIMEOUT_MS).toNanos()
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out waiting for: $what" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(POLL_MS))
            Thread.sleep(POLL_MS)
        }
    }

    private fun introduce() {
        alice.graph.bootstrapNodes.apply {
            clear()
            add(bob.node())
        }
        bob.graph.bootstrapNodes.apply {
            clear()
            add(alice.node())
        }
        alice.graph.tox.isBootstrapNeeded = true
        bob.graph.tox.isBootstrapNeeded = true
    }

    @Test
    fun `delivered while online, waiting while offline, delivered once when back`() {
        introduce()
        val request = runBlocking { alice.graph.contactManager.add(bob.graph.tox.toxId, "Hallo Bob") }
        assertEquals(AddContactResult.Added, request)
        awaitUntil("Bob to get Alice's request") {
            runBlocking { bob.graph.friendRequestRepository.getAll().first() }.isNotEmpty()
        }
        bob.graph.tox.acceptFriendRequest(alice.publicKey)
        bob.graph.contactRepository.add(Contact(alice.publicKey.string()))
        awaitUntil("both to be online for each other") { alice.isOnline(bob) && bob.isOnline(alice) }

        // Online: toxcore takes the message and Bob's client confirms it.
        alice.graph.chatManager.sendMessage(bob.publicKey, "Erste Nachricht")
        awaitUntil("the first message to be delivered") { alice.states(bob) == listOf(Delivery.Delivered) }
        awaitUntil("Bob to have it") { bob.messages(alice).map { it.message } == listOf("Erste Nachricht") }

        // Bob's Tox ends: Alice's toxcore reports him offline, and a new message waits on her device.
        val bobsProfile = runBlocking {
            bob.graph.tox.stop().join()
            // In the clear: the file on disk is protected by Bob's (test) keystore since T3b.
            bob.graph.savedProfile()
        }
        awaitUntil("Alice to see Bob go offline") { !alice.isOnline(bob) }
        alice.graph.chatManager.sendMessage(bob.publicKey, "Bist du da?")
        awaitUntil("the second message to be stored") { alice.messages(bob).size == 2 }
        assertEquals(listOf(Delivery.Delivered, Delivery.Waiting), alice.states(bob))

        // Bob is back, with a new instance of his profile: the waiting message goes out and is confirmed.
        bob.graph.startTox(bob.listener, udpEnabled = true, saveData = bobsProfile)
        introduce()
        awaitUntil("the second message to be delivered") {
            alice.states(bob) == listOf(Delivery.Delivered, Delivery.Delivered)
        }
        awaitUntil("Bob to have both") { bob.messages(alice).size == 2 }
        assertEquals(listOf("Erste Nachricht", "Bist du da?"), bob.messages(alice).map { it.message })
        assertEquals(listOf(Sender.Received, Sender.Received), bob.messages(alice).map { it.sender })
        assertEquals(emptySet(), runBlocking { alice.graph.chatManager.awaitingReceipt(bob.publicKey).first() })
    }
}
