// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.ToxEventListener
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val POLL_MS = 20L
private const val TIMEOUT_MS = 90_000L
private val DONE = GroupResult.Done(Unit)

/**
 * The group info's view model and what its screen shows ([groupInfoState]) on real toxcore instances that reach
 * each other over 127.0.0.1 only, each with its own database in memory. The founder gives roles and changes the
 * group's settings from her info, and the others see the role, what it allows and the settings; an ignore holds
 * through disconnecting, connecting again and a restart of the app; a member removed from a private group can
 * connect again without a new invite.
 */
@RunWith(AndroidJUnit4::class)
// Like every test on real toxcore: libtox4j-c is loaded into the class loader of the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupModerationFlowTest {
    private class Side(val name: String) {
        val graph = TestGraph()
        private val requests = CopyOnWriteArrayList<String>()
        private val connections = ConcurrentHashMap<String, ConnectionStatus>()
        private val models = ArrayList<ViewModel>()
        val listed = AtomicBoolean(false)

        /** Replaced by [restart], as a new start of the app makes a new one. */
        var manager: GroupManager = graph.groupManager
            private set

        init {
            graph.startTox(wired(ToxEventListener()), udpEnabled = true)
        }

        private fun wired(listener: ToxEventListener) = listener.apply {
            friendRequestHandler = { pk, _ -> requests += pk }
            friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            manager.attach(this)
            // Tox reports its groups from a coroutine after the start; see GroupViewModelsTest.
            val reconcile = groupListHandler
            groupListHandler = {
                reconcile(it)
                listed.set(true)
            }
        }

        /**
         * Like the app starting again: toxcore from the profile written last, and a new GroupManager over the same
         * database, which knows only what is stored.
         */
        fun restart() {
            runBlocking { graph.tox.stop().join() }
            listed.set(false)
            connections.clear()
            manager = GroupManager(
                graph.scope,
                graph.groupRepository,
                graph.groupMessageRepository,
                graph.groupInviteRepository,
                graph.tox,
            )
            graph.startTox(wired(ToxEventListener()), udpEnabled = true, saveData = graph.saveManager.saves.last())
            graph.tox.isBootstrapNeeded = true
        }

        val publicKey: PublicKey get() = graph.tox.publicKey
        fun node() = BootstrapNode("127.0.0.1", graph.tox.udpPort(), PublicKey.fromBytes(graph.tox.dhtId()))
        fun hasRequestFrom(other: Side) = other.publicKey.string() in requests
        fun isConnectedTo(other: Side) = connections[other.publicKey.string()].let {
            it != null && it != ConnectionStatus.None
        }

        fun group(chatId: ChatId): GroupChat = checkNotNull(graph.groupRepository.find(chatId.string()))
        fun key(chatId: ChatId): String = group(chatId).selfPublicKey
        fun peers(chatId: ChatId): List<GroupPeer> =
            runBlocking { graph.groupRepository.getPeers(chatId.string()).first() }

        fun sees(chatId: ChatId, other: Side): Boolean =
            graph.groupRepository.findPeer(chatId.string(), other.key(chatId))?.online == true

        fun roleOf(chatId: ChatId, other: Side): GroupRole? =
            graph.groupRepository.findPeer(chatId.string(), other.key(chatId))?.role

        fun messages(chatId: ChatId): List<String> =
            runBlocking { graph.groupMessageRepository.get(chatId.string()).first() }.map { it.message }

        fun info(chatId: ChatId) = GroupInfoViewModel(manager, graph.groupRepository, graph.contactManager, graph.scope)
            .also { models += it }
            .apply { setGroup(chatId) }

        /** What the info screen shows, from what is stored, as GroupInfoFragment makes it. */
        fun screen(chatId: ChatId): GroupInfoState = groupInfoState(
            group(chatId),
            peers(chatId),
            runBlocking { manager.ignored(chatId).first() }.mapTo(HashSet()) { it.string() },
            emptyList(),
            unnamedGroup = { "?" },
            unnamedMember = "?",
        )

        fun row(chatId: ChatId, other: Side): MemberRow =
            screen(chatId).members.single { it.publicKey == other.key(chatId) }

        fun close() = graph.close(*models.map { it.viewModelScope.coroutineContext.job }.toTypedArray())
    }

    private val sides = ArrayList<Side>()

    private fun side(name: String) = Side(name).also { sides += it }

    @After
    fun tearDown() {
        sides.reversed().forEach { it.close() }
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

    /** Every side bootstraps from the others, on this machine only. */
    private fun bootstrap() {
        awaitUntil("everyone to report their groups") { sides.all { it.listed.get() } }
        for (side in sides) {
            side.graph.bootstrapNodes += sides.filter { it != side }.map { it.node() }
            side.graph.tox.isBootstrapNeeded = true
        }
    }

    private fun befriend(a: Side, b: Side) {
        a.graph.tox.addContact(b.graph.tox.toxId, "Hallo")
        awaitUntil("${b.name} to get the friend request") { b.hasRequestFrom(a) }
        b.graph.tox.acceptFriendRequest(a.publicKey)
        awaitUntil("${a.name} and ${b.name} to connect") { a.isConnectedTo(b) && b.isConnectedTo(a) }
    }

    /** [founder] founds a private group and invites the [others] from its info; each accepts. */
    private fun group(founder: Side, vararg others: Side): ChatId {
        bootstrap()
        for (other in others) befriend(founder, other)
        val chatId = runBlocking { founder.manager.create("Vogelschau", GroupPrivacy.Private, founder.name) }.value()
        val info = founder.info(chatId)
        for (other in others) {
            assertEquals(DONE, runBlocking { info.invite(other.publicKey.string()) })
            awaitUntil("${other.name} to get the invite") {
                runBlocking { other.graph.groupInviteRepository.getAll().first() }.isNotEmpty()
            }
            val invite = runBlocking { other.graph.groupInviteRepository.getAll().first() }.single()
            runBlocking { other.manager.acceptInvite(invite.id, other.name) }.value()
        }
        val everyone = listOf(founder) + others
        awaitUntil("everyone to see the others") {
            everyone.all { side ->
                everyone.filter { it != side }.all { runCatching { side.sees(chatId, it) }.getOrDefault(false) }
            }
        }
        return chatId
    }

    @Test
    fun `roles and settings given from the founder's info reach the others, with what they allow`() {
        val alice = side("Alice")
        val bob = side("Bob")
        val carol = side("Carol")
        val chatId = group(alice, bob, carol)
        val alicesInfo = alice.info(chatId)
        val bobsInfo = bob.info(chatId)
        val carolsInfo = carol.info(chatId)
        val bobKey = bob.key(chatId)
        val carolKey = carol.key(chatId)
        val noPermission = GroupResult.Failed(GroupFailure.NoPermission)

        // The founder may make Bob moderator or observer, and remove him; Bob, a member, gets none of that, nor
        // the topic, which toxcore locks in a new group, nor the settings.
        with(alice.row(chatId, bob)) {
            assertEquals(setOf(GroupRole.Moderator, GroupRole.Observer), roles)
            assertTrue(canKick && canWritePrivately && canIgnore)
        }
        with(bob.screen(chatId)) {
            assertTrue(topicLocked)
            assertFalse(canSetTopic || canChangeSettings || settingsNeedConnection)
            assertTrue(members.none { it.canKick || it.roles.isNotEmpty() })
        }

        // Alice makes Bob moderator: Bob's own role and Carol's view of him follow by toxcore's events.
        assertEquals(DONE, runBlocking { alicesInfo.setRole(bobKey, GroupRole.Moderator) })
        awaitUntil("Bob to be moderator, for himself and for Carol") {
            bob.group(chatId).selfRole == GroupRole.Moderator && carol.roleOf(chatId, bob) == GroupRole.Moderator
        }
        // Now Bob's info offers him the locked topic, and for Carol what a moderator may do, nothing for Alice.
        with(bob.screen(chatId)) {
            assertTrue(canSetTopic)
            assertFalse(canChangeSettings)
        }
        with(bob.row(chatId, carol)) {
            assertEquals(setOf(GroupRole.Observer), roles)
            assertTrue(canKick)
        }
        with(bob.row(chatId, alice)) { assertFalse(canKick || roles.isNotEmpty()) }

        // Bob sets the topic; Carol, a member, may not while it is locked, and toxcore refuses her too.
        assertEquals(DONE, runBlocking { bobsInfo.setTopic("Nur Reiher") })
        awaitUntil("everyone to have Bob's topic") { sides.all { it.group(chatId).topic == "Nur Reiher" } }
        assertFalse(carol.screen(chatId).canSetTopic)
        assertEquals(noPermission, runBlocking { carolsInfo.setTopic("Enten") })

        // Bob makes Carol an observer: she writes to nobody now, and her info offers it for nobody.
        assertEquals(DONE, runBlocking { bobsInfo.setRole(carolKey, GroupRole.Observer) })
        awaitUntil("Carol to be observer, for herself and for Alice") {
            carol.group(chatId).selfRole == GroupRole.Observer && alice.roleOf(chatId, carol) == GroupRole.Observer
        }
        assertEquals(SendBlock.Observer, sendBlockOf(carol.group(chatId), null))
        assertTrue(carol.screen(chatId).members.none { it.canWritePrivately })
        assertEquals(noPermission, runBlocking { carol.manager.sendMessage(chatId, "darf ich?") })
        val again = runBlocking { bobsInfo.setRole(carolKey, GroupRole.Observer) }
        assertEquals(GroupResult.Failed(GroupFailure.SameRole), again)
        // Alice makes her a member again.
        assertEquals(DONE, runBlocking { alicesInfo.setRole(carolKey, GroupRole.User) })
        awaitUntil("Carol to be a member again, also for Bob") {
            carol.group(chatId).selfRole == GroupRole.User && bob.roleOf(chatId, carol) == GroupRole.User
        }

        // Alice's settings reach Bob's and Carol's info, which show them without controls.
        assertEquals(GroupResult.Failed(GroupFailure.BadPeerLimit), runBlocking { alicesInfo.setPeerLimit(0) })
        for (change in listOf<suspend () -> GroupResult<Unit>>(
            { alicesInfo.setTopicLock(false) },
            { alicesInfo.setVoice(GroupVoice.Moderators) },
            { alicesInfo.setPeerLimit(10) },
            { alicesInfo.setPassword("geheim") },
            { alicesInfo.setPrivacy(GroupPrivacy.Public) },
        )) {
            assertEquals(DONE, runBlocking { change() })
        }
        awaitUntil("Bob and Carol to have Alice's settings") {
            listOf(bob, carol).all {
                with(it.group(chatId)) {
                    !topicLocked && voice == GroupVoice.Moderators && peerLimit == 10 && hasPassword &&
                        privacy == GroupPrivacy.Public
                }
            }
        }
        with(carol.screen(chatId)) {
            // Unlocked, a member may set the topic, but only moderators may write to the group.
            assertTrue(canSetTopic)
            assertFalse(canChangeSettings)
            assertEquals(
                listOf(false, GroupVoice.Moderators, 10, true),
                listOf(topicLocked, voice, peerLimit, hasPassword),
            )
        }
        assertEquals(SendBlock.ModeratorsOnly, sendBlockOf(carol.group(chatId), null))
        assertEquals(noPermission, runBlocking { bobsInfo.setPeerLimit(20) })

        // Back to private, without a password.
        assertEquals(DONE, runBlocking { alicesInfo.setPassword(null) })
        assertEquals(DONE, runBlocking { alicesInfo.setPrivacy(GroupPrivacy.Private) })
        awaitUntil("Bob and Carol to have it") {
            listOf(bob, carol).all { with(it.group(chatId)) { !hasPassword && privacy == GroupPrivacy.Private } }
        }
    }

    @Test
    fun `an ignore holds through disconnecting, connecting again and a restart of the app`() {
        val alice = side("Alice")
        val bob = side("Bob")
        val chatId = group(alice, bob)
        val aliceKey = alice.key(chatId)

        assertEquals(DONE, runBlocking { bob.info(chatId).setIgnored(aliceKey, true) })
        assertTrue(bob.row(chatId, alice).ignored)

        // Bob disconnects from the info: Alice sees him go, his info offers to connect again, which brings both
        // back to each other.
        val bobsInfo = bob.info(chatId)
        assertEquals(DONE, runBlocking { bobsInfo.disconnect() })
        with(bob.screen(chatId)) {
            assertEquals(GroupStatus.Disconnected, status)
            assertTrue(canReconnect)
            assertFalse(canDisconnect || canInvite)
        }
        awaitUntil("Alice to see Bob go") { !alice.sees(chatId, bob) }
        val saves = bob.graph.saveManager.saves.size
        assertEquals(DONE, runBlocking { bobsInfo.reconnect() })
        awaitUntil("Bob and Alice to see each other again") {
            bob.group(chatId).connection == GroupConnection.Connected && bob.sees(chatId, alice) &&
                alice.sees(chatId, bob)
        }
        assertTrue(bob.row(chatId, alice).ignored)

        // The profile is written with the peers soon after they joined; then the app starts again.
        awaitUntil("Bob's profile to be written with Alice in the group") { bob.graph.saveManager.saves.size > saves }
        bob.restart()
        awaitUntil("Bob and Alice to see each other after the restart") {
            bob.listed.get() && bob.group(chatId).connection == GroupConnection.Connected &&
                bob.sees(chatId, alice) && alice.sees(chatId, bob)
        }
        assertEquals(setOf(PublicKey(aliceKey)), runBlocking { bob.manager.ignored(chatId).first() })
        assertTrue(bob.row(chatId, alice).ignored)

        // What Alice writes now does not reach Bob; once he stops ignoring her, the next one does. A sender's
        // messages arrive in order, so the first was dropped, not late.
        runBlocking { alice.manager.sendMessage(chatId, "ignoriert") }.value()
        Thread.sleep(2_000)
        assertEquals(DONE, runBlocking { bob.info(chatId).setIgnored(aliceKey, false) })
        runBlocking { alice.manager.sendMessage(chatId, "gehört") }.value()
        awaitUntil("Bob to get Alice's second message") { "gehört" in bob.messages(chatId) }
        assertEquals(listOf("gehört"), bob.messages(chatId))
        assertFalse(bob.row(chatId, alice).ignored)
    }

    @Test
    fun `a member removed from a private group can connect again without a new invite`() {
        val alice = side("Alice")
        val bob = side("Bob")
        val chatId = group(alice, bob)

        assertEquals(DONE, runBlocking { alice.info(chatId).kick(bob.key(chatId)) })
        assertFalse(alice.sees(chatId, bob))
        awaitUntil("Bob to be removed") { bob.screen(chatId).status == GroupStatus.Kicked }
        with(bob.screen(chatId)) { assertFalse(canReconnect || canDisconnect || canSetTopic) }

        // Tox has no ban: toxcore takes Bob back when his app, which still knows Alice's address, connects again.
        assertEquals(DONE, runBlocking { bob.manager.reconnect(chatId) })
        awaitUntil("Bob and Alice to see each other again") {
            bob.group(chatId).connection == GroupConnection.Connected && bob.sees(chatId, alice) &&
                alice.sees(chatId, bob)
        }
        assertEquals(GroupRole.User, alice.roleOf(chatId, bob))
        runBlocking { bob.manager.sendMessage(chatId, "wieder da") }.value()
        awaitUntil("Alice to get Bob's message") { "wieder da" in alice.messages(chatId) }
    }
}
