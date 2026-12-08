// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.vpn.VpnState
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog

private const val GRACE = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val ADA = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val URL_GRACE = "https://push.example/up/GRACE-SECRET?x=1"
private const val URL_ADA = "https://push.example/up/ADA-SECRET"

/**
 * When Toxi calls a contact's push URL and how: [FriendWaker] over the real database, settings and VPN
 * policy, with a transport that writes the calls down (the real one is HttpsWakeTransportTest's).
 */
@RunWith(AndroidJUnit4::class)
class FriendWakerTest {
    private lateinit var graph: TestGraph
    private val calls get() = graph.wakeTransport.calls
    private var now = 1_000_000L

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.friendWaker.clock = { now }
        graph.contactRepository.add(Contact(GRACE, name = "Grace"))
        graph.contactRepository.add(Contact(ADA, name = "Ada"))
        agree(GRACE, URL_GRACE)
        agree(ADA, URL_ADA)
        ShadowLog.clear()
    }

    @AfterTest
    fun tearDown() {
        graph.settings.proxyType = ProxyType.None
        graph.settings.proxyAddress = ""
        graph.settings.proxyPort = 0
        graph.vpnPolicy.setVpnOnly(false)
        graph.close()
    }

    private fun agree(publicKey: String, url: String) {
        graph.contactRepository.offerPushUrl(publicKey, url)
        check(graph.contactRepository.approvePushUrl(publicKey, url))
    }

    private fun wake(publicKey: String = GRACE) = runBlocking { graph.friendWaker.wake(PublicKey(publicKey)) }

    private fun awaitCalls(count: Int) = awaitUntil("$count call(s) to the transport") { calls.size >= count }

    @Test
    fun `an offline contact with an agreed URL is woken, directly when no proxy is set`() {
        assertIs<WakeDecision.Send>(wake())
        awaitCalls(1)
        assertEquals(URL_GRACE, calls.single().first.toString())
        assertEquals(Proxy.NO_PROXY, calls.single().second)
    }

    @Test
    fun `a contact who is online is not woken`() {
        for (status in listOf(ConnectionStatus.TCP, ConnectionStatus.UDP)) {
            graph.contactRepository.setConnectionStatus(GRACE, status)
            assertEquals(WakeSkipped.Online, wake())
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `an offered URL is not called before the user agrees, and not after declining or removing`() {
        graph.contactRepository.offerPushUrl(GRACE, "https://push.example/new")
        assertEquals(WakeSkipped.NotAgreed, wake())
        graph.contactRepository.declinePushUrl(GRACE, "https://push.example/new")
        assertEquals(WakeSkipped.NotAgreed, wake())

        assertIs<WakeDecision.Send>(wake(ADA))
        awaitCalls(1)
        graph.contactRepository.removeApprovedPushUrl(ADA, URL_ADA)
        now += WAKE_INTERVAL_MS
        assertEquals(WakeSkipped.NotAgreed, wake(ADA))
        assertEquals(1, calls.size)
    }

    @Test
    fun `the answers in the contact profile decide, and only for the URL that was shown`() {
        val manager = graph.contactManager
        val grace = PublicKey(GRACE)
        graph.contactRepository.offerPushUrl(GRACE, "https://push.example/second")
        // The contact changed the address after the profile showed the old one: that agreement counts for nothing.
        runBlocking { manager.approvePushUrl(grace, "https://push.example/first").join() }
        assertEquals(WakeSkipped.NotAgreed, wake())

        runBlocking { manager.declinePushUrl(grace, "https://push.example/second").join() }
        assertEquals(WakeSkipped.NotAgreed, wake())
        // Sent again at the next connection: still declined, nothing to agree to.
        graph.contactRepository.offerPushUrl(GRACE, "https://push.example/second")
        runBlocking { manager.approvePushUrl(grace, "https://push.example/second").join() }
        assertEquals(WakeSkipped.NotAgreed, wake())

        // The user takes the decline back; the contact sends the URL again; now it can be agreed to.
        runBlocking { manager.forgetDeclinedPushUrl(grace, "https://push.example/second").join() }
        graph.contactRepository.offerPushUrl(GRACE, "https://push.example/second")
        runBlocking { manager.approvePushUrl(grace, "https://push.example/second").join() }
        assertIs<WakeDecision.Send>(wake())
        awaitCalls(1)
        assertEquals("https://push.example/second", calls.single().first.toString())

        runBlocking { manager.removeApprovedPushUrl(grace, "https://push.example/second").join() }
        now += WAKE_INTERVAL_MS
        assertEquals(WakeSkipped.NotAgreed, wake())
        assertEquals(1, calls.size)
    }

    @Test
    fun `a contact that is not there is not woken`() {
        assertEquals(WakeSkipped.NoContact, wake("00".repeat(32)))
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `at most one call per contact a minute`() {
        assertIs<WakeDecision.Send>(wake())
        now += WAKE_INTERVAL_MS - 1
        assertEquals(WakeSkipped.RecentlyWoken, wake())
        // Each contact has its own minute.
        assertIs<WakeDecision.Send>(wake(ADA))
        now += 1
        assertIs<WakeDecision.Send>(wake())
        awaitCalls(3)
        assertEquals(
            listOf(URL_GRACE, URL_ADA, URL_GRACE),
            calls.map { it.first.toString() },
        )
    }

    @Test
    fun `nothing is sent while Tox is paused for lack of a VPN`() {
        graph.vpnPolicy.setVpnOnly(true)
        for (state in listOf(VpnState.NoVpn, VpnState.PartialVpn, VpnState.Unknown)) {
            graph.vpnGuard.state.value = state
            assertEquals(WakeSkipped.VpnPaused, wake(), "$state")
        }
        assertEquals(emptyList(), calls)

        graph.vpnGuard.state.value = VpnState.VpnActive
        assertIs<WakeDecision.Send>(wake())
        awaitCalls(1)
    }

    @Test
    fun `the call takes Tox's proxy`() {
        graph.settings.proxyType = ProxyType.SOCKS5
        graph.settings.proxyAddress = "127.0.0.1"
        graph.settings.proxyPort = 9050
        assertIs<WakeDecision.Send>(wake())

        graph.settings.proxyType = ProxyType.HTTP
        graph.settings.proxyAddress = "proxy.lan"
        graph.settings.proxyPort = 3128
        assertIs<WakeDecision.Send>(wake(ADA))

        awaitCalls(2)
        val (socks, http) = calls.map { it.second }
        assertEquals(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", 9050)), socks)
        assertEquals(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.lan", 3128)), http)
        // Not looked up here: the proxy is reached by name, as Tox reaches it.
        assertTrue((http.address() as InetSocketAddress).isUnresolved)
    }

    @Test
    fun `an incomplete proxy setting sends nothing rather than going past the proxy`() {
        graph.settings.proxyType = ProxyType.SOCKS5
        for ((address, port) in listOf("" to 9050, " " to 9050, "127.0.0.1" to 0, "127.0.0.1" to 70_000)) {
            graph.settings.proxyAddress = address
            graph.settings.proxyPort = port
            assertEquals(WakeSkipped.ProxyIncomplete, wake(), "'$address':$port")
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a URL that is not https is refused when it would be called, whatever is stored`() {
        for (url in listOf("http://push.example/up", "https://user@push.example/up", "ftp://push.example/up")) {
            agree(GRACE, url)
            assertEquals(WakeSkipped.NotHttps, wake(), url)
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `letters outside ASCII in the path are sent percent-encoded`() {
        agree(GRACE, "https://push.example/Grüße")
        assertIs<WakeDecision.Send>(wake())
        awaitCalls(1)
        assertEquals("https://push.example/Gr%C3%BC%C3%9Fe", calls.single().first.toString())
    }

    @Test
    fun `a failed call is only logged, and no log line or decision names the URL`() {
        graph.wakeTransport.result = WakeResult.Failed("SSLHandshakeException")
        val decision = wake()
        awaitCalls(1)
        awaitUntil("the outcome to be logged") { ShadowLog.getLogs().any { "SSLHandshakeException" in it.msg } }
        graph.settings.proxyType = ProxyType.HTTP
        now += WAKE_INTERVAL_MS
        assertEquals(WakeSkipped.ProxyIncomplete, wake())

        val logged = ShadowLog.getLogs().joinToString("\n") { it.msg } + "\n" + decision
        assertTrue("SECRET" !in logged && "push.example" !in logged, logged)
        assertTrue(graph.failures.isEmpty(), "${graph.failures}")
    }

    @Test
    fun `waking without waiting does the same`() {
        graph.friendWaker.wakeIfOffline(PublicKey(GRACE))
        awaitCalls(1)
        assertEquals(URL_GRACE, calls.single().first.toString())
    }
}
