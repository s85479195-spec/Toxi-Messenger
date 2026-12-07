// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.domain.vpn.VpnState
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * The guard against Robolectric's ConnectivityManager: what it reads at the start and what it makes
 * of the callbacks. That Android calls them as documented is not something a JVM test can show.
 */
@RunWith(AndroidJUnit4::class)
class AndroidVpnGuardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val shadow = shadowOf(connectivity)

    private fun capabilities(vararg transports: Int): NetworkCapabilities =
        ShadowNetworkCapabilities.newInstance().also { caps ->
            transports.forEach { shadowOf(caps).addTransportType(it) }
        }

    private val wifi = capabilities(NetworkCapabilities.TRANSPORT_WIFI)

    // A VPN network also names what it runs over.
    private val vpn = capabilities(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI)

    private fun activeNetwork(): Network = checkNotNull(connectivity.activeNetwork)

    private fun callback(): ConnectivityManager.NetworkCallback = shadow.networkCallbacks.single()

    @Test
    fun `a default network that is no VPN is no VPN`() {
        shadow.setNetworkCapabilities(activeNetwork(), wifi)
        assertEquals(VpnState.NoVpn, AndroidVpnGuard(context).state.value)
    }

    @Test
    fun `a default network that is a VPN is an active VPN from the start`() {
        shadow.setNetworkCapabilities(activeNetwork(), vpn)
        assertEquals(VpnState.VpnActive, AndroidVpnGuard(context).state.value)
    }

    @Test
    fun `no network at all is no VPN`() {
        shadow.setActiveNetworkInfo(null)
        assertEquals(null, connectivity.activeNetwork)
        assertEquals(VpnState.NoVpn, AndroidVpnGuard(context).state.value)
    }

    @Test
    fun `the guard follows the default network through its one callback`() {
        shadow.setNetworkCapabilities(activeNetwork(), wifi)
        val guard = AndroidVpnGuard(context)
        val callback = callback()
        val tunnel = ShadowNetwork.newInstance(77)
        val physical = activeNetwork()

        // The VPN comes up and becomes the default network.
        shadow.setNetworkCapabilities(tunnel, vpn)
        callback.onAvailable(tunnel)
        assertEquals(VpnState.VpnActive, guard.state.value)
        callback.onCapabilitiesChanged(tunnel, vpn)
        assertEquals(VpnState.VpnActive, guard.state.value)

        // It goes down and the network underneath takes over: no onLost, a new default network.
        callback.onAvailable(physical)
        assertEquals(VpnState.NoVpn, guard.state.value)
        callback.onCapabilitiesChanged(physical, wifi)
        assertEquals(VpnState.NoVpn, guard.state.value)

        // Back, and then gone with nothing to take over.
        callback.onAvailable(tunnel)
        callback.onCapabilitiesChanged(tunnel, vpn)
        assertEquals(VpnState.VpnActive, guard.state.value)
        callback.onLost(tunnel)
        assertEquals(VpnState.NoVpn, guard.state.value)
    }

    @Test
    fun `a VPN on the device that is not this app's default network does not count`() {
        // Toxi excluded from the VPN: the VPN network exists, the default network of the app is Wi-Fi.
        val tunnel = ShadowNetwork.newInstance(78)
        shadow.addNetwork(tunnel, connectivity.activeNetworkInfo)
        shadow.setNetworkCapabilities(tunnel, vpn)
        shadow.setNetworkCapabilities(activeNetwork(), wifi)

        val guard = AndroidVpnGuard(context)
        assertEquals(VpnState.NoVpn, guard.state.value)
        callback().onCapabilitiesChanged(activeNetwork(), wifi)
        assertEquals(VpnState.NoVpn, guard.state.value)
    }

    @Test
    fun `a network whose capabilities are not known is no VPN`() {
        val guard = AndroidVpnGuard(context)
        callback().onAvailable(ShadowNetwork.newInstance(79))
        assertEquals(VpnState.NoVpn, guard.state.value)
    }
}
