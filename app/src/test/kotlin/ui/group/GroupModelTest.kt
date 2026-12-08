// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import im.toxi.app.ui.contactlist.ChatLine
import im.toxi.app.ui.contactlist.ChatRow
import im.toxi.app.ui.contactlist.HomeEntry
import im.toxi.app.ui.contactlist.homeEntries
import im.toxi.app.ui.design.BubblePosition
import im.toxi.app.ui.design.Presence
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupInvite
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupUnread
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val SELF = "5E1F0000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** Noon of the tenth day of 1970, UTC. */
private const val NOON = 10 * DAY + DAY / 2

class GroupModelTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private var nextId = 1L

    private fun group(
        connection: GroupConnection = GroupConnection.Connected,
        reason: GroupDisconnectReason? = null,
        membership: GroupMembership = GroupMembership.Member,
        role: GroupRole = GroupRole.User,
        voice: GroupVoice = GroupVoice.All,
        name: String = "Birds",
    ) = GroupChat(
        CHAT_ID,
        name = name,
        selfPublicKey = SELF,
        selfName = "Robin",
        selfRole = role,
        voice = voice,
        membership = membership,
        connection = connection,
        disconnectReason = reason,
    )

    private fun message(
        text: String,
        sender: Sender,
        time: Long,
        peer: String? = ADA,
        name: String = "Ada",
        private: Boolean = false,
        type: MessageType = MessageType.Normal,
    ) = GroupMessage(
        CHAT_ID,
        sender,
        if (sender == Sender.Sent && !private) null else peer,
        if (sender == Sender.Sent && !private) "" else name,
        private,
        type,
        text,
        1,
        time,
    ).apply { id = nextId++ }

    @Test
    fun `the status is what toxcore reported, and leaving or a missing group come first`() {
        assertEquals(GroupStatus.Connected, statusOf(group()))
        assertEquals(GroupStatus.Connecting, statusOf(group(GroupConnection.Connecting)))
        assertEquals(GroupStatus.Disconnected, statusOf(group(GroupConnection.Disconnected)))
        val reasons = mapOf(
            GroupDisconnectReason.InvalidPassword to GroupStatus.WrongPassword,
            GroupDisconnectReason.PeerLimit to GroupStatus.Full,
            GroupDisconnectReason.JoinFailed to GroupStatus.NotFound,
            GroupDisconnectReason.Kicked to GroupStatus.Kicked,
        )
        for ((reason, status) in reasons) assertEquals(status, statusOf(group(GroupConnection.Disconnected, reason)))
        assertEquals(GroupStatus.Left, statusOf(group(membership = GroupMembership.Left)))
        assertEquals(GroupStatus.Missing, statusOf(group(membership = GroupMembership.Missing)))
    }

    @Test
    fun `nothing is sent unless the group is connected, and toxcore's role rules decide the rest`() {
        assertNull(sendBlockOf(group(), null))
        assertEquals(SendBlock.Connecting, sendBlockOf(group(GroupConnection.Connecting), null))
        assertEquals(SendBlock.NotConnected, sendBlockOf(group(GroupConnection.Disconnected), null))
        assertEquals(
            SendBlock.NotConnected,
            sendBlockOf(group(GroupConnection.Disconnected, GroupDisconnectReason.InvalidPassword), null),
        )
        assertEquals(SendBlock.Left, sendBlockOf(group(membership = GroupMembership.Left), null))
        assertEquals(SendBlock.Missing, sendBlockOf(group(membership = GroupMembership.Missing), null))

        assertEquals(SendBlock.Observer, sendBlockOf(group(role = GroupRole.Observer), null))
        assertEquals(SendBlock.ModeratorsOnly, sendBlockOf(group(voice = GroupVoice.Moderators), null))
        assertNull(sendBlockOf(group(voice = GroupVoice.Moderators, role = GroupRole.Moderator), null))
        assertEquals(SendBlock.FounderOnly, sendBlockOf(group(voice = GroupVoice.Founder), null))
        assertNull(sendBlockOf(group(voice = GroupVoice.Founder, role = GroupRole.Founder), null))

        // A private message ignores the voice state, but not the observer role, and needs the peer there.
        val ada = GroupPeer(CHAT_ID, ADA, "Ada", online = true)
        assertNull(sendBlockOf(group(voice = GroupVoice.Founder), ada))
        assertEquals(SendBlock.Observer, sendBlockOf(group(role = GroupRole.Observer), ada))
        assertEquals(SendBlock.PeerNotHere, sendBlockOf(group(), ada.copy(online = false)))
        assertEquals(SendBlock.Connecting, sendBlockOf(group(GroupConnection.Connecting), ada))
    }

    @Test
    fun `a group without a name is called by the start of its chat ID`() {
        assertEquals("Birds", displayNameOf(group()) { "Group $it" })
        assertEquals("Group 10C00EB2", displayNameOf(group(name = " ")) { "Group $it" })
    }

    @Test
    fun `a row shows the last message, else the topic, with the unread count and mute`() {
        val quiet = GroupChat("A".repeat(64), name = "Quiet", topic = "Nothing here", muted = true)
        val empty = GroupChat("B".repeat(64), name = "Empty")
        val busy = group()
        val last = message("hello", Sender.Received, NOON, private = true)
        val rows = groupRows(
            listOf(quiet, empty, busy),
            listOf(last),
            listOf(GroupUnread(CHAT_ID, 3)),
        ) { "Group $it" }

        assertEquals(GroupLine.Topic("Nothing here"), rows[0].line)
        assertEquals(true, rows[0].muted)
        assertEquals(0L, rows[0].lastActivity)
        assertEquals(GroupLine.None, rows[1].line)
        assertEquals(GroupLine.Message("Ada", "hello", private = true, action = false), rows[2].line)
        assertEquals(3, rows[2].unread)
        assertEquals(NOON, rows[2].lastActivity)

        val own = groupRows(listOf(busy), listOf(message("me", Sender.Sent, NOON)), emptyList()) { it }
        assertEquals(GroupLine.Message(null, "me", private = false, action = false), own.single().line)
    }

    @Test
    fun `groups stand among the contacts by their last message, or by whether they are connected`() {
        fun chat(key: String, presence: Presence, last: Long) =
            ChatRow(key, key, null, presence, "", ChatLine.None, last, unread = false)
        fun row(id: String, status: GroupStatus, last: Long) = GroupRow(id, id, status, GroupLine.None, 0, false, last)

        val entries = homeEntries(
            listOf(
                chat("talked", Presence.Offline, 5_000),
                chat("online", Presence.Available, 0),
                chat("off", Presence.Offline, 0),
            ),
            listOf(
                row("newest", GroupStatus.Connecting, 9_000),
                row("between", GroupStatus.Connected, 1_000),
                row("connected", GroupStatus.Connected, 0),
                row("down", GroupStatus.Disconnected, 0),
            ),
        )
        assertEquals(
            listOf("g:newest", "c:talked", "g:between", "c:online", "g:connected", "c:off", "g:down"),
            entries.map { it.key },
        )
        assertTrue(entries.first() is HomeEntry.Group)
    }

    @Test
    fun `an invite names the friend`() {
        val invite = GroupInvite(ADA, byteArrayOf(1), "Birds", 5L).apply { id = 7 }
        assertEquals(
            listOf(GroupInviteRow(7, "Birds", "Ada")),
            inviteRows(listOf(invite)) { if (it == ADA) "Ada" else "?" },
        )
    }

    @Test
    fun `a mention is the user's name after an at sign, in any case, and not part of a longer word`() {
        assertEquals(listOf(4..9), mentionRanges("hey @Robin!", "Robin"))
        assertEquals(listOf(0..5, 11..16), mentionRanges("@robin and @ROBIN", "Robin"))
        assertEquals(emptyList(), mentionRanges("@Robinson is not me", "Robin"))
        assertEquals(emptyList(), mentionRanges("Robin without the sign", "Robin"))
        assertEquals(listOf(0..9), mentionRanges("@Anna Lena, hi", " Anna Lena "))
        assertEquals(emptyList(), mentionRanges("@ anyone", ""))
    }

    @Test
    fun `the chat starts each day with its line and joins runs of one author to one audience`() {
        val items = buildGroupItems(
            listOf(
                message("yesterday", Sender.Received, NOON - DAY),
                message("one", Sender.Received, NOON),
                message("two @Robin", Sender.Received, NOON + MINUTE / 2),
                message("psst", Sender.Received, NOON + MINUTE / 2 + 1, private = true),
                message("from Bob", Sender.Received, NOON + MINUTE, peer = BOB, name = "Bob"),
                message("mine", Sender.Sent, NOON + 2 * MINUTE),
                message("waves", Sender.Sent, NOON + 2 * MINUTE + 1, type = MessageType.Action),
                message("to Ada", Sender.Sent, NOON + 3 * MINUTE, private = true),
            ),
            selfName = "Robin",
            zone = utc,
        )
        assertEquals(2, items.count { it is GroupDayItem })
        assertEquals(items.size, items.map { it.key }.toSet().size)
        val texts = items.filterIsInstance<GroupTextItem>().associateBy { it.text }

        assertEquals(true to BubblePosition.First, texts.getValue("one").let { it.showAuthor to it.position })
        assertEquals(false to BubblePosition.Last, texts.getValue("two @Robin").let { it.showAuthor to it.position })
        assertEquals(listOf(4..9), texts.getValue("two @Robin").mentions)
        // A private message is not part of the run of messages to everyone.
        assertEquals(true to true, texts.getValue("psst").let { it.private to it.showAuthor })
        assertEquals(true, texts.getValue("from Bob").showAuthor)
        // An action stands alone, and our own messages carry no author line.
        assertEquals(BubblePosition.Single, texts.getValue("mine").position)
        assertEquals(false, texts.getValue("mine").showAuthor)
        assertEquals(true, texts.getValue("waves").action)
        val toAda = texts.getValue("to Ada")
        assertEquals(listOf(true, true, "Ada"), listOf(toAda.outgoing, toAda.private, toAda.peerName))
        // Our own messages never count as mentions.
        assertEquals(
            emptyList(),
            buildGroupItems(listOf(message("@Robin", Sender.Sent, NOON)), "Robin", utc)
                .filterIsInstance<GroupTextItem>().single().mentions,
        )
    }

    @Test
    fun `the member list starts with the user, then who is there, by role and name`() {
        val peers = listOf(
            GroupPeer(CHAT_ID, BOB, "bob", GroupRole.User, online = true),
            GroupPeer(CHAT_ID, ADA, "Ada", GroupRole.Moderator, online = false),
            GroupPeer(CHAT_ID, "C".repeat(64), "", GroupRole.Founder, online = true),
            GroupPeer(CHAT_ID, SELF, "Robin", GroupRole.User, online = true),
        )
        val rows = memberRows(group(), peers, "Unnamed")
        assertEquals(listOf("Robin", "Unnamed", "bob", "Ada"), rows.map { it.name })
        assertEquals(listOf(true, false, false, false), rows.map { it.self })
        assertEquals(listOf(true, true, true, false), rows.map { it.online })
    }

    @Test
    fun `a member offers what the user's role allows with them, and ignoring to everyone`() {
        val peers = listOf(
            GroupPeer(CHAT_ID, ADA, "Ada", GroupRole.Founder, online = true),
            GroupPeer(CHAT_ID, BOB, "bob", GroupRole.User, online = true),
            GroupPeer(CHAT_ID, "C".repeat(64), "Carol", GroupRole.Observer, online = false),
        )
        fun rows(role: GroupRole, connection: GroupConnection = GroupConnection.Connected) =
            memberRows(group(connection, role = role), peers, "Unnamed", ignored = setOf("C".repeat(64)))
                .associateBy { it.name }

        val founder = rows(GroupRole.Founder)
        assertEquals(setOf(GroupRole.Moderator, GroupRole.Observer), founder.getValue("bob").roles)
        assertTrue(founder.getValue("bob").canKick && founder.getValue("bob").canWritePrivately)
        // Carol is away: toxcore acts on no one it does not have, but ignoring works also then.
        val carol = founder.getValue("Carol")
        assertFalse(carol.canWritePrivately || carol.canKick || carol.roles.isNotEmpty())
        assertTrue(carol.canIgnore && carol.ignored)

        val moderator = rows(GroupRole.Moderator)
        assertEquals(setOf(GroupRole.Observer), moderator.getValue("bob").roles)
        assertTrue(moderator.getValue("bob").canKick)
        assertEquals(emptySet(), moderator.getValue("Ada").roles)
        assertFalse(moderator.getValue("Ada").canKick)

        val user = rows(GroupRole.User).getValue("bob")
        assertEquals(listOf(true, false, true), listOf(user.canWritePrivately, user.canKick, user.canIgnore))
        assertEquals(emptySet(), user.roles)

        val observer = rows(GroupRole.Observer).getValue("Ada")
        assertEquals(listOf(false, true), listOf(observer.canWritePrivately, observer.canIgnore))

        // Disconnected, toxcore has nobody: only ignoring is left; the own row never offers anything.
        val disconnected = rows(GroupRole.Founder, GroupConnection.Disconnected).values
        assertEquals(listOf(false, true, true, true), disconnected.map { it.hasActions })
        assertTrue(disconnected.none { it.canWritePrivately || it.canKick || it.roles.isNotEmpty() })
    }

    @Test
    fun `the info shows the settings to everyone, and the controls only to who may use them now`() {
        val unnamed = { key: String -> "Group $key" }
        fun info(
            role: GroupRole,
            connection: GroupConnection = GroupConnection.Connected,
            topicLocked: Boolean = true,
            membership: GroupMembership = GroupMembership.Member,
        ) = groupInfoState(
            group(connection, membership = membership, role = role).copy(
                topic = "Herons",
                topicLocked = topicLocked,
                peerLimit = 40,
                hasPassword = true,
            ),
            peers = listOf(GroupPeer(CHAT_ID, BOB, "bob", GroupRole.User, online = true)),
            ignored = setOf(BOB),
            friends = emptyList(),
            unnamedGroup = unnamed,
            unnamedMember = "Unnamed",
        )

        val founder = info(GroupRole.Founder)
        assertEquals("Herons", founder.topic)
        assertEquals(40, founder.peerLimit)
        assertTrue(founder.hasPassword && founder.topicLocked)
        assertTrue(founder.canSetTopic && founder.canChangeSettings && founder.canDisconnect)
        assertFalse(founder.settingsNeedConnection || founder.canReconnect)
        assertTrue(founder.members.single { it.name == "bob" }.ignored)

        val moderator = info(GroupRole.Moderator)
        assertTrue(moderator.canSetTopic)
        assertFalse(moderator.canChangeSettings || moderator.settingsNeedConnection)
        assertFalse(info(GroupRole.User).canSetTopic)
        assertTrue(info(GroupRole.User, topicLocked = false).canSetTopic)
        assertFalse(info(GroupRole.Observer, topicLocked = false).canSetTopic)

        // Disconnected: nothing to change, the founder is told why, connecting again is offered.
        val away = info(GroupRole.Founder, GroupConnection.Disconnected)
        assertFalse(away.canSetTopic || away.canChangeSettings || away.canDisconnect || away.canInvite)
        assertTrue(away.settingsNeedConnection && away.canReconnect)
        assertFalse(info(GroupRole.User, GroupConnection.Disconnected).settingsNeedConnection)
        // Connecting: toxcore takes the settings already.
        assertTrue(info(GroupRole.Founder, GroupConnection.Connecting).canChangeSettings)

        // Removed: the banner of the chat says what can be done, not this button.
        val kicked = groupInfoState(
            group(GroupConnection.Disconnected, GroupDisconnectReason.Kicked, role = GroupRole.User),
            emptyList(),
            emptySet(),
            emptyList(),
            unnamed,
            "Unnamed",
        )
        assertFalse(kicked.canReconnect)

        val left = info(GroupRole.Founder, membership = GroupMembership.Left)
        assertFalse(left.member || left.canSetTopic || left.canChangeSettings || left.settingsNeedConnection)
        assertFalse(left.canDisconnect || left.canReconnect)
        assertEquals(listOf(true, false), left.members.map { it.hasActions || it.self })
    }

    @Test
    fun `only friends who are online can be invited`() {
        val rows = inviteFriendRows(
            listOf(
                Contact(BOB, name = "bob", connectionStatus = ConnectionStatus.UDP),
                Contact(ADA, name = "Ada", connectionStatus = ConnectionStatus.None),
                Contact(SELF, name = "", connectionStatus = ConnectionStatus.TCP),
            ),
        )
        assertEquals(listOf("5E1F 0000", "bob"), rows.map { it.name })
    }

    @Test
    fun `a chat ID is checked as it is typed`() {
        assertEquals(ChatIdProblem.Empty, chatIdProblem(""))
        assertEquals(ChatIdProblem.Length(3), chatIdProblem("ABC"))
        assertEquals(ChatIdProblem.NotHex, chatIdProblem("XYZ"))
        assertEquals(ChatIdProblem.Length(65), chatIdProblem(CHAT_ID + "0"))
        assertNull(chatIdProblem(CHAT_ID))
        assertNull(chatIdProblem(CHAT_ID.lowercase()))
    }
}
