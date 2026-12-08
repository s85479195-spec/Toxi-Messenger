// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.exceptions.ToxGroupJoinException
import im.tox.tox4j.core.exceptions.ToxGroupSendPrivateMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSetPasswordException
import im.tox.tox4j.core.exceptions.ToxGroupStateQueryException
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private const val TIMEOUT_MS = 60_000L

/**
 * NGC groups on two real toxcore instances on this machine, through ToxWrapper and ToxEventListener: create,
 * invite, accept, join, messages, private messages, topic, names, and what the profile keeps. The instances talk
 * to each other over 127.0.0.1 only.
 */
class ToxWrapperGroupTest {
    private data class Message(val group: Int, val peerId: Int, val type: MessageType, val text: String, val id: Int)

    private class Peer {
        val events = ToxEventListener()
        val requests = mutableListOf<String>()
        val connections = mutableMapOf<String, ConnectionStatus>()
        val invites = mutableListOf<Triple<String, ByteArray, String>>()
        val selfJoins = mutableListOf<Int>()
        val peerJoins = mutableListOf<Pair<Int, Int>>()
        val messages = mutableListOf<Message>()
        val privateMessages = mutableListOf<Message>()
        val topics = mutableListOf<Pair<Int, String>>()
        val peerNames = mutableListOf<Triple<Int, Int, String>>()
        val joinFailures = mutableListOf<Pair<Int, GroupDisconnectReason>>()

        init {
            events.friendRequestHandler = { pk, _ -> requests.add(pk) }
            events.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            events.groupInviteHandler = { pk, data, name -> invites.add(Triple(pk, data, name)) }
            events.groupSelfJoinHandler = { selfJoins.add(it) }
            events.groupPeerJoinHandler = { group, peer -> peerJoins.add(group to peer) }
            events.groupMessageHandler = { group, peer, type, text, id ->
                messages.add(Message(group, peer, type, text, id))
            }
            events.groupPrivateMessageHandler = { group, peer, type, text, id ->
                privateMessages.add(Message(group, peer, type, text, id))
            }
            events.groupTopicHandler = { group, topic -> topics.add(group to topic) }
            events.groupPeerNameHandler = { group, peer, name -> peerNames.add(Triple(group, peer, name)) }
            events.groupJoinFailHandler = { group, reason -> joinFailures.add(group to reason) }
        }

        val tox = ToxWrapper(events, ToxAvEventListener(), options(null))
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

    private fun befriend() {
        alice.tox.addContact(bob.tox.getToxId(), "Hi Bob")
        iterateUntil("Bob to get Alice's friend request") { bob.requests.isNotEmpty() }
        bob.tox.acceptFriendRequest(alice.publicKey)
        iterateUntil("both to connect") {
            alice.connections[bob.publicKey.string()].let { it != null && it != ConnectionStatus.None } &&
                bob.connections[alice.publicKey.string()].let { it != null && it != ConnectionStatus.None }
        }
    }

    /** Alice founds a private group, invites Bob, Bob accepts and both see each other. */
    private fun privateGroupWithBob(): Pair<GroupState, GroupState> {
        befriend()
        val created = alice.tox.createGroup(GroupPrivacy.Private, "Toxi test", "Alice", null)
        alice.tox.inviteToGroup(created.chatId, bob.publicKey)
        iterateUntil("Bob to get the invite") { bob.invites.isNotEmpty() }
        val (from, data, name) = bob.invites.single()
        val accepted = bob.tox.acceptGroupInvite(PublicKey(from), data, "Bob", null)
        iterateUntil("Bob to sync and Alice to see him") {
            bob.selfJoins.isNotEmpty() && alice.peerJoins.isNotEmpty() && bob.peerJoins.isNotEmpty()
        }
        assertEquals(alice.publicKey.string(), from)
        assertEquals("Toxi test", name)
        assertEquals(created.chatId, chatIdOfInvite(data))
        return created to accepted
    }

    @Test
    fun `a new group has us as founder and the state we gave it`() {
        val group = alice.tox.createGroup(GroupPrivacy.Public, "Öffentlich", "Alice", null)

        assertEquals("Öffentlich", group.name)
        assertEquals(GroupPrivacy.Public, group.privacy)
        assertEquals("Alice", group.selfName)
        assertEquals(GroupRole.Founder, group.selfRole)
        assertEquals(false, group.hasPassword)
        assertTrue(group.connecting)
        assertEquals(group, alice.tox.groupState(group.number))
        assertEquals(group.chatId, alice.tox.groupChatId(group.number))
        assertEquals(listOf(group), alice.tox.getGroups())
        assertNull(alice.tox.groupState(group.number + 1))
    }

