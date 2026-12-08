// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.tox

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import im.tox.tox4j.core.exceptions.ToxNewException
import im.toxi.app.ToxService
import im.toxi.app.ui.group.GroupNotifier
import im.toxi.app.vpn.VpnPolicy
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.DeviceKeyProblem
import im.toxi.domain.tox.OpenedProfile
import im.toxi.domain.tox.ProfileKey
import im.toxi.domain.tox.ProfileStore
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxAvEventListener
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.tox.testToxSave
import java.io.IOException
import javax.inject.Inject

private const val TAG = "ToxStarter"

class ToxStarter @Inject constructor(
    private val fileTransferManager: FileTransferManager,
    private val profileStore: ProfileStore,
    private val userManager: UserManager,
    private val listenerCallbacks: EventListenerCallbacks,
    private val tox: Tox,
    private val eventListener: ToxEventListener,
    private val avEventListener: ToxAvEventListener,
    private val context: Context,
    private val vpnPolicy: VpnPolicy,
    private val groupManager: GroupManager,
    private val groupNotifier: GroupNotifier,
) {
    /**
     * Why the profile could not be opened, after [tryLoadTox] answered [ToxSaveStatus.DeviceKeyUnavailable]
     * (a name of [DeviceKeyProblem]), for the screen that says so.
     */
    @Volatile
    var deviceKeyProblem: DeviceKeyProblem? = null
        private set

    /**
     * Starts a new profile, or the one in [save]: a file the user imports, not encrypted or encrypted with
     * [password] (toxencryptsave, as other Tox clients write it). A wrong or missing password is
     * [ToxSaveStatus.Encrypted].
     */
    fun startTox(save: ByteArray? = null, password: String? = null): ToxSaveStatus {
        if (save == null) return start(null, null)
        return when (val opened = profileStore.openImported(save, password)) {
            is OpenedProfile.Ready -> start(opened.saveData, opened.key)
            else -> ToxSaveStatus.Encrypted
        }
    }

    private fun start(saveData: ByteArray?, key: ProfileKey?): ToxSaveStatus {
        listenerCallbacks.setUp(eventListener)
        listenerCallbacks.setUp(avEventListener)
        groupManager.attach(eventListener)
        groupNotifier.attach(groupManager)
        // The one place Tox is started from. Under "only through a VPN" and without one, the instance
        // is made off the network; VpnEnforcer, run by the service, puts it on when the VPN is there.
        val options = vpnPolicy.toxOptions(saveData)
        try {
            tox.isBootstrapNeeded = true
            tox.start(options, key, eventListener, avEventListener)
        } catch (e: ToxNewException) {
            Log.e(TAG, e.toString())
            return testToxSave(options, null)
        } finally {
            // toxcore has its own copy; this one holds the secret key in the clear.
            saveData?.fill(0)
        }

        // This can stay alive across core restarts and it doesn't work well when toxcore resets its numbers
        fileTransferManager.reset()
        startService()
        return ToxSaveStatus.Ok
    }

    fun stopTox() = context.run {
        stopService(Intent(this, ToxService::class.java))
    }

    /**
     * Opens the profile on this device and starts Tox with it. [password] is used only for a profile that
     * has one; a profile without a password is protected by this device and needs none.
     */
    fun tryLoadTox(password: String?): ToxSaveStatus {
        val pk = profileStore.list().firstOrNull() ?: return ToxSaveStatus.SaveNotFound
        val opened = try {
            profileStore.open(pk, password)
        } catch (e: IOException) {
            // The class only: a message could carry a path.
            Log.e(TAG, "The profile could not be read (${e.javaClass.simpleName})")
            return ToxSaveStatus.BadFormat
        }
        val status = when (opened) {
            OpenedProfile.NotFound -> ToxSaveStatus.SaveNotFound
            OpenedProfile.NeedsPassword, OpenedProfile.WrongPassword -> ToxSaveStatus.Encrypted
            is OpenedProfile.DeviceKeyUnavailable -> {
                Log.e(TAG, "The profile cannot be opened on this device (${opened.problem})")
                deviceKeyProblem = opened.problem
                ToxSaveStatus.DeviceKeyUnavailable
            }
            is OpenedProfile.Ready -> start(opened.saveData, opened.key)
        }
        if (status == ToxSaveStatus.Ok) {
            deviceKeyProblem = null
            userManager.verifyExists(tox.publicKey)
        }
        return status
    }

    /**
     * Moves the profile that cannot be opened on this device out of the way, without deleting it, so that
     * the user can import an exported one or start a new one. Only on the user's explicit decision.
     */
    @Throws(IOException::class)
    fun setAsideUnopenableProfile() {
        val pk = profileStore.list().firstOrNull() ?: return
        // Asked again, not taken from the screen: only a profile this device cannot open is set aside.
        when (val opened = profileStore.open(pk, null)) {
            is OpenedProfile.DeviceKeyUnavailable -> Unit
            is OpenedProfile.Ready -> {
                opened.key?.close()
                opened.saveData.fill(0)
                return
            }
            else -> return
        }
        Log.w(TAG, "Setting aside the profile this device cannot open, on the user's request")
        profileStore.setAside(pk, "unopenable-${System.currentTimeMillis()}")
        deviceKeyProblem = null
    }

    private fun startService() = context.run {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            startService(Intent(this, ToxService::class.java))
        } else {
            startForegroundService(Intent(this, ToxService::class.java))
        }
    }
}
