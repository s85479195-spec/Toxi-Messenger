// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.exceptions.ToxGroupKickPeerException
import im.tox.tox4j.core.exceptions.ToxGroupSendMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSendPrivateMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSetIgnoreException
import im.tox.tox4j.core.exceptions.ToxGroupSetPasswordException
import im.tox.tox4j.core.exceptions.ToxGroupSetRoleException
import im.tox.tox4j.core.exceptions.ToxGroupSetVoiceStateException
import im.tox.tox4j.core.exceptions.ToxGroupTopicSetException
import im.tox.tox4j.exceptions.ToxException
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

private const val TIMEOUT_MS = 60_000L

/**
 * Moderation and the founder's controls on real toxcore instances on this machine, through ToxWrapper, without
 * Toxi's own checks: what toxcore 0.2.25 lets each role do, which error code it gives otherwise, and what the
 * other members see. The instances talk to each other over 127.0.0.1 only.
 */
class ToxWrapperGroupModerationTest {
    private class Member(val name: String) {
        val events = ToxEventListener()
        val requests = CopyOnWriteArrayList<String>()
        val connections = mutableMapOf<String, ConnectionStatus>()
        val invites = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val selfJoins = CopyOnWriteArrayList<Int>()
        val peerJoins = CopyOnWriteArrayList<Pair<Int, Int>>()
        val peerExits = CopyOnWriteArrayList<Pair<Int, GroupExitType>>()
        val moderation = CopyOnWriteArrayList<Pair<Int, GroupModeration>>()
        val messages = CopyOnWriteArrayList<String>()
        val topics = CopyOnWriteArrayList<String>()
        val voices = CopyOnWriteArrayList<GroupVoice>()
        val topicLocks = CopyOnWriteArrayList<Boolean>()
        val peerLimits = CopyOnWriteArrayList<Int>()
        val passwords = CopyOnWriteArrayList<Boolean>()
        val privacies = CopyOnWriteArrayList<GroupPrivacy>()

        init {
            events.friendRequestHandler = { pk, _ -> requests.add(pk) }
            events.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            events.groupInviteHandler = { pk, data, _ -> invites.add(pk to data) }
            events.groupSelfJoinHandler = { selfJoins.add(it) }
            events.groupPeerJoinHandler = { group, peer -> peerJoins.add(group to peer) }
            events.groupPeerExitHandler = { _, peer, type, _ -> peerExits.add(peer to type) }
            events.groupModerationHandler = { _, _, target, event -> moderation.add(target to event) }
            events.groupMessageHandler = { _, _, _, text, _ -> messages.add(text) }
            events.groupTopicHandler = { _, topic -> topics.add(topic) }
            events.groupVoiceHandler = { _, voice -> voices.add(voice) }
            events.groupTopicLockHandler = { _, locked -> topicLocks.add(locked) }
            events.groupPeerLimitHandler = { _, limit -> peerLimits.add(limit) }
            events.groupPasswordHandler = { _, hasPassword -> passwords.add(hasPassword) }
            events.groupPrivacyHandler = { _, privacy -> privacies.add(privacy) }
        }

        val tox = ToxWrapper(events, ToxAvEventListener(), options())
        val publicKey: PublicKey = tox.getPublicKey()

        /** This member's group number, set once in the group. */
        var group = -1

        /** The peer ID [key] has here right now. */
        fun idOf(key: PublicKey): Int = peerJoins.map { it.second }.distinct()
            .firstOrNull { tox.groupPeer(group, it)?.publicKey == key }
            ?: fail("$name does not see $key")

        fun selfKey(): PublicKey = tox.groupState(group)!!.selfPublicKey
        fun role(): GroupRole = tox.groupState(group)!!.selfRole
        fun roleOf(other: Member): GroupRole = tox.groupPeer(group, idOf(other.selfKey()))!!.role
    }

    private val members = mutableListOf<Member>()
    private lateinit var alice: Member
    private lateinit var bob: Member
    private lateinit var carol: Member
    private var created: ChatId? = null
    private val chatId: ChatId get() = checkNotNull(created) { "No group yet" }

