// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import im.toxi.app.settings.Settings
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.vpn.VpnGuard
import im.toxi.domain.vpn.VpnState
import im.toxi.domain.vpn.underVpnRule
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The network settings Tox is started with, as the user set them, before the VPN rule. */
fun Settings.toxOptions(save: ByteArray? = null) = SaveOptions(save, udpEnabled, proxyType, proxyAddress, proxyPort)

/**
 * The setting "Tox only through a VPN" together with what the [VpnGuard] sees. Every start of Tox
 * takes its options from [toxOptions], and [VpnEnforcer] brings a running Tox in line when either
 * side changes.
 */
@Singleton
class VpnPolicy @Inject constructor(private val settings: Settings, private val guard: VpnGuard) {
    private val _vpnOnly = MutableStateFlow(settings.vpnOnly)
    val vpnOnly: StateFlow<Boolean> get() = _vpnOnly
    val vpn: StateFlow<VpnState> get() = guard.state

    fun setVpnOnly(only: Boolean) {
        settings.vpnOnly = only
        _vpnOnly.value = only
    }

    /** The options Tox has to run with right now. */
    fun toxOptions(save: ByteArray? = null): SaveOptions =
        settings.toxOptions(save).underVpnRule(_vpnOnly.value, guard.state.value)

    /** Whether the rule keeps Tox off the network right now. */
    val isPaused: Boolean get() = _vpnOnly.value && guard.state.value != VpnState.VpnActive

    /** True while the rule keeps Tox off the network. */
    val paused: Flow<Boolean> =
        combine(_vpnOnly, guard.state) { only, vpn -> only && vpn != VpnState.VpnActive }.distinctUntilChanged()

    /** Emits whenever the rule may ask for something else than before. */
    val changes: Flow<Pair<Boolean, VpnState>> = combine(_vpnOnly, guard.state) { only, vpn -> only to vpn }
}
