// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import im.toxi.domain.tox.SaveOptions
import kotlinx.coroutines.flow.StateFlow

/** Whether the network this app's connections use by default is a VPN. */
enum class VpnState {
    /** Not known (yet), or the system would not say. Treated like [NoVpn] wherever a VPN is required. */
    Unknown,

    /** There is no default network, or it is not a VPN, or this app is excluded from the VPN. */
    NoVpn,

    /**
     * The default network of this app is a VPN, but by its routes traffic to some public addresses
     * passes beside it ([carriesAllPublicTraffic]). Treated like [NoVpn] wherever a VPN is required.
     */
    PartialVpn,

    /**
     * The default network of this app is a VPN that takes, or drops, the traffic to every public
     * address. Says nothing about whose VPN it is or where it ends.
     */
    VpnActive,
}

/**
 * Watches the default network of this app. It can only report: no app can force its traffic through
 * a VPN that another app provides, and the report of a lost VPN arrives after the VPN is gone.
 */
interface VpnGuard {
    val state: StateFlow<VpnState>
}

/**
 * The network part of the Tox options under the rule "Tox only through a VPN".
 *
 * Without the rule the options are returned as they are. With it:
 * - without an active VPN the instance is offline: no socket, never iterated;
 * - with one, local discovery is off (its broadcasts are addressed to the local network, which is who
 *   should not learn of this client) and IPv6 is off (a VPN that carries only IPv4 leaves IPv6 to the
 *   network underneath or to nobody). UDP and the proxy stay as the user set them: both then run
 *   through the VPN like every other connection of this app.
 */
fun SaveOptions.underVpnRule(vpnOnly: Boolean, vpn: VpnState): SaveOptions = when {
    !vpnOnly -> this
    vpn != VpnState.VpnActive -> copy(offline = true, localDiscoveryEnabled = false, ipv6Enabled = false)
    else -> copy(offline = false, localDiscoveryEnabled = false, ipv6Enabled = false)
}
