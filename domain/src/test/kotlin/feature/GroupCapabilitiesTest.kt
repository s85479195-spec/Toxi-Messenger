// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupRole.Founder
import im.toxi.core.vo.GroupRole.Moderator
import im.toxi.core.vo.GroupRole.Observer
import im.toxi.core.vo.GroupRole.User
import im.toxi.core.vo.GroupVoice
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the user interface may offer, from the stored group and peer: roles, settings, membership, connection. */
class GroupCapabilitiesTest {
    private val chatId = "A".repeat(64)
    private val self = "5".repeat(64)

    private fun group(
        role: GroupRole,
        voice: GroupVoice = GroupVoice.All,
        topicLocked: Boolean = true,
        membership: GroupMembership = GroupMembership.Member,
        connection: GroupConnection = GroupConnection.Connected,
    ) = GroupChat(
        chatId,
        name = "Gruppe",
        voice = voice,
        topicLocked = topicLocked,
        selfPublicKey = self,
        selfRole = role,
        membership = membership,
        connection = connection,
    )

    private fun peer(role: GroupRole, online: Boolean = true, key: String = "B".repeat(64)) =
        GroupPeer(chatId, key, "Peer", role, online = online)

    private fun GroupCapabilities.offered() =
        listOf(sendMessage, setTopic, invite, changeSettings, disconnect, reconnect)

    @Test
    fun `the founder may do everything in a connected group, an observer only invite and disconnect`() {
        assertEquals(List(5) { true } + false, GroupCapabilities.of(group(Founder)).offered())
        assertEquals(
            listOf(true, true, true, false, true, false),
            GroupCapabilities.of(group(Moderator)).offered(),
        )
        assertEquals(
            listOf(false, false, true, false, true, false),
            GroupCapabilities.of(group(Observer, topicLocked = false)).offered(),
        )
    }

    @Test
    fun `voice state and topic lock decide for users`() {
        val locked = GroupCapabilities.of(group(User, GroupVoice.Moderators, topicLocked = true))
        assertEquals(false to false, locked.sendMessage to locked.setTopic)
        val open = GroupCapabilities.of(group(User, GroupVoice.All, topicLocked = false))
        assertEquals(true to true, open.sendMessage to open.setTopic)
        val founderOnly = GroupCapabilities.of(group(Moderator, GroupVoice.Founder))
        assertEquals(false, founderOnly.sendMessage)
    }

    @Test
    fun `a disconnected group offers only reconnecting, a group we are not a member of nothing`() {
        val disconnected = group(Founder, connection = GroupConnection.Disconnected)
        assertEquals(List(5) { false } + true, GroupCapabilities.of(disconnected).offered())
        assertEquals(
            List(5) { true } + false,
            GroupCapabilities.of(group(Founder, connection = GroupConnection.Connecting)).offered(),
        )
        for (membership in listOf(GroupMembership.Left, GroupMembership.Missing)) {
            val notMember = group(Founder, membership = membership, connection = GroupConnection.Disconnected)
            assertEquals(List(6) { false }, GroupCapabilities.of(notMember).offered())
        }
    }

    @Test
    fun `for another peer, kick and roles go by role, private messages unless observer, ignore for all`() {
        fun of(self: GroupRole, target: GroupRole) = GroupPeerCapabilities.of(group(self), peer(target))

        assertEquals(GroupPeerCapabilities(true, true, setOf(User, Observer), true), of(Founder, Moderator))
        assertEquals(GroupPeerCapabilities(true, true, setOf(Moderator, Observer), true), of(Founder, User))
        assertEquals(GroupPeerCapabilities(true, false, emptySet(), true), of(Moderator, Founder))
        assertEquals(GroupPeerCapabilities(true, false, emptySet(), true), of(Moderator, Moderator))
        assertEquals(GroupPeerCapabilities(true, true, setOf(User), true), of(Moderator, Observer))
        assertEquals(GroupPeerCapabilities(true, false, emptySet(), true), of(User, Observer))
        assertEquals(GroupPeerCapabilities(false, false, emptySet(), true), of(Observer, User))
    }

    @Test
    fun `a peer who is away can only be ignored, and nothing is offered for ourselves or outside the group`() {
        val none = GroupPeerCapabilities(false, false, emptySet(), false)
        val away = GroupPeerCapabilities(false, false, emptySet(), true)
        assertEquals(away, GroupPeerCapabilities.of(group(Founder), peer(User, online = false)))
        val disconnected = group(Founder, connection = GroupConnection.Disconnected)
        assertEquals(away, GroupPeerCapabilities.of(disconnected, peer(User)))
        assertEquals(none, GroupPeerCapabilities.of(group(Founder), peer(User, key = self)))
        val left = group(Founder, membership = GroupMembership.Left)
        assertEquals(none, GroupPeerCapabilities.of(left, peer(User)))
        assertEquals(none, GroupPeerCapabilities.of(group(Founder), peer(User).copy(chatId = "C".repeat(64))))
    }
}
