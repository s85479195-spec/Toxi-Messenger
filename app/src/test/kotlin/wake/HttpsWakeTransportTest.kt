// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The real request of [HttpsWakeTransport] on this machine, against HTTPS servers and proxies on 127.0.0.1
 * (see LocalServers.kt): directly and through an HTTP proxy by Java's own `HttpsURLConnection`, through a
 * SOCKS proxy by the transport's own socket, TLS and HTTP/1.1. The servers present certificates that keytool
 * made for this run; for the duration of a test the default socket factory of `HttpsURLConnection` trusts
 * them, and only them. That is the only thing the tests change: the transport is the one the app uses.
 * Android's own HTTP and TLS stack is a different implementation and is not run here.
 */
class HttpsWakeTransportTest {
    private val transport = HttpsWakeTransport()
    private lateinit var defaultFactory: SSLSocketFactory
    private val closeables = mutableListOf<AutoCloseable>()

    @BeforeTest
    fun trustTestCertificate() {
        defaultFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        HttpsURLConnection.setDefaultSSLSocketFactory(TestTls.client.socketFactory)
    }

    @AfterTest
    fun tearDown() {
        HttpsURLConnection.setDefaultSSLSocketFactory(defaultFactory)
        closeables.forEach { it.close() }
    }

    private fun <T : AutoCloseable> T.closeLater() = also { closeables += it }
    private fun url(text: String): URL = URI(text).toURL()
    private fun post(url: String, proxy: Proxy = Proxy.NO_PROXY, transport: HttpsWakeTransport = this.transport) =
        runBlocking { transport.post(url(url), proxy) }

    private fun socks(): Pair<TunnelProxy, Proxy> {
        val tunnel = TunnelProxy(socks = true).closeLater()
        return tunnel to Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", tunnel.port))
    }

    /**
     * A port that refuses connections and that nobody else can take while the test runs: bound, but not
     * listening. Closing a server instead is not enough: while its thread waits in `accept()`, `close()`
     * returns before the socket stops listening, and the call can still be accepted and served (seen under load).
     */
    private fun refusingPort(): Int {
        val held = Socket().closeLater().apply {
            reuseAddress = false
            bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        }
        return held.localPort
    }

    /** Runs [call] and says how long it took, in seconds. */
    private fun <T> timed(call: () -> T): Pair<T, Double> {
        val started = System.nanoTime()
        val result = call()
        return result to (System.nanoTime() - started) / 1e9
    }

    private fun assertTheWakeRequest(request: SeenRequest, target: String) {
        assertEquals("POST", request.method)
        assertEquals(target, request.target)
        assertEquals(WAKE_USER_AGENT, request.headers["user-agent"])
        assertEquals(
            "Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0",
            request.headers["user-agent"],
        )
        assertEquals("application/x-www-form-urlencoded", request.headers["content-type"])
        assertEquals("6", request.headers["content-length"])
        assertEquals("ping=1", request.body)
        // Nothing that would identify the caller or carry anything of Toxi's.
        for (header in listOf("cookie", "authorization", "referer", "from")) {
            assertEquals(null, request.headers[header], header)
        }
    }

    // --- Directly (HttpsURLConnection) ---

    @Test
    fun `one POST with the fixed User-Agent and a dummy form parameter, to the path and query as given`() {
        val server = RecordingServer().closeLater()

        val result = post(server.url("/up/Token-123?topic=abc"))

        assertEquals(WakeResult.Answered(200), result)
        assertTheWakeRequest(server.requests.single(), "/up/Token-123?topic=abc")
    }

    @Test
    fun `a redirect is not followed`() {
        val server = RecordingServer().closeLater()

        assertEquals(WakeResult.Answered(302), post(server.url("/moved")))

        assertEquals(listOf("/moved"), server.requests.map { it.target })
    }

