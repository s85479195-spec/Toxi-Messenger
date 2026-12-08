// SPDX-FileCopyrightText: 2020-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith

@ExperimentalCoroutinesApi
@RunWith(AndroidJUnit4::class)
class ContactDaoTest {
    private val db =
        Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, Database::class.java)
            .allowMainThreadQueries()
            .build()
    private val dao = db.contactDao()

    private val first = Contact(
        publicKey = "1234",
        name = "name",
        statusMessage = "status",
        lastMessage = 5,
        status = UserStatus.Away,
        connectionStatus = ConnectionStatus.UDP,
        typing = true,
        avatarUri = "uri",
        hasUnreadMessages = true,
        draftMessage = "i made this",
        muted = true,
        pinned = true,
        verified = Verification.Scanned,
        verifiedAt = 1_700_000_000_000,
    )

    private val second = first.copy(publicKey = "5678")

    @BeforeTest
    fun clearDb() {
        db.clearAllTables()
    }

    @Test
    fun save_and_load() = runTest {
        assertEquals(0, dao.loadAll().first().size)
        dao.save(first)
        assertEquals(first, dao.load(first.publicKey).first())
    }

    @Test
    fun delete() = runTest {
        dao.save(first)
        dao.save(second)
        dao.delete(first)
        assertEquals(1, dao.loadAll().first().size)
        assertEquals(second, dao.loadAll().first()[0])
    }

    @Test
    fun exists() = runTest {
        assertFalse(dao.exists(first.publicKey))
        dao.save(first)
        assertTrue(dao.exists(first.publicKey))
        assertFalse(dao.exists(second.publicKey))
        dao.save(second)
        assertTrue(dao.exists(second.publicKey))
    }

    @Test
    fun overwrite_with_save() = runTest {
        dao.save(first)
        assertEquals(1, dao.loadAll().first().size)
        dao.save(first)
        assertEquals(1, dao.loadAll().first().size)
    }

    @Test
    fun save_multiple_contacts() = runTest {
        dao.save(first)
        assertEquals(1, dao.loadAll().first().size)
        dao.save(second)
        assertEquals(2, dao.loadAll().first().size)
        assertEquals(first, dao.load(first.publicKey).first())
        assertEquals(second, dao.load(second.publicKey).first())
    }

    @Test
    fun reset_transient_data() = runTest {
        dao.save(first)
        dao.resetTransientData()
        assertNotEquals(first, dao.load(first.publicKey).first())
        assertEquals(
            first.copy(typing = false, connectionStatus = ConnectionStatus.None),
            dao.load(first.publicKey).first(),
        )
    }

    @Test
    fun setters() = runTest {
        dao.save(second.copy(muted = false, pinned = false, verified = Verification.None, verifiedAt = null))
        dao.setName(second.publicKey, first.name)
        dao.setStatusMessage(second.publicKey, first.statusMessage)
        dao.setLastMessage(second.publicKey, first.lastMessage)
        dao.setUserStatus(second.publicKey, first.status)
        dao.setConnectionStatus(second.publicKey, first.connectionStatus)
        dao.setTyping(second.publicKey, first.typing)
        dao.setAvatarUri(second.publicKey, first.avatarUri)
        dao.setDraftMessage(second.publicKey, first.draftMessage)
        dao.setMuted(second.publicKey, first.muted)
        dao.setPinned(second.publicKey, first.pinned)
        dao.setVerified(second.publicKey, first.verified, first.verifiedAt)
        assertEquals(first, dao.load(second.publicKey).first()?.copy(publicKey = first.publicKey))
    }

    @Test
    fun verification_is_kept_until_taken_back_and_only_for_the_one_contact() = runTest {
        dao.save(first.copy(verified = Verification.None, verifiedAt = null))
        dao.save(second.copy(verified = Verification.None, verifiedAt = null))
        suspend fun verification() = dao.load(first.publicKey).first()?.let { it.verified to it.verifiedAt }
        dao.setVerified(first.publicKey, Verification.Compared, 42)
        assertEquals(Verification.Compared to 42L, verification())
        assertEquals(Verification.None, dao.load(second.publicKey).first()?.verified)
        // What Tox reports about the contact does not touch it.
        dao.setName(first.publicKey, "renamed")
        dao.resetTransientData()
        assertEquals(Verification.Compared to 42L, verification())
        dao.setVerified(first.publicKey, Verification.None, null)
        assertEquals(Verification.None to null, verification())
    }

    @Test
    fun update() = runTest {
        dao.save(first)
        dao.update(first.copy(name = "new name"))
        assertNotEquals(first, dao.load(first.publicKey).first())
        assertEquals(first.copy(name = "new name"), dao.load(first.publicKey).first())
    }
}
