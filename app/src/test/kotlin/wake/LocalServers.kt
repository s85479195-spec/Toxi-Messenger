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
 * A certificate for 127.0.0.1 made for this test run by the JDK's keytool, and TLS contexts for a server
 * that presents it and a client that trusts it (and nothing else). Nothing of it is stored in the
 * repository.
 */
object TestTls {
    private val keyStore: KeyStore by lazy {
        val file = File(Files.createTempDirectory("wake-tls").toFile(), "server.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool")
        val process = ProcessBuilder(
            keytool.path, "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-validity", "2",
            "-keystore", file.path, "-storetype", "PKCS12", "-storepass", String(PASSWORD), "-noprompt",
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "keytool failed: $output" }
        KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD) } }.also {
            file.parentFile?.deleteRecursively()
        }
    }

    val server: SSLContext by lazy {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, PASSWORD)
        }
        SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    val client: SSLContext by lazy {
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore)
        }
        SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
    }
}

/** One request as the server saw it. */
data class SeenRequest(val method: String, val target: String, val headers: Map<String, String>, val body: String)

/**
 * An HTTPS server on 127.0.0.1 (or plain HTTP with [tls] false) that writes down every request and
 * answers by path: `/moved` with a redirect to `/elsewhere`, `/error` with 500, `/big` with 1 MiB, and
 * everything else with 200.
 */
class RecordingServer(tls: Boolean = true) : Closeable {
    val requests = CopyOnWriteArrayList<SeenRequest>()

    private val server: HttpServer = if (tls) {
        HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(TestTls.server)
        }
    } else {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    }

    val port: Int get() = server.address.port
    val base = "${if (tls) "https" else "http"}://127.0.0.1"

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
 * A TLS server that takes one request and then answers so slowly that only a deadline ends the reading:
 * one byte of a long body every 100 ms.
 */
class DrippingServer : Closeable {
    private val socket = TestTls.server.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true, name = "dripping-server") {
            try {
                socket.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    readHead(input)
                    input.readNBytes(WAKE_BODY.length)
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n".toByteArray())
                    out.flush()
                    while (true) {
                        out.write('.'.code)
                        out.flush()
                        Thread.sleep(100)
                    }
                }
            } catch (_: Exception) {
                // The client hung up.
            }
        }
    }

    override fun close() = socket.close()
}

/**
 * A proxy on 127.0.0.1 that tunnels each connection to where the client asks: an HTTP proxy that takes
 * `CONNECT host:port`, or a SOCKS5 proxy. It writes down what it was asked for.
 */
class TunnelProxy(private val socks: Boolean) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort

    /** "CONNECT 127.0.0.1:443 HTTP/1.1" for HTTP, "SOCKS5 127.0.0.1:443" for SOCKS. */
    val asked = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true, name = "tunnel-proxy") {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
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
            pipe(input, client.getOutputStream(), target)
        }
    }

    private fun socks(client: Socket) {
        val input = DataInputStream(BufferedInputStream(client.getInputStream()))
        val out = client.getOutputStream()
        check(input.readUnsignedByte() == 5)
        input.readNBytes(input.readUnsignedByte())
        out.write(byteArrayOf(5, 0))
        out.flush()
        check(input.readUnsignedByte() == 5 && input.readUnsignedByte() == 1)
        input.readUnsignedByte()
        val host = when (input.readUnsignedByte()) {
            1 -> InetAddress.getByAddress(input.readNBytes(4)).hostAddress
            3 -> String(input.readNBytes(input.readUnsignedByte()))
            4 -> InetAddress.getByAddress(input.readNBytes(16)).hostAddress
            else -> error("bad address type")
        }
        val port = input.readUnsignedShort()
        asked += "SOCKS5 $host:$port"
        Socket(host, port).use { target ->
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            pipe(input, out, target)
        }
    }

    private fun pipe(fromClient: InputStream, toClient: OutputStream, target: Socket) {
        val back = thread(isDaemon = true) {
            try {
                target.getInputStream().copyTo(toClient)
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
