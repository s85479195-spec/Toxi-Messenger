// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.GroupLine
import im.toxi.app.ui.group.GroupRow
import im.toxi.app.ui.group.GroupStatus
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val CAT = "CA700000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val DAN = "DA000000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val GROUP = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"

/** The rows of the chat list as the model builds, orders, filters and searches them. */
class HomeModelTest {
    private fun message(key: String, text: String, sender: Sender, type: MessageType = MessageType.Normal) =
        Message(key, text, sender, type, 0, 1L)

    @Test
    fun `the second line is typing, then the draft, then the last message, then the status message`() {
        val contacts = listOf(
            Contact(ADA, name = "Ada", statusMessage = "Counting", typing = true, draftMessage = "half"),
            Contact(BOB, name = "Bob", statusMessage = "Counting", draftMessage = "half"),
            Contact(CAT, name = "Cat", statusMessage = "Counting"),
            Contact(DAN, name = "Dan", statusMessage = "Counting"),
        )
        val latest = listOf(ADA, BOB, CAT).map { message(it, "hello", Sender.Received) }

        val lines = chatRows(contacts, "Unknown", latest).associate { it.publicKey to it.line }

        assertEquals(ChatLine.Typing, lines[ADA])
        assertEquals(ChatLine.Draft("half"), lines[BOB])
        assertEquals(ChatLine.Message(own = false, kind = PreviewKind.Text, text = "hello"), lines[CAT])
        assertEquals(ChatLine.Status("Counting"), lines[DAN])
        // Before Tox has said what the status message is, there is none to show or search.
        val fresh = chatRows(listOf(Contact(DAN)), "Unknown").single()
        assertEquals(ChatLine.None to "", fresh.line to fresh.statusMessage)
    }

    @Test
    fun `the preview marks the user's own messages and describes actions and files by kind`() {
        fun lineOf(message: Message) = chatRows(listOf(Contact(ADA)), "Unknown", listOf(message)).single().line

        assertEquals(
            ChatLine.Message(own = true, kind = PreviewKind.Text, text = "see you"),
            lineOf(message(ADA, "see you", Sender.Sent)),
        )
        assertEquals(
            ChatLine.Message(own = false, kind = PreviewKind.Action, text = "waves"),
            lineOf(message(ADA, "waves", Sender.Received, MessageType.Action)),
        )
        // The message of a file transfer holds the file name, not an id.
        assertEquals(
            ChatLine.Message(own = true, kind = PreviewKind.File, text = "holiday.png"),
            lineOf(message(ADA, "holiday.png", Sender.Sent, MessageType.FileTransfer)),
        )
        // Only the first line that has text; the row cuts the rest anyway.
        assertEquals(
            ChatLine.Message(own = false, kind = PreviewKind.Text, text = "first"),
            lineOf(message(ADA, "\n  first  \nsecond", Sender.Received)),
        )
    }

    @Test
    fun `counts, the old unread mark, muted and pinned go to the rows of their contacts`() {
        val contacts = listOf(
            Contact(ADA, name = "Ada", muted = true),
            Contact(BOB, name = "Bob", hasUnreadMessages = true, pinned = true),
            Contact(CAT, name = "Cat"),
        )
        val rows = chatRows(contacts, "Unknown", unread = listOf(ContactUnread(ADA, 3))).associateBy { it.publicKey }

        with(rows.getValue(ADA)) {
            assertEquals(Triple(3, false, true), Triple(unread, unreadUncounted, muted))
            assertTrue(hasUnread)
        }
        with(rows.getValue(BOB)) {
            assertEquals(Triple(0, true, true), Triple(unread, unreadUncounted, pinned))
            assertTrue(hasUnread)
        }
        assertFalse(rows.getValue(CAT).hasUnread)
    }

    private fun chat(
        key: String,
        last: Long,
        presence: Presence = Presence.Available,
        unread: Int = 0,
        pinned: Boolean = false,
        name: String = key,
        status: String = "",
    ) = ChatRow(
        key,
        name,
        null,
        presence,
        "",
        ChatLine.None,
        last,
        unread = unread,
        pinned = pinned,
        statusMessage = status,
    )

    private fun group(id: String, last: Long, unread: Int = 0, pinned: Boolean = false, name: String = id) = GroupRow(
        id,
        name,
        GroupStatus.Connected,
        GroupLine.None,
        unread,
        muted = false,
        lastActivity = last,
        pinned = pinned,
    )

    @Test
    fun `pinned chats stand on top, contacts and groups alike, each part in the order of D2`() {
        val entries = homeEntries(
            listOf(
                chat("new", 9_000),
                chat("pinned-old", 1_000, pinned = true),
                chat("never", 0, Presence.Offline),
                chat("pinned-never", 0, Presence.Offline, pinned = true),
            ),
            listOf(group("g-pinned", 5_000, pinned = true), group("g-mid", 4_000)),
        )

        assertEquals(
            listOf("g:g-pinned", "c:pinned-old", "c:pinned-never", "c:new", "g:g-mid", "c:never"),
            entries.map { it.key },
        )
        // Without pins the order is that of D2.
        assertEquals(
            listOf("c:new", "g:g-mid", "c:never"),
            homeEntries(listOf(chat("new", 9_000), chat("never", 0, Presence.Offline)), listOf(group("g-mid", 4_000)))
                .map { it.key },
        )
    }

    @Test
    fun `the filters keep unread chats, contacts or groups`() {
        val entries = homeEntries(
            listOf(chat("read", 3), chat("unread", 2, unread = 1), chat("marked", 1).copy(unreadUncounted = true)),
            listOf(group("quiet", 5), group("busy", 4, unread = 7)),
        )
        fun keys(filter: HomeFilter) = filterEntries(entries, filter, "").map { it.key }

        assertEquals(entries.map { it.key }, keys(HomeFilter.All))
        assertEquals(listOf("g:busy", "c:unread", "c:marked"), keys(HomeFilter.Unread))
        assertEquals(listOf("c:read", "c:unread", "c:marked"), keys(HomeFilter.Contacts))
        assertEquals(listOf("g:quiet", "g:busy"), keys(HomeFilter.Groups))
    }

    @Test
    fun `the search finds names and status messages without regard to case or accents, and keys by their start`() {
        val entries = homeEntries(
            listOf(
                chat(ADA, 3, name = "Zoë Müller", status = "In the lab"),
                chat(BOB, 2, name = "Bob", status = "Out of office"),
            ),
            listOf(group(GROUP, 1, name = "Lab notes")),
        )
        fun found(query: String, filter: HomeFilter = HomeFilter.All) =
            filterEntries(entries, filter, query).map { it.key }

        assertEquals(listOf("c:$ADA"), found("zoe muller"))
        assertEquals(listOf("c:$ADA"), found("  ZOË "))
        // The status message of a contact, the name of a group.
        assertEquals(listOf("c:$ADA", "g:$GROUP"), found("lab"))
        assertEquals(listOf("c:$BOB"), found("office"))
        assertEquals(listOf("g:$GROUP"), found("lab", HomeFilter.Groups))
        // The start of a public key, as the fingerprint shows it; three characters are too few to mean a key.
        assertEquals(listOf("c:$BOB"), found("b0b0 0000"))
        assertEquals(emptyList(), found("B0B"))
        assertEquals(emptyList(), found("nobody"))
        assertEquals(entries.map { it.key }, found("   "))
    }
}
