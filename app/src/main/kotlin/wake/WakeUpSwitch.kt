// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.app.Activity
import android.content.Context
import android.util.Log
import javax.inject.Inject

private const val TAG = "WakeUpSwitch"

/**
 * Turns wake-up via UnifiedPush on and off (Settings, Background). The user has seen what it means before
 * [turnOn] is called.
 */
class WakeUpSwitch @Inject constructor(
    private val context: Context,
    private val store: WakeUpStore,
    private val client: UnifiedPushClient,
    private val sharer: PushAddressSharer,
) {
    /** Whether a distributor app is installed; without one wake-up is not offered. */
    fun distributorAvailable(): Boolean = client.distributors().isNotEmpty()

    /** The distributor Toxi registered with, while wake-up is chosen. */
    fun distributor(): String? = if (store.reachability == Reachability.UnifiedPush) client.savedDistributor() else null

    /**
     * Opens the connector's components to the distributor, picks the distributor (Android may ask the user)
     * and asks it for an address; the address comes later to [PushEvents.onNewEndpoint]. Until then Toxi stays
     * online. If no distributor was picked, everything is as before and [done] gets false.
     */
    fun turnOn(activity: Activity, done: (Boolean) -> Unit) {
        PushComponents.setEnabled(context, true)
        store.endpoint = null
        store.failure = null
        store.registration = PushRegistration.Pending
        store.reachability = Reachability.UnifiedPush
        client.useDistributor(activity) { found ->
            if (found) {
                client.register()
            } else {
                Log.i(TAG, "No distributor was picked")
                stayOnline()
            }
            done(found)
        }
    }

    /**
     * When the foreground service starts: the components match the choice (also after the app's data was
     * cleared), and with wake-up chosen and [register] set the registration is renewed, as the connector
     * recommends. Asking for the saved distributor also notices one that was uninstalled: the connector then
     * reports the registration as ended ([PushEvents.onUnregistered]). If Toxi ended while the distributor was
     * being picked, nothing was picked: Toxi is always online again.
     */
    fun renew(register: Boolean) {
        val on = store.reachability == Reachability.UnifiedPush
        PushComponents.setEnabled(context, on)
        if (!on) return
        val distributor = client.savedDistributor()
        if (distributor == null && store.registration == PushRegistration.Pending) {
            Log.i(TAG, "No distributor was picked before Toxi ended")
            stayOnline()
        } else if (distributor != null && register) {
            client.register()
        }
    }

    private fun stayOnline() {
        store.reachability = Reachability.AlwaysOnline
        store.registration = PushRegistration.None
        PushComponents.setEnabled(context, false)
    }

    /**
     * Ends the registration, closes the components again and goes back to being always online. Contacts who
     * may have the address are told to forget it: those online now at once, the others when they are next
     * online.
     */
    fun turnOff() {
        client.unregister()
        store.reachability = Reachability.AlwaysOnline
        store.endpoint = null
        store.failure = null
        store.registration = PushRegistration.None
        PushComponents.setEnabled(context, false)
        sharer.shareWithOnlineFriends()
    }
}
