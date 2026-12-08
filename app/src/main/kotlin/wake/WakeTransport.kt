// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import androidx.annotation.VisibleForTesting
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** The User-Agent the GEMP proposal fixes for every client, so that it says nothing about the caller. */
const val WAKE_USER_AGENT = "Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0"

/** The proposal asks for a POST with any dummy form parameter. */
const val WAKE_BODY = "ping=1"
const val WAKE_CONTENT_TYPE = "application/x-www-form-urlencoded"

/** Connect timeout and read timeout, each. */
const val WAKE_TIMEOUT_MS = 15_000

/** The longest one call may take as a whole, however slowly a server answers. */
private const val WAKE_DEADLINE_MS = 45_000L

/** What is read of an answer before the connection is closed; the content is not looked at. */
private const val MAX_ANSWER_BYTES = 16 * 1024

/** The longest line of an answer's head that is read through SOCKS. */
private const val MAX_STATUS_LINE = 1024

private const val HTTPS_PORT = 443

/** "HTTP/1.1 200 OK": the version and a three-digit status; the reason may be missing. */
private val STATUS_LINE = Regex("""HTTP/1\.[01] ([1-9][0-9]{2})(?: [^\r\n]*)?""")

/** On Android (ART reports itself as "Dalvik"), not on the JVM of the tests. */
private val onAndroid = System.getProperty("java.vm.name") == "Dalvik"

/** What came of a call to a push URL. Says nothing of the URL. */
sealed interface WakeResult {
    /** The server answered with this HTTP status. Redirects are not followed: a 3xx is an answer, too. */
    data class Answered(val status: Int) : WakeResult

    /** No answer: the name of what went wrong (an exception class, or "deadline"). */
    data class Failed(val error: String) : WakeResult

    /** Not called, because it is not HTTPS. */
    data object Refused : WakeResult
}

/** Calls a push URL once. */
interface WakeTransport {
    suspend fun post(url: URL, proxy: Proxy): WakeResult
}

/**
 * The call with the platform's own means, no library: a POST of [WAKE_BODY] with the User-Agent
 * [WAKE_USER_AGENT], through [Proxy] as given (also [Proxy.NO_PROXY]: then no system proxy either), without
 * following redirects and without caches, [WAKE_TIMEOUT_MS] to connect and to read, and [WAKE_DEADLINE_MS] for
 * the whole call. The answer is read up to [MAX_ANSWER_BYTES] or the deadline, whichever comes first, and
 * thrown away; only the status counts.
 *
 * Directly and through an HTTP proxy this is Android's (on the JVM: Java's) `HttpsURLConnection`; an HTTP
 * proxy is asked for a tunnel with `CONNECT host:port`, so the proxy resolves the name. Through a SOCKS proxy
 * the connection is made here instead (see [postThroughSocks]): `HttpURLConnection` may resolve the name on
 * the device before it asks the proxy, which would send the lookup past the proxy (Tor).
 *
 * Only HTTPS: a URL of any other scheme is refused before anything is opened, and so is a connection that
 * does not turn out to be an `HttpsURLConnection`. TLS and the check of the certificate are the platform's.
 */
class HttpsWakeTransport @VisibleForTesting internal constructor(private val deadlineMs: Long) : WakeTransport {
    @Inject
    constructor() : this(WAKE_DEADLINE_MS)

