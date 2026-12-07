// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Intent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.transformWhile

/** OpenVPN for Android as the test wants it to be. Every request is written down in [calls]. */
class FakeOpenVpnController : OpenVpnController {
    var installed = true

    /** Set to make every request end with it instead of being carried out. */
    var obstacle: OpenVpnResult<Nothing>? = null
    val stored = mutableListOf<OpenVpnProfile>()
    val configs = mutableListOf<String>()
    val calls = mutableListOf<String>()
    val link = MutableStateFlow<OpenVpnResult<OpenVpnStatus>>(
        OpenVpnResult.Ok(OpenVpnStatus(OpenVpnLevel.NotConnected, null)),
    )

    override fun isInstalled() = installed

    private fun <T> answer(call: String, ok: () -> OpenVpnResult<T>): OpenVpnResult<T> {
        calls += call
        if (!installed) return OpenVpnResult.NotInstalled
        return obstacle ?: ok()
    }

    override suspend fun profiles() = answer("profiles") { OpenVpnResult.Ok(stored.toList()) }

    override suspend fun addProfile(name: String, config: String) = answer("add $name") {
        configs += config
        OpenVpnResult.Ok(OpenVpnProfile("uuid-${stored.size + 1}", name).also { stored += it })
    }

    override suspend fun connect(profileUuid: String) = answer("connect $profileUuid") { OpenVpnResult.Ok(Unit) }

    override suspend fun disconnect() = answer("disconnect") { OpenVpnResult.Ok(Unit) }

    override fun status(): Flow<OpenVpnResult<OpenVpnStatus>> = link.transformWhile {
        emit(it)
        it is OpenVpnResult.Ok
    }

    companion object {
        val consent: Intent = Intent().setClassName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ConfirmDialog")
    }
}