    @BeforeTest
    fun setUp() {
        NativeTox.assumeAvailable()
        alice = Member("Alice").also(members::add)
        bob = Member("Bob").also(members::add)
        carol = Member("Carol").also(members::add)
        for (from in members) {
            for (to in members) if (from != to) from.tox.bootstrap("127.0.0.1", to.tox.getUdpPort(), to.tox.getDhtId())
        }
    }

    @AfterTest
    fun tearDown() {
        members.forEach { it.tox.stop() }
    }

    private fun iterateUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("Timed out waiting for $what")
            members.forEach { it.tox.iterate() }
            Thread.sleep(members.minOf { it.tox.iterationInterval() })
        }
    }

    /** Iterates a while longer, so that what has not come yet would have had the time to come. */
    private fun iterateFor(ms: Long) {
        val end = System.currentTimeMillis() + ms
        iterateUntil("$ms ms to pass") { System.currentTimeMillis() > end }
    }

    private fun befriend(a: Member, b: Member) {
        a.tox.addContact(b.tox.getToxId(), "Hallo")
        iterateUntil("${b.name} to get the friend request") { a.publicKey.string() in b.requests }
        b.tox.acceptFriendRequest(a.publicKey)
        iterateUntil("${a.name} and ${b.name} to connect") {
            a.connections[b.publicKey.string()].let { it != null && it != ConnectionStatus.None } &&
                b.connections[a.publicKey.string()].let { it != null && it != ConnectionStatus.None }
        }
    }

    /** Alice founds a private group; [others] accept her invite and everyone sees everyone. */
    private fun groupOf(vararg others: Member) {
        others.forEach { befriend(alice, it) }
        val group = alice.tox.createGroup(GroupPrivacy.Private, "Moderation", "Alice", null)
        created = group.chatId
        alice.group = group.number
        for (member in others) {
            alice.tox.inviteToGroup(chatId, member.publicKey)
            iterateUntil("${member.name} to get the invite") { member.invites.isNotEmpty() }
            val (from, data) = member.invites.single()
            member.group = member.tox.acceptGroupInvite(PublicKey(from), data, member.name, null).number
        }
        val count = others.size
        iterateUntil("everyone to see everyone") {
            others.all { it.selfJoins.isNotEmpty() } &&
                (listOf(alice) + others).all { member -> member.peerJoins.map { it.second }.distinct().size >= count }
        }
    }

    private inline fun <reified E : ToxException> refused(block: () -> Unit): Enum<*> =
        assertFailsWith<E> { block() }.code

    @Test
    fun `roles, voice state and kick between founder, moderator and user, as toxcore allows them`() {
        groupOf(bob, carol)
        val bobKey = bob.selfKey()
        val carolKey = carol.selfKey()

        // A user may neither kick nor give roles: toxcore refuses, whatever Toxi would offer.
        assertEquals(
            ToxGroupKickPeerException.Code.PERMISSIONS,
            refused<ToxGroupKickPeerException> { bob.tox.kickGroupPeer(chatId, bob.idOf(carolKey), carolKey) },
        )
        assertEquals(
            ToxGroupSetRoleException.Code.PERMISSIONS,
            refused<ToxGroupSetRoleException> {
                bob.tox.setGroupPeerRole(chatId, bob.idOf(carolKey), carolKey, GroupRole.Observer)
            },
        )
        // Nobody becomes founder; a peer ID that does not belong to the key reaches nobody.
        assertEquals(
            ToxGroupSetRoleException.Code.ASSIGNMENT,
            refused<ToxGroupSetRoleException> {
                alice.tox.setGroupPeerRole(chatId, alice.idOf(bobKey), bobKey, GroupRole.Founder)
            },
        )
        assertEquals(
            ToxGroupSetRoleException.Code.PEER_NOT_FOUND,
            refused<ToxGroupSetRoleException> {
                alice.tox.setGroupPeerRole(chatId, alice.idOf(bobKey), carolKey, GroupRole.Moderator)
            },
        )

        // The founder makes Bob moderator: Bob and Carol learn it by a moderation event, Alice by nobody.
        alice.tox.setGroupPeerRole(chatId, alice.idOf(bobKey), bobKey, GroupRole.Moderator)
        assertEquals(GroupRole.Moderator, alice.roleOf(bob))
        iterateUntil("Bob and Carol to see Bob as moderator") {
            bob.role() == GroupRole.Moderator && carol.roleOf(bob) == GroupRole.Moderator
        }
        assertEquals(GroupModeration.Moderator, bob.moderation.last().second)
        assertEquals(GroupModeration.Moderator, carol.moderation.last().second)
        assertEquals(emptyList(), alice.moderation)

        // A moderator makes nobody moderator, but users observers.
        assertEquals(
            ToxGroupSetRoleException.Code.PERMISSIONS,
            refused<ToxGroupSetRoleException> {
                bob.tox.setGroupPeerRole(chatId, bob.idOf(carolKey), carolKey, GroupRole.Moderator)
            },
        )
        bob.tox.setGroupPeerRole(chatId, bob.idOf(carolKey), carolKey, GroupRole.Observer)
        iterateUntil("Carol and Alice to see Carol as observer") {
            carol.role() == GroupRole.Observer && alice.roleOf(carol) == GroupRole.Observer
        }
        // An observer sends nothing, not even privately.
        assertEquals(
            ToxGroupSendMessageException.Code.PERMISSIONS,
            refused<ToxGroupSendMessageException> { carol.tox.sendGroupMessage(chatId, MessageType.Normal, "x") },
        )
        assertEquals(
            ToxGroupSendPrivateMessageException.Code.PERMISSIONS,
            refused<ToxGroupSendPrivateMessageException> {
                val alicesKey = alice.selfKey()
                carol.tox.sendGroupPrivateMessage(chatId, carol.idOf(alicesKey), alicesKey, MessageType.Normal, "x")
            },
        )
        bob.tox.setGroupPeerRole(chatId, bob.idOf(carolKey), carolKey, GroupRole.User)
        iterateUntil("Carol to be a user again") { carol.role() == GroupRole.User }

        // Voice state "moderators": only the founder may set it; then the user Carol may not speak, Bob may.
        assertEquals(
            ToxGroupSetVoiceStateException.Code.PERMISSIONS,
            refused<ToxGroupSetVoiceStateException> { bob.tox.setGroupVoice(chatId, GroupVoice.Moderators) },
        )
        alice.tox.setGroupVoice(chatId, GroupVoice.Moderators)
        iterateUntil("Bob and Carol to get the voice state") {
            GroupVoice.Moderators in bob.voices && GroupVoice.Moderators in carol.voices
        }
        assertEquals(
            ToxGroupSendMessageException.Code.PERMISSIONS,
            refused<ToxGroupSendMessageException> { carol.tox.sendGroupMessage(chatId, MessageType.Normal, "x") },
        )
        bob.tox.sendGroupMessage(chatId, MessageType.Normal, "Bob darf")
        iterateUntil("Carol and Alice to get Bob's message") { listOf(carol, alice).all { "Bob darf" in it.messages } }

        // The moderator kicks the user: she is disconnected, the founder sees her leave as kicked.
        bob.tox.kickGroupPeer(chatId, bob.idOf(carolKey), carolKey)
        iterateUntil("Carol to be kicked and lose both peers, and Alice to see it") {
            carol.moderation.any { it.second == GroupModeration.Kick } && carol.peerExits.size >= 2 &&
                alice.peerExits.any { it.second == GroupExitType.Kicked }
        }
        assertEquals(false, carol.tox.groupState(carol.group)!!.connecting)
        assertEquals(GroupExitType.SelfDisconnected, carol.peerExits.map { it.second }.distinct().single())
        // toxcore reports no exit to whoever kicked.
        assertEquals(emptyList(), bob.peerExits)
    }

    @Test
    fun `the founder's settings reach the other member, and ignoring drops messages only on this device`() {
        groupOf(bob)
        val aliceKey = alice.selfKey()

        // Topic lock off: a user may set the topic; on again: not any more.
        alice.tox.setGroupTopicLock(chatId, false)
        iterateUntil("Bob to see the topic lock off") { false in bob.topicLocks }
        bob.tox.setGroupTopic(chatId, "von Bob")
        iterateUntil("Alice to get Bob's topic") { "von Bob" in alice.topics }
        alice.tox.setGroupTopicLock(chatId, true)
        iterateUntil("Bob to see the topic lock on") { bob.topicLocks.lastOrNull() == true }
        assertEquals(
            ToxGroupTopicSetException.Code.PERMISSIONS,
            refused<ToxGroupTopicSetException> { bob.tox.setGroupTopic(chatId, "nochmal") },
        )

        // Password, peer limit and privacy: Bob sees each; the password is in the shared state he has.
        assertEquals(
            ToxGroupSetPasswordException.Code.PERMISSIONS,
            refused<ToxGroupSetPasswordException> { bob.tox.changeGroupPassword(chatId, "x") },
        )
        assertEquals(
            ToxGroupSetPasswordException.Code.TOO_LONG,
            refused<ToxGroupSetPasswordException> { alice.tox.changeGroupPassword(chatId, "x".repeat(33)) },
        )
        alice.tox.changeGroupPassword(chatId, "geheim")
        alice.tox.setGroupPeerLimit(chatId, 7)
        alice.tox.setGroupPrivacy(chatId, GroupPrivacy.Public)
        iterateUntil("Bob to get password, peer limit and privacy") {
            true in bob.passwords && 7 in bob.peerLimits && GroupPrivacy.Public in bob.privacies
        }
        with(bob.tox.groupState(bob.group)!!) {
            assertEquals(listOf(true, 7, GroupPrivacy.Public), listOf(hasPassword, peerLimit, privacy))
        }
        assertEquals("geheim", bob.tox.groupPassword(chatId))
        alice.tox.changeGroupPassword(chatId, null)
        iterateUntil("Bob to see the password removed") { bob.passwords.lastOrNull() == false }
        assertEquals("", bob.tox.groupPassword(chatId))

        // Bob ignores Alice: her message does not reach him, the next one after he stopped does. Messages arrive
        // in order, so the first one was dropped, not late.
        assertEquals(
            ToxGroupSetIgnoreException.Code.PEER_NOT_FOUND,
            refused<ToxGroupSetIgnoreException> { bob.tox.setGroupPeerIgnored(chatId, 4711, aliceKey, true) },
        )
        bob.tox.setGroupPeerIgnored(chatId, bob.idOf(aliceKey), aliceKey, true)
        alice.tox.sendGroupMessage(chatId, MessageType.Normal, "ignoriert")
        iterateFor(2_000)
        bob.tox.setGroupPeerIgnored(chatId, bob.idOf(aliceKey), aliceKey, false)
        alice.tox.sendGroupMessage(chatId, MessageType.Normal, "wieder gehört")
        iterateUntil("Bob to get Alice's second message") { "wieder gehört" in bob.messages }
        assertEquals(listOf("wieder gehört"), bob.messages.toList())
    }

    @Test
    fun `a disconnected member stays one, also in the profile, and reconnects with the same key`() {
        groupOf(bob)
        val bobKey = bob.selfKey()

        bob.tox.disconnectGroup(chatId)
        iterateUntil("Alice to see Bob leave") { alice.peerExits.isNotEmpty() }
        with(bob.tox.groupState(bob.group)!!) { assertEquals(false to bobKey, connecting to selfPublicKey) }
        val reloaded = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(bob.tox.getSaveData()))
        try {
            assertEquals(false, reloaded.getGroups().single().connecting)
        } finally {
            reloaded.stop()
        }

        val joinsBefore = alice.peerJoins.size
        val rejoined = bob.tox.joinGroup(chatId, "Bob", null)
        assertEquals(bob.group to bobKey, rejoined.number to rejoined.selfPublicKey)
        iterateUntil("Alice to see Bob again") { alice.peerJoins.size > joinsBefore }
        assertEquals(bobKey, alice.tox.groupPeer(alice.group, alice.peerJoins.last().second)!!.publicKey)
    }
}

private fun options(saveData: ByteArray? = null) =
    SaveOptions(saveData, udpEnabled = true, ProxyType.None, "", 0, ipv6Enabled = false)
