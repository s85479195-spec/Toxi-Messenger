// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import java.net.InetSocketAddress
import java.net.Proxy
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
 * The real request of [HttpsWakeTransport], made by Java's own `HttpsURLConnection` on this machine,
 * against HTTPS servers and proxies on 127.0.0.1 (see LocalServers.kt). The servers present a certificate
 * that keytool made for this run; for the duration of a test the JVM's default socket factory trusts it,
 * and only it. That is the only thing the tests change: the transport is the one the app uses.
 * Android's own HTTP stack is a different implementation and is not run here.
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
    private fun post(url: String, proxy: Proxy = Proxy.NO_PROXY) = runBlocking { transport.post(url(url), proxy) }

    @Test
    fun `one POST with the fixed User-Agent and a dummy form parameter, to the path and query as given`() {
        val server = RecordingServer().closeLater()

        val result = post(server.url("/up/Token-123?topic=abc"))

        assertEquals(WakeResult.Answered(200), result)
        val request = server.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/up/Token-123?topic=abc", request.target)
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

        assertEquals(WakeResult.Refused, post(plain.url("/up")))
        assertEquals(WakeResult.Refused, post("ftp://127.0.0.1:${plain.port}/up"))
        assertEquals(WakeResult.Refused, post("file:///etc/hosts"))

        assertEquals(emptyList(), plain.requests)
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
    fun `nobody listening is a failure, not an exception`() {
        val server = RecordingServer().closeLater()
        val port = server.port
        server.close()

        assertIs<WakeResult.Failed>(post("https://127.0.0.1:$port/up"))
    }

    @Test
    fun `through an HTTP proxy the call is a tunnel to the server`() {
        val server = RecordingServer().closeLater()
        val proxy = TunnelProxy(socks = false).closeLater()

        val result = post(
            server.url("/up"),
            Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", proxy.port)),
        )

        assertEquals(WakeResult.Answered(200), result)
        assertEquals(listOf("CONNECT 127.0.0.1:${server.port} HTTP/1.1"), proxy.asked)
        assertEquals("ping=1", server.requests.single().body)
    }

    @Test
    fun `through a SOCKS proxy the call goes through the proxy`() {
        val server = RecordingServer().closeLater()
        val proxy = TunnelProxy(socks = true).closeLater()

        val result = post(
            server.url("/up"),
            Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", proxy.port)),
        )

        assertEquals(WakeResult.Answered(200), result)
        assertEquals(listOf("SOCKS5 127.0.0.1:${server.port}"), proxy.asked)
        assertEquals(WAKE_USER_AGENT, server.requests.single().headers["user-agent"])
    }

    @Test
    fun `a proxy that does not answer ends the call without reaching the server`() {
        val server = RecordingServer().closeLater()
        val proxy = TunnelProxy(socks = true).closeLater()
        val port = proxy.port
        proxy.close()

        val result = post(
            server.url("/up"),
            Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", port)),
        )

        assertIs<WakeResult.Failed>(result)
        assertEquals(emptyList(), server.requests)
    }

    @Test
    fun `a body that trickles in ever so slowly is read only until the deadline`() {
        val server = DrippingServer().closeLater()
        val started = System.nanoTime()

        val slow = HttpsWakeTransport(deadlineMs = 1_500)
        val result = runBlocking { slow.post(url("https://127.0.0.1:${server.port}/up"), Proxy.NO_PROXY) }

        val seconds = (System.nanoTime() - started) / 1e9
        // The status came; the rest of the body (100 000 bytes at ten a second) is not waited for.
        assertEquals(WakeResult.Answered(200), result)
        assertTrue(seconds in 1.5..5.0, "took $seconds s")
    }
}
