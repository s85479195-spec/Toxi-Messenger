// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.group

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.data.ToxGroupMessageId
import im.tox.tox4j.core.data.ToxGroupNumber
import im.tox.tox4j.core.data.ToxGroupPeerNumber
import im.tox.tox4j.core.enums.ToxGroupExitType
import im.tox.tox4j.core.enums.ToxGroupJoinFail
import im.tox.tox4j.core.enums.ToxGroupModEvent
import im.tox.tox4j.core.enums.ToxGroupPrivacyState
import im.tox.tox4j.core.enums.ToxGroupTopicLock
import im.tox.tox4j.core.enums.ToxGroupVoiceState
import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.enums.ToxUserStatus
import im.tox.tox4j.core.exceptions.ToxFriendByPublicKeyException
import im.tox.tox4j.core.exceptions.ToxGroupInviteFriendException
import im.tox.tox4j.core.exceptions.ToxGroupLeaveException
import im.tox.tox4j.core.exceptions.ToxGroupSelfNameSetException
import im.tox.tox4j.core.exceptions.ToxGroupSendMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSetPasswordException
import im.tox.tox4j.core.exceptions.ToxGroupTopicSetException
import im.toxi.core.db.Database
import im.toxi.core.repository.GroupInviteRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import im.toxi.domain.feature.GROUP_SAVE_DELAY_MS
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.GroupPeerState
import im.toxi.domain.tox.GroupState
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.ToxGroups
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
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

private val FRIEND = PublicKey("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39")
private const val FRIEND_NUMBER = 3

/**
 * GroupManager over a real database in memory, with toxcore replaced by [FakeToxGroups]. Events go in through
 * ToxEventListener's callbacks, the way the bindings deliver them.
 */
