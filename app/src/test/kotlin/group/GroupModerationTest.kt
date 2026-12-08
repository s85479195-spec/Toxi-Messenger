// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.group

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.data.ToxGroupMessageId
import im.tox.tox4j.core.data.ToxGroupNumber
import im.tox.tox4j.core.data.ToxGroupPeerNumber
import im.tox.tox4j.core.enums.ToxGroupExitType
import im.tox.tox4j.core.enums.ToxGroupModEvent
import im.tox.tox4j.core.enums.ToxGroupVoiceState
import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.exceptions.ToxGroupKickPeerException
import im.tox.tox4j.core.exceptions.ToxGroupSetPasswordException
import im.tox.tox4j.core.exceptions.ToxGroupSetRoleException
import im.tox.tox4j.core.exceptions.ToxGroupSetTopicLockException
import im.tox.tox4j.core.exceptions.ToxGroupSetVoiceStateException
import im.toxi.core.db.Database
import im.toxi.core.repository.GroupInviteRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupRole.Founder
import im.toxi.core.vo.GroupRole.Moderator
import im.toxi.core.vo.GroupRole.Observer
import im.toxi.core.vo.GroupRole.User
import im.toxi.core.vo.GroupVoice
import im.toxi.domain.feature.GroupCapabilities
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupPeerCapabilities
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.GroupPeerState
import im.toxi.domain.tox.GroupState
import im.toxi.domain.tox.MAX_GROUP_PEER_LIMIT
import im.toxi.domain.tox.ToxEventListener
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The moderation and the founder's controls of GroupManager (D4) over a real database in memory, with toxcore
 * replaced by [FakeToxGroups]: GroupPermissions is checked before toxcore is called, toxcore's refusals come back
 * typed, and the database holds what changed.
 */
