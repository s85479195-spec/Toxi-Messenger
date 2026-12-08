// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupRole

/**
 * What the user interface offers for a group, from what Toxi stored of it: our role, the group's settings, our
 * membership and how far the connection got. It follows the checks of toxcore 0.2.25: the roles as in
 * [GroupPermissions], and tox.c, which refuses messages, the topic, invites and the founder's controls while the
 * group is disconnected. The interface shows only what is true here and hides the rest.
 *
 * toxcore decides in the end. The stored state can be a moment behind toxcore (events are written one after the
 * other), and an action can still fail, e.g. because the peer left meanwhile; [GroupManager] then returns the
 * reason as a [GroupFailure].
 */
data class GroupCapabilities(
    /** A message to the whole group: not as an observer, and only if the voice state lets our role speak. */
    val sendMessage: Boolean,
    val setTopic: Boolean,

    /** Inviting a friend, who also has to be online; every role may. */
    val invite: Boolean,

    /** The founder's controls: password, privacy state, peer limit, voice state and topic lock. */
    val changeSettings: Boolean,

    /** Leaving the group's connections while keeping the group with keys and role ([GroupManager.disconnect]). */
    val disconnect: Boolean,

    /** Connecting again to a group toxcore has, without new keys ([GroupManager.reconnect]). */
    val reconnect: Boolean,
) {
    companion object {
        fun of(group: GroupChat): GroupCapabilities {
            val member = group.membership == GroupMembership.Member
            val reachable = member && group.connection != GroupConnection.Disconnected
            val role = group.selfRole
            return GroupCapabilities(
                sendMessage = reachable && GroupPermissions.canSendMessage(role, group.voice),
                setTopic = reachable && GroupPermissions.canSetTopic(role, group.topicLocked),
                invite = reachable,
                changeSettings = reachable && GroupPermissions.canChangeGroupSettings(role),
                disconnect = reachable,
                reconnect = member && group.connection == GroupConnection.Disconnected,
            )
        }
    }
}

/**
 * What the user interface offers for another peer of a group, from what Toxi stored: our role and the peer's,
 * and whether the peer is there right now. Nothing is offered for ourselves, nor in a group we are not a member
 * of. See [GroupCapabilities] for what this cannot know.
 */
data class GroupPeerCapabilities(
    /** Only to a peer who is there; observers send none. */
    val sendPrivateMessage: Boolean,
    val kick: Boolean,

    /** The roles we may give the peer: never founder, never the role they have. Empty if none. */
    val roles: Set<GroupRole>,

    /**
     * Ignoring the peer, or no longer: on this device only, open to every role, also while the peer is away
     * ([GroupManager.setIgnored] says how long it lasts).
     */
    val ignore: Boolean,
) {
    companion object {
        private val NONE = GroupPeerCapabilities(false, false, emptySet(), false)

        fun of(group: GroupChat, peer: GroupPeer): GroupPeerCapabilities {
            if (group.membership != GroupMembership.Member || peer.chatId != group.chatId) return NONE
            if (peer.publicKey == group.selfPublicKey) return NONE
            // toxcore acts on a peer only while it has them in the group.
            val there = group.connection != GroupConnection.Disconnected && peer.online
            val role = group.selfRole
            return GroupPeerCapabilities(
                sendPrivateMessage = there && GroupPermissions.canSendPrivateMessage(role),
                kick = there && GroupPermissions.canKick(role, peer.role),
                roles = if (there) GroupPermissions.assignableRoles(role, peer.role) else emptySet(),
                ignore = true,
            )
        }
    }
}
