// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

private val PASSWORD = "test-only".toCharArray()

/**
 * Certificates made for this test run by the JDK's keytool, and TLS contexts: [server] presents one for
 * `localhost` (and 127.0.0.1), [wrongHostServer] one for `wrong.example`; [client] trusts both and nothing
 * else, so that a wrong host name is the only thing wrong with the second. Nothing of it is stored in the
 * repository.
 */
object TestTls {
    private fun keyStore(alias: String, names: String): KeyStore {
        val dir = Files.createTempDirectory("wake-tls").toFile()
        val file = File(dir, "$alias.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool")
        val process = ProcessBuilder(
            keytool.path, "-genkeypair", "-alias", alias, "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=$alias", "-ext", "SAN=$names", "-validity", "2",
            "-keystore", file.path, "-storetype", "PKCS12", "-storepass", String(PASSWORD), "-noprompt",
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "keytool failed: $output" }
        return KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD) } }.also {
            dir.deleteRecursively()
        }
    }

    private val localhost by lazy { keyStore("localhost", "dns:localhost,ip:127.0.0.1") }
    private val wrongHost by lazy { keyStore("wrong", "dns:wrong.example") }

    private fun serverContext(keyStore: KeyStore): SSLContext {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, PASSWORD)
        }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    val server: SSLContext by lazy { serverContext(localhost) }
    val wrongHostServer: SSLContext by lazy { serverContext(wrongHost) }

    val client: SSLContext by lazy {
        val trusted = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setCertificateEntry("localhost", localhost.getCertificate("localhost"))
            setCertificateEntry("wrong", wrongHost.getCertificate("wrong"))
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }
        SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
    }
}

/** One request as the server saw it. */
data class SeenRequest(val method: String, val target: String, val headers: Map<String, String>, val body: String)

/**
 * An HTTPS server on 127.0.0.1, called by the name `localhost` (or plain HTTP with [tls] false), that writes
 * down every request and answers by path: `/moved` with a redirect to `/elsewhere`, `/error` with 500, `/big`
 * with 1 MiB, and everything else with 200. [context] decides which certificate it shows.
 */
class RecordingServer(tls: Boolean = true, context: SSLContext = TestTls.server) : Closeable {
    val requests = CopyOnWriteArrayList<SeenRequest>()

    private val server: HttpServer = if (tls) {
        HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(context)
        }
    } else {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    }

    val port: Int get() = server.address.port
    val base = "${if (tls) "https" else "http"}://localhost"

    init {
        server.createContext("/") { exchange ->
            try {
                answer(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    fun url(path: String) = "$base:$port$path"

    private fun answer(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
        requests += SeenRequest(
            exchange.requestMethod,
            exchange.requestURI.toString(),
            exchange.requestHeaders.entries.associate { (name, values) -> name.lowercase() to values.joinToString() },
            body,
        )
        when (exchange.requestURI.path) {
            "/moved" -> {
                exchange.responseHeaders.add("Location", url("/elsewhere"))
                exchange.sendResponseHeaders(302, -1)
            }

            "/error" -> exchange.sendResponseHeaders(500, -1)

            "/big" -> {
                exchange.sendResponseHeaders(200, 1L shl 20)
                exchange.responseBody.use { out -> repeat(64) { out.write(ByteArray(16 * 1024)) } }
            }

            else -> {
                val answer = "ok".toByteArray()
                exchange.sendResponseHeaders(200, answer.size.toLong())
                exchange.responseBody.use { it.write(answer) }
            }
        }
    }

    override fun close() = server.stop(0)
}

/**
 * A TLS server (certificate for `localhost`) that reads the head and body of one request at a time, writes
 * the head down, and lets [answer] write whatever it likes: for answers a proper HTTP server does not give.
 */
class RawTlsServer(private val answer: (InputStream, OutputStream) -> Unit) : Closeable {
    private val socket = TestTls.server.serverSocketFactory.createServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort

    /** The head of each request, lines separated by CRLF. */
    val heads = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true, name = "raw-tls-server") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                // See TunnelProxy: a connection that came in while the socket was being closed is not served.
                if (socket.isClosed) {
                    client.close()
                    break
                }
                thread(isDaemon = true) {
                    try {
                        client.use {
                            val input = BufferedInputStream(it.getInputStream())
                            heads += readHead(input)
                            input.readNBytes(WAKE_BODY.length)
                            answer(input, it.getOutputStream())
                        }
                    } catch (_: Exception) {
                        // The client hung up.
                    }
                }
            }
        }
    }

    override fun close() = socket.close()

    companion object {
        /**
         * The status, then one byte of a long body every 100 ms: only a deadline ends the reading.
         *
         * `Connection: close`, so that the JDK does not keep the connection alive. Otherwise Java's
         * `HttpURLConnection` hands a body that is closed with up to 512 KiB left to its "Keep-Alive-SocketCleaner"
         * thread, which reads the rest while it holds the stream's lock, here for hours. When the deadline calls
         * `disconnect()` at the moment the transport closes the stream itself, `disconnect()` can get behind
         * that lock, and the call does not return. Android's `HttpURLConnection` (OkHttp) has no such thread:
         * its `disconnect()` closes the socket, and closing a body waits at most 100 ms for the rest.
         */
        fun dripping() = RawTlsServer { _, out ->
            out.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            while (true) {
                out.write('.'.code)
                out.flush()
                Thread.sleep(100)
            }
        }

        /** Never answers; waits until the client hangs up. */
        fun silent() = RawTlsServer { input, _ -> while (input.read() >= 0) Unit }

        /** Answers with [text] as it is, and hangs up. */
        fun answering(text: String) = RawTlsServer { _, out ->
            out.write(text.toByteArray())
            out.flush()
        }

        /** Answers with [text] and keeps the connection open until the client hangs up (ignores `Connection: close`). */
        fun answeringAndStaying(text: String) = RawTlsServer { input, out ->
            out.write(text.toByteArray())
            out.flush()
            while (input.read() >= 0) Unit
        }
    }
}