@RunWith(AndroidJUnit4::class)
class GroupModerationTest {
    private val failures = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(
        Dispatchers.Default + SupervisorJob() + CoroutineExceptionHandler { _, e -> failures += e },
    )
    private val tox = FakeToxGroups()
    private val listener = ToxEventListener()
    private lateinit var db: Database
    private lateinit var groups: GroupRepository
    private lateinit var messages: GroupMessageRepository
    private lateinit var manager: GroupManager

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
        groups = GroupRepository(db.groupDao())
        messages = GroupMessageRepository(db.groupMessageDao())
        manager = GroupManager(scope, groups, messages, GroupInviteRepository(db.groupInviteDao()), tox)
        manager.attach(listener)
    }

    @After
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
        assertEquals(emptyList(), failures)
    }

    // Helpers

    private fun <T> act(action: suspend GroupManager.() -> T): T = runBlocking { manager.action() }
    private fun failed(failure: GroupFailure) = GroupResult.Failed(failure)
    private val done = GroupResult.Done(Unit)
    private fun stored(group: GroupState): GroupChat = groups.find(group.chatId.string())!!
    private fun storedPeer(group: GroupState, peer: GroupPeerState): GroupPeer =
        groups.findPeer(group.chatId.string(), peer.publicKey.string())!!

    /** A group we created, with our role in toxcore then set to [role]. */
    private fun group(role: GroupRole = Founder): GroupState {
        val chatId = when (val created = act { create("Gruppe", GroupPrivacy.Private, "Ich") }) {
            is GroupResult.Done -> created.value
            is GroupResult.Failed -> error("Failed: ${created.failure}")
        }
        val number = tox.numberOf(chatId)!!
        if (role != Founder) {
            tox.groups[number] = tox.groups.getValue(number).copy(selfRole = role)
            listener.groupModeration(ToxGroupNumber(number), peerNumber(0), peerNumber(0), ToxGroupModEvent.USER, Unit)
            settle()
        }
        return tox.groups.getValue(number)
    }

    private fun settle() = runBlocking { manager.awaitWrites() }
    private val GroupState.toxNumber get() = ToxGroupNumber(number)
    private fun peerNumber(id: Int) = ToxGroupPeerNumber(id)

    private fun joins(group: GroupState, peerId: Int, role: GroupRole = User): GroupPeerState {
        val peer = peerState(peerId, role = role)
        tox.peers[group.number to peerId] = peer
        listener.groupPeerJoin(group.toxNumber, peerNumber(peerId), Unit)
        settle()
        return peer
    }

    private fun leaves(group: GroupState, peerId: Int) {
        tox.peers.remove(group.number to peerId)
        val exit = ToxGroupExitType.QUIT
        listener.groupPeerExit(group.toxNumber, peerNumber(peerId), exit, ByteArray(0), ByteArray(0), Unit)
    }

    private fun GroupState.message(peerId: Int, text: String) {
        val id = ToxGroupMessageId(text.length)
        listener.groupMessage(toxNumber, peerNumber(peerId), ToxMessageType.NORMAL, text.toByteArray(), id, Unit)
    }

    private fun messagesOf(group: GroupState) =
        runBlocking { messages.get(group.chatId.string()).first() }.map { it.message }

    // Roles

    @Test
    fun `the founder gives roles, the database follows, and what may not be is refused before toxcore`() {
        val group = group()
        val bob = joins(group, 1)

        assertEquals(done, act { setRole(group.chatId, bob.publicKey, Moderator) })
        assertEquals(Moderator, storedPeer(group, bob).role)
        assertEquals(Moderator, tox.peers.getValue(group.number to 1).role)

        assertEquals(failed(GroupFailure.SameRole), act { setRole(group.chatId, bob.publicKey, Moderator) })
        assertEquals(failed(GroupFailure.NoPermission), act { setRole(group.chatId, bob.publicKey, Founder) })
        assertEquals(failed(GroupFailure.PeerNotThere), act { setRole(group.chatId, randomKey(), User) })
        assertEquals(failed(GroupFailure.NotMember), act { setRole(randomChatId(), bob.publicKey, User) })
        assertEquals(1, tox.peerCalls.size)
    }

    @Test
    fun `a moderator moves only users and observers, a user and an observer nobody`() {
        val group = group(Moderator)
        val user = joins(group, 1)
        val moderator = joins(group, 2, Moderator)
        val observer = joins(group, 3, Observer)

        assertEquals(done, act { setRole(group.chatId, user.publicKey, Observer) })
        assertEquals(done, act { setRole(group.chatId, observer.publicKey, User) })
        val noPermission = failed(GroupFailure.NoPermission)
        assertEquals(noPermission, act { setRole(group.chatId, observer.publicKey, Moderator) })
        assertEquals(noPermission, act { setRole(group.chatId, moderator.publicKey, User) })
        assertEquals(noPermission, act { kick(group.chatId, moderator.publicKey) })
        assertEquals(listOf(Observer, User), tox.peerCalls.map { it.value })

        tox.groups[group.number] = tox.groups.getValue(group.number).copy(selfRole = User)
        assertEquals(noPermission, act { setRole(group.chatId, user.publicKey, User) })
        assertEquals(noPermission, act { kick(group.chatId, observer.publicKey) })
        assertEquals(2, tox.peerCalls.size)
    }

    @Test
    fun `a kick takes the peer away at once, and a kicked moderator is stored as user`() {
        val group = group()
        val moderator = joins(group, 1, Moderator)

        assertEquals(done, act { kick(group.chatId, moderator.publicKey) })

        assertEquals(listOf(FakeToxGroups.PeerCall("kick", group.chatId, 1, null)), tox.peerCalls)
        with(storedPeer(group, moderator)) { assertEquals(false to User, online to role) }
        // toxcore reports no exit to whoever kicked: Toxi has forgotten the peer ID itself.
        val notThere = failed(GroupFailure.PeerNotThere)
        assertEquals(notThere, act { sendPrivateMessage(group.chatId, moderator.publicKey, "x") })
        assertEquals(notThere, act { kick(group.chatId, moderator.publicKey) })
    }

    @Test
    fun `toxcore's refusals come back typed, and nothing is stored for them`() {
        val group = group()
        val bob = joins(group, 1)

        tox.fail = { ToxGroupSetRoleException(ToxGroupSetRoleException.Code.PERMISSIONS) }
        assertEquals(failed(GroupFailure.NoPermission), act { setRole(group.chatId, bob.publicKey, Observer) })
        tox.fail = { ToxGroupSetRoleException(ToxGroupSetRoleException.Code.ASSIGNMENT) }
        assertEquals(failed(GroupFailure.SameRole), act { setRole(group.chatId, bob.publicKey, Observer) })
        tox.fail = { ToxGroupKickPeerException(ToxGroupKickPeerException.Code.FAIL_SEND) }
        assertEquals(failed(GroupFailure.SendFailed), act { kick(group.chatId, bob.publicKey) })
        tox.fail = { ToxGroupSetVoiceStateException(ToxGroupSetVoiceStateException.Code.DISCONNECTED) }
        assertEquals(failed(GroupFailure.Disconnected), act { setVoice(group.chatId, GroupVoice.Founder) })
        tox.fail = { ToxGroupSetPasswordException(ToxGroupSetPasswordException.Code.TOO_LONG) }
        assertEquals(failed(GroupFailure.TooLong), act { setPassword(group.chatId, "x".repeat(33)) })
        tox.fail = { null }

        with(storedPeer(group, bob)) { assertEquals(true to User, online to role) }
        with(stored(group)) { assertEquals(GroupVoice.All to false, voice to hasPassword) }
        assertEquals(emptyList(), tox.peerCalls)
    }

    @Test
    fun `a setting toxcore kept but could not pass on is stored and said so, one it did not keep is not`() {
        val group = group()

        tox.fail = { ToxGroupSetVoiceStateException(ToxGroupSetVoiceStateException.Code.FAIL_SEND) }
        assertEquals(failed(GroupFailure.NotPassedOn), act { setVoice(group.chatId, GroupVoice.Founder) })
        tox.fail = { ToxGroupSetPasswordException(ToxGroupSetPasswordException.Code.FAIL_SEND) }
        assertEquals(failed(GroupFailure.NotPassedOn), act { setPassword(group.chatId, "geheim") })
        tox.fail = { ToxGroupSetTopicLockException(ToxGroupSetTopicLockException.Code.FAIL_SEND) }
        assertEquals(failed(GroupFailure.NotPassedOn), act { setTopicLock(group.chatId, false) })
        // Locking sends the topic again first, and toxcore takes nothing back if that cannot be sent.
        assertEquals(failed(GroupFailure.SendFailed), act { setTopicLock(group.chatId, true) })
        tox.fail = { null }

        assertEquals(GroupVoice.Founder to true, tox.groupStateOf(group.chatId)!!.run { voice to hasPassword })
        with(stored(group)) {
            assertEquals(listOf(GroupVoice.Founder, true, false), listOf(voice, hasPassword, topicLocked))
        }
    }

    // The founder's controls

    @Test
    fun `the founder's controls change toxcore and the database, the password only as whether there is one`() {
        val group = group()

        assertEquals(done, act { setTopicLock(group.chatId, false) })
        assertEquals(done, act { setVoice(group.chatId, GroupVoice.Moderators) })
        assertEquals(done, act { setPrivacy(group.chatId, GroupPrivacy.Public) })
        assertEquals(done, act { setPeerLimit(group.chatId, 20) })
        assertEquals(done, act { setPassword(group.chatId, "geheim") })

        with(stored(group)) {
            assertEquals(listOf(false, GroupVoice.Moderators, GroupPrivacy.Public, 20, true), settings())
        }
        assertEquals(stored(group).settings(), tox.groups.getValue(group.number).settings())
        assertEquals(GroupResult.Done("geheim"), act { password(group.chatId) })

        assertEquals(done, act { setPassword(group.chatId, null) })
        assertEquals(false, stored(group).hasPassword)
        assertEquals(GroupResult.Done(""), act { password(group.chatId) })
    }

    @Test
    fun `nobody but the founder uses the controls, and a peer limit toxcore cannot keep is refused`() {
        val group = group()
        val badLimit = failed(GroupFailure.BadPeerLimit)
        assertEquals(badLimit, act { setPeerLimit(group.chatId, 0) })
        assertEquals(badLimit, act { setPeerLimit(group.chatId, MAX_GROUP_PEER_LIMIT + 1) })
        assertEquals(done, act { setPeerLimit(group.chatId, MAX_GROUP_PEER_LIMIT) })

        tox.groups[group.number] = tox.groups.getValue(group.number).copy(selfRole = Moderator)
        val before = tox.groups.getValue(group.number)
        val noPermission = failed(GroupFailure.NoPermission)
        assertEquals(noPermission, act { setTopicLock(group.chatId, false) })
        assertEquals(noPermission, act { setVoice(group.chatId, GroupVoice.Founder) })
        assertEquals(noPermission, act { setPrivacy(group.chatId, GroupPrivacy.Public) })
        assertEquals(noPermission, act { setPeerLimit(group.chatId, 5) })
        assertEquals(noPermission, act { setPassword(group.chatId, "x") })
        assertEquals(before, tox.groups.getValue(group.number))
        assertEquals(failed(GroupFailure.NotMember), act { setVoice(randomChatId(), GroupVoice.All) })
    }

    @Test
    fun `when someone makes us moderator, our stored role and what the interface offers follow`() {
        val group = group(User)
        val founder = joins(group, 1, Founder)
        val observer = joins(group, 2, Observer)
        listener.groupVoiceState(group.toxNumber, ToxGroupVoiceState.MODERATOR, Unit)
        settle()
        with(GroupCapabilities.of(stored(group))) { assertEquals(listOf(false, false, false), offered()) }
        val asUser = GroupPeerCapabilities.of(stored(group), storedPeer(group, observer))
        assertEquals(GroupPeerCapabilities(true, false, emptySet(), true), asUser)

        tox.groups[group.number] = tox.groups.getValue(group.number).copy(selfRole = Moderator)
        listener.groupModeration(group.toxNumber, peerNumber(1), peerNumber(0), ToxGroupModEvent.MODERATOR, Unit)
        settle()

        assertEquals(Moderator, stored(group).selfRole)
        with(GroupCapabilities.of(stored(group))) { assertEquals(listOf(true, true, false), offered()) }
        val asModerator = GroupPeerCapabilities.of(stored(group), storedPeer(group, observer))
        assertEquals(GroupPeerCapabilities(true, true, setOf(User), true), asModerator)
        val onFounder = GroupPeerCapabilities.of(stored(group), storedPeer(group, founder))
        assertEquals(GroupPeerCapabilities(true, false, emptySet(), true), onFounder)
    }

    // Ignoring

    @Test
    fun `an ignored peer is ignored again whenever they join, and nothing of theirs is stored`() {
        val group = group()
        val bob = joins(group, 1)
        val carol = joins(group, 2)

        assertEquals(done, act { setIgnored(group.chatId, bob.publicKey, true) })
        assertEquals(setOf(bob.publicKey), runBlocking { manager.ignored(group.chatId).first() })
        group.message(1, "von Bob")
        group.message(2, "von Carol")
        settle()
        assertEquals(listOf("von Carol"), messagesOf(group))

        // Bob reconnects and gets another peer ID: toxcore has forgotten him, Toxi tells it again.
        leaves(group, 1)
        tox.peers[group.number to 5] = bob.copy(peerId = 5)
        listener.groupPeerJoin(group.toxNumber, peerNumber(5), Unit)
        settle()
        assertEquals(listOf(1 to true, 5 to true), tox.peerCalls.map { it.peerId to it.value })

        assertEquals(done, act { setIgnored(group.chatId, bob.publicKey, false) })
        group.message(5, "wieder da")
        settle()
        assertEquals(listOf("von Carol", "wieder da"), messagesOf(group))
        assertEquals(5 to false, tox.peerCalls.last().let { it.peerId to it.value })

        // Someone who is away is ignored once they come back.
        leaves(group, 2)
        assertEquals(done, act { setIgnored(group.chatId, carol.publicKey, true) })
        assertEquals(3, tox.peerCalls.size)
        tox.peers[group.number to 3] = carol.copy(peerId = 3)
        listener.groupPeerJoin(group.toxNumber, peerNumber(3), Unit)
        settle()
        assertEquals(3 to true, tox.peerCalls.last().let { it.peerId to it.value })
        assertEquals(setOf(carol.publicKey), runBlocking { manager.ignored(group.chatId).first() })

        // Nobody can ignore themselves.
        assertEquals(failed(GroupFailure.NoPermission), act { setIgnored(group.chatId, group.selfPublicKey, true) })
    }

    @Test
    fun `ignoring is stored, holds after a restart of the app, and goes with the chat`() {
        val group = group()
        val bob = joins(group, 1)
        val carol = joins(group, 2)
        assertEquals(done, act { setIgnored(group.chatId, bob.publicKey, true) })
        assertEquals(done, act { setIgnored(group.chatId, carol.publicKey, true) })
        assertEquals(done, act { setIgnored(group.chatId, carol.publicKey, false) })
        val stored = runBlocking { groups.getIgnoredPeers(group.chatId.string()).first() }
        assertEquals(listOf(bob.publicKey.string()), stored)

        // The app ends and starts again: a new GroupManager over the same database, a new toxcore instance that
        // has forgotten every mark and reports Bob with another peer ID.
        val restarted = FakeToxGroups()
        val number = 7
        restarted.groups[number] = group.copy(number = number)
        val events = ToxEventListener()
        val again = GroupManager(scope, groups, messages, GroupInviteRepository(db.groupInviteDao()), restarted)
        again.attach(events)
        events.groupListHandler(listOf(restarted.groups.getValue(number)))
        restarted.peers[number to 3] = bob.copy(peerId = 3)
        restarted.peers[number to 4] = carol.copy(peerId = 4)
        events.groupPeerJoin(ToxGroupNumber(number), peerNumber(3), Unit)
        events.groupPeerJoin(ToxGroupNumber(number), peerNumber(4), Unit)
        for ((peerId, text) in listOf(3 to "von Bob", 4 to "von Carol")) {
            events.groupMessage(
                ToxGroupNumber(number),
                peerNumber(peerId),
                ToxMessageType.NORMAL,
                text.toByteArray(),
                ToxGroupMessageId(peerId),
                Unit,
            )
        }
        runBlocking { again.awaitWrites() }

        assertEquals(listOf(FakeToxGroups.PeerCall("ignore", group.chatId, 3, true)), restarted.peerCalls)
        assertEquals(listOf("von Carol"), messagesOf(group))
        assertEquals(setOf(bob.publicKey), runBlocking { again.ignored(group.chatId).first() })

        // Deleting the chat forgets it; a group of the same chat ID would start with nobody ignored.
        assertEquals(done, runBlocking { again.delete(group.chatId) })
        assertEquals(emptyList(), groups.findAllIgnoredPeers())
        assertEquals(emptySet(), runBlocking { again.ignored(group.chatId).first() })
    }

    // Connection

    @Test
    fun `disconnecting keeps the group, reconnecting connects again without new keys`() {
        val group = group()

        assertEquals(done, act { disconnect(group.chatId) })
        assertEquals(GroupConnection.Disconnected, stored(group).connection)
        assertEquals(false, tox.groups.getValue(group.number).connecting)
        with(GroupCapabilities.of(stored(group))) { assertEquals(false to true, disconnect to reconnect) }
        // Already disconnected, e.g. by a kick: nothing changes, the reason stays.
        groups.setConnection(group.chatId.string(), GroupConnection.Disconnected, GroupDisconnectReason.Kicked)
        assertEquals(done, act { disconnect(group.chatId) })
        assertEquals(GroupDisconnectReason.Kicked, stored(group).disconnectReason)

        assertEquals(done, act { reconnect(group.chatId) })
        with(stored(group)) {
            assertEquals(GroupConnection.Connecting to null, connection to disconnectReason)
            assertEquals(group.selfPublicKey.string() to Founder, selfPublicKey to selfRole)
        }
        assertTrue(tox.groups.getValue(group.number).connecting)
        assertEquals(failed(GroupFailure.NotMember), act { reconnect(randomChatId()) })
        assertEquals(failed(GroupFailure.NotMember), act { disconnect(ChatId.fromBytes(ByteArray(32))) })
    }

    private fun GroupChat.settings() = listOf(topicLocked, voice, privacy, peerLimit, hasPassword)
    private fun GroupState.settings() = listOf(topicLocked, voice, privacy, peerLimit, hasPassword)
    private fun GroupCapabilities.offered() = listOf(sendMessage, setTopic, changeSettings)
}
