// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import im.toxi.domain.vpn.VpnGuard
import im.toxi.domain.vpn.VpnState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "VpnGuard"

/**
 * Follows the default network of this app (`registerDefaultNetworkCallback`, API 24): the network
 * its sockets use unless they are bound elsewhere, which Toxi's are not. That is the VPN while one is
 * up and applies to this app; if the VPN excludes Toxi, it is the network underneath, and the state
 * is [VpnState.NoVpn] although a VPN is connected. A VPN network has the transport
 * [NetworkCapabilities.TRANSPORT_VPN].
 *
 * The callbacks come from the system after the fact. Between a VPN going down and the callback,
 * packets can leave through the network underneath; only the system's own "Block connections
 * without VPN" prevents that.
 */
@Singleton
class AndroidVpnGuard @Inject constructor(context: Context) : VpnGuard {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(VpnState.Unknown)
    override val state: StateFlow<VpnState> get() = _state

    private val callback = object : ConnectivityManager.NetworkCallback() {
        // Up to API 25 the capabilities do not follow by themselves when a network becomes the default.
        override fun onAvailable(network: Network) = set(stateOf(capabilitiesOf(network)))

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            set(stateOf(capabilities))

        // Only called when no other network takes over; a network that does shows up in onAvailable.
        override fun onLost(network: Network) = set(VpnState.NoVpn)
    }

    init {
        if (connectivity == null) {
            Log.e(TAG, "No ConnectivityManager")
        } else {
            try {
                // What is true now; the callback reports the same shortly after and every change.
                _state.value = stateOf(connectivity.activeNetwork?.let(::capabilitiesOf))
                connectivity.registerDefaultNetworkCallback(callback)
            } catch (e: SecurityException) {
                // Without the answer the state stays Unknown, which is treated like no VPN.
                Log.e(TAG, "Not allowed to watch the network: ${e.javaClass.simpleName}")
                _state.value = VpnState.Unknown
            }
        }
    }

    private fun capabilitiesOf(network: Network): NetworkCapabilities? = try {
        connectivity?.getNetworkCapabilities(network)
    } catch (_: SecurityException) {
        null
    }

    private fun stateOf(capabilities: NetworkCapabilities?): VpnState =
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
            VpnState.VpnActive
        } else {
            VpnState.NoVpn
        }

    private fun set(new: VpnState) {
        if (_state.value != new) Log.i(TAG, "Default network: $new")
        _state.value = new
    }
}
