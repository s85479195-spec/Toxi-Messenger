// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ActionReceiver
import im.toxi.app.App
import im.toxi.app.BootReceiver
import im.toxi.app.FakeDatabaseStartup
import im.toxi.app.MainActivity
import im.toxi.app.ToxService
import im.toxi.app.di.AppComponent
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.FakeDeviceAuthentication
import im.toxi.app.lock.MemoryAppLockStore
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.app.ui.settings.SettingsViewModel
import im.toxi.domain.tox.BootstrapNodeJsonParser
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.vpn.VpnState
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val TIMEOUT_MS = 10_000L

/**
 * "Tox only through a VPN" on real toxcore: the start, the loss and the return of the VPN, the
 * start at boot and the restart after a change of the network settings. The guard is a fake; Tox,
 * its starter, the policy and the enforcer are the real ones.
 */
@RunWith(AndroidJUnit4::class)
// The JVM loads libtox4j-c into one class loader only, and Robolectric gives each graphics mode its own:
// like every other test on real toxcore, this one runs in the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VpnEnforcementTest {
    private lateinit var graph: TestGraph

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
    }

    @AfterTest
    fun tearDown() {
        graph.close()
    }

    private fun start(): ToxSaveStatus = try {
        graph.toxStarter.startTox()
    } catch (e: UnsatisfiedLinkError) {
        check(System.getenv("TOXI_REQUIRE_NATIVE_TESTS") != "1") { "libtox4j-c is required but missing: $e" }
        assumeTrue("libtox4j-c not built for this machine: $e", false)
        error("unreachable")
    }.also { graph.run { awaitUntil("the first save") { saveManager.saves.isNotEmpty() } } }

    private fun enforce() = runBlocking { graph.vpnEnforcer.enforce() }
    private val network get() = graph.tox.network

    @Test
    fun `with the switch off Tox starts on the network and nothing about a VPN changes it`() {
        graph.vpnGuard.state.value = VpnState.NoVpn
        assertEquals(ToxSaveStatus.Ok, start())
        val started = network
        assertFalse(started.offline)
        assertTrue(started.localDiscoveryEnabled)
        assertTrue(started.ipv6Enabled)

        for (vpn in listOf(VpnState.VpnActive, VpnState.PartialVpn, VpnState.Unknown, VpnState.NoVpn)) {
            graph.vpnGuard.state.value = vpn
            assertTrue(enforce())
            assertEquals(started, network, "$vpn")
        }
    }

    @Test
    fun `with the switch on and no VPN Tox is not put on the network`() {
        graph.vpnPolicy.setVpnOnly(true)
        // A VPN that lets public addresses pass beside it is no VPN here.
        for (vpn in listOf(VpnState.NoVpn, VpnState.PartialVpn, VpnState.Unknown)) {
            graph.vpnGuard.state.value = vpn
            if (graph.tox.started) runBlocking { graph.tox.stop().join() }

            assertEquals(ToxSaveStatus.Ok, start())
            assertTrue(graph.tox.started)
            assertTrue(network.offline, "$vpn")
            // The service is asked for all the same: it is what waits for the VPN.
            val service = shadowOf(graph.context as android.app.Application).nextStartedService
            assertEquals(ToxService::class.java.name, service.component?.className)
        }
    }

    @Test
    fun `Tox goes on the network when the VPN comes and off when it goes, with the same profile`() {
        graph.vpnPolicy.setVpnOnly(true)
        start()
        val publicKey = graph.tox.publicKey
        val toxId = graph.tox.toxId.string()
        assertTrue(network.offline)
        // What is changed while paused is not lost.
        graph.tox.setName("Paused Robin")

        graph.vpnGuard.state.value = VpnState.VpnActive
        assertTrue(enforce())
        assertFalse(network.offline)
        assertFalse(network.localDiscoveryEnabled)
        assertFalse(network.ipv6Enabled)
        assertTrue(graph.tox.started)
        assertEquals(toxId, graph.tox.toxId.string())
        assertEquals("Paused Robin", graph.tox.getName())

        graph.tox.setName("Online Robin")
        graph.vpnGuard.state.value = VpnState.NoVpn
        assertTrue(enforce())
        assertTrue(network.offline)
        assertTrue(graph.tox.started)
        assertEquals(publicKey, graph.tox.publicKey)
        assertEquals(toxId, graph.tox.toxId.string())
        assertEquals("Online Robin", graph.tox.getName())
        assertEquals(emptyList(), graph.failures.toList())
    }

    private fun sockets(): Int = Files.list(Paths.get("/proc/self/fd")).use { entries ->
        entries.filter { runCatching { Files.readSymbolicLink(it).toString() }.getOrDefault("").startsWith("socket:") }
            .count().toInt()
    }

    @Test
    fun `losing the VPN closes the sockets of Tox and its return opens them again`() {
        assumeTrue("needs /proc/self/fd", Files.isDirectory(Paths.get("/proc/self/fd")))
        graph.settings.udpEnabled = true
        graph.vpnPolicy.setVpnOnly(true)
        val before = sockets()

        start()
        assertEquals(before, sockets(), "Tox opened a socket without a VPN")

        graph.vpnGuard.state.value = VpnState.VpnActive
        assertTrue(enforce())
        assertTrue(sockets() > before, "the count does not see toxcore's UDP socket")

        graph.vpnGuard.state.value = VpnState.NoVpn
        assertTrue(enforce())
        assertEquals(before, sockets(), "a socket of Tox outlived the VPN")
    }

    @Test
    fun `the enforcer follows the guard and the switch by itself`() {
        graph.vpnPolicy.setVpnOnly(true)
        start()
        val watching = graph.scope.launch { graph.vpnEnforcer.keepEnforced() }
        try {
            assertTrue(network.offline)

            graph.vpnGuard.state.value = VpnState.VpnActive
            awaitUntil("Tox to go on the network") { !network.offline }

            graph.vpnGuard.state.value = VpnState.NoVpn
            awaitUntil("Tox to go off the network") { network.offline }

            // Turning the rule off is the other way back on.
            graph.vpnPolicy.setVpnOnly(false)
            awaitUntil("Tox to go on the network without the rule") { !network.offline }
            assertTrue(network.localDiscoveryEnabled)

            // And turning it on with a VPN up changes how Tox is on the network.
            graph.vpnGuard.state.value = VpnState.VpnActive
            graph.vpnPolicy.setVpnOnly(true)
            awaitUntil("local discovery to be turned off") { !network.localDiscoveryEnabled }
            assertFalse(network.offline)
            assertFalse(network.ipv6Enabled)
        } finally {
            watching.cancel()
        }
        assertEquals(emptyList(), graph.failures.toList())
    }

    @Test
    fun `a proxy stays in use under the rule`() {
        graph.settings.proxyType = ProxyType.SOCKS5
        graph.settings.proxyAddress = "127.0.0.1"
        graph.settings.proxyPort = 9050
        graph.vpnPolicy.setVpnOnly(true)
        graph.vpnGuard.state.value = VpnState.VpnActive

        assertEquals(ToxSaveStatus.Ok, start())
        assertFalse(network.offline)
        assertEquals(ProxyType.SOCKS5, network.proxyType)
        assertEquals("127.0.0.1", network.proxyAddress)
        assertEquals(9050, network.proxyPort)
        assertFalse(network.localDiscoveryEnabled)

        // Without the VPN the proxy is not reason enough to be on the network.
        graph.vpnGuard.state.value = VpnState.NoVpn
        assertTrue(enforce())
        assertTrue(network.offline)
    }

    @Test
    fun `when Tox cannot be put on the network it stays off and the enforcer says so`() {
        graph.vpnPolicy.setVpnOnly(true)
        start()
        // toxcore refuses a proxy without a port.
        graph.settings.proxyType = ProxyType.HTTP
        graph.settings.proxyAddress = "127.0.0.1"
        graph.settings.proxyPort = 0

        graph.vpnGuard.state.value = VpnState.VpnActive
        assertFalse(enforce())
        assertTrue(graph.tox.started)
        assertTrue(network.offline)

        graph.settings.proxyPort = 8118
        assertTrue(enforce())
        assertFalse(network.offline)
    }

    @Test
    fun `at boot Tox is started off the network without a VPN and on it with one`() {
        // A profile on disk, as after an earlier run.
        start()
        runBlocking { graph.tox.stop().join() }
        assertFalse(graph.tox.started)

        val app = graph.context as App
        app.databaseStartupOverride = FakeDatabaseStartup()
        app.componentOverride = object : AppComponent {
            override fun inject(receiver: BootReceiver) {
                receiver.toxStarter = graph.toxStarter
            }

            override fun inject(activity: MainActivity) = error("not part of this test")
            override fun inject(service: ToxService) = error("not part of this test")
            override fun inject(receiver: ActionReceiver) = error("not part of this test")
            override fun tox() = graph.tox
            override fun pushAddressSharer() = graph.pushAddressSharer
        }
        graph.vpnPolicy.setVpnOnly(true)

        graph.vpnGuard.state.value = VpnState.NoVpn
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(graph.tox.started)
        assertTrue(network.offline)

        runBlocking { graph.tox.stop().join() }
        graph.vpnGuard.state.value = VpnState.VpnActive
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(graph.tox.started)
        assertFalse(network.offline)
        assertFalse(network.localDiscoveryEnabled)
    }

    @Test
    fun `stopping Tox right after its start leaves nothing that calls into the killed instance`() {
        graph.vpnPolicy.setVpnOnly(true)
        graph.vpnGuard.state.value = VpnState.NoVpn
        // The database is held, so the start-up work that runs beside Tox waits until Tox is stopped again,
        // as it can on a slow device.
        graph.db.beginTransaction()
        try {
            start()
            runBlocking { graph.tox.stop().join() }
            assertFalse(graph.tox.started)
            graph.db.setTransactionSuccessful()
        } finally {
            graph.db.endTransaction()
        }
        runBlocking { withTimeout(TIMEOUT_MS) { graph.scope.coroutineContext.job.children.toList().joinAll() } }
        assertEquals(emptyList(), graph.failures.toList())
    }

    @Test
    fun `the restart after a change of the network settings keeps Tox off the network without a VPN`() {
        graph.vpnPolicy.setVpnOnly(true)
        start()
        assertTrue(network.offline)
        val vm = graph.run {
            SettingsViewModel(
                context,
                context.contentResolver,
                settings,
                toxStarter,
                tox,
                BootstrapNodeJsonParser(),
                nodeRegistry,
                FakeDatabaseStartup(),
                wakeUpSwitch,
                wakeUpStore,
                AppLock(MemoryAppLockStore()) { 0L },
                FakeDeviceAuthentication(),
                notificationHelper,
            )
        }

        vm.setUdpEnabled(true)
        vm.commit()
        // What the service does when it is stopped.
        runBlocking { graph.tox.stop().join() }
        awaitUntil("the settings to be applied") { vm.committed.value == true }

        assertTrue(graph.tox.started)
        assertTrue(network.offline)
        assertTrue(network.udpEnabled, "the new setting is the one Tox goes back on the network with")
        assertEquals(emptyList(), graph.failures.toList())
    }
}
