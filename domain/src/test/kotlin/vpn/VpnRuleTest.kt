// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import im.tox.tox4j.core.options.ProxyOptions
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.toToxOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VpnRuleTest {
    private val plain = SaveOptions(null, udpEnabled = true, ProxyType.None, "", 0)
    private val proxied = SaveOptions(null, udpEnabled = false, ProxyType.SOCKS5, "127.0.0.1", 9050)

    @Test
    fun `without the rule the options are untouched whatever the VPN does`() {
        VpnState.entries.forEach { vpn ->
            assertSame(plain, plain.underVpnRule(vpnOnly = false, vpn))
        }
        val tox = plain.toToxOptions()
        assertTrue(tox.localDiscoveryEnabled)
        assertTrue(tox.ipv6Enabled)
        assertTrue(tox.udpEnabled)
    }

    @Test
    fun `with the rule and a VPN local discovery and IPv6 are off and UDP stays as set`() {
        val tox = plain.underVpnRule(vpnOnly = true, VpnState.VpnActive).toToxOptions()
        assertFalse(tox.localDiscoveryEnabled)
        assertFalse(tox.ipv6Enabled)
        assertTrue(tox.udpEnabled)
        assertEquals(ProxyOptions.None, tox.proxy)
    }

    @Test
    fun `with the rule and a VPN the proxy stays as set`() {
        val options = proxied.underVpnRule(vpnOnly = true, VpnState.VpnActive)
        assertFalse(options.offline)
        val tox = options.toToxOptions()
        assertTrue(tox.proxy is ProxyOptions.Socks5)
        assertFalse(tox.udpEnabled)
        assertFalse(tox.localDiscoveryEnabled)
        assertFalse(tox.ipv6Enabled)
    }

    @Test
    fun `with the rule and no VPN, a partial one or an unknown state the instance is offline`() {
        listOf(VpnState.NoVpn, VpnState.PartialVpn, VpnState.Unknown).forEach { vpn ->
            listOf(plain, proxied).forEach { set ->
                val options = set.underVpnRule(vpnOnly = true, vpn)
                assertTrue(options.offline, "$vpn")
                val tox = options.toToxOptions()
                assertFalse(tox.udpEnabled)
                assertFalse(tox.localDiscoveryEnabled)
                assertFalse(tox.ipv6Enabled)
                assertEquals(ProxyOptions.None, tox.proxy)
            }
        }
    }

    @Test
    fun `an offline instance does not even need a usable proxy`() {
        // Port 0 makes toToxOptions throw for a real proxy; offline it is not looked at.
        val broken = SaveOptions(null, udpEnabled = true, ProxyType.HTTP, "proxy.invalid", 0, offline = true)
        assertEquals(ProxyOptions.None, broken.toToxOptions().proxy)
    }
}
