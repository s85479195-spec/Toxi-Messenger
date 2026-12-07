// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun route(cidr: String, kind: VpnRoute.Kind = VpnRoute.Kind.Through): VpnRoute {
    val (address, length) = cidr.split('/')
    return VpnRoute(InetAddress.getByName(address).address, length.toInt(), kind)
}

private fun routes(vararg cidrs: String) = cidrs.map { route(it) }

// What Android adds for an address family the VPN neither configures nor allows.
private val ipv6Blocked = route("::/0", VpnRoute.Kind.Blocked)
private val ipv4Blocked = route("0.0.0.0/0", VpnRoute.Kind.Blocked)

class VpnRoutesTest {
    @Test
    fun `a full tunnel for both families carries everything`() {
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/0", "::/0")))
        // OpenVPN's redirect-gateway def1 and the like: two halves instead of one default route.
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/1", "128.0.0.0/1", "::/1", "8000::/1")))
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/0", "2000::/3")))
    }

    @Test
    fun `a family that is blocked counts as carried, one that is let through does not`() {
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/0") + ipv6Blocked))
        assertTrue(carriesAllPublicTraffic(routes("::/0") + ipv4Blocked))
        // A VPN app that allows IPv6 without routing it: IPv6 falls through to the network underneath.
        assertFalse(carriesAllPublicTraffic(routes("0.0.0.0/0")))
        assertFalse(carriesAllPublicTraffic(routes("::/0")))
        assertFalse(carriesAllPublicTraffic(emptyList()))
    }

    @Test
    fun `split tunnelling does not count`() {
        assertFalse(carriesAllPublicTraffic(routes("10.8.0.0/24", "198.51.100.0/24") + ipv6Blocked))
        // One public address missing is enough.
        val allButOne = (0..31).map { bit ->
            val flipped = 0xC6336401L xor (1L shl bit) // 198.51.100.1
            val masked = flipped and (0xFFFFFFFFL shl bit) and 0xFFFFFFFFL
            route("${masked shr 24}.${(masked shr 16) and 255}.${(masked shr 8) and 255}.${masked and 255}/${32 - bit}")
        }
        assertFalse(carriesAllPublicTraffic(allButOne + ipv6Blocked))
        assertTrue(carriesAllPublicTraffic(allButOne + route("198.51.100.1/32") + ipv6Blocked))
    }

    @Test
    fun `the local network may pass beside the VPN, the internet may not`() {
        // OpenVPN for Android's default "bypass VPN for local networks" with a home network.
        val lanBypass = routes(
            "0.0.0.0/1", "128.0.0.0/2", "192.0.0.0/9", "192.128.0.0/11", "192.160.0.0/13", "192.169.0.0/16",
            "192.170.0.0/15", "192.172.0.0/14", "192.176.0.0/12", "192.192.0.0/10", "193.0.0.0/8", "194.0.0.0/7",
            "196.0.0.0/6", "200.0.0.0/5", "208.0.0.0/4", "224.0.0.0/3",
        )
        assertTrue(carriesAllPublicTraffic(lanBypass + ipv6Blocked))
        // WireGuard's "exclude private IPs" (IPV4_PUBLIC_NETWORKS in its PeerProxy.kt), with IPv6 routed.
        val publicOnly = routes(
            "0.0.0.0/5", "8.0.0.0/7", "11.0.0.0/8", "12.0.0.0/6", "16.0.0.0/4", "32.0.0.0/3",
            "64.0.0.0/2", "128.0.0.0/3", "160.0.0.0/5", "168.0.0.0/6", "172.0.0.0/12",
            "172.32.0.0/11", "172.64.0.0/10", "172.128.0.0/9", "173.0.0.0/8", "174.0.0.0/7",
            "176.0.0.0/4", "192.0.0.0/9", "192.128.0.0/11", "192.160.0.0/13", "192.169.0.0/16",
            "192.170.0.0/15", "192.172.0.0/14", "192.176.0.0/12", "192.192.0.0/10",
            "193.0.0.0/8", "194.0.0.0/7", "196.0.0.0/6", "200.0.0.0/5", "208.0.0.0/4", "::/0",
        )
        assertTrue(carriesAllPublicTraffic(publicOnly))
        // Without its IPv6 route the same configuration lets IPv6 pass.
        assertFalse(carriesAllPublicTraffic(publicOnly.dropLast(1)))
    }

    @Test
    fun `an excluded route lets its addresses pass unless a longer route takes them back`() {
        val excluded = route("203.0.113.0/24", VpnRoute.Kind.Excluded)
        assertFalse(carriesAllPublicTraffic(routes("0.0.0.0/0") + excluded + ipv6Blocked))
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/0", "203.0.113.0/24") + ipv6Blocked))
        // Excluding something private is fine.
        val lan = route("192.168.0.0/16", VpnRoute.Kind.Excluded)
        assertTrue(carriesAllPublicTraffic(routes("0.0.0.0/0") + lan + ipv6Blocked))
        // An excluded IPv6 prefix of the global range lets it pass.
        val v6 = route("2001:db8::/32", VpnRoute.Kind.Excluded)
        assertFalse(carriesAllPublicTraffic(routes("0.0.0.0/0", "::/0") + v6))
        // A longer route into the VPN inside the excluded prefix wins for its own addresses only.
        val back = routes("0.0.0.0/0", "::/0", "203.0.113.128/25") + excluded
        assertFalse(carriesAllPublicTraffic(back))
    }

    @Test
    fun `only the prefix of a destination counts`() {
        assertTrue(carriesAllPublicTraffic(listOf(route("1.2.3.4/0")) + ipv6Blocked))
        // 8.8.8.8/1 is 0.0.0.0/1, the lower half and no more.
        assertFalse(carriesAllPublicTraffic(listOf(route("8.8.8.8/1")) + ipv6Blocked))
        assertTrue(carriesAllPublicTraffic(routes("8.8.8.8/1", "200.1.1.1/1") + ipv6Blocked))
    }

    @Test
    fun `a route is an IP prefix`() {
        assertFailsWith<IllegalArgumentException> { VpnRoute(ByteArray(5), 0, VpnRoute.Kind.Through) }
        assertFailsWith<IllegalArgumentException> { VpnRoute(ByteArray(4), 33, VpnRoute.Kind.Through) }
        assertFailsWith<IllegalArgumentException> { VpnRoute(ByteArray(16), -1, VpnRoute.Kind.Through) }
    }
}