/**
 * A proxy on 127.0.0.1 that tunnels each connection to where the client asks, resolving names itself: an HTTP
 * proxy that takes `CONNECT host:port`, or a SOCKS5 proxy. It writes down what it was asked for.
 *
 * [askLogin]: as a SOCKS5 proxy, choose login with user name and password (RFC 1929) when the client offers it,
 * as Tor can, and write down what the client sends in [logins].
 */
class TunnelProxy(private val socks: Boolean, private val askLogin: Boolean = false) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort

    /**
     * "CONNECT localhost:443 HTTP/1.1" for HTTP; for SOCKS the address type and the address, e.g.
     * "SOCKS5 name localhost:443" (type 3, a name the proxy resolves) or "SOCKS5 IPv4 127.0.0.1:443".
     */
    val asked = CopyOnWriteArrayList<String>()

    /** User name and password of each SOCKS5 login, when [askLogin]. */
    val logins = CopyOnWriteArrayList<Pair<String, String>>()

    init {
        thread(isDaemon = true, name = "tunnel-proxy") {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                // close() does not stop an accept() that is already waiting: on Linux the socket keeps listening
                // until this thread wakes up, and a connection that arrives in between is handed out here. Such a
                // connection must not be served, or a proxy that was closed would still tunnel one call.
                if (server.isClosed) {
                    client.close()
                    break
                }
                thread(isDaemon = true) { client.use { if (socks) socks(it) else connect(it) } }
            }
        }
    }

    private fun connect(client: Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val head = readHead(input)
        val line = head.lineSequence().first()
        asked += line
        val (host, port) = line.split(' ')[1].let { it.substringBeforeLast(':') to it.substringAfterLast(':').toInt() }
        Socket(host, port).use { target ->
            client.getOutputStream().apply {
                write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                flush()
            }
            pipe(input, client, target)
        }
    }

    private fun socks(client: Socket) {
        val input = DataInputStream(BufferedInputStream(client.getInputStream()))
        val out = client.getOutputStream()
        check(input.readUnsignedByte() == 5)
        val methods = input.readNBytes(input.readUnsignedByte())
        if (askLogin && 2.toByte() in methods) {
            out.write(byteArrayOf(5, 2))
            out.flush()
            check(input.readUnsignedByte() == 1)
            val user = String(input.readNBytes(input.readUnsignedByte()), Charsets.ISO_8859_1)
            val password = String(input.readNBytes(input.readUnsignedByte()), Charsets.ISO_8859_1)
            logins += user to password
            out.write(byteArrayOf(1, 0))
        } else {
            out.write(byteArrayOf(5, 0))
        }
        out.flush()
        check(input.readUnsignedByte() == 5 && input.readUnsignedByte() == 1)
        input.readUnsignedByte()
        val (type, host) = when (input.readUnsignedByte()) {
            1 -> "IPv4" to InetAddress.getByAddress(input.readNBytes(4)).hostAddress
            3 -> "name" to String(input.readNBytes(input.readUnsignedByte()))
            4 -> "IPv6" to InetAddress.getByAddress(input.readNBytes(16)).hostAddress
            else -> error("bad address type")
        }
        val port = input.readUnsignedShort()
        asked += "SOCKS5 $type $host:$port"
        Socket(host, port).use { target ->
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            pipe(input, client, target)
        }
    }

    /** Copies both ways; when the server hangs up, the client is told so (half close), as a real proxy does. */
    private fun pipe(fromClient: InputStream, client: Socket, target: Socket) {
        val back = thread(isDaemon = true) {
            try {
                target.getInputStream().copyTo(client.getOutputStream())
                client.shutdownOutput()
            } catch (_: Exception) {
                // Either side closed.
            }
        }
        try {
            fromClient.copyTo(target.getOutputStream())
        } catch (_: Exception) {
            // Either side closed.
        }
        back.join(5_000)
    }

    override fun close() = server.close()
}

/** Reads the head of an HTTP message, up to and without the empty line. */
private fun readHead(input: InputStream): String {
    val head = ByteArrayOutputStream()
    var last4 = 0
    while (last4 != 0x0D0A0D0A) {
        val b = input.read()
        check(b >= 0) { "connection closed in the head" }
        head.write(b)
        last4 = (last4 shl 8) or b
    }
    return head.toString(Charsets.US_ASCII).trimEnd()
}
