// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.Database
import im.toxi.core.repository.GroupInviteRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupInvite
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "A000000000000000000000000000000000000000000000000000000000000000"
private const val B = "B000000000000000000000000000000000000000000000000000000000000000"
private const val C = "C000000000000000000000000000000000000000000000000000000000000000"
private const val PEER = "P000000000000000000000000000000000000000000000000000000000000000"
private const val OTHER_PEER = "Q000000000000000000000000000000000000000000000000000000000000000"

/** The group tables through their repositories, on SQLite in memory. */
@RunWith(AndroidJUnit4::class)
class GroupDaoTest {
    private lateinit var db: Database
    private lateinit var groups: GroupRepository
    private lateinit var messages: GroupMessageRepository
    private lateinit var invites: GroupInviteRepository

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
        groups = GroupRepository(db.groupDao())
        messages = GroupMessageRepository(db.groupMessageDao())
        invites = GroupInviteRepository(db.groupInviteDao())
    }

    @After
    fun close() = db.close()

    private fun message(chatId: String, text: String) =
        GroupMessage(chatId, Sender.Received, PEER, "Bob", false, MessageType.Normal, text, 7, 1_000)

    private fun GroupChat.state() = membership to connection

    private fun peersOf(chatId: String) = runBlocking { groups.getPeers(chatId).first() }.associateBy { it.publicKey }

    @Test
    fun `putting a group again replaces its state but keeps its peers and messages`() {
        groups.put(GroupChat(A, name = "Alt"))
        groups.putPeer(GroupPeer(A, PEER, "Bob"))
        messages.add(message(A, "Hallo"))

        val changed = GroupChat(
            A,
            name = "Neu",
            topic = "Thema",
            privacy = GroupPrivacy.Public,
            voice = GroupVoice.Moderators,
            topicLocked = false,
            peerLimit = 20,
            hasPassword = true,
            selfPublicKey = PEER,
            selfName = "Ich",
            selfRole = GroupRole.Founder,
            membership = GroupMembership.Missing,
            connection = GroupConnection.Disconnected,
            disconnectReason = GroupDisconnectReason.PeerLimit,
        )
        groups.put(changed)

        assertEquals(changed, groups.find(A))
        assertEquals(setOf(PEER), peersOf(A).keys)
        assertEquals(listOf("Hallo"), runBlocking { messages.get(A).first() }.map { it.message })
    }

    @Test
    fun `a group that is gone reads as null, and goes with its peers and messages`() {
        groups.put(GroupChat(A))
        groups.putPeer(GroupPeer(A, PEER))
        messages.add(message(A, "Hallo"))
        groups.put(GroupChat(B))
        messages.add(message(B, "Andere"))

        groups.delete(A)

        assertNull(groups.find(A))
        assertNull(runBlocking { groups.get(A).first() })
        assertEquals(emptyMap(), peersOf(A))
        assertEquals(emptyList(), runBlocking { messages.get(A).first() })
        assertEquals(listOf("Andere"), runBlocking { messages.get(B).first() }.map { it.message })
    }

    @Test
    fun `peers and messages need their group`() {
        assertFailsWith<SQLiteConstraintException> { groups.putPeer(GroupPeer(A, PEER)) }
        assertFailsWith<SQLiteConstraintException> { messages.add(message(A, "Hallo")) }
    }

    @Test
    fun `at the start of an instance nothing is connected and no peer is there`() {
        groups.put(GroupChat(A, connection = GroupConnection.Connected))
        groups.put(GroupChat(B, connection = GroupConnection.Connecting))
        groups.putPeer(GroupPeer(A, PEER, online = true))

        groups.resetTransientData()

        assertEquals(GroupConnection.Disconnected, groups.find(A)!!.connection)
        assertEquals(GroupConnection.Disconnected, groups.find(B)!!.connection)
        assertEquals(false, peersOf(A).getValue(PEER).online)
    }

    @Test
    fun `only members that toxcore lacks become missing`() {
        groups.put(GroupChat(A, connection = GroupConnection.Connected))
        groups.put(GroupChat(B, connection = GroupConnection.Connected))
        groups.put(GroupChat(C, membership = GroupMembership.Left))

        groups.markMissing(listOf(A))
        assertEquals(GroupMembership.Member to GroupConnection.Connected, groups.find(A)!!.state())
        assertEquals(GroupMembership.Missing to GroupConnection.Disconnected, groups.find(B)!!.state())
        assertEquals(GroupMembership.Left, groups.find(C)!!.membership)

        // A profile without any group.
        groups.markMissing(emptyList())
        assertEquals(GroupMembership.Missing, groups.find(A)!!.membership)
        assertEquals(GroupMembership.Left, groups.find(C)!!.membership)
    }

    @Test
    fun `each setter changes its column of its group or peer only`() {
        groups.put(GroupChat(A))
        groups.put(GroupChat(B))
        groups.putPeer(GroupPeer(A, PEER))
        groups.putPeer(GroupPeer(A, OTHER_PEER))

        groups.setTopic(A, "Thema")
        groups.setPrivacy(A, GroupPrivacy.Public)
        groups.setVoice(A, GroupVoice.Founder)
        groups.setTopicLocked(A, false)
        groups.setPeerLimit(A, 5)
        groups.setHasPassword(A, true)
        groups.setSelfName(A, "Ich")
        groups.setSelfRole(A, GroupRole.Moderator)
        groups.setMembership(A, GroupMembership.Left)
        groups.setConnection(A, GroupConnection.Disconnected, GroupDisconnectReason.Kicked)
        groups.setPeerName(A, PEER, "Bob")
        groups.setPeerStatus(A, PEER, UserStatus.Busy)
        groups.setPeerRole(A, PEER, GroupRole.Observer)
        groups.setPeerOnline(A, PEER, true)

        assertEquals(
            GroupChat(
                A,
                topic = "Thema",
                privacy = GroupPrivacy.Public,
                voice = GroupVoice.Founder,
                topicLocked = false,
                peerLimit = 5,
                hasPassword = true,
                selfName = "Ich",
                selfRole = GroupRole.Moderator,
                membership = GroupMembership.Left,
                connection = GroupConnection.Disconnected,
                disconnectReason = GroupDisconnectReason.Kicked,
            ),
            groups.find(A),
        )
        assertEquals(GroupChat(B), groups.find(B))
        assertEquals(
            GroupPeer(A, PEER, "Bob", GroupRole.Observer, UserStatus.Busy, online = true),
            groups.findPeer(A, PEER),
        )
        assertEquals(GroupPeer(A, OTHER_PEER), groups.findPeer(A, OTHER_PEER))

        groups.setAllPeersOffline(A)
        assertEquals(false, groups.findPeer(A, PEER)!!.online)
        // Connected again, without a reason.
        groups.setConnection(A, GroupConnection.Connected)
        assertEquals(GroupConnection.Connected to null, groups.find(A)!!.let { it.connection to it.disconnectReason })
    }

    @Test
    fun `messages come in the order they were stored and go per group or one by one`() {
        groups.put(GroupChat(A))
        val first = messages.add(message(A, "eins"))
        messages.add(message(A, "zwei"))
        messages.add(message(A, "drei"))

        assertEquals(listOf("eins", "zwei", "drei"), runBlocking { messages.get(A).first() }.map { it.message })
        messages.delete(first)
        assertEquals(listOf("zwei", "drei"), runBlocking { messages.get(A).first() }.map { it.message })
        messages.deleteAll(A)
        assertEquals(emptyList(), runBlocking { messages.get(A).first() })
    }

    @Test
    fun `received messages after the last one seen are unread, the newest of each group is at hand`() {
        groups.put(GroupChat(A))
        groups.put(GroupChat(B))
        groups.put(GroupChat(C))
        messages.add(message(A, "eins"))
        messages.add(message(A, "zwei"))
        // Our own messages are never unread.
        messages.add(message(A, "meine").copy(sender = Sender.Sent, peerPublicKey = null))
        messages.add(message(B, "drei"))

        fun unread() = runBlocking { messages.getUnread().first() }.associate { it.chatId to it.unread }
        fun latest() = runBlocking { messages.getLatest().first() }.associate { it.chatId to it.message }
        assertEquals(mapOf(A to 2, B to 1), unread())
        assertEquals(mapOf(A to "meine", B to "drei"), latest())

        groups.markRead(A)
        assertEquals(mapOf(B to 1), unread())
        messages.add(message(A, "vier"))
        assertEquals(mapOf(A to 1, B to 1), unread())
        assertEquals("vier", latest()[A])

        // Reading never goes back, also when the newest messages are deleted.
        groups.markRead(A)
        val read = groups.find(A)!!.lastReadId
        messages.deleteAll(A)
        groups.markRead(A)
        assertEquals(read, groups.find(A)!!.lastReadId)
        assertEquals(mapOf(B to 1), unread())

        // Putting the group again (as the group manager does on every sync) keeps both.
        groups.setMuted(B, true)
        groups.put(GroupChat(B, name = "Neu"))
        assertEquals(true to "Neu", groups.find(B)!!.let { it.muted to it.name })
        groups.setMuted(B, false)
        assertEquals(false, groups.find(B)!!.muted)
        groups.put(GroupChat(A, name = "Auch neu"))
        assertEquals(read, groups.find(A)!!.lastReadId)
    }

    @Test
    fun `the same invite from the same friend is kept once, with its data unchanged`() {
        val data = ByteArray(80) { it.toByte() }
        assertEquals(true, invites.add(GroupInvite(PEER, data, "Gruppe", 1)))
        assertEquals(false, invites.add(GroupInvite(PEER, data.copyOf(), "Gruppe", 2)))
        assertEquals(true, invites.add(GroupInvite(OTHER_PEER, data, "Gruppe", 3)))
        assertEquals(true, invites.add(GroupInvite(PEER, data.copyOf(64), "Andere", 4)))

        val stored = runBlocking { invites.getAll().first() }
        assertEquals(listOf(1L, 3L, 4L), stored.map { it.receivedAt })
        assertContentEquals(data, invites.find(stored.first().id)!!.inviteData)

        invites.delete(stored.first().id)
        assertNull(invites.find(stored.first().id))
        assertEquals(2, runBlocking { invites.getAll().first() }.size)
    }
}