@RunWith(AndroidJUnit4::class)
class GroupManagerTest {
    private val failures = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(
        Dispatchers.Default + SupervisorJob() + CoroutineExceptionHandler { _, e -> failures += e },
    )
    private val tox = FakeToxGroups()
    private val listener = ToxEventListener().apply {
        contactMapping = listOf(FRIEND to FRIEND_NUMBER)
        unknownFriendHandler = { error("unexpected unknown friend $it") }
    }
    private lateinit var db: Database
    private lateinit var groups: GroupRepository
    private lateinit var messages: GroupMessageRepository
    private lateinit var invites: GroupInviteRepository
    private lateinit var manager: GroupManager

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
        groups = GroupRepository(db.groupDao())
        messages = GroupMessageRepository(db.groupMessageDao())
        invites = GroupInviteRepository(db.groupInviteDao())
        manager = managerWith(tox)
    }

    private fun managerWith(tox: ToxGroups) =
        GroupManager(scope, groups, messages, invites, tox).also { it.attach(listener) }

    @After
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
        assertEquals(emptyList(), failures)
    }

    // Helpers

    private fun settle() = runBlocking { manager.awaitWrites() }
    private fun stored(chatId: ChatId): GroupChat? = groups.find(chatId.string())
    private fun peersOf(chatId: ChatId): Map<String, GroupPeer> =
        runBlocking { groups.getPeers(chatId.string()).first() }.associateBy { it.publicKey }

    private fun messagesOf(chatId: ChatId): List<GroupMessage> = runBlocking { messages.get(chatId.string()).first() }

    private fun <T> act(action: suspend GroupManager.() -> T): T = runBlocking { manager.action() }
    private fun failed(failure: GroupFailure) = GroupResult.Failed(failure)
    private val done = GroupResult.Done(Unit)
    private fun GroupChat.state() = membership to connection
    private fun GroupChat.reason() = connection to disconnectReason

    private fun <T> GroupResult<T>.value(): T = when (this) {
        is GroupResult.Done -> value
        is GroupResult.Failed -> error("Failed: $failure")
    }

    private fun create(): GroupState {
        val chatId = runBlocking { manager.create("Gruppe", GroupPrivacy.Private, "Ich") }.value()
        return tox.groups.getValue(tox.numberOf(chatId)!!)
    }

    private fun peerJoins(group: GroupState, peer: GroupPeerState) {
        tox.peers[group.number to peer.peerId] = peer
        listener.groupPeerJoin(ToxGroupNumber(group.number), ToxGroupPeerNumber(peer.peerId), Unit)
    }

    private fun peerExits(group: GroupState, peerId: Int, type: ToxGroupExitType = ToxGroupExitType.QUIT) {
        tox.peers.remove(group.number to peerId)
        group.exitEvent(peerId, type)
    }

    private val GroupState.group get() = ToxGroupNumber(number)

    private fun GroupState.exitEvent(peerId: Int, type: ToxGroupExitType = ToxGroupExitType.QUIT) =
        listener.groupPeerExit(group, ToxGroupPeerNumber(peerId), type, ByteArray(0), ByteArray(0), Unit)

    // Private messages are sent as actions here, to see that the type is kept.
    private fun GroupState.messageEvent(peerId: Int, text: String, messageId: Int, private: Boolean = false) {
        val peer = ToxGroupPeerNumber(peerId)
        val id = ToxGroupMessageId(messageId)
        if (private) {
            listener.groupPrivateMessage(group, peer, ToxMessageType.ACTION, text.toByteArray(), id, Unit)
        } else {
            listener.groupMessage(group, peer, ToxMessageType.NORMAL, text.toByteArray(), id, Unit)
        }
    }

    private fun GroupState.moderationEvent(source: Int, target: Int, event: ToxGroupModEvent) =
        listener.groupModeration(group, ToxGroupPeerNumber(source), ToxGroupPeerNumber(target), event, Unit)

    private fun GroupMessage.summary() = listOf(sender, peerPublicKey, peerName, isPrivate, type, message, messageId)

    private fun GroupState.toRow(
        membership: GroupMembership = GroupMembership.Member,
        connection: GroupConnection = GroupConnection.Connected,
    ) = GroupChat(chatId.string(), name = name, membership = membership, connection = connection)

    // Matching the groups of a new instance

    @Test
    fun `the groups of a new instance are matched by chat ID, new ones added, absent members marked missing`() {
        val known = groupState(0, name = "Neu", connecting = true).copy(topic = "Thema")
        val added = groupState(1, connecting = false)
        val absent = groupState(7)
        groups.put(known.copy(name = "Alt").toRow())
        groups.putPeer(GroupPeer(known.chatId.string(), "AA", online = true))
        groups.put(absent.toRow())
        messages.add(GroupMessage(absent.chatId.string(), Sender.Sent, null, "", false, MessageType.Normal, "x", 1, 1))

        listener.groupListHandler(listOf(known, added))
        settle()

        with(stored(known.chatId)!!) {
            assertEquals(GroupMembership.Member to GroupConnection.Connecting, membership to connection)
            assertEquals("Neu" to "Thema", name to topic)
            assertEquals(known.selfPublicKey.string(), selfPublicKey)
        }
        assertEquals(false, peersOf(known.chatId).getValue("AA").online)
        assertEquals(GroupMembership.Member to GroupConnection.Disconnected, stored(added.chatId)!!.state())
        assertEquals(GroupMembership.Missing to GroupConnection.Disconnected, stored(absent.chatId)!!.state())
        assertEquals(1, messagesOf(absent.chatId).size)
    }

    @Test
    fun `a group made after toxcore's list was read keeps its state when the list arrives`() {
        // Tox reads the list at the start and hands it over from a coroutine; the group is made in between.
        val made = create()
        settle()
        assertEquals(GroupMembership.Member to GroupConnection.Connected, stored(made.chatId)!!.state())
        val gone = groupState(7)
        groups.put(gone.toRow())

        listener.groupListHandler(emptyList())
        settle()

        assertEquals(GroupMembership.Member to GroupConnection.Connected, stored(made.chatId)!!.state())
        assertEquals(GroupMembership.Missing to GroupConnection.Disconnected, stored(gone.chatId)!!.state())
    }

    @Test
    fun `a group the user left is left again when the profile still has it`() {
        val left = groupState(0)
        groups.put(left.toRow(GroupMembership.Left, GroupConnection.Disconnected))
        tox.add(left)

        listener.groupListHandler(listOf(left))
        settle()

        assertEquals(listOf(left.chatId), tox.left)
        assertEquals(GroupMembership.Left, stored(left.chatId)!!.membership)
    }

    @Test
    fun `a group that toxcore has disconnected keeps the stored reason, one it connects to loses it`() {
        val kicked = groupState(0, connecting = false)
        val failed = groupState(1, connecting = true)
        val disconnected = GroupConnection.Disconnected
        groups.put(kicked.toRow(connection = disconnected).copy(disconnectReason = GroupDisconnectReason.Kicked))
        groups.put(failed.toRow(connection = disconnected).copy(disconnectReason = GroupDisconnectReason.JoinFailed))

        listener.groupListHandler(listOf(kicked, failed))
        settle()

        assertEquals(GroupDisconnectReason.Kicked, stored(kicked.chatId)!!.disconnectReason)
        assertEquals(GroupConnection.Connecting to null, stored(failed.chatId)!!.reason())
    }

    // Events

    @Test
    fun `peers join, change name and status, and leave, and their row stays for old messages`() {
        val group = create()
        val peer = peerState(1, name = "Bob")

        peerJoins(group, peer)
        settle()
        with(peersOf(group.chatId).getValue(peer.publicKey.string())) {
            assertEquals(Triple("Bob", GroupRole.User, true), Triple(name, role, online))
        }
        assertEquals(GroupConnection.Connected, stored(group.chatId)!!.connection)

        listener.groupPeerName(ToxGroupNumber(group.number), ToxGroupPeerNumber(1), "Bobby".toByteArray(), Unit)
        listener.groupPeerStatus(ToxGroupNumber(group.number), ToxGroupPeerNumber(1), ToxUserStatus.AWAY, Unit)
        peerExits(group, 1)
        settle()

        with(peersOf(group.chatId).getValue(peer.publicKey.string())) {
            assertEquals(Triple("Bobby", UserStatus.Away, false), Triple(name, status, online))
        }
        // We are not one of our own peers.
        assertEquals(setOf(peer.publicKey.string()), peersOf(group.chatId).keys)
    }

    @Test
    fun `a peer ID handed to the next peer names that peer from then on, and the one who left stays gone`() {
        val group = create()
        val first = peerState(1, name = "Erster")
        val next = peerState(1, name = "Nächster")
        peerJoins(group, first)
        // In the same iteration of toxcore the first peer leaves and the next one gets its ID: by the time the
        // events are handed on, toxcore already has the next one under that ID.
        tox.peers[group.number to 1] = next
        group.exitEvent(1)
        listener.groupPeerJoin(ToxGroupNumber(group.number), ToxGroupPeerNumber(1), Unit)
        listener.groupPeerName(ToxGroupNumber(group.number), ToxGroupPeerNumber(1), "Neu".toByteArray(), Unit)
        settle()

        val peers = peersOf(group.chatId)
        assertEquals("Erster" to false, peers.getValue(first.publicKey.string()).let { it.name to it.online })
        assertEquals("Neu" to true, peers.getValue(next.publicKey.string()).let { it.name to it.online })
    }

    @Test
    fun `messages and private messages are stored with their author, the name then and toxcore's message ID`() {
        val group = create()
        val bob = peerState(1, name = "Bob")
        peerJoins(group, bob)

        group.messageEvent(1, "Hallo", 77)
        group.messageEvent(1, "winkt", -5, private = true)
        // From a peer ID neither Toxi nor toxcore knows: there is nobody to name as the author.
        group.messageEvent(9, "?", 1)
        settle()

        val stored = messagesOf(group.chatId)
        assertEquals(
            listOf(
                listOf(Sender.Received, bob.publicKey.string(), "Bob", false, MessageType.Normal, "Hallo", 77),
                listOf(Sender.Received, bob.publicKey.string(), "Bob", true, MessageType.Action, "winkt", -5),
            ),
            stored.map { it.summary() },
        )
        assertTrue(stored.all { it.timestamp > 0 })
    }

    @Test
    fun `whoever listens learns of each received message once it is stored, with the group as stored`() {
        val group = create()
        val bob = peerState(4, "Bob")
        peerJoins(group, bob)
        groups.setMuted(group.chatId.string(), true)
        val heard = CopyOnWriteArrayList<Pair<GroupChat, GroupMessage>>()
        manager.onReceived = { chat, message ->
            // Already in the database.
            assertTrue(messagesOf(group.chatId).any { it.message == message.message })
            heard += chat to message
        }

        group.messageEvent(bob.peerId, "Hallo", 1)
        group.messageEvent(bob.peerId, "psst", 2, private = true)
        runBlocking { manager.sendMessage(group.chatId, "Selbst") }
        settle()

        assertEquals(listOf("Hallo" to false, "psst" to true), heard.map { it.second.message to it.second.isPrivate })
        assertTrue(heard.all { it.first.chatId == group.chatId.string() && it.first.muted })
        assertEquals(listOf("Bob", "Bob"), heard.map { it.second.peerName })
    }

    @Test
    fun `state events update the group, the password only as whether there is one`() {
        val group = create()
        val number = ToxGroupNumber(group.number)

        listener.groupTopic(number, ToxGroupPeerNumber(0), "Thema".toByteArray(), Unit)
        listener.groupPrivacyState(number, ToxGroupPrivacyState.PUBLIC, Unit)
        listener.groupVoiceState(number, ToxGroupVoiceState.FOUNDER, Unit)
        listener.groupTopicLock(number, ToxGroupTopicLock.DISABLED, Unit)
        listener.groupPeerLimit(number, 12, Unit)
        listener.groupPassword(number, "geheim".toByteArray(), Unit)
        settle()

        with(stored(group.chatId)!!) {
            assertEquals("Thema", topic)
            assertEquals(GroupPrivacy.Public, privacy)
            assertEquals(GroupVoice.Founder, voice)
            assertEquals(false, topicLocked)
            assertEquals(12, peerLimit)
            assertEquals(true, hasPassword)
        }
    }

    @Test
    fun `self join takes the synced state and connects, a failed join disconnects with the reason`() {
        val chatId = randomChatId()
        runBlocking { manager.join(chatId, "Ich", "geheim") }.value()
        settle()
        assertEquals(GroupConnection.Connecting, stored(chatId)!!.connection)
        val number = tox.numberOf(chatId)!!

        val synced = tox.groups.getValue(number).copy(name = "Gruppe", topic = "Thema", selfRole = GroupRole.Observer)
        tox.groups[number] = synced
        listener.groupSelfJoin(ToxGroupNumber(number), Unit)
        settle()
        with(stored(chatId)!!) {
            assertEquals(Triple("Gruppe", "Thema", GroupRole.Observer), Triple(name, topic, selfRole))
            assertEquals(GroupConnection.Connected, connection)
        }

        listener.groupJoinFail(ToxGroupNumber(number), ToxGroupJoinFail.INVALID_PASSWORD, Unit)
        settle()
        assertEquals(
            GroupConnection.Disconnected to GroupDisconnectReason.InvalidPassword,
            stored(chatId)!!.reason(),
        )
    }

    @Test
    fun `moderation refreshes every role from toxcore, and a kick of us disconnects for that reason`() {
        val group = create()
        val bob = peerState(1, name = "Bob")
        peerJoins(group, bob)

        tox.peers[group.number to 1] = bob.copy(role = GroupRole.Moderator)
        group.moderationEvent(0, 1, ToxGroupModEvent.MODERATOR)
        settle()
        assertEquals(GroupRole.Moderator, peersOf(group.chatId).getValue(bob.publicKey.string()).role)
        assertEquals(GroupRole.Founder, stored(group.chatId)!!.selfRole)

        // Bob kicks us: toxcore names us as the target and has disconnected the group, then every peer leaves.
        tox.peers[group.number to 0] = GroupPeerState(0, group.selfPublicKey, "Ich", GroupRole.User, UserStatus.None)
        tox.groups[group.number] = group.copy(connecting = false)
        group.moderationEvent(1, 0, ToxGroupModEvent.KICK)
        peerExits(group, 1, ToxGroupExitType.SELF_DISCONNECTED)
        settle()

        assertEquals(
            GroupConnection.Disconnected to GroupDisconnectReason.Kicked,
            stored(group.chatId)!!.reason(),
        )
        assertEquals(false, peersOf(group.chatId).getValue(bob.publicKey.string()).online)
    }

    @Test
    fun `when every peer leaves because toxcore reconnects, the group is connecting`() {
        val group = create()
        peerJoins(group, peerState(1))
        tox.groups[group.number] = group.copy(connecting = true)

        peerExits(group, 1, ToxGroupExitType.SELF_DISCONNECTED)
        settle()

        assertEquals(GroupConnection.Connecting, stored(group.chatId)!!.connection)
    }

    @Test
    fun `events for a group the user left, or a number toxcore does not know, change nothing`() {
        val group = create()
        val bob = peerState(1)
        peerJoins(group, bob)
        runBlocking { manager.leave(group.chatId) }.value()
        // toxcore removes the group only in its next iteration and may report it until then.
        tox.add(group)

        listener.groupTopic(ToxGroupNumber(group.number), ToxGroupPeerNumber(1), "spät".toByteArray(), Unit)
        group.messageEvent(1, "spät", 1)
        peerJoins(group, peerState(2))
        listener.groupTopic(ToxGroupNumber(42), ToxGroupPeerNumber(1), "wer?".toByteArray(), Unit)
        settle()

        assertEquals("", stored(group.chatId)!!.topic)
        assertEquals(emptyList(), messagesOf(group.chatId))
        assertEquals(setOf(bob.publicKey.string()), peersOf(group.chatId).keys)
    }

    // Invites

    @Test
    fun `an invite is kept once, accepting joins its group and removes it, declining only removes it`() {
        val chatId = randomChatId()
        val data = chatId.bytes() + ByteArray(32) { 1 }
        repeat(2) { listener.groupInvite(ToxFriendNumber(FRIEND_NUMBER), data, "Einladung".toByteArray(), Unit) }
        val other = randomChatId().bytes() + ByteArray(32) { 2 }
        listener.groupInvite(ToxFriendNumber(FRIEND_NUMBER), other, "Andere".toByteArray(), Unit)
        settle()

        val stored = runBlocking { invites.getAll().first() }
        assertEquals(listOf("Einladung", "Andere"), stored.map { it.groupName })
        assertEquals(FRIEND.string(), stored.first().friendPublicKey)

        assertEquals(chatId, runBlocking { manager.acceptInvite(stored.first().id, "Ich") }.value())
        assertEquals(FRIEND, tox.accepted.single().first)
        assertEquals(GroupMembership.Member to GroupConnection.Connecting, stored(chatId)!!.state())

        runBlocking { manager.declineInvite(stored.last().id) }
        assertEquals(emptyList(), runBlocking { invites.getAll().first() })
        assertEquals(1, tox.accepted.size)

        assertEquals(failed(GroupFailure.NoSuchInvite), act { acceptInvite(stored.last().id, "Ich") })
    }

    // Actions

    @Test
    fun `a new group is stored connected, with us as founder`() {
        val group = create()

        with(stored(group.chatId)!!) {
            assertEquals("Gruppe" to GroupPrivacy.Private, name to privacy)
            assertEquals(GroupRole.Founder to "Ich", selfRole to selfName)
            assertEquals(GroupMembership.Member to GroupConnection.Connected, membership to connection)
            assertEquals(group.selfPublicKey.string(), selfPublicKey)
        }
    }

    @Test
    fun `a password for a new group goes to toxcore with it, and none is stored if toxcore does not take it`() {
        val chatId = act { create("Geheim", GroupPrivacy.Public, "Ich", "pa55wort") }.value()
        assertEquals(true, stored(chatId)!!.hasPassword)

        val tooLong = ToxGroupSetPasswordException(ToxGroupSetPasswordException.Code.TOO_LONG)
        tox.fail = { if (it == "password") tooLong else null }
        val before = tox.groups.size
        val refused = act { create("Zu lang", GroupPrivacy.Public, "Ich", "x".repeat(33)) }
        assertEquals(failed(GroupFailure.TooLong), refused)
        assertEquals(before, tox.groups.size)
        assertEquals(1, runBlocking { groups.getAll().first() }.size)

        // An empty password is none.
        tox.fail = { null }
        assertEquals(false, stored(act { create("Offen", GroupPrivacy.Public, "Ich", "") }.value())!!.hasPassword)
    }

    @Test
    fun `joining again keeps what Toxi knew of the group until it has synced`() {
        val missing = groupState(5, name = "Alt").copy(topic = "Thema")
        groups.put(missing.toRow(GroupMembership.Missing, GroupConnection.Disconnected).copy(topic = "Thema"))

        runBlocking { manager.join(missing.chatId, "Ich") }.value()

        with(stored(missing.chatId)!!) {
            assertEquals(GroupMembership.Member to GroupConnection.Connecting, membership to connection)
            assertEquals("Alt" to "Thema", name to topic)
            assertEquals(tox.groups.getValue(tox.numberOf(missing.chatId)!!).selfPublicKey.string(), selfPublicKey)
        }
    }

    @Test
    fun `leaving marks the group left and its peers gone, and keeps its messages`() {
        val group = create()
        val bob = peerState(1)
        peerJoins(group, bob)
        runBlocking { manager.sendMessage(group.chatId, "Tschüss") }.value()

        assertEquals(GroupResult.Done(Unit), runBlocking { manager.leave(group.chatId, "bis bald") })

        assertEquals(listOf(group.chatId), tox.left)
        with(stored(group.chatId)!!) {
            assertEquals(GroupMembership.Left to GroupConnection.Disconnected, membership to connection)
        }
        assertEquals(false, peersOf(group.chatId).getValue(bob.publicKey.string()).online)
        assertEquals(1, messagesOf(group.chatId).size)
        // The peer is gone with the group: nothing goes to them any more.
        assertEquals(
            GroupResult.Failed(GroupFailure.PeerNotThere),
            runBlocking { manager.sendPrivateMessage(group.chatId, bob.publicKey, "x") },
        )
    }

    @Test
    fun `a group toxcore does not have is only marked left, a failed leave changes nothing`() {
        val missing = groupState(3)
        groups.put(missing.toRow(GroupMembership.Missing, GroupConnection.Disconnected))
        assertEquals(GroupResult.Done(Unit), runBlocking { manager.leave(missing.chatId) })
        assertEquals(GroupMembership.Left, stored(missing.chatId)!!.membership)

        val group = create()
        tox.fail = { if (it == "leave") ToxGroupLeaveException(ToxGroupLeaveException.Code.TOO_LONG) else null }
        assertEquals(failed(GroupFailure.TooLong), act { leave(group.chatId, "x".repeat(200)) })
        assertEquals(GroupMembership.Member, stored(group.chatId)!!.membership)
    }

    @Test
    fun `deleting a group leaves it first and removes it with its peers and messages`() {
        val group = create()
        peerJoins(group, peerState(1))
        runBlocking { manager.sendMessage(group.chatId, "Hallo") }.value()

        assertEquals(GroupResult.Done(Unit), runBlocking { manager.delete(group.chatId) })

        assertEquals(listOf(group.chatId), tox.left)
        assertNull(stored(group.chatId))
        assertEquals(emptyMap(), peersOf(group.chatId))
        assertEquals(emptyList(), messagesOf(group.chatId))
    }

    @Test
    fun `a message is stored once it went out, a long one as one row with the ID of its last part`() {
        val group = create()

        assertEquals(done, act { sendMessage(group.chatId, "Hallo", MessageType.Action) })
        val long = "ä".repeat(1500)
        assertEquals(GroupResult.Done(Unit), runBlocking { manager.sendMessage(group.chatId, long) })

        assertEquals(listOf("Hallo"), tox.sent.take(1).map { it.text })
        assertEquals(long, tox.sent.drop(1).joinToString("") { it.text })
        assertTrue(tox.sent.size > 2)
        assertEquals(
            listOf(
                listOf(Sender.Sent, null, "", false, MessageType.Action, "Hallo", tox.sent.first().messageId),
                listOf(Sender.Sent, null, "", false, MessageType.Normal, long, tox.sent.last().messageId),
            ),
            messagesOf(group.chatId).map { it.summary() },
        )
    }

    @Test
    fun `nothing is stored when sending fails, and what went out when a later part fails`() {
        val group = create()
        tox.fail = { ToxGroupSendMessageException(ToxGroupSendMessageException.Code.DISCONNECTED) }
        assertEquals(failed(GroupFailure.Disconnected), act { sendMessage(group.chatId, "Hallo") })
        tox.fail = { ToxGroupSendMessageException(ToxGroupSendMessageException.Code.PERMISSIONS) }
        assertEquals(failed(GroupFailure.NoPermission), act { sendMessage(group.chatId, "Hallo") })
        assertEquals(emptyList(), messagesOf(group.chatId))

        var parts = 0
        val failSend = ToxGroupSendMessageException(ToxGroupSendMessageException.Code.FAIL_SEND)
        tox.fail = { if (++parts == 2) failSend else null }
        val long = "a".repeat(3000)
        val result = assertIs<GroupResult.Failed>(act { sendMessage(group.chatId, long) })
        assertEquals(GroupFailure.SendFailed, result.failure)

        val sent = tox.sent.single()
        assertEquals(listOf(sent.text to sent.messageId), messagesOf(group.chatId).map { it.message to it.messageId })
        assertTrue(long.startsWith(sent.text) && sent.text.length < long.length)
        // Only what did not go out comes back, so that nothing is sent twice.
        assertEquals(long.substring(sent.text.length), result.unsent)
        assertEquals(long, sent.text + result.unsent)
    }

    @Test
    fun `a private message goes only to a peer who is there, and is stored with them`() {
        val group = create()
        val bob = peerState(4, name = "Bob")
        assertEquals(
            GroupResult.Failed(GroupFailure.PeerNotThere),
            runBlocking { manager.sendPrivateMessage(group.chatId, bob.publicKey, "Psst") },
        )

        peerJoins(group, bob)
        assertEquals(done, act { sendPrivateMessage(group.chatId, bob.publicKey, "Psst") })
        assertEquals(4, tox.sent.single().peerId)
        val stored = messagesOf(group.chatId).single()
        val sentId = tox.sent.single().messageId
        assertEquals(
            listOf(Sender.Sent, bob.publicKey.string(), "Bob", true, MessageType.Normal, "Psst", sentId),
            stored.summary(),
        )

        peerExits(group, 4)
        assertEquals(
            GroupResult.Failed(GroupFailure.PeerNotThere),
            runBlocking { manager.sendPrivateMessage(group.chatId, bob.publicKey, "Psst") },
        )
    }

    @Test
    fun `topic and own name are stored, a name toxcore kept but could not send too`() {
        val group = create()

        assertEquals(GroupResult.Done(Unit), runBlocking { manager.setTopic(group.chatId, "Thema") })
        tox.fail = { ToxGroupTopicSetException(ToxGroupTopicSetException.Code.PERMISSIONS) }
        assertEquals(failed(GroupFailure.NoPermission), act { setTopic(group.chatId, "Anders") })
        assertEquals("Thema", stored(group.chatId)!!.topic)

        tox.fail = { ToxGroupSelfNameSetException(ToxGroupSelfNameSetException.Code.FAIL_SEND) }
        assertEquals(failed(GroupFailure.SendFailed), act { setSelfName(group.chatId, "Neu") })
        assertEquals("Neu", stored(group.chatId)!!.selfName)
    }

    @Test
    fun `failures of toxcore come back as group failures`() {
        val group = create()

        assertEquals(GroupResult.Done(Unit), runBlocking { manager.invite(group.chatId, FRIEND) })
        assertEquals(listOf(group.chatId to FRIEND), tox.invited)
        tox.fail = { ToxFriendByPublicKeyException(ToxFriendByPublicKeyException.Code.NOT_FOUND) }
        assertEquals(failed(GroupFailure.FriendNotFound), act { invite(group.chatId, FRIEND) })
        tox.fail = { ToxGroupInviteFriendException(ToxGroupInviteFriendException.Code.FAIL_SEND) }
        assertEquals(GroupResult.Failed(GroupFailure.SendFailed), runBlocking { manager.invite(group.chatId, FRIEND) })
        tox.fail = { null }
        assertEquals(GroupResult.Failed(GroupFailure.NotMember), runBlocking { manager.invite(randomChatId(), FRIEND) })
    }

    @Test
    fun `actions while Tox is not running fail instead of crashing`() {
        val notStarted = object : ToxGroups by tox {
            override fun createGroup(
                privacy: GroupPrivacy,
                name: String,
                selfName: String,
                password: String?,
            ): GroupState = throw UninitializedPropertyAccessException("lateinit property tox has not been initialized")
        }
        manager = managerWith(notStarted)

        assertEquals(failed(GroupFailure.Failed), act { create("Gruppe", GroupPrivacy.Private, "Ich") })
    }

    @Test
    fun `the profile is written once, a while after peers joined`() {
        val group = create()
        val joined = System.nanoTime()
        repeat(3) { peerJoins(group, peerState(it + 1)) }
        settle()
        assertEquals(0, tox.saves.get())

        val deadline = joined + (GROUP_SAVE_DELAY_MS + 10_000) * 1_000_000
        while (tox.saves.get() == 0 && System.nanoTime() < deadline) Thread.sleep(50)
        assertEquals(1, tox.saves.get())
        assertTrue(System.nanoTime() - joined >= GROUP_SAVE_DELAY_MS * 1_000_000)
        // The joins that came while the save was pending did not add one.
        Thread.sleep(500)
        assertEquals(1, tox.saves.get())
    }
}