    override suspend fun post(url: URL, proxy: Proxy): WakeResult {
        if (!"https".equals(url.protocol, ignoreCase = true)) return WakeResult.Refused
        if (proxy.type() == Proxy.Type.SOCKS) return postThroughSocks(url, proxy)
        val connection = try {
            runInterruptible(Dispatchers.IO) { url.openConnection(proxy) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return WakeResult.Failed(e.javaClass.simpleName)
        }
        if (connection !is HttpsURLConnection) return WakeResult.Refused
        // Until the answer's head is in, only disconnecting from another thread ends a read that the
        // server keeps waiting; the body is read with an eye on the clock (see discard).
        return withDeadline(abort = connection::disconnect) { end -> request(connection, end) }
    }

    /**
     * Runs [call] on an IO thread with the deadline: when it passes, [abort] is called from another thread
     * to end whatever [call] is waiting for. [call] gets the end on the clock of `nanoTime`.
     */
    private suspend fun withDeadline(abort: () -> Unit, call: (end: Long) -> WakeResult): WakeResult = coroutineScope {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadlineMs)
        val overdue = AtomicBoolean(false)
        val deadline = launch {
            delay(deadlineMs)
            overdue.set(true)
            abort()
        }
        try {
            runInterruptible(Dispatchers.IO) { call(end) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            WakeResult.Failed(if (overdue.get()) "deadline" else e.javaClass.simpleName)
        } finally {
            deadline.cancel()
            abort()
        }
    }

    private fun request(connection: HttpURLConnection, end: Long): WakeResult {
        val body = WAKE_BODY.toByteArray(Charsets.US_ASCII)
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = WAKE_TIMEOUT_MS
        connection.readTimeout = WAKE_TIMEOUT_MS
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(body.size)
        connection.setRequestProperty("User-Agent", WAKE_USER_AGENT)
        connection.setRequestProperty("Content-Type", WAKE_CONTENT_TYPE)
        connection.outputStream.use { it.write(body) }
        val status = connection.responseCode
        val answer = if (status < HttpURLConnection.HTTP_BAD_REQUEST) connection.inputStream else connection.errorStream
        answer?.use { discard(it, end) }
        return WakeResult.Answered(status)
    }

    /**
     * Through a SOCKS proxy: java.net's SOCKS client connects to an address that is not resolved, so it sends
     * the host name to the proxy (SOCKS5 address type 3) and the device looks nothing up. Over that socket TLS
     * with the default socket factory of `HttpsURLConnection` (the platform's), SNI from the host name, the
     * certificate checked for the host name during the handshake (`endpointIdentificationAlgorithm` HTTPS)
     * and, on Android, once more by the platform's default host name verifier. (On the JVM the default
     * verifier of `HttpsURLConnection` refuses every name; there the check in the handshake is the one.) Then
     * a minimal HTTP/1.1 request, `Connection: close`; of the answer only the status line is parsed.
     */
    private suspend fun postThroughSocks(url: URL, proxy: Proxy): WakeResult {
        // java.net.URL keeps the brackets of an IPv6 address; the socket and TLS want it without.
        val host = url.host.removePrefix("[").removeSuffix("]")
        val port = if (url.port == -1) url.defaultPort else url.port
        val target = url.file.ifEmpty { "/" }
        val hostHeader = if (port == HTTPS_PORT) url.host else "${url.host}:$port"
        // Checked when the URL arrived; again here, because these go into the request as they are.
        if (host.isEmpty() || !fitsInHead(target) || !fitsInHead(hostHeader)) return WakeResult.Refused
        // A proxy that asks for a login gets a random one, not the app's Android user name (see SocksLogin).
        SocksLogin.install()
        val socket = Socket(proxy)
        return withDeadline(abort = { closeQuietly(socket) }) { end ->
            socket.soTimeout = WAKE_TIMEOUT_MS
            socket.connect(InetSocketAddress.createUnresolved(host, port), WAKE_TIMEOUT_MS)
            val factory = HttpsURLConnection.getDefaultSSLSocketFactory()
            val tls = factory.createSocket(socket, host, port, true) as SSLSocket
            try {
                exchange(tls, host, hostHeader, target, end)
            } finally {
                closeQuietly(tls)
            }
        }
    }

    private fun exchange(tls: SSLSocket, host: String, hostHeader: String, target: String, end: Long): WakeResult {
        tls.sslParameters = tls.sslParameters.apply {
            endpointIdentificationAlgorithm = "HTTPS"
            // No SNI for an address: RFC 6066 allows only host names there.
            if (!host.isIpAddress()) serverNames = listOf(SNIHostName(host))
        }
        tls.soTimeout = WAKE_TIMEOUT_MS
        tls.startHandshake()
        if (onAndroid && !HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session)) {
            throw SSLPeerUnverifiedException("The certificate is not for the host")
        }
        val body = WAKE_BODY.toByteArray(Charsets.US_ASCII)
        val head = "POST $target HTTP/1.1\r\n" +
            "Host: $hostHeader\r\n" +
            "User-Agent: $WAKE_USER_AGENT\r\n" +
            "Content-Type: $WAKE_CONTENT_TYPE\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n" +
            "\r\n"
        tls.outputStream.apply {
            write(head.toByteArray(Charsets.US_ASCII) + body)
            flush()
        }
        val answer = tls.inputStream
        val status = STATUS_LINE.matchEntire(readLine(answer, end) ?: "")?.groupValues?.get(1)?.toInt()
            ?: throw ProtocolException("Not an HTTP/1.x status line")
        discardRest(answer, status, end)
        return WakeResult.Answered(status)
    }

