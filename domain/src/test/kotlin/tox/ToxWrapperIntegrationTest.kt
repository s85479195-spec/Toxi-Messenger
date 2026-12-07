// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.exceptions.ToxFriendAddException
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.domain.wake.MAX_PUSH_URL_BYTES
import im.toxi.domain.wake.PUSH_URL_PACKET_ID
import im.toxi.domain.wake.PushUrlPacket
import im.toxi.domain.wake.readPushUrlPacket
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

private const val TIMEOUT_MS = 60_000L

/**
 * Two real Tox instances on this machine, driven through Toxi's ToxWrapper and
 * event listeners: friend request, acceptance, connection, message, read
 * receipt and name change. They only talk to each other over 127.0.0.1;
 * nothing goes to the public Tox network.
 */
class ToxWrapperIntegrationTest {
    private class Peer {
        val events = ToxEventListener()
        val av = ToxAvEventListener()
        val requests = mutableListOf<Pair<String, String>>()
        val messages = mutableListOf<Triple<String, ToxMessageType, String>>()
        val receipts = mutableListOf<Pair<String, Int>>()
        val names = mutableListOf<Pair<String, String>>()
        val connections = mutableMapOf<String, ConnectionStatus>()
        val unknownFriends = mutableListOf<Int>()
        val losslessPackets = mutableListOf<Pair<String, ByteArray>>()

        init {
            events.friendRequestHandler = { pk, message -> requests.add(pk to message) }
            events.friendMessageHandler = { pk, type, message -> messages.add(Triple(pk, type, message)) }
            events.friendReadReceiptHandler = { pk, id -> receipts.add(pk to id) }
            events.friendNameHandler = { pk, name -> names.add(pk to name) }
            events.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            events.unknownFriendHandler = { unknownFriends.add(it) }
            events.friendLosslessPacketHandler = { pk, data -> losslessPackets.add(pk to data) }
        }

        val tox = ToxWrapper(
            events,
            av,
            SaveOptions(null, udpEnabled = true, ProxyType.None, "", 0, ipv6Enabled = false),
        )
        val publicKey: PublicKey = tox.getPublicKey()
    }

    private lateinit var alice: Peer
    private lateinit var bob: Peer

    @BeforeTest
    fun setUp() {
        NativeTox.assumeAvailable()
        alice = Peer()
        bob = Peer()
        alice.tox.bootstrap("127.0.0.1", bob.tox.getUdpPort(), bob.tox.getDhtId())
        bob.tox.bootstrap("127.0.0.1", alice.tox.getUdpPort(), alice.tox.getDhtId())
    }

    @AfterTest
    fun tearDown() {
        if (::alice.isInitialized) alice.tox.stop()
        if (::bob.isInitialized) bob.tox.stop()
    }

    private fun iterateUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("Timed out waiting for $what")
            alice.tox.iterate()
            bob.tox.iterate()
            Thread.sleep(minOf(alice.tox.iterationInterval(), bob.tox.iterationInterval()))
        }
    }

    private fun Peer.isConnectedTo(other: Peer) =
        connections[other.publicKey.string()]?.let { it != ConnectionStatus.None } == true

    private fun befriend() {
        alice.tox.addContact(bob.tox.getToxId(), "Hi Bob, it's Alice")
        iterateUntil("Bob to get Alice's friend request") { bob.requests.isNotEmpty() }
        assertEquals(listOf(alice.publicKey.string() to "Hi Bob, it's Alice"), bob.requests)

        bob.tox.acceptFriendRequest(PublicKey(bob.requests.single().first))
        iterateUntil("both to connect") { alice.isConnectedTo(bob) && bob.isConnectedTo(alice) }
    }

    @Test
    fun `adding a contact a second time fails with the error that is reported to the user`() {
        alice.tox.addContact(bob.tox.getToxId(), "Hi Bob, it's Alice")

        val refused = assertFailsWith<ToxFriendAddException> {
            alice.tox.addContact(bob.tox.getToxId(), "Hi Bob, it's Alice")
        }
        assertEquals(ToxFriendAddException.Code.ALREADY_SENT, refused.code)
    }

    @Test
    fun `friend request, message and read receipt`() {
        befriend()

        val messageId = alice.tox.sendMessage(bob.publicKey, "Hello from Toxi", MessageType.Normal)
        iterateUntil("Bob to get the message") { bob.messages.isNotEmpty() }
        assertEquals(
            listOf(Triple(alice.publicKey.string(), ToxMessageType.NORMAL, "Hello from Toxi")),
            bob.messages,
        )

        iterateUntil("Alice to get the read receipt") { alice.receipts.isNotEmpty() }
        assertEquals(listOf(bob.publicKey.string() to messageId), alice.receipts)

        val actionId = bob.tox.sendMessage(alice.publicKey, "waves", MessageType.Action)
        iterateUntil("Alice to get the action") { alice.messages.isNotEmpty() }
        assertEquals(listOf(Triple(bob.publicKey.string(), ToxMessageType.ACTION, "waves")), alice.messages)
        iterateUntil("Bob to get the read receipt") { bob.receipts.isNotEmpty() }
        assertEquals(listOf(alice.publicKey.string() to actionId), bob.receipts)

        assertTrue(alice.unknownFriends.isEmpty() && bob.unknownFriends.isEmpty())
    }

    @Test
    fun `name changes reach the friend`() {
        befriend()

        alice.tox.setName("Alice ✓")
        iterateUntil("Bob to see Alice's name") { bob.names.any { it.second == "Alice ✓" } }
        assertEquals(alice.publicKey.string(), bob.names.last().first)
    }

    @Test
    fun `contacts survive a save and reload`() {
        befriend()

        val saved = alice.tox.getSaveData()
        val reloaded = ToxWrapper(
            ToxEventListener(),
            ToxAvEventListener(),
            SaveOptions(saved, udpEnabled = true, ProxyType.None, "", 0, ipv6Enabled = false),
        )
        try {
            assertEquals(alice.publicKey, reloaded.getPublicKey())
            assertEquals(listOf(bob.publicKey), reloaded.getContacts().map { it.first })
        } finally {
            reloaded.stop()
        }
    }

    @Test
    fun `a push URL in lossless packet 181 reaches the friend as it was sent, and so does its withdrawal`() {
        befriend()
        val id = PUSH_URL_PACKET_ID.toByte()
        val url = "https://push.example/up?token=" + "x".repeat(MAX_PUSH_URL_BYTES - 30)
        assertEquals(MAX_PUSH_URL_BYTES, url.length)

        assertEquals(
            CustomPacketError.Success,
            alice.tox.sendLosslessPacket(bob.publicKey, byteArrayOf(id) + url.toByteArray()),
        )
        iterateUntil("Bob to get the push URL") { bob.losslessPackets.isNotEmpty() }
        assertEquals(alice.publicKey.string(), bob.losslessPackets.single().first)
        assertEquals(PushUrlPacket.Offered(url), readPushUrlPacket(bob.losslessPackets.single().second))

        assertEquals(CustomPacketError.Success, alice.tox.sendLosslessPacket(bob.publicKey, byteArrayOf(id)))
        iterateUntil("Bob to get the withdrawal") { bob.losslessPackets.size == 2 }
        assertEquals(PushUrlPacket.Withdrawn, readPushUrlPacket(bob.losslessPackets[1].second))
    }
}
