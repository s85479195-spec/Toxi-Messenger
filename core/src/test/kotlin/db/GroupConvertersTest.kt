// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The group enums are stored by ordinal: the numbers below are in databases and must never change. */
class GroupConvertersTest {
    @Test
    fun `privacy is stored as 0 public, 1 private`() {
        assertEquals(listOf(0, 1), GroupPrivacy.entries.map(Converters::fromGroupPrivacy))
        assertEquals(listOf(GroupPrivacy.Public, GroupPrivacy.Private), listOf(0, 1).map(Converters::toGroupPrivacy))
    }

    @Test
    fun `voice is stored as 0 all, 1 moderators, 2 founder`() {
        assertEquals(listOf(0, 1, 2), GroupVoice.entries.map(Converters::fromGroupVoice))
        assertEquals(
            listOf(GroupVoice.All, GroupVoice.Moderators, GroupVoice.Founder),
            listOf(0, 1, 2).map(Converters::toGroupVoice),
        )
    }

    @Test
    fun `role is stored as 0 founder to 3 observer`() {
        assertEquals(listOf(0, 1, 2, 3), GroupRole.entries.map(Converters::fromGroupRole))
        assertEquals(
            listOf(GroupRole.Founder, GroupRole.Moderator, GroupRole.User, GroupRole.Observer),
            listOf(0, 1, 2, 3).map(Converters::toGroupRole),
        )
    }

    @Test
    fun `membership is stored as 0 member, 1 left, 2 missing`() {
        assertEquals(listOf(0, 1, 2), GroupMembership.entries.map(Converters::fromGroupMembership))
        assertEquals(
            listOf(GroupMembership.Member, GroupMembership.Left, GroupMembership.Missing),
            listOf(0, 1, 2).map(Converters::toGroupMembership),
        )
    }

    @Test
    fun `connection is stored as 0 disconnected, 1 connecting, 2 connected`() {
        assertEquals(listOf(0, 1, 2), GroupConnection.entries.map(Converters::fromGroupConnection))
        assertEquals(
            listOf(GroupConnection.Disconnected, GroupConnection.Connecting, GroupConnection.Connected),
            listOf(0, 1, 2).map(Converters::toGroupConnection),
        )
    }

    @Test
    fun `the reason for a disconnect is stored by ordinal, and no reason as null`() {
        assertEquals(listOf(0, 1, 2, 3), GroupDisconnectReason.entries.map(Converters::fromGroupDisconnectReason))
        GroupDisconnectReason.entries.forEach { assertEquals(it, Converters.toGroupDisconnectReason(it.ordinal)) }
        assertNull(Converters.fromGroupDisconnectReason(null))
        assertNull(Converters.toGroupDisconnectReason(null))
    }
}
