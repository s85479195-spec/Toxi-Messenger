// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.util.Log
import im.toxi.domain.vpn.VpnGuard
import im.toxi.domain.vpn.VpnRoute
import im.toxi.domain.vpn.VpnState
import im.toxi.domain.vpn.carriesAllPublicTraffic
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "VpnGuard"

/** The routes as [carriesAllPublicTraffic] reads them. Before Android 13 a route has no public type. */
internal fun vpnRoutes(links: LinkProperties): List<VpnRoute> = links.routes.map { route ->
    val kind = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        when (route.type) {
            RouteInfo.RTN_THROW -> VpnRoute.Kind.Excluded
            RouteInfo.RTN_UNREACHABLE -> VpnRoute.Kind.Blocked
            else -> VpnRoute.Kind.Through
        }
    } else {
        // Excluded routes came with Android 13. A dropped family's unreachable route counts as
        // covered either way.
        VpnRoute.Kind.Through
    }
    VpnRoute(route.destination.address.address, route.destination.prefixLength, kind)
}

/** What the default network is, from its capabilities and, for a VPN, its routes. */
internal fun vpnStateOf(capabilities: NetworkCapabilities?, links: LinkProperties?): VpnState = when {
    capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true -> VpnState.NoVpn
    // A VPN whose routes cannot be read cannot be shown to carry everything.
    links == null -> VpnState.Unknown
    carriesAllPublicTraffic(vpnRoutes(links)) -> VpnState.VpnActive
    else -> VpnState.PartialVpn
}

/**
 * Follows the default network of this app (`registerDefaultNetworkCallback`, API 24): the network
 * its sockets use unless they are bound elsewhere, which Toxi's are not. That is the VPN while one is
 * up and applies to this app; if the VPN excludes Toxi, it is the network underneath, and the state
 * is [VpnState.NoVpn] although a VPN is connected. A VPN network has the transport
 * [NetworkCapabilities.TRANSPORT_VPN]; it counts as [VpnState.VpnActive] only if its routes leave no
 * public address to the network underneath ([carriesAllPublicTraffic]).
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

    // The default network as last reported. Only touched in update(), which callbacks and init share.
    private var network: Network? = null
    private var capabilities: NetworkCapabilities? = null
    private var links: LinkProperties? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        // Up to API 25 capabilities and routes do not follow by themselves when a network becomes the
        // default; from 26 on they do, right after this.
        override fun onAvailable(network: Network) = update(network, capabilitiesOf(network), linksOf(network))

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            update(network, capabilities = capabilities)

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
            update(network, links = linkProperties)

        // Only called when no other network takes over; a network that does shows up in onAvailable.
        override fun onLost(network: Network) = update(null, null, null)
    }

    init {
        if (connectivity == null) {
            Log.e(TAG, "No ConnectivityManager")
        } else {
            try {
                // What is true now; the callback reports the same shortly after and every change.
                val active = connectivity.activeNetwork
                update(active, active?.let(::capabilitiesOf), active?.let(::linksOf))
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

    private fun linksOf(network: Network): LinkProperties? = try {
        connectivity?.getLinkProperties(network)
    } catch (_: SecurityException) {
        null
    }

    /**
     * Takes in what a callback says about [network]. What it does not say is kept if it is about the
     * same network as before and asked for otherwise.
     */
    @Synchronized
    private fun update(network: Network?, capabilities: NetworkCapabilities? = null, links: LinkProperties? = null) {
        val same = network != null && network == this.network
        this.network = network
        this.capabilities = when {
            capabilities != null -> capabilities
            same -> this.capabilities
            else -> network?.let(::capabilitiesOf)
        }
        this.links = when {
            links != null -> links
            same -> this.links
            else -> network?.let(::linksOf)
        }
        // The routes are not logged: they can name the VPN's server.
        val new = vpnStateOf(this.capabilities, this.links)
        if (_state.value != new) Log.i(TAG, "Default network: $new")
        _state.value = new
    }
}
