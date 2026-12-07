// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import de.blinkt.openvpn.api.IOpenVPNAPIService
import de.blinkt.openvpn.api.IOpenVPNStatusCallback
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "OpenVpnForAndroid"

/** The package name of OpenVPN for Android, on F-Droid and on Google Play alike. */
const val OPENVPN_PACKAGE = "de.blinkt.openvpn"

// The action its service answers to (its manifest), which is the name of the interface.
private const val SERVICE_ACTION = "de.blinkt.openvpn.api.IOpenVPNAPIService"
private const val BIND_TIMEOUT_MS = 5_000L

/** The levels are the names of the app's ConnectionStatus enum, passed as text. */
internal fun openVpnLevel(level: String?): OpenVpnLevel = when (level) {
    "LEVEL_CONNECTED" -> OpenVpnLevel.Connected
    "LEVEL_VPNPAUSED" -> OpenVpnLevel.Paused
    "LEVEL_CONNECTING_SERVER_REPLIED", "LEVEL_CONNECTING_NO_SERVER_REPLY_YET", "LEVEL_START" -> OpenVpnLevel.Connecting
    "LEVEL_NONETWORK" -> OpenVpnLevel.WaitingForNetwork
    "LEVEL_NOTCONNECTED" -> OpenVpnLevel.NotConnected
    "LEVEL_AUTH_FAILED" -> OpenVpnLevel.AuthFailed
    "LEVEL_WAITING_FOR_USER_INPUT" -> OpenVpnLevel.WaitingForUser
    else -> OpenVpnLevel.Unknown
}

/**
 * The window in which OpenVPN for Android asks whether Toxi may control it, from the intent that
 * app returned. Only the component is taken over, and only if it is one of that app: an intent from
 * another process is not started as it comes.
 */
internal fun consentIntent(fromApp: Intent): Intent? {
    val component = fromApp.component ?: return null
    if (component.packageName != OPENVPN_PACKAGE) return null
    return Intent().setComponent(component)
}

/**
 * The remote-control service of OpenVPN for Android, bound for each call and for as long as a
 * [status] flow is collected. Nothing that passes through here is logged: not the profile, not the
 * app's messages, which can name servers.
 */
