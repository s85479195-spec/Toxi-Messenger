// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice

/**
 * What a role may do in a group, as toxcore 0.2.25 checks it before it sends anything (group_chats.c:
 * gc_send_message, gc_send_private_message, gc_set_topic, gc_set_peer_role, gc_kick_peer, gc_founder_set_*,
 * gc_invite_friend, gc_set_ignore). The user interface offers only what this allows; toxcore refuses the rest
 * anyway. Setting one's own name or status, inviting a friend and ignoring a peer (only on this device) are open
 * to every role. Nobody may kick, ignore or set the role of themselves. What else an action needs (membership,
 * a connection, the peer being there) is in [GroupCapabilities].
 */
object GroupPermissions {
    /** A message to the whole group. Observers never speak; the voice state decides for the others. */
    fun canSendMessage(self: GroupRole, voice: GroupVoice): Boolean = when (voice) {
        GroupVoice.All -> self != GroupRole.Observer
        GroupVoice.Moderators -> self == GroupRole.Founder || self == GroupRole.Moderator
        GroupVoice.Founder -> self == GroupRole.Founder
    }

    /** A private message to one peer; the voice state does not apply. */
    fun canSendPrivateMessage(self: GroupRole): Boolean = self != GroupRole.Observer

    fun canSetTopic(self: GroupRole, topicLocked: Boolean): Boolean = if (topicLocked) {
        self == GroupRole.Founder || self == GroupRole.Moderator
    } else {
        self != GroupRole.Observer
    }

    /** Removing [target] (another peer) from the group. Moderators may remove only users and observers. */
    fun canKick(self: GroupRole, target: GroupRole): Boolean = when (self) {
        GroupRole.Founder -> target != GroupRole.Founder
        GroupRole.Moderator -> target == GroupRole.User || target == GroupRole.Observer
        GroupRole.User, GroupRole.Observer -> false
    }

    /**
     * Giving another peer, who has [target] now, the role [newRole]. Nobody becomes founder; moderators only
     * move peers between user and observer.
     */
    fun canSetRole(self: GroupRole, target: GroupRole, newRole: GroupRole): Boolean {
        if (newRole == GroupRole.Founder || newRole == target || target == GroupRole.Founder) return false
        return when (self) {
            GroupRole.Founder -> true
            GroupRole.Moderator -> target != GroupRole.Moderator && newRole != GroupRole.Moderator
            GroupRole.User, GroupRole.Observer -> false
        }
    }

    /** Password, privacy state, peer limit, voice state and topic lock: the founder's controls. */
    fun canChangeGroupSettings(self: GroupRole): Boolean = self == GroupRole.Founder

    /** The roles [self] may give another peer who has [target] now; see [canSetRole]. */
    fun assignableRoles(self: GroupRole, target: GroupRole): Set<GroupRole> =
        GroupRole.entries.filterTo(LinkedHashSet()) { canSetRole(self, target, it) }
}
