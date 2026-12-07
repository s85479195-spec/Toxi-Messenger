// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

enum class ProxyType {
    None,
    HTTP,
    SOCKS5,
}

@Suppress("ArrayInDataClass")
data class SaveOptions(
    val saveData: ByteArray?,
    val udpEnabled: Boolean,
    val proxyType: ProxyType,
    val proxyAddress: String,
    val proxyPort: Int,
    // Android always offers IPv6 sockets; hosts without IPv6 (some CI machines) need this off.
    val ipv6Enabled: Boolean = true,
    // Tells other Tox clients on the same local network, by broadcast, that this one is there.
    val localDiscoveryEnabled: Boolean = true,
    /**
     * An instance that is kept off the network: no UDP socket, no proxy, no local discovery, and
     * [Tox] neither bootstraps nor iterates it. The profile can be read and changed, nothing is sent
     * or received. Wins over every other field but [saveData].
     */
    val offline: Boolean = false,
)
