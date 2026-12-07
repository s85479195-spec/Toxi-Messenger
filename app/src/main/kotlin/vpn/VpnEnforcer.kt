// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.util.Log
import im.tox.tox4j.core.exceptions.ToxNewException
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.CallState
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.tox.Tox
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val TAG = "VpnEnforcer"
private const val RETRY_MS = 30_000L

/**
 * Keeps a running Tox to the rule of [VpnPolicy]: when the VPN goes, the toxcore instance that is on
 * the network is killed and replaced by one without any socket; when the VPN is back (or the rule is
 * turned off), that one is replaced by an instance on the network again.
 *
 * This is as fast as the system reports the change and no faster; see [AndroidVpnGuard].
 */
class VpnEnforcer @Inject constructor(
    private val tox: Tox,
    private val policy: VpnPolicy,
    private val fileTransferManager: FileTransferManager,
    private val callManager: CallManager,
) {
    /**
     * Brings Tox in line with the rule if it is not. False if that failed and is worth another try:
     * toxcore could not make the instance for the network (a proxy that does not resolve, say). Tox
     * then stays what it was, which in that case is off the network or on it under the same VPN state.
     */
    suspend fun enforce(): Boolean {
        if (!tox.started) return true
        val want = policy.toxOptions()
        val now = tox.network
        val inLine = now.offline == want.offline &&
            now.localDiscoveryEnabled == want.localDiscoveryEnabled &&
            now.ipv6Enabled == want.ipv6Enabled
        if (inLine) return true

        // A call cannot outlive the instance it runs on.
        (callManager.inCall.value as? CallState.InCall)?.let { callManager.endCall(it.publicKey) }
        try {
            tox.switchNetwork(want)
        } catch (e: ToxNewException) {
            Log.e(TAG, "Tox could not be put ${if (want.offline) "off" else "on"} the network: ${e.code}")
            return false
        }
        Log.i(TAG, if (want.offline) "No VPN: Tox is off the network" else "Tox is on the network")
        // Transfers do not survive toxcore numbering its files anew.
        fileTransferManager.reset()
        return true
    }

    /** Enforces now and on every change, for as long as the caller's coroutine lives. */
    suspend fun keepEnforced() {
        policy.changes.collectLatest {
            while (!enforce()) delay(RETRY_MS)
        }
    }
}
