// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.Database
import im.toxi.core.repository.ContactRepository
import im.toxi.core.vo.Contact
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val A = "https://push-a.example/up/1"
private const val B = "https://push-b.example/up/2"

/** How the offered and the agreed push URL of a contact change, on the real database (SQLite in memory). */
@RunWith(AndroidJUnit4::class)
class PushUrlStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, Database::class.java).allowMainThreadQueries().build()
    private val contacts = ContactRepository(db.contactDao()).apply {
        add(Contact(PK, name = "Grace"))
        add(Contact(OTHER, name = "Ada"))
    }

    @AfterTest
    fun tearDown() = db.close()

    /** Offered and agreed URL of [publicKey]. */
    private fun urls(publicKey: String = PK): Pair<String?, String?> =
        runBlocking { checkNotNull(contacts.get(publicKey).first()) }.let { it.pushUrlOffered to it.pushUrlApproved }

    @Test
    fun `a new URL waits for the user, and nothing is agreed to by itself`() {
        assertEquals(null to null, urls())
        contacts.offerPushUrl(PK, A)
        assertEquals(A to null, urls())
        // The other contact is not touched.
        assertEquals(null to null, urls(OTHER))
    }

    @Test
    fun `agreeing takes exactly the URL that was shown`() {
        contacts.offerPushUrl(PK, A)
        assertTrue(contacts.approvePushUrl(PK, A))
        assertEquals(null to A, urls())
    }

    @Test
    fun `the agreed URL sent again changes nothing`() {
        contacts.offerPushUrl(PK, A)
        contacts.approvePushUrl(PK, A)
        contacts.offerPushUrl(PK, A)
        assertEquals(null to A, urls())
    }

    @Test
    fun `a different URL ends the agreement and waits for the user`() {
        contacts.offerPushUrl(PK, A)
        contacts.approvePushUrl(PK, A)
        contacts.offerPushUrl(PK, B)
        assertEquals(B to null, urls())
        // Even the old one, sent again, has to be agreed to again.
        contacts.offerPushUrl(PK, A)
        assertEquals(A to null, urls())
    }

    @Test
    fun `a URL that arrived while the question was shown is not agreed to unseen`() {
        contacts.offerPushUrl(PK, A)
        // The screen still shows A when B comes in.
        contacts.offerPushUrl(PK, B)
        assertFalse(contacts.approvePushUrl(PK, A))
        assertEquals(B to null, urls())
        // Declining what was shown leaves the new one on offer, too.
        contacts.declinePushUrl(PK, A)
        assertEquals(B to null, urls())
    }

    @Test
    fun `declining clears the offer and agrees to nothing`() {
        contacts.offerPushUrl(PK, A)
        contacts.declinePushUrl(PK, A)
        assertEquals(null to null, urls())
        assertFalse(contacts.approvePushUrl(PK, A))
        assertEquals(null to null, urls())
    }

    @Test
    fun `removing ends the agreement`() {
        contacts.offerPushUrl(PK, A)
        contacts.approvePushUrl(PK, A)
        contacts.removeApprovedPushUrl(PK)
        assertEquals(null to null, urls())
    }

    @Test
    fun `withdrawing clears both, agreed or offered`() {
        contacts.offerPushUrl(PK, A)
        contacts.approvePushUrl(PK, A)
        contacts.withdrawPushUrl(PK)
        assertEquals(null to null, urls())

        contacts.offerPushUrl(PK, B)
        contacts.withdrawPushUrl(PK)
        assertEquals(null to null, urls())
    }

    @Test
    fun `a URL from someone who is not a contact is not stored`() {
        contacts.offerPushUrl("00".repeat(32), A)
        assertEquals(setOf(PK, OTHER), runBlocking { contacts.getAll().first() }.map { it.publicKey }.toSet())
        assertNull(runBlocking { contacts.get("00".repeat(32)).first() })
    }

    @Test
    fun `deleting the contact deletes its URLs with it`() {
        contacts.offerPushUrl(PK, A)
        contacts.approvePushUrl(PK, A)
        contacts.delete(Contact(PK))
        contacts.add(Contact(PK))
        assertEquals(null to null, urls())
    }
}