    @Test
    fun `a password set at creation is checked by the founder's client when a friend accepts an invite`() {
        befriend()
        val created = alice.tox.createGroup(GroupPrivacy.Private, "Mit Passwort", "Alice", "geheim")
        assertTrue(created.hasPassword)
        assertEquals(GroupRole.Founder, created.selfRole)

        // The wrong password: Alice's client turns Bob away.
        alice.tox.inviteToGroup(created.chatId, bob.publicKey)
        iterateUntil("Bob to get the invite") { bob.invites.isNotEmpty() }
        val (from, data, _) = bob.invites.removeAt(0)
        val refused = bob.tox.acceptGroupInvite(PublicKey(from), data, "Bob", "falsch")
        iterateUntil("Bob's join to fail") { bob.joinFailures.isNotEmpty() }
        assertEquals(refused.number to GroupDisconnectReason.InvalidPassword, bob.joinFailures.single())
        assertTrue(bob.selfJoins.isEmpty())
        bob.tox.leaveGroup(created.chatId, "")
        bob.tox.iterate()

        // The right one: Bob gets in, and the group says it has a password.
        alice.tox.inviteToGroup(created.chatId, bob.publicKey)
        iterateUntil("Bob to get the second invite") { bob.invites.isNotEmpty() }
        val (again, data2, _) = bob.invites.single()
        val accepted = bob.tox.acceptGroupInvite(PublicKey(again), data2, "Bob", "geheim")
        iterateUntil("Bob to sync") { bob.selfJoins.isNotEmpty() }
        assertTrue(bob.tox.groupState(accepted.number)!!.hasPassword)
    }

    @Test
    fun `a password toxcore does not take leaves no new group behind`() {
        val refused = assertFailsWith<ToxGroupSetPasswordException> {
            alice.tox.createGroup(GroupPrivacy.Public, "Zu lang", "Alice", "x".repeat(33))
        }
        assertEquals(ToxGroupSetPasswordException.Code.TOO_LONG, refused.code)
        alice.tox.iterate()
        assertEquals(emptyList(), alice.tox.getGroups())

        assertTrue(alice.tox.createGroup(GroupPrivacy.Public, "Genau 32", "Alice", "x".repeat(32)).hasPassword)
    }

    @Test
    fun `invite, accept, messages, private messages, topic and names between two instances`() {
        val (created, accepted) = privateGroupWithBob()
        assertEquals(created.chatId, accepted.chatId)
        val aliceGroup = created.number
        val bobGroup = accepted.number

        // After the sync Bob has the group's shared state, and both know the other by their group key.
        val synced = bob.tox.groupState(bobGroup)!!
        assertEquals("Toxi test", synced.name)
        assertEquals(GroupPrivacy.Private, synced.privacy)
        assertEquals(GroupRole.User, synced.selfRole)
        val bobSeenByAlice = alice.tox.groupPeer(aliceGroup, alice.peerJoins.single().second)!!
        assertEquals(accepted.selfPublicKey, bobSeenByAlice.publicKey)
        assertEquals("Bob", bobSeenByAlice.name)
        val alicePeerId = bob.peerJoins.single().second
        val aliceSeenByBob = bob.tox.groupPeer(bobGroup, alicePeerId)!!
        assertEquals(created.selfPublicKey, aliceSeenByBob.publicKey)
        assertEquals(GroupRole.Founder, aliceSeenByBob.role)
        // A group key is not the Tox key.
        assertNotEquals(alice.publicKey, aliceSeenByBob.publicKey)

        val messageId = alice.tox.sendGroupMessage(created.chatId, MessageType.Normal, "Hallo Gruppe ✓")
        iterateUntil("Bob to get the message") { bob.messages.isNotEmpty() }
        assertEquals(
            Message(bobGroup, alicePeerId, MessageType.Normal, "Hallo Gruppe ✓", messageId),
            bob.messages.single(),
        )

        val privateId = bob.tox.sendGroupPrivateMessage(
            accepted.chatId,
            alicePeerId,
            created.selfPublicKey,
            MessageType.Action,
            "winkt",
        )
        iterateUntil("Alice to get the private message") { alice.privateMessages.isNotEmpty() }
        val received = alice.privateMessages.single()
        assertEquals(MessageType.Action to "winkt", received.type to received.text)
        assertEquals(privateId, received.id)
        assertEquals(accepted.selfPublicKey, alice.tox.groupPeer(aliceGroup, received.peerId)!!.publicKey)

        // A peer ID that does not (or no longer) belong to the key: nothing is sent.
        val refused = assertFailsWith<ToxGroupSendPrivateMessageException> {
            val wrongKey = accepted.selfPublicKey
            bob.tox.sendGroupPrivateMessage(accepted.chatId, alicePeerId, wrongKey, MessageType.Normal, "x")
        }
        assertEquals(ToxGroupSendPrivateMessageException.Code.PEER_NOT_FOUND, refused.code)

        alice.tox.setGroupTopic(created.chatId, "Thema")
        iterateUntil("Bob to see the topic") { bob.topics.any { it.second == "Thema" } }
        assertEquals("Thema", bob.tox.groupState(bobGroup)!!.topic)

        bob.tox.setGroupSelfName(accepted.chatId, "Bobby")
        iterateUntil("Alice to see Bob's new name") { alice.peerNames.any { it.third == "Bobby" } }
        assertEquals("Bobby", bob.tox.groupState(bobGroup)!!.selfName)
    }

