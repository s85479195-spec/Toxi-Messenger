// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import androidx.annotation.VisibleForTesting
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.net.ssl.HttpsURLConnection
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
 * The call with Android's (on the JVM: Java's) own `HttpURLConnection`: a POST of [WAKE_BODY] with the
 * User-Agent [WAKE_USER_AGENT], through [Proxy] as given (also [Proxy.NO_PROXY]: then no system proxy
 * either), without following redirects and without caches, [WAKE_TIMEOUT_MS] to connect and to read, and
 * [WAKE_DEADLINE_MS] for the whole call. The body of the answer is read up to [MAX_ANSWER_BYTES] or the
 * deadline, whichever comes first, and thrown away; only the status counts.
 *
 * Only HTTPS: a URL of any other scheme is refused before anything is opened, and so is a connection that
 * does not turn out to be an `HttpsURLConnection`. TLS and the check of the certificate are the platform's.
 */
class HttpsWakeTransport @VisibleForTesting internal constructor(private val deadlineMs: Long) : WakeTransport {
    @Inject
    constructor() : this(WAKE_DEADLINE_MS)

    override suspend fun post(url: URL, proxy: Proxy): WakeResult {
        if (!"https".equals(url.protocol, ignoreCase = true)) return WakeResult.Refused
        val connection = try {
            runInterruptible(Dispatchers.IO) { url.openConnection(proxy) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return WakeResult.Failed(e.javaClass.simpleName)
        }
        if (connection !is HttpsURLConnection) return WakeResult.Refused
        return exchange(connection)
    }

    private suspend fun exchange(connection: HttpsURLConnection): WakeResult = coroutineScope {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadlineMs)
        val overdue = AtomicBoolean(false)
        // Until the answer's head is in, only disconnecting from another thread ends a read that the
        // server keeps waiting; the body is read with an eye on the clock (see discard).
        val deadline = launch {
            delay(deadlineMs)
            overdue.set(true)
            connection.disconnect()
        }
        try {
            runInterruptible(Dispatchers.IO) { request(connection, end) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            WakeResult.Failed(if (overdue.get()) "deadline" else e.javaClass.simpleName)
        } finally {
            deadline.cancel()
            connection.disconnect()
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

    /** Reads and drops the body, up to [MAX_ANSWER_BYTES] and until [end] on the clock of `nanoTime`. */
    private fun discard(stream: InputStream, end: Long) {
        val buffer = ByteArray(MAX_ANSWER_BYTES)
        var total = 0
        while (total < MAX_ANSWER_BYTES && System.nanoTime() - end < 0) {
            val read = stream.read(buffer, 0, MAX_ANSWER_BYTES - total)
            if (read < 0) return
            total += read
        }
    }
}
