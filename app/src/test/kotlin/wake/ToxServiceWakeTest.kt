// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.App
import im.toxi.app.ProximityScreenOff
import im.toxi.app.ToxService
import im.toxi.app.di.AppComponent
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.FT_STARTED
import im.toxi.core.vo.FileTransfer
import im.toxi.domain.feature.FriendRequestManager
import java.lang.reflect.Proxy
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.GraphicsMode

private const val URL = "https://push.example/up/token"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

/**
 * The foreground service in wake-up mode, on real toxcore and Robolectric's clock: when it stays, and that it
 * stops itself, with Tox, once the window is over. Without wake-up it stays, as before.
 */
@RunWith(AndroidJUnit4::class)
// The JVM loads libtox4j-c into one class loader only, and Robolectric gives each graphics mode its own:
// like every other test on real toxcore, this one runs in the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToxServiceWakeTest {
    private lateinit var graph: TestGraph
    private val app get() = graph.context as App
    private val keeper get() = app.wakeKeeper
    private var controller: ServiceController<ToxService>? = null

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        app.componentOverride = Proxy.newProxyInstance(
            AppComponent::class.java.classLoader,
            arrayOf(AppComponent::class.java),
        ) { _, method, args ->
            val service = args?.singleOrNull() as? ToxService
            check(method.name == "inject" && service != null) { "${method.name} is not part of this test" }
            graph.run {
                service.tox = tox
                service.toxStarter = toxStarter
                service.userRepository = userRepository
                service.callManager = callManager
                service.friendRequestManager = FriendRequestManager(
                    scope,
                    contactRepository,
                    friendRequestRepository,
                    messageRepository,
                    tox,
                )
                service.proximityScreenOff = ProximityScreenOff(context)
                service.settings = settings
                service.vpnPolicy = vpnPolicy
                service.vpnEnforcer = vpnEnforcer
                service.fileTransferRepository = fileTransferRepository
                service.wakeUpSwitch = wakeUpSwitch
            }
        } as AppComponent
        graph.startTox()
    }

    @AfterTest
    fun tearDown() {
        controller?.destroy()
        app.componentOverride = null
        graph.close()
    }

    private fun wakeUpChosen(address: String? = URL) {
        graph.wakeUpStore.reachability = Reachability.UnifiedPush
        graph.wakeUpStore.registration = PushRegistration.Registered
        graph.wakeUpStore.endpoint = address
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun startService(): ToxService = Robolectric.buildService(ToxService::class.java).create().also {
        controller = it
    }.get()

    /** Lets [time] pass on the main thread's clock, a second at a time, so that work on other threads keeps up. */
    private fun pass(time: Duration) {
        repeat(time.seconds.toInt()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            Thread.sleep(2)
        }
    }

    private fun stopped(service: ToxService) = shadowOf(service).isStoppedBySelf

    private fun transfer() =
        FileTransfer(PK, 0, 0, fileSize = 1000, fileName = "a", outgoing = true, progress = FT_STARTED)

    @Test
    fun `in wake-up mode the service and Tox go offline about three minutes after the start`() {
        wakeUpChosen()
        val service = startService()
        pass(Duration.ofMinutes(2))
        assertFalse(stopped(service))
        assertTrue(graph.tox.started)

        pass(Duration.ofSeconds(70))
        assertTrue(stopped(service))
        // The app, if it comes back, waits for Tox to be down and starts it again.
        val stopping = assertNotNull(keeper.takeStoppedForWindow())
        runBlocking { stopping.join() }
        assertFalse(graph.tox.started)
    }

    @Test
    fun `while the app is on the screen the service stays, and the window starts when it leaves`() {
        wakeUpChosen()
        keeper.activityStarted()
        val service = startService()
        pass(Duration.ofMinutes(10))
        assertFalse(stopped(service))

        keeper.activityStopped()
        pass(Duration.ofSeconds(170))
        assertFalse(stopped(service))
        pass(Duration.ofSeconds(20))
        assertTrue(stopped(service))
    }

    @Test
    fun `a file transfer keeps Toxi online, and the window starts when it ends`() {
        wakeUpChosen()
        // Tox on the network the way the VPN policy wants it, as the starter puts it there; otherwise the service
        // would switch it, which ends all transfers. A transfer from before is ended that way, as a sign.
        graph.fileTransferRepository.add(transfer())
        runBlocking { graph.vpnEnforcer.enforce() }
        awaitUntil("transfers to be reset") { graph.fileTransferRepository.countRunning() == 0 }

        val service = startService()
        val id = graph.fileTransferRepository.add(transfer())
        // Seen at the latest when the window would end.
        pass(Duration.ofMinutes(10))
        assertFalse(stopped(service))

        graph.fileTransferRepository.updateProgress(id.toInt(), 1000)
        // Noticed within 15 seconds; then the window.
        pass(Duration.ofSeconds(170))
        assertFalse(stopped(service))
        pass(Duration.ofSeconds(40))
        assertTrue(stopped(service))
    }

    @Test
    fun `without an address to be woken at, wake-up mode stays online`() {
        wakeUpChosen(address = null)
        val service = startService()
        pass(Duration.ofMinutes(10))
        assertFalse(stopped(service))
        assertNull(keeper.takeStoppedForWindow())
    }

    @Test
    fun `always online stays online, as before`() {
        val service = startService()
        pass(Duration.ofMinutes(10))
        assertFalse(stopped(service))
        assertTrue(graph.tox.started)
    }

    @Test
    fun `turning wake-up off while the window runs keeps the service`() {
        wakeUpChosen()
        val service = startService()
        pass(Duration.ofMinutes(1))
        graph.wakeUpStore.reachability = Reachability.AlwaysOnline
        pass(Duration.ofMinutes(10))
        assertFalse(stopped(service))
    }
}