    @Test
    fun `an error status is an answer like any other, and a long answer is not read to the end`() {
        val server = RecordingServer().closeLater()
        assertEquals(WakeResult.Answered(500), post(server.url("/error")))
        assertEquals(WakeResult.Answered(200), post(server.url("/big")))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `anything but https is refused before a connection is opened`() {
        val plain = RecordingServer(tls = false).closeLater()
        val (tunnel, proxy) = socks()

        for (through in listOf(Proxy.NO_PROXY, proxy)) {
            assertEquals(WakeResult.Refused, post(plain.url("/up"), through))
            assertEquals(WakeResult.Refused, post("ftp://127.0.0.1:${plain.port}/up", through))
            assertEquals(WakeResult.Refused, post("file:///etc/hosts", through))
        }

        assertEquals(emptyList(), plain.requests)
        assertEquals(emptyList(), tunnel.asked)
    }

    @Test
    fun `a certificate the platform does not trust ends the call`() {
        val server = RecordingServer().closeLater()
        HttpsURLConnection.setDefaultSSLSocketFactory(defaultFactory)

        val result = post(server.url("/up"))

        assertIs<WakeResult.Failed>(result)
        assertTrue(result.error.contains("SSL"), result.error)
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `a trusted certificate for another host ends the call`() {
        val server = RecordingServer(context = TestTls.wrongHostServer).closeLater()

        val result = post(server.url("/up"))

        assertIs<WakeResult.Failed>(result)
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `nobody listening is a failure, not an exception`() {
        assertIs<WakeResult.Failed>(post("https://localhost:${refusingPort()}/up"))
    }

    @Test
    fun `through an HTTP proxy the call is a tunnel to the server, asked for by name`() {
        val server = RecordingServer().closeLater()
        val proxy = TunnelProxy(socks = false).closeLater()

        val result = post(
            server.url("/up"),
            Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", proxy.port)),
        )

        assertEquals(WakeResult.Answered(200), result)
        // The proxy gets the name and resolves it; the device does not need to.
        assertEquals(listOf("CONNECT localhost:${server.port} HTTP/1.1"), proxy.asked)
        assertEquals("ping=1", server.requests.single().body)
    }

    @Test
    fun `a body that trickles in ever so slowly is read only until the deadline`() {
        val server = RawTlsServer.dripping().closeLater()

        val (result, seconds) = timed {
            post("https://localhost:${server.port}/up", transport = HttpsWakeTransport(deadlineMs = 1_500))
        }

        // The status came; the rest of the body (100 000 bytes at ten a second) is not waited for.
        assertEquals(WakeResult.Answered(200), result)
        assertTrue(seconds in 1.5..5.0, "took $seconds s")
    }

    // --- Through a SOCKS proxy (the transport's own connection) ---

    @Test
    fun `through a SOCKS proxy the host name goes to the proxy and is not resolved here`() {
        val server = RecordingServer().closeLater()
        val (tunnel, proxy) = socks()

        val result = post(server.url("/up/Token-123?topic=abc"), proxy)

        assertEquals(WakeResult.Answered(200), result)
        // Address type 3: the name itself, for the proxy to resolve.
        assertEquals(listOf("SOCKS5 name localhost:${server.port}"), tunnel.asked)
        val request = server.requests.single()
        assertTheWakeRequest(request, "/up/Token-123?topic=abc")
        assertEquals("localhost:${server.port}", request.headers["host"])
        assertEquals("close", request.headers["connection"])
    }

    @Test
    fun `a SOCKS proxy that asks for a login gets a random one, not the user name of the device`() {
        val server = RecordingServer().closeLater()
        val tunnel = TunnelProxy(socks = true, askLogin = true).closeLater()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", tunnel.port))

        // Without SocksLogin, Java would send the system property user.name and an empty password.
        assertEquals(WakeResult.Answered(200), post(server.url("/up"), proxy))
        assertEquals(WakeResult.Answered(200), post(server.url("/up"), proxy))

        val logins = tunnel.logins.toList()
        assertEquals(2, logins.size)
        val random = Regex("[0-9a-f]{32}")
        for ((user, password) in logins) {
            assertTrue(user != System.getProperty("user.name"), "the user name of the device: $user")
            assertTrue(random.matches(user) && random.matches(password), "$user $password")
        }
        assertTrue(logins[0].first != logins[1].first, "a new login for each call")
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `through a SOCKS proxy the request head is exactly the minimal one`() {
        val server = RawTlsServer.answering("HTTP/1.1 204 No Content\r\n\r\n").closeLater()
        val (_, proxy) = socks()

        assertEquals(WakeResult.Answered(204), post("https://localhost:${server.port}/up/T%C3%B6ken?a=1&b=%20", proxy))

        assertEquals(
            listOf(
                "POST /up/T%C3%B6ken?a=1&b=%20 HTTP/1.1",
                "Host: localhost:${server.port}",
                "User-Agent: Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0",
                "Content-Type: application/x-www-form-urlencoded",
                "Content-Length: 6",
                "Connection: close",
            ),
            server.heads.single().split("\r\n"),
        )
    }

    @Test
    fun `through a SOCKS proxy an address as host is passed as text and checked against the certificate`() {
        val server = RecordingServer().closeLater()
        val (tunnel, proxy) = socks()

        assertEquals(WakeResult.Answered(200), post("https://127.0.0.1:${server.port}/up", proxy))

        assertEquals(listOf("SOCKS5 name 127.0.0.1:${server.port}"), tunnel.asked)
        assertEquals("127.0.0.1:${server.port}", server.requests.single().headers["host"])
    }

    @Test
    fun `through a SOCKS proxy redirects are not followed and every status is an answer`() {
        val server = RecordingServer().closeLater()
        val (_, proxy) = socks()

        assertEquals(WakeResult.Answered(302), post(server.url("/moved"), proxy))
        assertEquals(WakeResult.Answered(500), post(server.url("/error"), proxy))
        assertEquals(WakeResult.Answered(200), post(server.url("/big"), proxy))

        assertEquals(listOf("/moved", "/error", "/big"), server.requests.map { it.target })
    }

    @Test
    fun `through a SOCKS proxy a certificate for another host or an untrusted one ends the call`() {
        val wrongHost = RecordingServer(context = TestTls.wrongHostServer).closeLater()
        val (_, proxy) = socks()

        val wrong = post(wrongHost.url("/up"), proxy)
        assertIs<WakeResult.Failed>(wrong)
        assertTrue(wrong.error.contains("SSL"), wrong.error)
        assertEquals(emptyList(), wrongHost.requests)

        val server = RecordingServer().closeLater()
        HttpsURLConnection.setDefaultSSLSocketFactory(defaultFactory)
        val untrusted = post(server.url("/up"), proxy)
        assertIs<WakeResult.Failed>(untrusted)
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `through a SOCKS proxy an answer that is not HTTP is a failure`() {
        val (_, proxy) = socks()
        for (answer in listOf("HELLO\r\n\r\n", "HTTP/1.1 OK\r\n\r\n", "HTTP/2 200\r\n\r\n", "")) {
            val server = RawTlsServer.answering(answer).closeLater()
            assertEquals(
                WakeResult.Failed("ProtocolException"),
                post("https://localhost:${server.port}/up", proxy),
                answer,
            )
        }
    }

    @Test
    fun `through a SOCKS proxy the end of the body is known, also from a server that keeps the connection`() {
        val (_, proxy) = socks()
        for (answer in listOf(
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\ncontent-length: 2\r\n\r\nok",
            "HTTP/1.1 204 No Content\r\nServer: test\r\n\r\n",
            "HTTP/1.0 302 Found\r\nLocation: https://elsewhere.example/\r\nContent-Length: 0\r\n\r\n",
        )) {
            val server = RawTlsServer.answeringAndStaying(answer).closeLater()
            val (result, seconds) = timed { post("https://localhost:${server.port}/up", proxy) }
            val status = answer.substringAfter(' ').take(3).toInt()
            assertEquals(WakeResult.Answered(status), result, answer)
            assertTrue(seconds < 5.0, "took $seconds s for $answer")
        }
    }

    @Test
    fun `through a SOCKS proxy a server that never answers is left at the deadline`() {
        val server = RawTlsServer.silent().closeLater()
        val (_, proxy) = socks()

        val (result, seconds) = timed {
            post("https://localhost:${server.port}/up", proxy, HttpsWakeTransport(deadlineMs = 1_500))
        }

        assertEquals(WakeResult.Failed("deadline"), result)
        assertTrue(seconds in 1.5..5.0, "took $seconds s")
        assertEquals(1, server.heads.size)
    }

    @Test
    fun `through a SOCKS proxy a trickling body is read only until the deadline`() {
        val server = RawTlsServer.dripping().closeLater()
        val (_, proxy) = socks()

        val (result, seconds) = timed {
            post("https://localhost:${server.port}/up", proxy, HttpsWakeTransport(deadlineMs = 1_500))
        }

        assertEquals(WakeResult.Answered(200), result)
        assertTrue(seconds in 1.5..5.0, "took $seconds s")
    }

    @Test
    fun `a proxy that does not answer ends the call without reaching the server`() {
        val server = RecordingServer().closeLater()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", refusingPort()))

        assertIs<WakeResult.Failed>(post(server.url("/up"), proxy))
        assertEquals(emptyList(), server.requests)
    }
}