    /**
     * Drops the rest of an answer to our request: its header lines, then as much of the body as
     * `Content-Length` says (none for 1xx, 204 and 304; without the header until the server hangs up), in
     * all at most [MAX_ANSWER_BYTES] and until [end]. Knowing where the body ends keeps a server that ignores
     * `Connection: close` from holding the call until the read times out.
     */
    private fun discardRest(input: InputStream, status: Int, end: Long) {
        var read = 0
        var length: Long? = null
        try {
            while (true) {
                val line = readLine(input, end) ?: return
                read += line.length + 2
                if (line.isEmpty()) break
                if (read >= MAX_ANSWER_BYTES) return
                if (line.substringBefore(':').trim().equals("Content-Length", ignoreCase = true)) {
                    length = line.substringAfter(':').trim().toLongOrNull()
                }
            }
        } catch (_: IOException) {
            return
        }
        if (status in 100..199 || status == 204 || status == 304) return
        discard(input, end, minOf(length ?: Long.MAX_VALUE, (MAX_ANSWER_BYTES - read).toLong()).toInt())
    }

    /**
     * One line of the answer's head without its line end, or null if the answer ended before it. A line
     * longer than [MAX_STATUS_LINE] or one that does not end before [end] is a [ProtocolException].
     */
    private fun readLine(input: InputStream, end: Long): String? {
        val line = StringBuilder()
        while (true) {
            if (System.nanoTime() - end >= 0) throw ProtocolException("No line end before the deadline")
            val b = input.read()
            if (b < 0) return if (line.isEmpty()) null else throw ProtocolException("Cut off in a line")
            if (b == '\n'.code) return line.removeSuffix("\r").toString()
            if (line.length >= MAX_STATUS_LINE) throw ProtocolException("Line too long")
            line.append(b.toChar())
        }
    }

    /**
     * Reads and drops up to [limit] bytes, at most [MAX_ANSWER_BYTES], until [end] on the clock of
     * `nanoTime`. Once the status is in, the answer counts: an error while dropping the rest does not matter.
     */
    private fun discard(stream: InputStream, end: Long, limit: Int = MAX_ANSWER_BYTES) {
        val wanted = limit.coerceIn(0, MAX_ANSWER_BYTES)
        val buffer = ByteArray(wanted.coerceAtLeast(1))
        var total = 0
        try {
            while (total < wanted && System.nanoTime() - end < 0) {
                val read = stream.read(buffer, 0, wanted - total)
                if (read < 0) return
                total += read
            }
        } catch (_: IOException) {
            // Closed at the deadline, or by the server.
        }
    }
}

/** Printable ASCII without spaces: nothing that could end a line or a field of the request head. */
private fun fitsInHead(text: String) = text.isNotEmpty() && text.all { it in '!'..'~' }

/** An IPv4 address in dots or an IPv6 address; anything else is taken for a host name. */
private fun String.isIpAddress() = contains(':') || matches(Regex("""[0-9]{1,3}(\.[0-9]{1,3}){3}"""))

private fun closeQuietly(socket: Socket) {
    try {
        socket.close()
    } catch (_: IOException) {
        // Already closed.
    }
}
