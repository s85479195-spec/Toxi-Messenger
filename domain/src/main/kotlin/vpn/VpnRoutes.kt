// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import java.math.BigInteger

/**
 * A route of a VPN network as Android lists it (`LinkProperties.getRoutes()`): [prefix] holds the
 * destination's address bytes (4 for IPv4, 16 for IPv6), of which [prefixLength] bits count.
 */
class VpnRoute(prefix: ByteArray, val prefixLength: Int, val kind: Kind) {
    enum class Kind {
        /** Sent into the VPN. */
        Through,

        /** Dropped. Android adds such a route for an address family the VPN neither carries nor allows. */
        Blocked,

        /** Excluded from the VPN (`excludeRoute`, Android 13): sent beside it, over the network underneath. */
        Excluded,
    }

    val prefix: ByteArray = prefix.copyOf()

    init {
        require(prefix.size == IPV4_BYTES || prefix.size == IPV6_BYTES) { "Not an IP address: ${prefix.size} bytes" }
        require(prefixLength in 0..prefix.size * Byte.SIZE_BITS) { "Bad prefix length $prefixLength" }
    }
}

private const val IPV4_BYTES = 4
private const val IPV6_BYTES = 16

private class Range(val first: BigInteger, val last: BigInteger) {
    operator fun contains(address: BigInteger) = address >= first && address <= last
}

private fun rangeOf(prefix: ByteArray, prefixLength: Int): Range {
    val hostBits = prefix.size * Byte.SIZE_BITS - prefixLength
    val first = BigInteger(1, prefix).shiftRight(hostBits).shiftLeft(hostBits)
    return Range(first, first + BigInteger.ONE.shiftLeft(hostBits) - BigInteger.ONE)
}

private fun rangeOf(cidr: String): Range {
    val (address, length) = cidr.split('/')
    val bytes = if (':' in address) {
        // Only the leading group is ever given here ("2000::"); the rest is zero.
        val group = address.substringBefore(':').toInt(radix = 16)
        ByteArray(IPV6_BYTES).also {
            it[0] = (group shr Byte.SIZE_BITS).toByte()
            it[1] = group.toByte()
        }
    } else {
        address.split('.').map { it.toInt().toByte() }.toByteArray()
    }
    return rangeOf(bytes, length.toInt())
}

// What is not checked: "this network" 0/8, private 10/8, 172.16/12 and 192.168/16, shared 100.64/10
// (carrier NAT), loopback 127/8, link-local 169.254/16, multicast and reserved 224/3. VPN apps commonly
// let the local network pass (OpenVPN for Android does by default), and these addresses are not
// reached through the internet.
private val ipv4NotChecked = listOf(
    "0.0.0.0/8",
    "10.0.0.0/8",
    "100.64.0.0/10",
    "127.0.0.0/8",
    "169.254.0.0/16",
    "172.16.0.0/12",
    "192.168.0.0/16",
    "224.0.0.0/3",
).map(::rangeOf).sortedBy { it.first }

private val ipv4Checked: List<Range> = buildList {
    var next = BigInteger.ZERO
    for (gap in ipv4NotChecked) {
        if (gap.first > next) add(Range(next, gap.first - BigInteger.ONE))
        next = gap.last + BigInteger.ONE
    }
    val end = BigInteger.ONE.shiftLeft(IPV4_BYTES * Byte.SIZE_BITS)
    if (next < end) add(Range(next, end - BigInteger.ONE))
}

// The global unicast addresses; link-local fe80::/10 and unique local fc00::/7 lie outside.
private val ipv6Checked = listOf(rangeOf("2000::/3"))

/**
 * True if by these routes every public address, IPv4 and IPv6, is either sent into the VPN or
 * dropped: nothing that Tox sends to a peer, a relay or a bootstrap node passes beside the VPN.
 *
 * Android sends a packet that matches no route of the VPN, or an excluded one, over the network
 * underneath ("VPN fall-through" in netd's RouteController). So a VPN that carries only some
 * addresses (split tunnelling), or only IPv4 while it lets IPv6 pass, does not count. Tox's own IPv6
 * option does not settle this: toxcore opens TCP connections to IPv6 relays with it off as well.
 *
 * The route that decides an address is the longest prefix that contains it, as in the kernel.
 */
fun carriesAllPublicTraffic(routes: List<VpnRoute>): Boolean {
    val (v4, v6) = routes.partition { it.prefix.size == IPV4_BYTES }
    return covered(ipv4Checked, v4) && covered(ipv6Checked, v6)
}

private fun covered(checked: List<Range>, routes: List<VpnRoute>): Boolean {
    val ranges = routes.map { rangeOf(it.prefix, it.prefixLength) to it }
    // Between two neighbouring bounds nothing changes: no route and no checked range starts or ends.
    val bounds = sortedSetOf<BigInteger>()
    for (range in checked + ranges.map { it.first }) {
        bounds += range.first
        bounds += range.last + BigInteger.ONE
    }
    for (at in bounds) {
        if (checked.none { at in it }) continue
        val decides = ranges.filter { at in it.first }.maxWithOrNull(
            compareBy({ it.second.prefixLength }, { it.second.kind == VpnRoute.Kind.Excluded }),
        )
        if (decides == null || decides.second.kind == VpnRoute.Kind.Excluded) return false
    }
    return true
}
