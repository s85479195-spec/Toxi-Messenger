// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.Database
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.User
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val KEY = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"
private const val TIMEOUT_MS = 10_000L

/**
 * The queries for one row are observed by screens that outlive the row: a contact is deleted from
 * its profile, a friend request is answered from its own screen, a `tox:` link names somebody who
 * is not a contact. Room throws from such a flow when its type is not nullable, so each of them has
 * to emit null instead.
 */
@RunWith(AndroidJUnit4::class)
class SingleRowQueryTest {
    private lateinit var db: Database

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Database::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() = db.close()

    /** What [flow] emits before and after [change], which removes the row it reads. */
    private fun <T> aroundChange(flow: Flow<T>, change: () -> Unit): Pair<T, T> = runBlocking {
        val seen = Channel<T>(Channel.UNLIMITED)
        val collector = launch(Dispatchers.Default) { flow.collect { seen.send(it) } }
        val before = withTimeout(TIMEOUT_MS) { seen.receive() }
        change()
        val after = withTimeout(TIMEOUT_MS) { seen.receive() }
        collector.cancelAndJoin()
        before to after
    }

    @Test
    fun `a contact that does not exist is null`() = runBlocking {
        assertNull(db.contactDao().load(KEY).first())
    }

    @Test
    fun `a contact that is deleted while it is observed becomes null`() {
        val dao = db.contactDao()
        dao.save(Contact(KEY, name = "Margaret"))

        val (before, after) = aroundChange(dao.load(KEY)) { dao.delete(Contact(KEY)) }

        assertEquals("Margaret", before?.name)
        assertNull(after)
    }

    @Test
    fun `a friend request that is answered while it is observed becomes null`() {
        val dao = db.friendRequestDao()
        val request = FriendRequest(KEY, "Hello")
        dao.save(request)

        val (before, after) = aroundChange(dao.load(KEY)) { dao.delete(request) }

        assertEquals(request, before)
        assertNull(after)
    }

    @Test
    fun `the own profile is null until it has been stored`() = runBlocking {
        val dao = db.userDao()
        assertNull(dao.load(KEY).first())

        dao.save(User(KEY, name = "Me"))
        assertEquals("Me", dao.load(KEY).first()?.name)
    }

    @Test
    fun `a file transfer that is deleted while it is observed becomes null`() {
        val dao = db.fileTransferDao()
        val id = dao.save(FileTransfer(KEY, 1, 0, 10, "notes.txt", outgoing = true)).toInt()

        val (before, after) = aroundChange(dao.load(id)) { dao.delete(id) }

        assertEquals("notes.txt", before?.fileName)
        assertNull(after)
    }
}