class OpenVpnForAndroid @Inject constructor(private val context: Context) : OpenVpnController {
    override fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(OPENVPN_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    override suspend fun profiles(): OpenVpnResult<List<OpenVpnProfile>> = call { service ->
        OpenVpnResult.Ok(service.profiles.orEmpty().map { OpenVpnProfile(it.mUUID, it.mName) })
    }

    override suspend fun addProfile(name: String, config: String): OpenVpnResult<OpenVpnProfile> = call { service ->
        // userEditable: the profile is the user's, to change or delete in that app.
        val added = service.addNewVPNProfile(name, true, config)
        if (added == null) {
            OpenVpnResult.Failed(OpenVpnFailure.ProfileNotAccepted)
        } else {
            OpenVpnResult.Ok(OpenVpnProfile(added.mUUID, added.mName))
        }
    }

    override suspend fun connect(profileUuid: String): OpenVpnResult<Unit> = call { service ->
        service.startProfile(profileUuid)
        OpenVpnResult.Ok(Unit)
    }

    override suspend fun disconnect(): OpenVpnResult<Unit> = call { service ->
        service.disconnect()
        OpenVpnResult.Ok(Unit)
    }

    override fun status(): Flow<OpenVpnResult<OpenVpnStatus>> = callbackFlow {
        if (!isInstalled()) {
            send(OpenVpnResult.NotInstalled)
            close()
            return@callbackFlow
        }
        val binding = Binding { trySend(OpenVpnResult.Failed(OpenVpnFailure.Unreachable)).also { close() } }
        val callback = object : IOpenVPNStatusCallback.Stub() {
            // The message is the app's log line and is left where it is.
            override fun newStatus(uuid: String?, state: String?, message: String?, level: String?) {
                trySend(OpenVpnResult.Ok(OpenVpnStatus(openVpnLevel(level), uuid)))
            }
        }
        val service = binding.connect()
        val refusal: OpenVpnResult<OpenVpnStatus>? = if (service == null) {
            OpenVpnResult.Failed(OpenVpnFailure.Unreachable)
        } else {
            withContext(Dispatchers.IO) {
                guarded {
                    allowed(service) ?: run {
                        service.registerStatusCallback(callback)
                        null
                    }
                }
            }
        }
        if (refusal != null) {
            send(refusal)
            binding.close()
            close()
            return@callbackFlow
        }
        awaitClose {
            try {
                service?.unregisterStatusCallback(callback)
            } catch (e: RemoteException) {
                Log.w(TAG, "Unregistering failed: ${e.javaClass.simpleName}")
            } catch (e: RuntimeException) {
                Log.w(TAG, "Unregistering failed: ${e.javaClass.simpleName}")
            }
            binding.close()
        }
    }.conflate()

    /** Binds, makes sure Toxi is allowed, runs [block], unbinds. */
    private suspend fun <T> call(block: (IOpenVPNAPIService) -> OpenVpnResult<T>): OpenVpnResult<T> {
        if (!isInstalled()) return OpenVpnResult.NotInstalled
        val binding = Binding {}
        try {
            val service = binding.connect() ?: return OpenVpnResult.Failed(OpenVpnFailure.Unreachable)
            return withContext(Dispatchers.IO) { guarded { allowed(service) ?: block(service) } }
        } finally {
            binding.close()
        }
    }

    /** Null if Toxi may use the interface, otherwise what stands in the way. */
    private fun allowed(service: IOpenVPNAPIService): OpenVpnResult<Nothing>? {
        val ask = service.prepare(context.packageName) ?: return null
        val intent = consentIntent(ask) ?: return OpenVpnResult.Failed(OpenVpnFailure.Refused)
        return OpenVpnResult.NeedsConsent(intent)
    }

    // What the other app throws arrives as a RemoteException or as one of the runtime exceptions
    // Binder carries across (SecurityException for a caller it does not allow).
    private fun <T> guarded(block: () -> OpenVpnResult<T>): OpenVpnResult<T> = try {
        block()
    } catch (e: RemoteException) {
        Log.w(TAG, "Call failed: ${e.javaClass.simpleName}")
        OpenVpnResult.Failed(OpenVpnFailure.Refused)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Call failed: ${e.javaClass.simpleName}")
        OpenVpnResult.Failed(OpenVpnFailure.Refused)
    }

    private inner class Binding(private val onLost: () -> Unit) : ServiceConnection {
        private var waiting: ((IOpenVPNAPIService?) -> Unit)? = null

        suspend fun connect(): IOpenVPNAPIService? = withContext(Dispatchers.Main.immediate) {
            // An explicit package: nothing else on the device gets to answer.
            val intent = Intent(SERVICE_ACTION).setPackage(OPENVPN_PACKAGE)
            // From Android 14 on the bound app may only open its windows (VPN consent, password) from
            // the background if the app that binds it and is in front says so.
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Context.BIND_AUTO_CREATE or Context.BIND_ALLOW_ACTIVITY_STARTS
            } else {
                Context.BIND_AUTO_CREATE
            }
            withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    waiting = { service -> if (continuation.isActive) continuation.resume(service) }
                    val bound = try {
                        context.bindService(intent, this@Binding, flags)
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Binding refused: ${e.javaClass.simpleName}")
                        false
                    }
                    if (!bound) continuation.resume(null)
                }
            }
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = if (name?.packageName == OPENVPN_PACKAGE && binder != null) {
                IOpenVPNAPIService.Stub.asInterface(binder)
            } else {
                null
            }
            waiting?.invoke(service)
            waiting = null
        }

        override fun onServiceDisconnected(name: ComponentName?) = onLost()

        override fun onNullBinding(name: ComponentName?) {
            waiting?.invoke(null)
            waiting = null
        }

        fun close() {
            waiting = null
            // Also after bindService returned false: the connection has to be released all the same.
            try {
                context.unbindService(this)
            } catch (_: IllegalArgumentException) {
                // Was never registered.
            }
        }
    }
}
