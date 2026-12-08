// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import java.net.Authenticator
import java.net.PasswordAuthentication
import java.security.SecureRandom

/** Bytes of randomness in each user name and password. */
private const val LOGIN_BYTES = 16

/**
 * What Java's SOCKS client sends when a SOCKS5 proxy chooses login with user name and password (RFC 1929): it
 * offers that method next to "no login", and if the proxy picks it and no [Authenticator] answers, it sends the
 * system property `user.name`, which on Android is the app's Linux user (such as `u0_a123`, set in
 * `java.lang.System`), with an empty password. Tor, for one, can pick it, to keep the streams of different logins
 * on different circuits.
 *
 * This answers such a request with a fresh random user name and password instead, so that the proxy learns
 * nothing about the device, and with Tor every call gets a circuit of its own. Toxi asks for no other login:
 * every other request is answered with null, as if there were no [Authenticator]. Tox's own connections do not
 * go through here: toxcore has its own SOCKS client, without login.
 */
internal object SocksLogin : Authenticator() {
    private val random = SecureRandom()

    @Volatile
    private var installed = false

    /** Makes this the process's [Authenticator]; Toxi sets no other one. */
    fun install() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            setDefault(this)
            installed = true
        }
    }

    override fun getPasswordAuthentication(): PasswordAuthentication? {
        if (requestingProtocol != "SOCKS5") return null
        return PasswordAuthentication(token(), token().toCharArray())
    }

    private fun token(): String {
        val bytes = ByteArray(LOGIN_BYTES).also(random::nextBytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
