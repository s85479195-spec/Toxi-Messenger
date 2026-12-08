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
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.GroupCapabilities
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupPeerCapabilities
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.ToxEventListener
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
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
 * Three real toxcore instances on this machine, each with Toxi's Tox, GroupManager and its own database in
 * memory, wired as in the app, reaching each other over 127.0.0.1 only. The founder makes a moderator, the
 * moderator silences and kicks a user, the founder's settings reach the others, and ignoring works on one
 * device; the test reads what ended up in each database.
 */
@RunWith(AndroidJUnit4::class)
// Like every test on real toxcore: libtox4j-c is loaded into the class loader of the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupModerationIntegrationTest {
    private class Side(val name: String) {
        val graph = TestGraph()
        val listener = ToxEventListener()
        val requests = CopyOnWriteArrayList<String>()
        val connections = ConcurrentHashMap<String, ConnectionStatus>()

        init {
            listener.friendRequestHandler = { pk, _ -> requests += pk }
            listener.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            graph.groupManager.attach(listener)
        }

        val manager get() = graph.groupManager
        val publicKey: PublicKey get() = graph.tox.publicKey
        fun node() = BootstrapNode("127.0.0.1", graph.tox.udpPort(), PublicKey.fromBytes(graph.tox.dhtId()))
        fun isConnectedTo(other: Side) = connections[other.publicKey.string()].let {
            it != null && it != ConnectionStatus.None
        }

        fun group(chatId: ChatId): GroupChat = graph.groupRepository.find(chatId.string())!!
        fun groupKey(chatId: ChatId) = PublicKey(group(chatId).selfPublicKey)
        fun peers(chatId: ChatId): List<GroupPeer> =
            runBlocking { graph.groupRepository.getPeers(chatId.string()).first() }

        fun peer(chatId: ChatId, other: Side): GroupPeer? =
            graph.groupRepository.findPeer(chatId.string(), other.group(chatId).selfPublicKey)

        fun messages(chatId: ChatId): List<String> =
            runBlocking { graph.groupMessageRepository.get(chatId.string()).first() }.map { it.message }
    }

    private val alice = Side("Alice")
    private val bob = Side("Bob")
    private val carol = Side("Carol")
    private val sides = listOf(alice, bob, carol)

    @After
    fun tearDown() {
        sides.reversed().forEach { it.graph.close() }
    }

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

    private fun startAll() {
        for (side in sides) side.graph.startTox(side.listener, udpEnabled = true)
        for (side in sides) {
            side.graph.bootstrapNodes += sides.filter { it != side }.map { it.node() }
            side.graph.tox.isBootstrapNeeded = true
        }
    }

    private fun befriend(a: Side, b: Side) {
        a.graph.tox.addContact(b.graph.tox.toxId, "Hallo")
        awaitUntil("${b.name} to get the friend request") { a.publicKey.string() in b.requests }
        b.graph.tox.acceptFriendRequest(a.publicKey)
        awaitUntil("${a.name} and ${b.name} to connect") { a.isConnectedTo(b) && b.isConnectedTo(a) }
    }

    /** Alice founds a private group, Bob and Carol accept her invites, and every database has the other two. */
    private fun group(): ChatId {
        befriend(alice, bob)
        befriend(alice, carol)
        val chatId = runBlocking { alice.manager.create("Verwaltung", GroupPrivacy.Private, "Alice") }.value()
        for (side in listOf(bob, carol)) {
            runBlocking { alice.manager.invite(chatId, side.publicKey) }.value()
            awaitUntil("${side.name} to get the invite") {
                runBlocking { side.graph.groupInviteRepository.getAll().first() }.isNotEmpty()
            }
            val invite = runBlocking { side.graph.groupInviteRepository.getAll().first() }.single()
            runBlocking { side.manager.acceptInvite(invite.id, side.name) }.value()
        }
        awaitUntil("everyone to see the other two") {
            sides.all { side -> runCatching { side.peers(chatId).count { it.online } == 2 }.getOrDefault(false) }
        }
        return chatId
    }

    @Test
    fun `founder, moderator and user, with roles, voice state, kick, settings and ignoring, in every database`() {
        startAll()
        val chatId = group()
        val bobKey = bob.groupKey(chatId)
        val carolKey = carol.groupKey(chatId)
        val aliceKey = alice.groupKey(chatId)
        val noPermission = GroupResult.Failed(GroupFailure.NoPermission)

        // Bob, a user, may not give roles; Toxi refuses before toxcore.
        assertEquals(noPermission, runBlocking { bob.manager.setRole(chatId, carolKey, GroupRole.Observer) })

        // The founder makes Bob moderator: her database at once, Bob's own role and Carol's by toxcore's events.
        runBlocking { alice.manager.setRole(chatId, bobKey, GroupRole.Moderator) }.value()
        assertEquals(GroupRole.Moderator, alice.peer(chatId, bob)!!.role)
        awaitUntil("Bob's own role and Carol's view of him to be moderator") {
            bob.group(chatId).selfRole == GroupRole.Moderator && carol.peer(chatId, bob)?.role == GroupRole.Moderator
        }

        // Voice state "moderators": the user Carol may not speak, the moderator Bob may.
        runBlocking { alice.manager.setVoice(chatId, GroupVoice.Moderators) }.value()
        awaitUntil("Bob and Carol to have the voice state") {
            listOf(bob, carol).all { it.group(chatId).voice == GroupVoice.Moderators }
        }
        assertEquals(false, GroupCapabilities.of(carol.group(chatId)).sendMessage)
        assertEquals(noPermission, runBlocking { carol.manager.sendMessage(chatId, "darf ich?") })
        runBlocking { bob.manager.sendMessage(chatId, "Bob spricht") }.value()
        awaitUntil("Alice and Carol to get Bob's message") {
            listOf(alice, carol).all { "Bob spricht" in it.messages(chatId) }
        }
        assertEquals(listOf("Bob spricht"), carol.messages(chatId))

        // The moderator makes Carol an observer: she may send nothing, not even privately.
        runBlocking { bob.manager.setRole(chatId, carolKey, GroupRole.Observer) }.value()
        awaitUntil("Carol's own role and Alice's view of her to be observer") {
            carol.group(chatId).selfRole == GroupRole.Observer &&
                alice.peer(chatId, carol)?.role == GroupRole.Observer
        }
        val onAlice = GroupPeerCapabilities.of(carol.group(chatId), carol.peer(chatId, alice)!!)
        assertEquals(false to false, onAlice.sendPrivateMessage to onAlice.kick)
        assertEquals(noPermission, runBlocking { carol.manager.sendPrivateMessage(chatId, aliceKey, "psst") })
        // A moderator may not touch the founder.
        assertEquals(noPermission, runBlocking { bob.manager.kick(chatId, aliceKey) })

        // The moderator kicks Carol: toxcore makes her a user first. She is disconnected for that reason, and
        // gone for the others.
        runBlocking { bob.manager.kick(chatId, carolKey) }.value()
        with(bob.peer(chatId, carol)!!) { assertEquals(false to GroupRole.User, online to role) }
        awaitUntil("Carol to be kicked and Alice to see her go") {
            carol.group(chatId).disconnectReason == GroupDisconnectReason.Kicked &&
                alice.peer(chatId, carol)?.online == false
        }
        with(carol.group(chatId)) {
            assertEquals(GroupConnection.Disconnected, connection)
            assertEquals(GroupCapabilities(false, false, false, false, false, true), GroupCapabilities.of(this))
        }
        assertEquals(emptyList(), carol.peers(chatId).filter { it.online })

        // The founder's settings reach Bob's database; Bob, a moderator, may not change them.
        runBlocking {
            alice.manager.setTopicLock(chatId, false).value()
            alice.manager.setPassword(chatId, "geheim").value()
            alice.manager.setPeerLimit(chatId, 5).value()
        }
        awaitUntil("Bob to have topic lock, password and peer limit") {
            with(bob.group(chatId)) { !topicLocked && hasPassword && peerLimit == 5 }
        }
        assertEquals(GroupResult.Done("geheim"), runBlocking { bob.manager.password(chatId) })
        assertEquals(noPermission, runBlocking { bob.manager.setPeerLimit(chatId, 50) })

        // Bob ignores Alice: her message is not in his database, the one after he stopped is. Messages arrive in
        // order, so the first one was dropped, not late.
        runBlocking { bob.manager.setIgnored(chatId, aliceKey, true) }.value()
        assertEquals(setOf(aliceKey), runBlocking { bob.manager.ignored(chatId).first() })
        runBlocking { alice.manager.sendMessage(chatId, "ignoriert") }.value()
        Thread.sleep(2_000)
        runBlocking { bob.manager.setIgnored(chatId, aliceKey, false) }.value()
        runBlocking { alice.manager.sendMessage(chatId, "gehört") }.value()
        awaitUntil("Bob to get Alice's second message") { "gehört" in bob.messages(chatId) }
        assertEquals(listOf("Bob spricht", "gehört"), bob.messages(chatId))
    }
}
