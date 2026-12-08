// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupRole.Founder
import im.toxi.core.vo.GroupRole.Moderator
import im.toxi.core.vo.GroupRole.Observer
import im.toxi.core.vo.GroupRole.User
import im.toxi.core.vo.GroupVoice
import kotlin.test.Test
import kotlin.test.assertEquals

/** The table in GROUPS_DESIGN.md, section 5, which follows the checks in toxcore's group_chats.c. */
class GroupPermissionsTest {
    private fun roles(allowed: (GroupRole) -> Boolean) = GroupRole.entries.filter(allowed).toSet()

    @Test
    fun `who may send to the whole group depends on the voice state`() {
        assertEquals(
            setOf(Founder, Moderator, User),
            roles { GroupPermissions.canSendMessage(it, GroupVoice.All) },
        )
        assertEquals(setOf(Founder, Moderator), roles { GroupPermissions.canSendMessage(it, GroupVoice.Moderators) })
        assertEquals(setOf(Founder), roles { GroupPermissions.canSendMessage(it, GroupVoice.Founder) })
    }

    @Test
    fun `everyone but observers may send private messages, whatever the voice state`() {
        assertEquals(setOf(Founder, Moderator, User), roles(GroupPermissions::canSendPrivateMessage))
    }

    @Test
    fun `the topic lock keeps users from setting the topic`() {
        assertEquals(setOf(Founder, Moderator), roles { GroupPermissions.canSetTopic(it, topicLocked = true) })
        assertEquals(setOf(Founder, Moderator, User), roles { GroupPermissions.canSetTopic(it, topicLocked = false) })
    }

    @Test
    fun `the founder kicks anyone else, moderators only users and observers`() {
        val kicks = GroupRole.entries.associateWith { self -> roles { GroupPermissions.canKick(self, it) } }
        assertEquals(
            mapOf(
                Founder to setOf(Moderator, User, Observer),
                Moderator to setOf(User, Observer),
                User to emptySet(),
                Observer to emptySet(),
            ),
            kicks,
        )
    }

    @Test
    fun `nobody becomes founder, and moderators only move peers between user and observer`() {
        fun changes(self: GroupRole) = GroupRole.entries.flatMap { target ->
            GroupRole.entries.filter { GroupPermissions.canSetRole(self, target, it) }.map { target to it }
        }.toSet()

        assertEquals(
            setOf(
                Moderator to User,
                Moderator to Observer,
                User to Moderator,
                User to Observer,
                Observer to Moderator,
                Observer to User,
            ),
            changes(Founder),
        )
        assertEquals(setOf(User to Observer, Observer to User), changes(Moderator))
        assertEquals(emptySet(), changes(User))
        assertEquals(emptySet(), changes(Observer))
    }

    @Test
    fun `only the founder changes password, privacy, peer limit, voice state and topic lock`() {
        assertEquals(setOf(Founder), roles(GroupPermissions::canChangeGroupSettings))
    }

    @Test
    fun `the roles one may give are those canSetRole allows, never founder nor the role the peer has`() {
        for (self in GroupRole.entries) {
            for (target in GroupRole.entries) {
                val assignable = GroupPermissions.assignableRoles(self, target)
                assertEquals(roles { GroupPermissions.canSetRole(self, target, it) }, assignable)
                assertEquals(false, Founder in assignable || target in assignable)
            }
        }
        assertEquals(setOf(Moderator, Observer), GroupPermissions.assignableRoles(Founder, User))
        assertEquals(setOf(User), GroupPermissions.assignableRoles(Moderator, Observer))
    }
}
