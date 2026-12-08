// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric

private const val DISTRIBUTOR = "org.example.distributor"
private const val URL = "https://push.example/up/token"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

/**
 * Turning wake-up via UnifiedPush on and off, with the connector replaced by [FakeUnifiedPush], and the
 * connector's exported components in the package manager.
 */
@RunWith(AndroidJUnit4::class)
class WakeUpSwitchTest {
    private lateinit var graph: TestGraph
    private val store get() = graph.wakeUpStore
    private val push get() = graph.unifiedPush
    private val switch get() = graph.wakeUpSwitch
    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).setup().get() }

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
    }

    @AfterTest
    fun tearDown() = graph.close()

    private fun state(name: String) =
        graph.context.packageManager.getComponentEnabledSetting(ComponentName(graph.context, name))

    @Test
    fun `the connector's exported receiver and service are off until wake-up is chosen`() {
        val packages = graph.context.packageManager
        val receiver = packages.getReceiverInfo(
            ComponentName(graph.context, PushComponents.RECEIVER),
            PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        val service = packages.getServiceInfo(
            ComponentName(graph.context, PushComponents.RAISE_SERVICE),
            PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        // Exported, as the connector declares them: other apps could reach them if they were on.
        assertTrue(receiver.exported && service.exported)
        assertFalse(receiver.enabled)
        assertFalse(service.enabled)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, state(PushComponents.RECEIVER))
        assertFalse(PushComponents.areEnabled(graph.context))
        assertEquals(Reachability.AlwaysOnline, store.reachability)
    }

    @Test
    fun `wake-up is offered only with a distributor app installed`() {
        assertFalse(switch.distributorAvailable())
        push.installed += DISTRIBUTOR
        assertTrue(switch.distributorAvailable())
    }

    @Test
    fun `turning on picks a distributor, registers and opens the components`() {
        push.installed += DISTRIBUTOR
        push.pick = DISTRIBUTOR
        var found: Boolean? = null
        switch.turnOn(activity) { found = it }

        assertEquals(true, found)
        assertEquals(listOf("useDistributor", "register"), push.calls)
        assertEquals(Reachability.UnifiedPush, store.reachability)
        assertEquals(PushRegistration.Pending, store.registration)
        assertEquals(DISTRIBUTOR, switch.distributor())
        assertTrue(PushComponents.areEnabled(graph.context))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state(PushComponents.RAISE_SERVICE))
        // No address yet: Toxi stays online until there is one.
        assertNull(store.endpoint)
        assertFalse(store.wakesUp)
    }

    @Test
    fun `when no distributor is picked everything stays as it was`() {
        push.installed += DISTRIBUTOR
        push.pick = null
        var found: Boolean? = null
        switch.turnOn(activity) { found = it }

        assertEquals(false, found)
        assertEquals(listOf("useDistributor"), push.calls)
        assertEquals(Reachability.AlwaysOnline, store.reachability)
        assertEquals(PushRegistration.None, store.registration)
        assertFalse(PushComponents.areEnabled(graph.context))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(PushComponents.RECEIVER))
        assertNull(switch.distributor())
    }

    @Test
    fun `turning off unregisters, closes the components and goes back to always online`() {
        push.installed += DISTRIBUTOR
        push.pick = DISTRIBUTOR
        switch.turnOn(activity) {}
        store.endpoint = URL
        store.registration = PushRegistration.Registered
        store.addHolder(PK)

        switch.turnOff()

        assertEquals("unregister", push.calls.last())
        assertEquals(Reachability.AlwaysOnline, store.reachability)
        assertEquals(PushRegistration.None, store.registration)
        assertNull(store.endpoint)
        assertNull(store.failure)
        assertFalse(PushComponents.areEnabled(graph.context))
        // Tox does not run here: the contact is told to forget the address when it is next online.
        assertEquals(setOf(PK), store.holders)
    }

    @Test
    fun `at the start of the service the registration is renewed and the components follow the choice`() {
        push.installed += DISTRIBUTOR
        push.pick = DISTRIBUTOR
        switch.turnOn(activity) {}
        push.calls.clear()
        // As after the app's data or the component state was reset.
        PushComponents.setEnabled(graph.context, false)

        switch.renew(register = false)
        assertTrue(PushComponents.areEnabled(graph.context))
        assertEquals(emptyList(), push.calls)

        switch.renew(register = true)
        assertEquals(listOf("register"), push.calls)

        switch.turnOff()
        push.calls.clear()
        PushComponents.setEnabled(graph.context, true)
        switch.renew(register = true)
        assertFalse(PushComponents.areEnabled(graph.context))
        assertEquals(emptyList(), push.calls)
    }

    @Test
    fun `a start after Toxi ended while the distributor was being picked is always online again`() {
        push.installed += DISTRIBUTOR
        store.reachability = Reachability.UnifiedPush
        store.registration = PushRegistration.Pending
        PushComponents.setEnabled(graph.context, true)

        switch.renew(register = true)

        assertEquals(Reachability.AlwaysOnline, store.reachability)
        assertEquals(PushRegistration.None, store.registration)
        assertFalse(PushComponents.areEnabled(graph.context))
        assertEquals(emptyList(), push.calls)
    }
}
