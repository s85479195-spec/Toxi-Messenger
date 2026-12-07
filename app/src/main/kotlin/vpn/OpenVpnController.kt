// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.Intent
import kotlinx.coroutines.flow.Flow

/** A profile stored in OpenVPN for Android: its id there and the name the user sees there. */
data class OpenVpnProfile(val uuid: String, val name: String)

/** What OpenVPN for Android says its connection is doing. */
enum class OpenVpnLevel {
    NotConnected,
    Connecting,
    Connected,
    Paused,
    WaitingForNetwork,

    /** It needs something from the user in its own window, a password for example. */
    WaitingForUser,
    AuthFailed,
    Unknown,
}

/** [profile] is the id of the profile the level is about, if the app names one. */
data class OpenVpnStatus(val level: OpenVpnLevel, val profile: String?)

enum class OpenVpnFailure {
    /** The app is there but its service could not be bound or did not answer. */
    Unreachable,

    /** The app answered with an error, or with something Toxi will not act on. */
    Refused,

    /** The app could not make a profile of the file. */
    ProfileNotAccepted,
}

sealed interface OpenVpnResult<out T> {
    data class Ok<T>(val value: T) : OpenVpnResult<T>

    /**
     * OpenVPN for Android first asks its user whether Toxi may control it. [intent] opens that
     * question; it has to be started for a result, and the call repeated when the answer is yes.
     */
    data class NeedsConsent(val intent: Intent) : OpenVpnResult<Nothing>

    data object NotInstalled : OpenVpnResult<Nothing>
    data class Failed(val failure: OpenVpnFailure) : OpenVpnResult<Nothing>
}

/**
 * The separately installed app "OpenVPN for Android" (de.blinkt.openvpn), as far as Toxi uses its
 * remote-control interface. Toxi contains no OpenVPN; without that app none of this does anything.
 */
interface OpenVpnController {
    fun isInstalled(): Boolean

    suspend fun profiles(): OpenVpnResult<List<OpenVpnProfile>>

    /**
     * Stores [config] as a profile named [name] in OpenVPN for Android. From then on the profile,
     * with whatever keys and passwords it holds, is that app's; Toxi keeps no copy.
     */
    suspend fun addProfile(name: String, config: String): OpenVpnResult<OpenVpnProfile>

    /**
     * Asks OpenVPN for Android to connect the profile. It may open its own windows for this: the
     * system's VPN consent, and the user name and password if the profile needs them.
     */
    suspend fun connect(profileUuid: String): OpenVpnResult<Unit>

    suspend fun disconnect(): OpenVpnResult<Unit>

    /**
     * The state of OpenVPN for Android's connection for as long as the flow is collected. Ends after
     * anything that is not [OpenVpnResult.Ok].
     */
    fun status(): Flow<OpenVpnResult<OpenVpnStatus>>
}
