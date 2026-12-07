// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import im.toxi.app.settings.Settings
import im.toxi.app.vpn.VpnPolicy
import im.toxi.core.repository.ContactRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.wake.pushUrlProblem
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "FriendWaker"

/** At most one call to a contact's push URL in this time. */
const val WAKE_INTERVAL_MS = 60_000L

private const val MAX_PORT = 65535

/** The proxy setting of Tox, which the call to a push URL takes as well. */
data class ProxySetting(val type: ProxyType, val address: String, val port: Int)

/** Whether a contact is woken, and if not, why. */
sealed interface WakeDecision {
    /** Call [url] through [proxy]. */
    data class Send(val url: URL, val proxy: Proxy) : WakeDecision {
        // The URL is a capability: whoever has it can wake the contact. It is not printed by accident.
        override fun toString() = "Send(proxy=${proxy.type()})"
    }
}

/** The reasons not to call a push URL. */
enum class WakeSkipped : WakeDecision {
    /** No such contact (any more). */
    NoContact,

    /** The contact is connected: there is nothing to wake. */
    Online,

    /** The user has not agreed to a push URL of this contact. */
    NotAgreed,

    /** "Tox only through a VPN" is on and there is no VPN: Toxi sends nothing to the network. */
    VpnPaused,

    /** A proxy is set without a usable address or port: the call would not go where Tox goes. */
    ProxyIncomplete,

    /** The stored URL is not an HTTPS URL Toxi would call (checked again before every call). */
    NotHttps,

    /** The contact's push URL was called less than [WAKE_INTERVAL_MS] ago. */
    RecentlyWoken,
}

/**
 * Whether to call the push URL of [contact] now. Only for a contact who is offline and whose URL the
 * user agreed to; never while the VPN rule keeps Tox off the network; through Tox's proxy if one is set,
 * and not at all if that setting is incomplete; only an HTTPS URL; and once per [WAKE_INTERVAL_MS],
 * counted from [lastWake] on the clock of [now].
 */
fun decideWake(contact: Contact?, vpnPaused: Boolean, proxy: ProxySetting, lastWake: Long?, now: Long): WakeDecision {
    if (contact == null) return WakeSkipped.NoContact
    if (contact.connectionStatus != ConnectionStatus.None) return WakeSkipped.Online
    val url = contact.pushUrlApproved ?: return WakeSkipped.NotAgreed
    if (vpnPaused) return WakeSkipped.VpnPaused
    if (pushUrlProblem(url) != null) return WakeSkipped.NotHttps
    val route = when (proxy.type) {
        ProxyType.None -> Proxy.NO_PROXY
        ProxyType.HTTP, ProxyType.SOCKS5 -> {
            if (proxy.address.isBlank() || proxy.port !in 1..MAX_PORT) return WakeSkipped.ProxyIncomplete
            val type = if (proxy.type == ProxyType.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS
            Proxy(type, InetSocketAddress.createUnresolved(proxy.address, proxy.port))
        }
    }
    if (lastWake != null && now - lastWake < WAKE_INTERVAL_MS) return WakeSkipped.RecentlyWoken
    // Characters outside ASCII (allowed in the path) are sent percent-encoded in UTF-8.
    return WakeDecision.Send(URI(URI(url).toASCIIString()).toURL(), route)
}

/**
 * Wakes contacts who gave a push URL (TRIfA's packet 181) and are offline, when the user writes to them,
 * sends them a file or tries to call them: see [decideWake]. The call itself runs in the background and
 * nothing waits for it; its outcome is only logged, without the URL.
 */
@Singleton
class FriendWaker @Inject constructor(
    private val scope: CoroutineScope,
    private val contacts: ContactRepository,
    private val settings: Settings,
    private val vpnPolicy: VpnPolicy,
    private val transport: WakeTransport,
) {
    /** The clock of the rate limit; it does not jump with the wall clock. */
    @VisibleForTesting
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    // The last call per contact, on [clock].
    private val lastWake = HashMap<String, Long>()

    /** As [wake], from anywhere, without waiting. */
    fun wakeIfOffline(publicKey: PublicKey) {
        scope.launch { wake(publicKey) }
    }

    /**
     * Decides about [publicKey] and, if it is to be woken, starts the call in the background. Returns
     * the decision at once, not the outcome of the call.
     */
    suspend fun wake(publicKey: PublicKey): WakeDecision = withContext(Dispatchers.IO) {
        val key = publicKey.string()
        val contact = contacts.get(key).firstOrNull()
        val proxy = ProxySetting(settings.proxyType, settings.proxyAddress, settings.proxyPort)
        val decision = synchronized(lastWake) {
            val now = clock()
            decideWake(contact, vpnPolicy.isPaused, proxy, lastWake[key], now).also {
                if (it is WakeDecision.Send) lastWake[key] = now
            }
        }
        if (decision is WakeDecision.Send) {
            scope.launch(Dispatchers.IO) {
                val result = transport.post(decision.url, decision.proxy)
                Log.i(TAG, "Wake-up of ${publicKey.fingerprint()} (${decision.proxy.type()}): $result")
            }
        } else if (decision != WakeSkipped.Online && decision != WakeSkipped.NotAgreed) {
            Log.i(TAG, "Not waking ${publicKey.fingerprint()}: $decision")
        }
        decision
    }
}
