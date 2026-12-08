// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.data.ToxGroupMessageId
import im.tox.tox4j.core.data.ToxGroupNumber
import im.tox.tox4j.core.data.ToxGroupPeerNumber
import im.tox.tox4j.core.enums.ToxGroupExitType
import im.tox.tox4j.core.enums.ToxGroupJoinFail
import im.tox.tox4j.core.enums.ToxGroupModEvent
import im.tox.tox4j.core.enums.ToxGroupPrivacyState
import im.tox.tox4j.core.enums.ToxGroupRole
import im.tox.tox4j.core.enums.ToxGroupTopicLock
import im.tox.tox4j.core.enums.ToxGroupVoiceState
import im.tox.tox4j.core.enums.ToxMessageType
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val ALICE = PublicKey("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39")
private val GROUP = ToxGroupNumber(2)
private val PEER = ToxGroupPeerNumber(5)

class ToxGroupEventsTest {
    private val listener = ToxEventListener().apply {
        contactMapping = listOf(ALICE to 3)
        unknownFriendHandler = { error("unexpected unknown friend $it") }
    }

    @Test
    fun `an invite from a friend is handed on with their key, the data unchanged and the name decoded`() {
        val invites = mutableListOf<Triple<String, ByteArray, String>>()
        listener.groupInviteHandler = { pk, data, name -> invites.add(Triple(pk, data, name)) }
        val data = ByteArray(64) { it.toByte() }

        listener.groupInvite(ToxFriendNumber(3), data, "Grüße".toByteArray(), Unit)

        val (from, handedOn, name) = invites.single()
        assertEquals(ALICE.string(), from)
        assertContentEquals(data, handedOn)
        assertEquals("Grüße", name)
    }

    @Test
    fun `an invite from a friend number we do not know is dropped`() {
        val unknown = mutableListOf<Int>()
        listener.unknownFriendHandler = { unknown.add(it) }
        listener.groupInviteHandler = { _, _, _ -> error("must not dispatch") }

        listener.groupInvite(ToxFriendNumber(9), ByteArray(64), ByteArray(0), Unit)

        assertEquals(listOf(9), unknown)
    }

    @Test
    fun `the password event says only whether there is one`() {
        val seen = mutableListOf<Pair<Int, Boolean>>()
        listener.groupPasswordHandler = { group, hasPassword -> seen.add(group to hasPassword) }

        listener.groupPassword(GROUP, "geheim".toByteArray(), Unit)
        listener.groupPassword(GROUP, ByteArray(0), Unit)

        assertEquals(listOf(2 to true, 2 to false), seen)
    }

    @Test
    fun `state events are handed on with Toxi's types`() {
        val seen = mutableListOf<Any>()
        listener.groupTopicHandler = { group, topic -> seen.add(group to topic) }
        listener.groupTopicLockHandler = { group, locked -> seen.add(group to locked) }
        listener.groupPrivacyHandler = { group, privacy -> seen.add(group to privacy) }
        listener.groupVoiceHandler = { group, voice -> seen.add(group to voice) }
        listener.groupPeerLimitHandler = { group, limit -> seen.add(group to limit) }

        listener.groupTopic(GROUP, PEER, "Thema ✓".toByteArray(), Unit)
        listener.groupTopicLock(GROUP, ToxGroupTopicLock.ENABLED, Unit)
        listener.groupTopicLock(GROUP, ToxGroupTopicLock.DISABLED, Unit)
        listener.groupPrivacyState(GROUP, ToxGroupPrivacyState.PUBLIC, Unit)
        listener.groupVoiceState(GROUP, ToxGroupVoiceState.MODERATOR, Unit)
        listener.groupPeerLimit(GROUP, 42, Unit)

        assertEquals<List<Any>>(
            listOf(
                2 to "Thema ✓",
                2 to true,
                2 to false,
                2 to GroupPrivacy.Public,
                2 to GroupVoice.Moderators,
                2 to 42,
            ),
            seen,
        )
    }

