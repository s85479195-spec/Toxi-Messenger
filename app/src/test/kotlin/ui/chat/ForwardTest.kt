// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.SendBlock
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMembership
import org.junit.Assert.assertEquals
import org.junit.Test

class ForwardTest {
    private val ada = "A".repeat(64)
    private val bob = "B".repeat(64)
    private val cleo = "C".repeat(64)

    @Test
    fun `the other contacts come first, then the groups the user is in, each by name`() {
        val targets = forwardTargets(
            contacts = listOf(
                Contact(cleo, name = "cleo", connectionStatus = ConnectionStatus.UDP),
                Contact(ada, name = "Ada"),
                Contact(bob, name = ""),
            ),
            groups = listOf(
                GroupChat("1".repeat(64), name = "Zebra", connection = GroupConnection.Connected),
                GroupChat("2".repeat(64), name = "Alps"),
                GroupChat("3".repeat(64), name = "Gone", membership = GroupMembership.Left),
            ),
            current = ada,
            contactName = { it.name.ifEmpty { "Unknown" } },
            groupName = { it.name },
        )
        assertEquals(listOf("cleo", "Unknown", "Alps", "Zebra"), targets.map { it.name })
        assertEquals(
            listOf(Presence.Available, Presence.Offline),
            targets.filterIsInstance<ForwardTarget.Friend>().map { it.presence },
        )
        assertEquals(
            listOf(SendBlock.NotConnected, null),
            targets.filterIsInstance<ForwardTarget.Group>().map { it.block },
        )
    }

    @Test
    fun `a text waits for a contact, a file does not, and a group takes no file and nothing while it cannot`() {
        val online = ForwardTarget.Friend(ada, "Ada", Presence.Away)
        val offline = ForwardTarget.Friend(bob, "Bob", Presence.Offline)
        val group = ForwardTarget.Group("1".repeat(64), "Group", block = null)
        val away = ForwardTarget.Group("2".repeat(64), "Away", block = SendBlock.Connecting)

        assertEquals(listOf(null, null, null), listOf(online, offline, group).map { it.refusal(file = false) })
        assertEquals(ForwardRefusal.Group(SendBlock.Connecting), away.refusal(file = false))
        assertEquals(null, online.refusal(file = true))
        assertEquals(ForwardRefusal.FileToOffline, offline.refusal(file = true))
        assertEquals(ForwardRefusal.FileToGroup, group.refusal(file = true))
    }
}
