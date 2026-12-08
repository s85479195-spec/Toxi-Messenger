// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.INSTANCE_DEFAULT

private const val URL = "https://push.example/up/SECRET-TOKEN"

/** What the distributor's events, as the connector's service passes them on, do to Toxi's state. */
@RunWith(AndroidJUnit4::class)
class PushEventsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = WakeUpStore(context)
    private val keeper = WakeKeeper(context, store)
    private val starts = mutableListOf<Context>()
    private var shares = 0
    private val events = PushEvents(store, keeper) {
        shares++
        // Tox is not running: contacts get the address when they next come online.
        null
    }

    @BeforeTest
    fun setUp() {
        keeper.startService = { starts += it }
        store.reachability = Reachability.UnifiedPush
        store.registration = PushRegistration.Pending
        ShadowLog.clear()
    }

    @Test
    fun `an https address is kept and contacts are told`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        assertEquals(URL, store.endpoint)
        assertEquals(PushRegistration.Registered, store.registration)
        assertNull(store.failure)
        assertTrue(store.wakesUp)
        assertEquals(1, shares)
    }

    @Test
    fun `an address that is not https is not kept, and one from before is taken back`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onNewEndpoint("http://push.example/up/SECRET-TOKEN", INSTANCE_DEFAULT)
        assertNull(store.endpoint)
        assertEquals(PushRegistration.NotHttps, store.registration)
        assertEquals("NotHttps", store.failure)
        assertEquals(false, store.wakesUp)
        // Contacts who have the earlier address are asked to forget it.
        assertEquals(2, shares)

        events.onNewEndpoint("https://user@push.example/SECRET-TOKEN", INSTANCE_DEFAULT)
        assertEquals("UserInfo", store.failure)
    }

    @Test
    fun `the address is not written to the log`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onNewEndpoint("http://push.example/up/SECRET-TOKEN", INSTANCE_DEFAULT)
        val logged = ShadowLog.getLogs().joinToString("\n") { it.msg }
        assertTrue("SECRET" !in logged && "push.example" !in logged, logged)
    }

    @Test
    fun `a failed registration is shown, and an address from before stays`() {
        events.onRegistrationFailed(FailedReason.NETWORK, INSTANCE_DEFAULT)
        assertEquals(PushRegistration.Failed, store.registration)
        assertEquals("NETWORK", store.failure)
        assertEquals(false, store.wakesUp)

        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onRegistrationFailed(FailedReason.INTERNAL_ERROR, INSTANCE_DEFAULT)
        assertEquals(PushRegistration.Registered, store.registration)
        assertEquals(URL, store.endpoint)
        assertEquals("INTERNAL_ERROR", store.failure)
    }

    @Test
    fun `when the distributor ends the registration the address is taken back`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onUnregistered(INSTANCE_DEFAULT)
        assertNull(store.endpoint)
        assertEquals(PushRegistration.Unregistered, store.registration)
        assertEquals(false, store.wakesUp)
        assertEquals(2, shares)
    }

    @Test
    fun `a push server that is unavailable for now keeps the address`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onTempUnavailable(INSTANCE_DEFAULT)
        assertEquals(PushRegistration.TempUnavailable, store.registration)
        assertEquals(URL, store.endpoint)
    }

    @Test
    fun `a push message wakes Toxi`() {
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onMessage(INSTANCE_DEFAULT)
        assertEquals(1, starts.size)
    }

    @Test
    fun `events for another instance are ignored`() {
        events.onNewEndpoint(URL, "other")
        events.onRegistrationFailed(FailedReason.NETWORK, "other")
        events.onTempUnavailable("other")
        events.onMessage("other")
        assertNull(store.endpoint)
        assertEquals(PushRegistration.Pending, store.registration)
        assertEquals(0, shares)
        assertEquals(emptyList(), starts)
    }

    @Test
    fun `with wake-up off nothing the distributor says changes anything`() {
        store.reachability = Reachability.AlwaysOnline
        store.registration = PushRegistration.None
        events.onNewEndpoint(URL, INSTANCE_DEFAULT)
        events.onRegistrationFailed(FailedReason.NETWORK, INSTANCE_DEFAULT)
        events.onUnregistered(INSTANCE_DEFAULT)
        events.onTempUnavailable(INSTANCE_DEFAULT)
        events.onMessage(INSTANCE_DEFAULT)
        assertNull(store.endpoint)
        assertNull(store.failure)
        assertEquals(PushRegistration.None, store.registration)
        assertEquals(0, shares)
        assertEquals(emptyList(), starts)
    }
}