    @Test
    fun `peer events carry the group number and the peer ID`() {
        val seen = mutableListOf<Any>()
        listener.groupSelfJoinHandler = { seen.add("self" to it) }
        listener.groupJoinFailHandler = { group, reason -> seen.add(group to reason) }
        listener.groupPeerJoinHandler = { group, peer -> seen.add("join" to (group to peer)) }
        listener.groupPeerExitHandler = { group, peer, type, name -> seen.add(listOf(group, peer, type, name)) }
        listener.groupPeerNameHandler = { group, peer, name -> seen.add(listOf(group, peer, name)) }
        listener.groupModerationHandler = { group, source, target, event ->
            seen.add(listOf(group, source, target, event))
        }

        listener.groupSelfJoin(GROUP, Unit)
        listener.groupJoinFail(GROUP, ToxGroupJoinFail.INVALID_PASSWORD, Unit)
        listener.groupPeerJoin(GROUP, PEER, Unit)
        listener.groupPeerExit(GROUP, PEER, ToxGroupExitType.KICK, "Bob".toByteArray(), "bye".toByteArray(), Unit)
        listener.groupPeerName(GROUP, PEER, "Bobby".toByteArray(), Unit)
        listener.groupModeration(GROUP, ToxGroupPeerNumber(0), PEER, ToxGroupModEvent.OBSERVER, Unit)

        assertEquals(
            listOf(
                "self" to 2,
                2 to GroupDisconnectReason.InvalidPassword,
                "join" to (2 to 5),
                listOf(2, 5, GroupExitType.Kicked, "Bob"),
                listOf(2, 5, "Bobby"),
                listOf(2, 0, 5, GroupModeration.Observer),
            ),
            seen,
        )
    }

    @Test
    fun `messages keep their type and toxcore's message ID, private ones go to their own handler`() {
        val messages = mutableListOf<List<Any>>()
        val private = mutableListOf<List<Any>>()
        listener.groupMessageHandler = { group, peer, type, text, id ->
            messages.add(listOf(group, peer, type, text, id))
        }
        listener.groupPrivateMessageHandler = { group, peer, type, text, id ->
            private.add(listOf(group, peer, type, text, id))
        }

        listener.groupMessage(GROUP, PEER, ToxMessageType.ACTION, "winkt".toByteArray(), ToxGroupMessageId(-7), Unit)
        val psst = "psst".toByteArray()
        listener.groupPrivateMessage(GROUP, PEER, ToxMessageType.NORMAL, psst, ToxGroupMessageId(9), Unit)

        assertEquals<List<List<Any>>>(listOf(listOf(2, 5, MessageType.Action, "winkt", -7)), messages)
        assertEquals<List<List<Any>>>(listOf(listOf(2, 5, MessageType.Normal, "psst", 9)), private)
    }
}

class ToxGroupTypesTest {
    @Test
    fun `toxcore's group enums map to Toxi's one to one`() {
        assertEquals(
            GroupPrivacy.entries,
            ToxGroupPrivacyState.entries.map { it.toGroupPrivacy() }.sortedBy { it.ordinal },
        )
        GroupPrivacy.entries.forEach { assertEquals(it, it.toToxType().toGroupPrivacy()) }
        assertEquals(
            listOf(GroupVoice.All, GroupVoice.Moderators, GroupVoice.Founder),
            listOf(ToxGroupVoiceState.ALL, ToxGroupVoiceState.MODERATOR, ToxGroupVoiceState.FOUNDER)
                .map { it.toGroupVoice() },
        )
        assertEquals(
            listOf(GroupRole.Founder, GroupRole.Moderator, GroupRole.User, GroupRole.Observer),
            listOf(ToxGroupRole.FOUNDER, ToxGroupRole.MODERATOR, ToxGroupRole.USER, ToxGroupRole.OBSERVER)
                .map { it.toGroupRole() },
        )
        assertEquals(
            GroupExitType.entries,
            ToxGroupExitType.entries.map { it.toGroupExitType() }.sortedBy { it.ordinal },
        )
        assertEquals(
            GroupModeration.entries,
            ToxGroupModEvent.entries.map { it.toGroupModeration() }.sortedBy { it.ordinal },
        )
        assertEquals(
            listOf(
                GroupDisconnectReason.PeerLimit,
                GroupDisconnectReason.InvalidPassword,
                GroupDisconnectReason.JoinFailed,
            ),
            listOf(ToxGroupJoinFail.PEER_LIMIT, ToxGroupJoinFail.INVALID_PASSWORD, ToxGroupJoinFail.UNKNOWN)
                .map { it.toDisconnectReason() },
        )
    }

    @Test
    fun `an invite starts with the chat ID of its group`() {
        val chatId = ByteArray(ChatId.SIZE) { (it * 3).toByte() }
        val invite = chatId + ByteArray(32) { 0x55 }

        assertEquals(ChatId.fromBytes(chatId), chatIdOfInvite(invite))
        assertEquals(ChatId.fromBytes(chatId), chatIdOfInvite(chatId))
        assertNull(chatIdOfInvite(chatId.copyOf(ChatId.SIZE - 1)))
    }
}
