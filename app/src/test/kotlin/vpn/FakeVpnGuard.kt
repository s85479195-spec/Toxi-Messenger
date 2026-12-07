// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import im.toxi.domain.vpn.VpnGuard
import im.toxi.domain.vpn.VpnState
import kotlinx.coroutines.flow.MutableStateFlow

/** A guard that sees what the test tells it. */
class FakeVpnGuard(initial: VpnState = VpnState.NoVpn) : VpnGuard {
    override val state = MutableStateFlow(initial)
}
