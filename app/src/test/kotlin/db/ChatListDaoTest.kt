// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.Database
import im.toxi.core.repository.ContactRepository
import im.toxi.core.vo.Contact
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val GONE = "60E00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"

/** What the chat list reads per contact (last message, unread count) and sets (read, muted, pinned), on SQLite. */
@RunWith(AndroidJUnit4::class)
class ChatListDaoTest {
    private lateinit var db: Database
    private lateinit var contacts: ContactRepository

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
        contacts = ContactRepository(db.contactDao())
        contacts.add(Contact(ADA, name = "Ada"))
        contacts.add(Contact(BOB, name = "Bob"))
    }

    @After
    fun close() = db.close()

    /** Stores a message and returns its id. */
    private fun store(key: String, text: String, sender: Sender, type: MessageType = MessageType.Normal): Long {
        db.messageDao().save(Message(key, text, sender, type, 0, 1L))
        return runBlocking { db.messageDao().load(key).first() }.maxOf { it.id }
    }

    private fun unread() = runBlocking { db.messageDao().loadUnread().first() }.sortedBy { it.publicKey }
    private fun contact(key: String) = checkNotNull(runBlocking { db.contactDao().load(key).first() })

    @Test
    fun `received messages after the last one read count, sent ones and those of no contact do not`() {
        store(ADA, "hi", Sender.Received)
        store(ADA, "me", Sender.Sent)
        store(ADA, "there", Sender.Received)
        store(BOB, "yo", Sender.Received)
        store(GONE, "from a contact that was deleted", Sender.Received)
        assertEquals(listOf(ContactUnread(ADA, 2), ContactUnread(BOB, 1)), unread())

        contacts.markRead(ADA)
        assertEquals(listOf(ContactUnread(BOB, 1)), unread())
        assertEquals(runBlocking { db.messageDao().load(ADA).first() }.maxOf { it.id }, contact(ADA).lastReadId)

        // What comes after is unread again; reading twice moves nothing back.
        store(ADA, "again", Sender.Received)
        contacts.markRead(BOB)
        contacts.markRead(BOB)
        assertEquals(listOf(ContactUnread(ADA, 1)), unread())
    }

    @Test
    fun `deleting messages keeps the count right, also when the history is cleared`() {
        val first = store(ADA, "one", Sender.Received)
        store(ADA, "two", Sender.Received)
        db.messageDao().deleteMessage(first)
        assertEquals(listOf(ContactUnread(ADA, 1)), unread())

        // Read, then the history is cleared: a new message gets a new id, above the one read last.
        contacts.markRead(ADA)
        db.messageDao().delete(ADA)
        assertEquals(emptyList(), unread())
        store(ADA, "after clearing", Sender.Received)
        assertEquals(listOf(ContactUnread(ADA, 1)), unread())
    }

    @Test
    fun `the newest message of each conversation is at hand`() {
        store(ADA, "old", Sender.Received)
        store(ADA, "new", Sender.Sent)
        store(BOB, "holiday.png", Sender.Received, MessageType.FileTransfer)

        val latest = runBlocking { db.messageDao().loadLatest().first() }.associateBy { it.publicKey }

        assertEquals(setOf(ADA, BOB), latest.keys)
        assertEquals("new" to Sender.Sent, latest.getValue(ADA).let { it.message to it.sender })
        assertEquals(MessageType.FileTransfer, latest.getValue(BOB).type)
    }

    @Test
    fun `reading clears the unread mark from before version 10, also in a chat without messages`() {
        contacts.add(Contact(ADA, name = "Ada", hasUnreadMessages = true))
        contacts.markRead(ADA)
        assertFalse(contact(ADA).hasUnreadMessages)
        assertEquals(0L, contact(ADA).lastReadId)
    }

    @Test
    fun `muting and pinning change only their contact or group`() {
        contacts.setMuted(ADA, true)
        contacts.setPinned(BOB, true)
        assertEquals(true to false, contact(ADA).let { it.muted to it.pinned })
        assertEquals(false to true, contact(BOB).let { it.muted to it.pinned })
        contacts.setMuted(ADA, false)
        assertFalse(contact(ADA).muted)

        db.groupDao().put(GroupChat(CHAT_ID, name = "Birds"))
        db.groupDao().setPinned(CHAT_ID, true)
        assertTrue(checkNotNull(db.groupDao().get(CHAT_ID)).pinned)
        // Putting the group again, as toxcore reports it, keeps the pin.
        db.groupDao().put(GroupChat(CHAT_ID, name = "Birds and bees"))
        assertEquals("Birds and bees" to true, checkNotNull(db.groupDao().get(CHAT_ID)).let { it.name to it.pinned })
    }
}