    @Test
    fun `joining or accepting a group toxcore has gives its number and makes no second group`() {
        befriend()
        // Bob's own group takes number 0, so that the group he accepts has another one.
        val own = bob.tox.createGroup(GroupPrivacy.Private, "Bobs", "Bob", null)
        val created = alice.tox.createGroup(GroupPrivacy.Private, "Toxi test", "Alice", null)
        alice.tox.inviteToGroup(created.chatId, bob.publicKey)
        iterateUntil("Bob to get the invite") { bob.invites.isNotEmpty() }
        val (from, data, _) = bob.invites.single()

        val accepted = bob.tox.acceptGroupInvite(PublicKey(from), data, "Bob", null)
        assertNotEquals(own.number, accepted.number)
        // Not synced yet, so not in toxcore's group list: found by the number the accept gave.
        val again = bob.tox.acceptGroupInvite(PublicKey(from), data, "Bob", null)
        assertEquals(accepted.number to accepted.chatId, again.number to again.chatId)
        val rejoined = bob.tox.joinGroup(created.chatId, "Bob", null)
        assertEquals(accepted.number to accepted.chatId, rejoined.number to rejoined.chatId)

        iterateUntil("Bob to sync") { bob.selfJoins.isNotEmpty() }
        assertEquals(setOf(own.chatId, created.chatId), bob.tox.getGroups().map { it.chatId }.toSet())
        assertEquals(2, bob.tox.getGroups().size)
    }

    @Test
    fun `the profile keeps a group with its chat ID, keys and state, and loses it once left`() {
        val created = alice.tox.createGroup(GroupPrivacy.Private, "Toxi test", "Alice", null)
        alice.tox.setGroupTopic(created.chatId, "Thema")

        val reloaded = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(alice.tox.getSaveData()))
        try {
            val loaded = reloaded.getGroups().single()
            assertEquals(created.chatId, loaded.chatId)
            assertEquals(created.selfPublicKey, loaded.selfPublicKey)
            assertEquals("Toxi test", loaded.name)
            assertEquals("Thema", loaded.topic)
            assertEquals(GroupRole.Founder, loaded.selfRole)

            reloaded.leaveGroup(created.chatId, "Tschüss")
            // toxcore removes the group in its next iteration; a save before that still has it.
            reloaded.iterate()
            assertEquals(emptyList(), reloaded.getGroups())
            val gone = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(reloaded.getSaveData()))
            try {
                assertEquals(emptyList(), gone.getGroups())
            } finally {
                gone.stop()
            }
        } finally {
            reloaded.stop()
        }
    }

    @Test
    fun `a join that never synced can be left, and is not in the profile`() {
        // A chat ID is the group's signing key: toxcore refuses one that is not a valid key (INIT). Alice's group
        // is private, and nothing is iterated, so Bob does not reach it.
        val chatId = alice.tox.createGroup(GroupPrivacy.Private, "Toxi test", "Alice", null).chatId
        val joined = bob.tox.joinGroup(chatId, "Bob", "geheim")
        assertEquals(chatId, joined.chatId)
        assertEquals("", joined.name)
        assertEquals(emptyList(), bob.tox.getGroups())

        val reloaded = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(bob.tox.getSaveData()))
        try {
            assertEquals(emptyList(), reloaded.getGroups())
        } finally {
            reloaded.stop()
        }

        bob.tox.leaveGroup(chatId, "")
        bob.tox.iterate()
        val refused = assertFailsWith<ToxGroupStateQueryException> {
            bob.tox.sendGroupMessage(chatId, MessageType.Normal, "x")
        }
        assertEquals(ToxGroupStateQueryException.Code.GROUP_NOT_FOUND, refused.code)
    }

    @Test
    fun `a chat ID that is not a valid key is refused by toxcore as INIT`() {
        // 32 zero bytes are a point of small order, which libsodium does not turn into an encryption key.
        val refused = assertFailsWith<ToxGroupJoinException> {
            bob.tox.joinGroup(ChatId.fromBytes(ByteArray(ChatId.SIZE)), "Bob", null)
        }
        assertEquals(ToxGroupJoinException.Code.INIT, refused.code)
        assertEquals(emptyList(), bob.tox.getGroups())
    }
}

private fun options(saveData: ByteArray?) =
    SaveOptions(saveData, udpEnabled = true, ProxyType.None, "", 0, ipv6Enabled = false)
