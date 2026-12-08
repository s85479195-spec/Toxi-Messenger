// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.Database
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val COUNT = 30_000
private const val NEWEST = 1_800_000_000_000L

/** The chat reads its history page by page, newest first, along the index on the conversation; on SQLite. */
@RunWith(AndroidJUnit4::class)
class MessagePagingTest {
    private lateinit var db: Database

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
        db.fillHistory(ADA, COUNT, NEWEST)
        db.messageDao().save(Message(BOB, "Not Ada's", Sender.Received, MessageType.Normal, 1, NEWEST))
    }

    @After
    fun close() = db.close()

    private fun load(params: PagingSource.LoadParams<Int>): PagingSource.LoadResult.Page<Int, Message> {
        val result = runBlocking { db.messageDao().pages(ADA).load(params) }
        return assertIs<PagingSource.LoadResult.Page<Int, Message>>(result)
    }

    @Test
    fun `the first page is the newest messages, and the next one goes back in time`() {
        val first = load(PagingSource.LoadParams.Refresh(null, 100, true))
        assertEquals((COUNT downTo COUNT - 99).map { "Message $it" }, first.data.map { it.message })
        assertEquals(0, first.itemsBefore)
        assertEquals(COUNT - 100, first.itemsAfter)
        assertTrue(first.data.all { it.publicKey == ADA })

        val older = load(PagingSource.LoadParams.Append(checkNotNull(first.nextKey), 50, true))
        assertEquals((COUNT - 100 downTo COUNT - 149).map { "Message $it" }, older.data.map { it.message })
        assertEquals(COUNT - 150, older.itemsAfter)
    }

    @Test
    fun `a page can be read from anywhere in the history, down to the oldest message`() {
        val middle = load(PagingSource.LoadParams.Refresh(COUNT / 2, 50, true))
        assertEquals("Message ${COUNT / 2}", middle.data.first().message)
        assertEquals(COUNT / 2, middle.itemsBefore)

        val last = load(PagingSource.LoadParams.Refresh(COUNT - 10, 50, true))
        assertEquals("Message 1", last.data.last().message)
        assertEquals(0, last.itemsAfter)
        assertEquals(null, last.nextKey)
    }

    private fun plan(sql: String) = buildList {
        db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql", arrayOf(ADA)).use { cursor ->
            val detail = cursor.getColumnIndexOrThrow("detail")
            while (cursor.moveToNext()) add(cursor.getString(detail))
        }
    }

    @Test
    fun `the page and the count walk the index on the conversation and sort nothing`() {
        // The two statements Room's paging source makes of the query of MessageDao.pages.
        val query = "SELECT * FROM messages WHERE conversation == ? ORDER BY id DESC"
        for (sql in listOf("SELECT * FROM ( $query ) LIMIT 50 OFFSET 15000", "SELECT COUNT(*) FROM ( $query )")) {
            val plan = plan(sql)
            assertTrue(plan.any { "INDEX index_messages_conversation" in it }, "$sql: $plan")
            assertFalse(plan.any { "TEMP B-TREE" in it }, "$sql: $plan")
        }
    }

    @Test
    fun `search reads the texts newest first, part by part, without files and other chats`() {
        val dao = db.messageDao()
        val file = dao.save(Message(ADA, "Message 7.png", Sender.Received, MessageType.FileTransfer, 3, NEWEST + 1))

        val first = dao.texts(ADA, Long.MAX_VALUE, 3)
        assertEquals(listOf("Message $COUNT", "Message ${COUNT - 1}", "Message ${COUNT - 2}"), first.map { it.message })
        val next = dao.texts(ADA, first.last().id, 2)
        assertEquals(listOf("Message ${COUNT - 3}", "Message ${COUNT - 4}"), next.map { it.message })

        val all = dao.texts(ADA, Long.MAX_VALUE, COUNT * 2)
        assertEquals(COUNT, all.size)
        assertFalse(all.any { it.id == file })
    }

    @Test
    fun `the place of a message in its chat is the number of newer ones there`() {
        val dao = db.messageDao()
        val texts = dao.texts(ADA, Long.MAX_VALUE, COUNT)
        assertEquals(0, dao.countNewer(ADA, texts.first().id))
        assertEquals(COUNT / 2, dao.countNewer(ADA, texts[COUNT / 2].id))
        // Bob's message is newer than all of Ada's: it does not count.
        assertEquals(COUNT - 1, dao.countNewer(ADA, texts.last().id))
    }

    @Test
    fun `search and the place of a hit walk the index on the conversation and sort nothing`() {
        val file = MessageType.FileTransfer.ordinal
        for (sql in listOf(
            "SELECT id, message FROM messages WHERE conversation == ? AND id < 15000 AND type != $file " +
                "ORDER BY id DESC LIMIT 2000",
            "SELECT COUNT(*) FROM messages WHERE conversation == ? AND id > 15000",
        )) {
            val plan = plan(sql)
            assertTrue(plan.any { "INDEX index_messages_conversation" in it }, "$sql: $plan")
            assertFalse(plan.any { "TEMP B-TREE" in it || "SCAN" in it }, "$sql: $plan")
        }
    }
}
