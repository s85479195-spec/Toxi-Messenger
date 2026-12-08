// SPDX-FileCopyrightText: 2020-2023 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import im.toxi.app.db.notifyProfileNotOpened
import im.toxi.app.db.notifyToOpenToxi
import im.toxi.app.db.whenDatabaseReady
import im.toxi.app.tox.ToxStarter
import im.toxi.domain.tox.ToxSaveStatus
import javax.inject.Inject

private const val ENCRYPTED = "Toxi profile encrypted"
private const val TAG = "BootReceiver"

class BootReceiver : BroadcastReceiver() {
    @Inject
    lateinit var toxStarter: ToxStarter

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as App
        whenDatabaseReady(context) {
            app.component.inject(this)
            when (toxStarter.tryLoadTox(null)) {
                ToxSaveStatus.Encrypted -> {
                    Log.i(TAG, "Telling the user to unlock their profile")
                    notifyToOpenToxi(
                        app,
                        ENCRYPTED,
                        R.string.toxi_profile_locked,
                        R.string.channel_profile_locked_explanation,
                        R.string.toxi_profile_locked,
                        R.string.tap_to_unlock_and_start_toxi,
                    )
                }
                ToxSaveStatus.DeviceKeyUnavailable -> {
                    Log.i(TAG, "Telling the user that the profile cannot be opened on this device")
                    notifyProfileNotOpened(app)
                }
                else -> Unit
            }
        }
    }
}
