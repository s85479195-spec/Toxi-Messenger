// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.group

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.ToxEventListener
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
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
 * Two real toxcore instances on this machine, each with Toxi's Tox, GroupManager and its own database in
 * memory, wired as in the app. They reach each other over 127.0.0.1 only. A group goes from creating it to
 * messages and back after a restart, and the test reads what ended up in both databases.
 */
@RunWith(AndroidJUnit4::class)
// The JVM loads libtox4j-c into one class loader only, and Robolectric gives each graphics mode its own:
// like every other test on real toxcore, this one runs in the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupIntegrationTest {
    private class Side {
        val graph = TestGraph()
        val listener = ToxEventListener()
        val requests = CopyOnWriteArrayList<String>()
        val connections = ConcurrentHashMap<String, ConnectionStatus>()

        init {
            listener.friendRequestHandler = { pk, _ -> requests += pk }
            listener.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            graph.groupManager.attach(listener)
        }

        val publicKey: PublicKey get() = graph.tox.publicKey
        fun node() = BootstrapNode("127.0.0.1", graph.tox.udpPort(), PublicKey.fromBytes(graph.tox.dhtId()))

        fun isConnectedTo(other: Side) = connections[other.publicKey.string()].let {
            it != null && it != ConnectionStatus.None
        }

        fun group(chatId: ChatId): GroupChat? = graph.groupRepository.find(chatId.string())
        fun groups(): List<GroupChat> = runBlocking { graph.groupRepository.getAll().first() }
        fun peers(chatId: ChatId): List<GroupPeer> =
            runBlocking { graph.groupRepository.getPeers(chatId.string()).first() }
        fun messages(chatId: ChatId): List<GroupMessage> =
            runBlocking { graph.groupMessageRepository.get(chatId.string()).first() }
    }

    private val alice = Side()
    private val bob = Side()

    @After
    fun tearDown() {
        bob.graph.close()
        alice.graph.close()
    }

    /** Lets the main thread and the instances run until [condition] holds, longer than TestGraph allows. */
    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + Duration.ofMillis(TIMEOUT_MS).toNanos()
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out waiting for: $what" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(POLL_MS))
            Thread.sleep(POLL_MS)
        }
    }

    private fun <T> GroupResult<T>.value(): T = when (this) {
        is GroupResult.Done -> value
        is GroupResult.Failed -> error("Failed: $failure")
    }

    private fun GroupMessage.summary() = listOf(sender, peerPublicKey, peerName, isPrivate, type, message)

    private fun startBoth() {
        alice.graph.startTox(alice.listener, udpEnabled = true)
        bob.graph.startTox(bob.listener, udpEnabled = true)
        alice.graph.bootstrapNodes += bob.node()
        bob.graph.bootstrapNodes += alice.node()
        alice.graph.tox.isBootstrapNeeded = true
        bob.graph.tox.isBootstrapNeeded = true
    }

    private fun befriend() {
        alice.graph.tox.addContact(bob.graph.tox.toxId, "Hallo Bob")
        awaitUntil("Bob to get Alice's friend request") { bob.requests.isNotEmpty() }
        bob.graph.tox.acceptFriendRequest(alice.publicKey)
        awaitUntil("both to connect") { alice.isConnectedTo(bob) && bob.isConnectedTo(alice) }
    }

    @Test
    fun `a group from creating it to messages, in both databases, and matched by chat ID after a restart`() {
        startBoth()
        befriend()

        // Alice founds a private group and invites Bob.
        val chatId = runBlocking { alice.graph.groupManager.create("Toxi-Test", GroupPrivacy.Private, "Alice") }
            .value()
        with(alice.group(chatId)!!) {
            assertEquals("Toxi-Test" to GroupRole.Founder, name to selfRole)
            assertEquals(GroupMembership.Member to GroupConnection.Connected, membership to connection)
        }
        runBlocking { alice.graph.groupManager.invite(chatId, bob.publicKey) }.value()

        // Bob gets the invite, from Alice, and accepts it.
        awaitUntil("Bob to get the invite") {
            runBlocking { bob.graph.groupInviteRepository.getAll().first() }.isNotEmpty()
        }
        val invite = runBlocking { bob.graph.groupInviteRepository.getAll().first() }.single()
        assertEquals(alice.publicKey.string() to "Toxi-Test", invite.friendPublicKey to invite.groupName)
        assertEquals(chatId, runBlocking { bob.graph.groupManager.acceptInvite(invite.id, "Bob") }.value())
        assertEquals(emptyList(), runBlocking { bob.graph.groupInviteRepository.getAll().first() })

        // Both see each other: Bob synced (self join) and has Alice as founder, Alice has Bob.
        awaitUntil("Bob to sync with the group and see Alice") {
            bob.group(chatId)?.connection == GroupConnection.Connected && bob.peers(chatId).any { it.online }
        }
        awaitUntil("Alice to see Bob") { alice.peers(chatId).any { it.online } }
        val bobsGroup = bob.group(chatId)!!
        val alicesGroup = alice.group(chatId)!!
        assertEquals("Toxi-Test" to GroupRole.User, bobsGroup.name to bobsGroup.selfRole)
        val aliceSeenByBob = bob.peers(chatId).single()
        assertEquals(
            listOf(alicesGroup.selfPublicKey, "Alice", GroupRole.Founder),
            listOf(aliceSeenByBob.publicKey, aliceSeenByBob.name, aliceSeenByBob.role),
        )
        val bobSeenByAlice = alice.peers(chatId).single()
        assertEquals(bobsGroup.selfPublicKey to "Bob", bobSeenByAlice.publicKey to bobSeenByAlice.name)
        // The group keys are not the Tox keys.
        assertNotEquals(alice.publicKey.string(), alicesGroup.selfPublicKey)

        // A message to the group, and a private message back.
        runBlocking { alice.graph.groupManager.sendMessage(chatId, "Hallo Gruppe ✓") }.value()
        awaitUntil("Bob to get the message") { bob.messages(chatId).isNotEmpty() }
        val sent = alice.messages(chatId).single()
        val received = bob.messages(chatId).single()
        assertEquals(
            listOf(Sender.Sent, null, "", false, MessageType.Normal, "Hallo Gruppe ✓"),
            sent.summary(),
        )
        assertEquals(
            listOf(Sender.Received, alicesGroup.selfPublicKey, "Alice", false, MessageType.Normal, "Hallo Gruppe ✓"),
            received.summary(),
        )
        // The message ID is the sender's, the same on both sides.
        assertEquals(sent.messageId, received.messageId)

        val toAlice = PublicKey(alicesGroup.selfPublicKey)
        runBlocking { bob.graph.groupManager.sendPrivateMessage(chatId, toAlice, "winkt", MessageType.Action) }.value()
        awaitUntil("Alice to get the private message") { alice.messages(chatId).size == 2 }
        val private = alice.messages(chatId).last()
        assertEquals(
            listOf(Sender.Received, bobsGroup.selfPublicKey, "Bob", true, MessageType.Action, "winkt"),
            private.summary(),
        )
        assertEquals(bob.messages(chatId).last().messageId, private.messageId)

        // The founder's topic reaches Bob's database.
        runBlocking { alice.graph.groupManager.setTopic(chatId, "Thema") }.value()
        awaitUntil("Bob to get the topic") { bob.group(chatId)!!.topic == "Thema" }

        // Alice's app restarts: toxcore loads the group from the profile, Toxi finds it by its chat ID, and
        // the two find each other again.
        val saved = runBlocking {
            alice.graph.tox.stop().join()
            alice.graph.saveManager.load(alice.publicKey)!!
        }
        alice.graph.tox.isBootstrapNeeded = true
        alice.graph.startTox(alice.listener, udpEnabled = true, saveData = saved)
        awaitUntil("Alice to see Bob in the group again") {
            alice.group(chatId)?.connection == GroupConnection.Connected && alice.peers(chatId).any { it.online }
        }
        assertEquals(listOf(chatId.string()), alice.groups().map { it.chatId })
        with(alice.group(chatId)!!) {
            assertEquals(GroupMembership.Member, membership)
            assertEquals(alicesGroup.selfPublicKey to GroupRole.Founder, selfPublicKey to selfRole)
            assertEquals("Thema", topic)
        }
        assertEquals(listOf(bobsGroup.selfPublicKey), alice.peers(chatId).map { it.publicKey })
        assertEquals(2, alice.messages(chatId).size)
    }
}
